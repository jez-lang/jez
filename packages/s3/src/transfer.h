// Shared transport source distributed with both standalone packages.
// The worker owns copies of the request. No Jez allocation crosses a thread.
#include "jez.h"
#include <dlfcn.h>
#include <strings.h>

// The part of libcurl's interface that this package uses. It never changes there, so the headers of libcurl aren't needed.
typedef void CURL;
typedef int CURLcode;
typedef int64_t curl_off_t;
struct curl_slist;
enum { CURLE_OK = 0, CURLE_OUT_OF_MEMORY = 27 };
enum { CURL_HTTP_VERSION_2_0 = 3, CURL_HTTP_VERSION_2_PRIOR_KNOWLEDGE = 5 };
#define CURL_GLOBAL_DEFAULT 3L
#define CURLSSLOPT_NATIVE_CA 16L
enum { CURLINFO_RESPONSE_CODE = 0x200002, CURLINFO_HTTP_VERSION = 0x20002e };
enum {
  CURLOPT_WRITEDATA = 10001,
  CURLOPT_URL = 10002,
  CURLOPT_READDATA = 10009,
  CURLOPT_ERRORBUFFER = 10010,
  CURLOPT_WRITEFUNCTION = 20011,
  CURLOPT_READFUNCTION = 20012,
  CURLOPT_POSTFIELDS = 10015,
  CURLOPT_HTTPHEADER = 10023,
  CURLOPT_HEADERDATA = 10029,
  CURLOPT_CUSTOMREQUEST = 10036,
  CURLOPT_NOPROGRESS = 43,
  CURLOPT_UPLOAD = 46,
  CURLOPT_XFERINFODATA = 10057,
  CURLOPT_HEADERFUNCTION = 20079,
  CURLOPT_HTTP_VERSION = 84,
  CURLOPT_NOSIGNAL = 99,
  CURLOPT_INFILESIZE_LARGE = 30115,
  CURLOPT_POSTFIELDSIZE_LARGE = 30120,
  CURLOPT_TIMEOUT_MS = 155,
  CURLOPT_USERNAME = 10173,
  CURLOPT_PASSWORD = 10174,
  CURLOPT_SSL_OPTIONS = 216,
  CURLOPT_XFERINFOFUNCTION = 20219,
  CURLOPT_AWS_SIGV4 = 10305
};
CURLcode curl_global_init(long flags);
CURL *curl_easy_init(void);
CURLcode curl_easy_setopt(CURL *curl, int option, ...);
CURLcode curl_easy_getinfo(CURL *curl, int info, ...);
CURLcode curl_easy_perform(CURL *curl);
const char *curl_easy_strerror(CURLcode code);
void curl_easy_cleanup(CURL *curl);
struct curl_slist *curl_slist_append(struct curl_slist *list, const char *text);
void curl_slist_free_all(struct curl_slist *list);

#define CURL_API(X) X(global_init) X(easy_init) X(easy_setopt) X(easy_getinfo) X(easy_perform) \
 X(easy_strerror) X(easy_cleanup) X(slist_append) X(slist_free_all)
#define DECLARE(name) static __typeof__(&curl_##name) api_##name;
CURL_API(DECLARE)

static pthread_once_t once = PTHREAD_ONCE_INIT;
static bool ready;
static void init_curl(void) {
  const char *path = getenv("JEZ_LIBCURL");
#ifdef __APPLE__
  if (!path) path = "libcurl.dylib";
#else
  if (!path) path = "libcurl.so.4";
#endif
  void *lib = dlopen(path, RTLD_LOCAL | RTLD_NOW);
  if (!lib) return;
#define LOAD(name) if (!(api_##name = dlsym(lib, "curl_" #name))) return;
  CURL_API(LOAD)
  ready = api_global_init(CURL_GLOBAL_DEFAULT) == CURLE_OK;
}

typedef struct Job {
  struct Job *next;
  int64_t id;
  bool done;
  atomic_bool cancelled;
  char **args;
  int count, timeout, limit;
  unsigned char *request, *response;
  size_t sent, size, capacity;
  long http;
  int status;
  char error[512];
  char detail[256];
  FILE *file;
} Job;

static Job *jobs;
static int64_t next_id;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static void destroy(Job *job) {
  for (int i = 0; i < job->count; i++) free(job->args[i]);
  free(job->args);
  free(job->request);
  free(job->response);
  free(job);
}

static size_t receive(char *bytes, size_t width, size_t count, void *data) {
  Job *job = data;
  size_t length = width * count;
  if (job->file) return fwrite(bytes, 1, length, job->file);
  if (length > (size_t)job->limit - job->size) {
    strcpy(job->error, "response exceeds byte limit");
    return 0;
  }
  if (job->size + length > job->capacity) {
    size_t cap = 2 * (job->size + length);
    if (cap > (size_t)job->limit) cap = job->limit;
    void *next = realloc(job->response, cap);
    if (!next) return 0;
    job->response = next;
    job->capacity = cap;
  }
  if (length) memcpy(job->response + job->size, bytes, length);
  job->size += length;
  return length;
}

static int progress(void *data, curl_off_t a, curl_off_t b, curl_off_t c, curl_off_t d) {
  (void)a; (void)b; (void)c; (void)d;
  return atomic_load(&((Job *)data)->cancelled);
}

// Stop on unsupported options, including HTTP/2 or signing on older builds.
#define SET(option, value) do { code = api_easy_setopt(curl, CURLOPT_##option, value); if (code) goto finish; } while (0)
#define HEADER(value) do { struct curl_slist *next = api_slist_append(headers, value); \
  if (!next) { code = CURLE_OUT_OF_MEMORY; goto finish; } headers = next; } while (0)
static void perform(Job *job);

static void *worker(void *data) {
  Job *job = data;
  perform(job);
  pthread_mutex_lock(&lock);
  bool abandoned = atomic_load(&job->cancelled);
  job->done = true;
  pthread_mutex_unlock(&lock);
  if (abandoned) destroy(job);
  return NULL;
}

#define NAME2(a,b) a##b
#define NAME(a,b) NAME2(a,b)
int64_t NAME(PREFIX,_start)(const Array *args, const Array *input, int32_t timeout, int32_t limit) {
  pthread_once(&once, init_curl);
  if (!ready || timeout <= 0 || limit < 0 || args->length < REQUIRED) return 0;
  Job *job = calloc(1, sizeof *job);
  if (!job) out_of_memory();
  atomic_init(&job->cancelled, false);
  job->timeout = timeout;
  job->limit = limit;
  job->count = args->length;
  job->args = calloc(job->count, sizeof(char *));
  if (!job->args) out_of_memory();
  Text *const *values = (Text *const *)BYTES(args);
  for (int i = 0; i < job->count; i++) {
    if (memchr(values[i]->bytes, 0, values[i]->length)) { destroy(job); return 0; }
    job->args[i] = copy_of(values[i]);
  }
  job->sent = input->length;
  job->request = malloc(job->sent + 1);
  if (!job->request) out_of_memory();
  memcpy(job->request, BYTES(input), job->sent);
  pthread_mutex_lock(&lock);
  job->id = ++next_id;
  job->next = jobs;
  jobs = job;
  pthread_t thread;
  if (pthread_create(&thread, NULL, worker, job)) {
    jobs = job->next;
    pthread_mutex_unlock(&lock);
    destroy(job);
    return 0;
  }
  pthread_detach(thread);
  int64_t id = job->id;
  pthread_mutex_unlock(&lock);
  return id;
}

static Job *find_job(int64_t id) {
  Job *job = jobs;
  while (job && job->id != id) job = job->next;
  return job;
}

int32_t NAME(PREFIX,_size)(int64_t id) {
  pthread_mutex_lock(&lock);
  Job *job = find_job(id);
  int n = !job ? 0 : !job->done ? -1 : job->error[0] ? 0 : (int)job->size;
  pthread_mutex_unlock(&lock);
  return n;
}

Text *NAME(PREFIX,_result)(int64_t id, Array *bytes, Array *status) {
  pthread_mutex_lock(&lock);
  Job *job = find_job(id);
  const char *error = "missing transfer";
  if (job && job->done) {
    *(int32_t *)BYTES(status) = job->status;
    error = job->error;
    if (!*error && job->size && job->size == (size_t)bytes->length) memcpy(BYTES(bytes), job->response, job->size);
  }
  Text *result = readable_text(error, strlen(error));
  pthread_mutex_unlock(&lock);
  return result;
}

void NAME(PREFIX,_end)(int64_t id) {
  pthread_mutex_lock(&lock);
  Job **slot = &jobs;
  while (*slot && (*slot)->id != id) slot = &(*slot)->next;
  Job *job = *slot;
  if (job) {
    *slot = job->next;
    if (job->done) destroy(job);
    else atomic_store(&job->cancelled, true);
  }
  pthread_mutex_unlock(&lock);
}

static CURLcode setup(CURL *curl, Job *job) {
  CURLcode code;
  SET(URL, job->args[0]);
  SET(NOSIGNAL, 1L);
  SET(TIMEOUT_MS, (long)job->timeout);
  SET(XFERINFOFUNCTION, progress);
  SET(XFERINFODATA, job);
  SET(NOPROGRESS, 0L);
  SET(WRITEFUNCTION, receive);
  SET(WRITEDATA, job);
  SET(ERRORBUFFER, job->detail);
#ifdef _WIN32
  // Also the certificates that Windows trusts. Some builds of libcurl can't, and have their own.
  api_easy_setopt(curl, CURLOPT_SSL_OPTIONS, CURLSSLOPT_NATIVE_CA);
#endif
finish:
  return code;
}
