#include "jez.h"
#include "duckdb.h"
#include <dlfcn.h>

#define API(X) X(open_ext) X(connect) X(disconnect) X(close) X(prepare) X(prepare_error) \
 X(nparams) X(bind_varchar_length) X(execute_prepared) X(destroy_prepare) X(result_error) \
 X(destroy_result) X(row_count) X(value_varchar) X(free)
#define DECLARE(name) static __typeof__(&duckdb_##name) db_##name;
API(DECLARE)

static pthread_once_t once = PTHREAD_ONCE_INIT;
static bool ready;
static void load(void) {
  const char *path = getenv("JEZ_DUCKDB_LIB");
#ifdef __APPLE__
  if (!path) path = "libduckdb.dylib";
#else
  if (!path) path = "libduckdb.so";
#endif
  void *lib = dlopen(path, RTLD_LOCAL | RTLD_NOW);
  if (!lib) return;
#define LOAD(name) if (!(db_##name = dlsym(lib, "duckdb_" #name))) { dlclose(lib); return; }
  API(LOAD)
  ready = true;
}

typedef struct Database {
  struct Database *next;
  int64_t id;
  bool busy;
  duckdb_database file;
  duckdb_connection connection;
} Database;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static Database *handles;
static int64_t last;

static Text *message(const char *text) {
  if (!text) text = "DuckDB operation failed";
  return readable_text(text, strlen(text));
}

Text *jez_duck_open(const Text *path, Array *result) {
  pthread_once(&once, load);
  if (!ready) return message("cannot load DuckDB, check JEZ_DUCKDB_LIB");
  Database *db = calloc(1, sizeof *db);
  if (!db) out_of_memory();
  char *file = copy_of(path), *error = NULL;
  duckdb_state status = db_open_ext(file, &db->file, NULL, &error);
  free(file);
  if (status || db_connect(db->file, &db->connection)) {
    Text *problem = message(error);
    if (error) db_free(error);
    if (db->file) db_close(&db->file);
    free(db);
    return problem;
  }
  pthread_mutex_lock(&lock);
  db->id = ++last;
  db->next = handles;
  handles = db;
  *(int64_t *)BYTES(result) = db->id;
  pthread_mutex_unlock(&lock);
  return message("");
}

static Database *acquire(int64_t id, bool remove) {
  pthread_mutex_lock(&lock);
  Database **slot = &handles;
  while (*slot && (*slot)->id != id) slot = &(*slot)->next;
  Database *db = *slot;
  if (db && db->busy) db = NULL;
  if (db) {
    if (remove) *slot = db->next;
    else db->busy = true;
  }
  pthread_mutex_unlock(&lock);
  return db;
}

Text *jez_duck_close(int64_t id) {
  Database *db = acquire(id, true);
  if (!db) return message("database closed or busy");
  db_disconnect(&db->connection);
  db_close(&db->file);
  free(db);
  return message("");
}

Text *jez_duck_run(int64_t id, const Text *sql, const Array *args, bool rows, Array *success) {
  Database *db = acquire(id, false);
  if (!db) return message("database closed or busy");
  Text *out = NULL;
  char *query = copy_of(sql);
  duckdb_prepared_statement stmt = NULL;
  if (db_prepare(db->connection, query, &stmt)) out = message(stmt ? db_prepare_error(stmt) : NULL);
  free(query);
  if (!out && db_nparams(stmt) != (idx_t)args->length) out = message("wrong parameter count");
  Text *const *values = (Text *const *)BYTES(args);
  for (int i = 0; !out && i < args->length; i++) {
    if (db_bind_varchar_length(stmt, i + 1, values[i]->bytes, values[i]->length)) out = message("cannot bind parameter");
  }
  if (!out) {
    duckdb_result result = {0};
    if (db_execute_prepared(stmt, &result)) out = message(db_result_error(&result));
    else {
      if (rows) {
        idx_t count = db_row_count(&result);
        jez_begin_text();
        put_char('[');
        for (idx_t i = 0; i < count; ++i) {
          char *row = db_value_varchar(&result, 0, i);
          if (!row) {
            leave_text(own);
            out = message("cannot convert row to JSON");
            break;
          }
          if (i) put_char(',');
          put_text(row);
          db_free(row);
        }
        if (!out) {
          put_char(']');
          out = jez_end_text();
          BYTES(success)[0] = 1;
        }
      } else {
        out = message("");
        BYTES(success)[0] = 1;
      }
    }
    db_destroy_result(&result);
  }
  if (stmt) db_destroy_prepare(&stmt);
  pthread_mutex_lock(&lock);
  db->busy = false;
  pthread_mutex_unlock(&lock);
  return out;
}
