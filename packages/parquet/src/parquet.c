#include "jez.h"
#include <dlfcn.h>

static pthread_once_t once = PTHREAD_ONCE_INIT;
static char *(*process_file)(const char *, const char *, const char *, size_t);
static void (*release_text)(char *);

static void load_codec(void) {
  const char *path = getenv("JEZ_PARQUET_LIB");
#ifdef __APPLE__
  if (!path) path = "libjez_parquet.dylib";
#else
  if (!path) path = "libjez_parquet.so";
#endif
  void *lib = dlopen(path, RTLD_LOCAL | RTLD_NOW);
  if (lib) {
    process_file = dlsym(lib, "jez_parquet_file");
    release_text = dlsym(lib, "jez_parquet_release");
  }
}

Text *jez_parquet_rows(const Text *path, const Text *rows, const Text *columns, int32_t limit) {
  pthread_once(&once, load_codec);
  if (!process_file || !release_text) {
    const char *error = "!cannot load libjez_parquet, check JEZ_PARQUET_LIB";
    return text_of(error, strlen(error));
  }
  char *file = copy_of(path), *json = rows->length ? copy_of(rows) : NULL, *names = copy_of(columns);
  char *result = process_file(file, json, names, (size_t)limit);
  free(file);
  free(json);
  free(names);
  Text *out = readable_text(result, strlen(result));
  release_text(result);
  return out;
}
