// Stable public API, loaded once so a program can report a missing installation.
#include "jez.h"
#include "rdkafka/rdkafka.h"
#include <dlfcn.h>

#define API(X) X(conf_new) X(conf_set) X(conf_destroy) X(new) X(destroy) \
  X(conf_set_dr_msg_cb) X(topic_new) X(topic_destroy) X(produce) X(flush) \
  X(last_error) X(err2str) X(topic_partition_list_new) X(topic_partition_list_add) \
  X(topic_partition_list_destroy) X(subscribe) X(consumer_poll) X(consumer_close) \
  X(commit_message) X(message_destroy) X(poll_set_consumer)
#define DECLARE(name) static __typeof__(&rd_kafka_##name) k_##name;
API(DECLARE)

static pthread_once_t once = PTHREAD_ONCE_INIT;
static bool ready;
static void load_library(void) {
  const char *path = getenv("JEZ_LIBRDKAFKA");
#ifdef __APPLE__
  if (!path) path = "librdkafka.dylib";
#else
  if (!path) path = "librdkafka.so.1";
#endif
  void *lib = dlopen(path, RTLD_LOCAL | RTLD_NOW);
  if (!lib) return;
#define LOAD(name) if (!(k_##name = dlsym(lib, "rd_kafka_" #name))) { dlclose(lib); return; }
  API(LOAD)
  ready = true;
}

typedef enum { SEND, POLL, COMMIT, CLOSE } Kind;

typedef struct Client {
  struct Client *next;
  int64_t id;
  bool consumer, closed;
  rd_kafka_t *handle;
  rd_kafka_message_t *last;
  bool seen;  // whether the program has got `last`
  // The current call. It runs on a thread of its own, because it can wait for a long time. Whoever has started it asks
  // again and again whether it is done, so other work goes on, and cancelling ends the waiting but not the call.
  int64_t call;  // its number
  bool runs;
  Kind kind;
  int32_t timeout;
  char *topic;
  void *data, *key;
  size_t data_length, key_length;
  const char *problem;
} Client;

// Never expose native pointers. The lock is for the list and for `runs`: a thread has the rest while that is true.
static Client *clients;
static int64_t next_id;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

// Needs the lock.
static Client *client_of(int64_t id) {
  Client *c = clients;
  while (c && c->id != id) c = c->next;
  return c;
}

static Text *answer(const char *error) { return readable_text(error, strlen(error)); }

static void delivered(rd_kafka_t *k, const rd_kafka_message_t *message, void *opaque) {
  (void)k;
  (void)opaque;
  *(rd_kafka_resp_err_t *)message->_private = message->err;
}

static bool setting(rd_kafka_conf_t *cfg, const char *name, const Text *value, char *error) {
  char *s = copy_of(value);
  bool ok = k_conf_set(cfg, name, s, error, 512) == RD_KAFKA_CONF_OK;
  free(s);
  return ok;
}

Text *jez_kafka_open(const Text *brokers, const Text *group, const Text *topic, bool earliest, const Array *options, Array *result) {
  pthread_once(&once, load_library);
  if (!ready) return answer("cannot load librdkafka, check JEZ_LIBRDKAFKA");
  bool consumer = group->length > 0;
  char error[512] = {0};
  rd_kafka_conf_t *cfg = k_conf_new();
  // Keep the delivery and commit policies under the control of this wrapper.
  Text *const *pairs = (Text *const *)(options + 1);
  for (int32_t i = 0; i + 1 < options->length; i += 2) {
    char *name = copy_of(pairs[i]);
    bool allowed = !strcmp(name, "security.protocol") || !strcmp(name, "sasl.mechanism") ||
                   !strcmp(name, "sasl.username") || !strcmp(name, "sasl.password") ||
                   !strcmp(name, "ssl.ca.location") || !strcmp(name, "ssl.certificate.location") ||
                   !strcmp(name, "ssl.key.location") || !strcmp(name, "ssl.key.password") ||
                   !strcmp(name, "client.id") || !strcmp(name, "broker.address.family");
    bool ok = allowed && setting(cfg, name, pairs[i + 1], error);
    free(name);
    if (!ok) {
      k_conf_destroy(cfg);
      return answer(allowed ? "invalid Kafka option value" : "unsupported Kafka option");
    }
  }
  if (!setting(cfg, "bootstrap.servers", brokers, error) ||
      (consumer && (!setting(cfg, "group.id", group, error) ||
       k_conf_set(cfg, "enable.auto.commit", "false", error, sizeof error) ||
       k_conf_set(cfg, "auto.offset.reset", earliest ? "earliest" : "latest", error, sizeof error))) ||
      (!consumer && (k_conf_set(cfg, "enable.idempotence", "true", error, sizeof error) ||
       k_conf_set(cfg, "message.timeout.ms", "30000", error, sizeof error)))) {
    k_conf_destroy(cfg);
    return answer(error);
  }
  if (!consumer) k_conf_set_dr_msg_cb(cfg, delivered);
  rd_kafka_t *handle = k_new(consumer ? RD_KAFKA_CONSUMER : RD_KAFKA_PRODUCER, cfg, error, sizeof error);
  if (!handle) {
    k_conf_destroy(cfg);
    return answer(error);
  }
  if (consumer) {
    k_poll_set_consumer(handle);
    rd_kafka_topic_partition_list_t *topics = k_topic_partition_list_new(1);
    char *name = copy_of(topic);
    k_topic_partition_list_add(topics, name, RD_KAFKA_PARTITION_UA);
    free(name);
    rd_kafka_resp_err_t status = k_subscribe(handle, topics);
    k_topic_partition_list_destroy(topics);
    if (status) {
      k_destroy(handle);
      return answer(k_err2str(status));
    }
  }
  Client *c = calloc(1, sizeof *c);
  if (!c) out_of_memory();
  c->handle = handle;
  c->consumer = consumer;
  pthread_mutex_lock(&lock);
  c->id = ++next_id;
  c->next = clients;
  clients = c;
  *(int64_t *)BYTES(result) = c->id;
  pthread_mutex_unlock(&lock);
  return answer("");
}

static const char *problem_of(rd_kafka_resp_err_t status) { return status ? k_err2str(status) : ""; }

static const char *send_message(Client *c) {
  rd_kafka_topic_t *t = k_topic_new(c->handle, c->topic, NULL);
  if (!t) return problem_of(k_last_error());
  rd_kafka_resp_err_t status = RD_KAFKA_RESP_ERR__TIMED_OUT;
  // The key is copied. The payload remains live until the delivery callback.
  if (k_produce(t, RD_KAFKA_PARTITION_UA, 0, c->data, c->data_length, c->key_length ? c->key : NULL, c->key_length, &status))
    status = k_last_error();
  else k_flush(c->handle, -1);
  k_topic_destroy(t);
  return problem_of(status);
}

static const char *poll_message(Client *c, int32_t timeout) {
  rd_kafka_message_t *m = k_consumer_poll(c->handle, timeout);
  if (!m) return "";
  if (m->err || m->len > INT32_MAX || m->key_len > INT32_MAX) {
    const char *problem = m->err ? k_err2str(m->err) : "message too large";
    k_message_destroy(m);
    return problem;
  }
  c->last = m;
  c->seen = false;
  return "";
}

static const char *commit_message(Client *c) {
  rd_kafka_resp_err_t error = k_commit_message(c->handle, c->last, 0);
  if (!error) {
    k_message_destroy(c->last);
    c->last = NULL;
  }
  return problem_of(error);
}

static const char *close_client(Client *c) {
  if (c->last) k_message_destroy(c->last);
  c->last = NULL;
  rd_kafka_resp_err_t status = c->consumer ? k_consumer_close(c->handle) : 0;
  k_destroy(c->handle);
  return problem_of(status);
}

static void *run_call(void *data) {
  Client *c = data;
  c->problem = c->kind == SEND ? send_message(c) : c->kind == POLL ? poll_message(c, c->timeout) : c->kind == COMMIT ? commit_message(c) : close_client(c);
  free(c->topic);
  free(c->data);
  free(c->key);
  c->topic = NULL;
  c->data = c->key = NULL;
  pthread_mutex_lock(&lock);
  c->runs = false;
  pthread_mutex_unlock(&lock);
  return NULL;
}

static void *copied(const Array *bytes) {
  void *to = malloc(bytes->length ? (size_t)bytes->length : 1);
  if (!to) out_of_memory();
  return memcpy(to, BYTES(bytes), (size_t)bytes->length);
}

// Gives the number of the call, 0 while an earlier one still runs, or -1 if the client is closed.
int64_t jez_kafka_start(int64_t id, int32_t kind, int32_t timeout, const Text *topic, const Array *data, const Array *key) {
  pthread_mutex_lock(&lock);
  Client *c = client_of(id);
  int64_t number = !c || c->closed ? -1 : c->runs ? 0 : ++c->call;
  if (number > 0) c->runs = true;
  pthread_mutex_unlock(&lock);
  if (number <= 0) return number;
  c->kind = (Kind)kind;
  c->timeout = timeout;
  c->problem = NULL;
  if (kind == POLL) {
    // A message that nobody has got, because the work was cancelled, comes again.
    if (c->last) c->problem = c->seen ? "commit the previous message before polling again" : "";
    else {
      c->problem = poll_message(c, 0);
      if (!c->last && !*c->problem && timeout > 0) c->problem = NULL;
    }
  } else if (kind == COMMIT && (!c->last || !c->seen)) c->problem = "no message to commit";
  else if (kind == SEND) {
    c->topic = copy_of(topic);
    c->data = copied(data);
    c->key = copied(key);
    c->data_length = (size_t)data->length;
    c->key_length = (size_t)key->length;
  } else if (kind == CLOSE) c->closed = true;
  pthread_t thread;
  if (!c->problem && pthread_create(&thread, NULL, run_call, c) == 0) pthread_detach(thread);
  else if (!c->problem) run_call(c);
  else {
    pthread_mutex_lock(&lock);
    c->runs = false;
    pthread_mutex_unlock(&lock);
  }
  return number;
}

// 0 while the call runs, 1 after it, and 2 if there was another one since then.
int32_t jez_kafka_state(int64_t id, int64_t call) {
  pthread_mutex_lock(&lock);
  Client *c = client_of(id);
  int32_t state = !c || c->call != call ? 2 : c->runs ? 0 : 1;
  pthread_mutex_unlock(&lock);
  return state;
}

// The problem of a call that is done. After closing, this forgets the client.
Text *jez_kafka_problem(int64_t id, int64_t call) {
  pthread_mutex_lock(&lock);
  Client *c = client_of(id);
  bool is_mine = c && c->call == call && !c->runs;
  const char *problem = is_mine ? c->problem : "another call has used this Kafka client at the same time";
  if (is_mine && c->closed) {
    Client **slot = &clients;
    while (*slot != c) slot = &(*slot)->next;
    *slot = c->next;
    free(c);
  }
  pthread_mutex_unlock(&lock);
  return answer(problem);
}

void jez_kafka_message(int64_t id, Array *result) {
  pthread_mutex_lock(&lock);
  Client *c = client_of(id);
  rd_kafka_message_t *m = c && !c->runs ? c->last : NULL;
  if (m) {
    int64_t *out = (int64_t *)BYTES(result);
    out[0] = m->partition;
    out[1] = m->offset;
    out[2] = (int64_t)m->len;
    out[3] = (int64_t)m->key_len;
    out[4] = !m->payload;
  }
  pthread_mutex_unlock(&lock);
}

bool jez_kafka_copy(int64_t id, Array *data, Array *key) {
  pthread_mutex_lock(&lock);
  Client *c = client_of(id);
  rd_kafka_message_t *m = c && !c->runs ? c->last : NULL;
  bool is_right = m && m->len == (size_t)data->length && m->key_len == (size_t)key->length;
  if (is_right) {
    if (m->len) memcpy(BYTES(data), m->payload, m->len);
    if (m->key_len) memcpy(BYTES(key), m->key, m->key_len);
    c->seen = true;
  }
  pthread_mutex_unlock(&lock);
  return is_right;
}
