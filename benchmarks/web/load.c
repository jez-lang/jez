// The load generator of the web benchmark. Each connection has one request on its way at a
// time (closed loop, no pipelining), and is used again for the next one.
//
// load -p PORT -s one|list|post|health|mix [-c CONNECTIONS] [-w WARMUP] [-d SECONDS] [-t THREADS]
//
// It writes "start" when the warmup is over, "stop" when the time is up, and then a line of
// JSON. An answer is wrong if its status or the length of its body isn't the expected one.
// A wrong answer, a connection that ends, and a request without an answer for all of the
// measured time count as errors. Times are in microseconds.

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>
#ifdef __linux__
#include <sys/epoll.h>
#else
#include <sys/event.h>
#endif

// Times in nanoseconds go into a histogram with 128 buckets for each power of two, so a
// bucket is at most 0.8% wide.
#define FINE 7
#define BUCKETS ((64 - FINE) << FINE)
#define ROOM 65536

enum { ONE, LIST, POST, HEALTH, MIX };
enum { COUNT = 10000, LIMIT = 20 };

static const char *const POSTED = "{\"name\":\"New user\",\"email\":\"new@example.com\",\"age\":30,\"active\":true}";

typedef struct {
  int file;
  char out[512];
  int out_size, out_sent;
  char in[ROOM];
  int in_size;
  int status, length; // Expected.
  uint64_t sent;
  int writing; // Waits until it can write.
} Connection;

typedef struct {
  pthread_t thread;
  int queue, count;
  Connection *connections;
  uint64_t random;
  uint64_t buckets[BUCKETS];
  uint64_t requests, errors, most;
  double processor;
} Worker;

static int port, scenario = -1, list_length, user_lengths[COUNT + 1];
static uint64_t from, until;

static uint64_t now(void) {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (uint64_t)t.tv_sec * 1000000000u + (uint64_t)t.tv_nsec;
}

static int bucket(uint64_t value) {
  if (value < (1u << FINE)) return (int)value;
  int shift = 63 - __builtin_clzll(value) - FINE;
  return ((shift + 1) << FINE) + (int)((value >> shift) - (1u << FINE));
}

// The middle of a bucket.
static double value_of(int at) {
  if (at < (1 << FINE)) return at;
  int shift = (at >> FINE) - 1;
  uint64_t low = (uint64_t)((at & ((1 << FINE) - 1)) + (1 << FINE)) << shift;
  return (double)low + (double)((uint64_t)1 << shift) / 2;
}

static int user_length(int id) {
  return snprintf(NULL, 0, "{\"id\":%d,\"name\":\"User %d\",\"email\":\"user%d@example.com\",\"age\":%d,\"active\":%s}",
                  id, id, id, 20 + id % 50, id % 3 == 0 ? "true" : "false");
}

// --- waiting for sockets ---

static void watch(Worker *w, Connection *c, int writing, int isNew) {
#ifdef __linux__
  struct epoll_event event = {.events = EPOLLIN | (writing ? EPOLLOUT : 0), .data.ptr = c};
  epoll_ctl(w->queue, isNew ? EPOLL_CTL_ADD : EPOLL_CTL_MOD, c->file, &event);
#else
  struct kevent change[2];
  int n = 0;
  if (isNew) EV_SET(&change[n++], c->file, EVFILT_READ, EV_ADD, 0, 0, c);
  if (writing) EV_SET(&change[n++], c->file, EVFILT_WRITE, EV_ADD | EV_ONESHOT, 0, 0, c);
  if (n) kevent(w->queue, change, n, NULL, 0, NULL);
#endif
  c->writing = writing;
}

static void open_connection(Worker *w, Connection *c) {
  struct sockaddr_in address = {.sin_family = AF_INET, .sin_port = htons((uint16_t)port)};
  address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  for (int attempt = 0;; attempt++) {
    c->file = socket(AF_INET, SOCK_STREAM, 0);
    if (c->file >= 0 && connect(c->file, (struct sockaddr *)&address, sizeof address) == 0) break;
    if (attempt == 100) {
      perror("load: can't connect");
      exit(2);
    }
    if (c->file >= 0) close(c->file);
    usleep(10000);
  }
  int yes = 1;
  setsockopt(c->file, IPPROTO_TCP, TCP_NODELAY, &yes, sizeof yes);
  fcntl(c->file, F_SETFL, O_NONBLOCK);
  c->in_size = 0;
  watch(w, c, 0, 1);
}

// With a reset, no port stays in TIME_WAIT.
static void close_connection(Connection *c) {
  struct linger linger = {1, 0};
  setsockopt(c->file, SOL_SOCKET, SO_LINGER, &linger, sizeof linger);
  close(c->file);
}

static void fail(Worker *w, Connection *c);

static void flush(Worker *w, Connection *c) {
  while (c->out_sent < c->out_size) {
    ssize_t n = write(c->file, c->out + c->out_sent, (size_t)(c->out_size - c->out_sent));
    if (n > 0) c->out_sent += (int)n;
    else if (n < 0 && errno == EINTR) continue;
    else if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
      watch(w, c, 1, 0);
      return;
    } else {
      fail(w, c);
      return;
    }
  }
  if (c->writing) watch(w, c, 0, 0);
}

static void send_next(Worker *w, Connection *c) {
  // xorshift
  w->random ^= w->random << 13;
  w->random ^= w->random >> 7;
  w->random ^= w->random << 17;
  int kind = scenario;
  if (kind == MIX) {
    int of_ten = (int)(w->random % 10);
    kind = of_ten < 8 ? ONE : of_ten == 8 ? LIST : POST;
  }
  char target[64] = "/health";
  c->status = 200;
  c->length = 2;
  if (kind == ONE) {
    int id = 1 + (int)((w->random >> 8) % COUNT);
    snprintf(target, sizeof target, "/users/%d", id);
    c->length = user_lengths[id];
  } else if (kind == LIST) {
    snprintf(target, sizeof target, "/users?limit=%d", LIMIT);
    c->length = list_length;
  }
  if (kind == POST) {
    c->status = 201;
    // The new id always has five digits.
    c->length = (int)strlen(POSTED) + (int)strlen("\"id\":10001,");
    c->out_size = snprintf(c->out, sizeof c->out,
                           "POST /users HTTP/1.1\r\nHost: 127.0.0.1:%d\r\nContent-Type: application/json\r\nContent-Length: %d\r\n\r\n%s",
                           port, (int)strlen(POSTED), POSTED);
  } else {
    c->out_size = snprintf(c->out, sizeof c->out, "GET %s HTTP/1.1\r\nHost: 127.0.0.1:%d\r\n\r\n", target, port);
  }
  c->out_sent = 0;
  c->sent = now();
  flush(w, c);
}

static void fail(Worker *w, Connection *c) {
  if (now() >= from) w->errors++;
  close_connection(c);
  usleep(1000);
  open_connection(w, c);
  send_next(w, c);
}

// The value of a header in the head of an answer, or NULL.
static const char *header(const char *head, const char *name) {
  size_t size = strlen(name);
  for (const char *line = strstr(head, "\r\n"); line; line = strstr(line + 2, "\r\n"))
    if (strncasecmp(line + 2, name, size) == 0 && line[2 + size] == ':') return line + 3 + size;
  return NULL;
}

static void receive(Worker *w, Connection *c) {
  ssize_t n = read(c->file, c->in + c->in_size, (size_t)(ROOM - 1 - c->in_size));
  if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR)) return;
  if (n <= 0) {
    fail(w, c);
    return;
  }
  c->in_size += (int)n;
  c->in[c->in_size] = 0;
  char *end = strstr(c->in, "\r\n\r\n");
  if (!end) {
    if (c->in_size == ROOM - 1) fail(w, c);
    return;
  }
  int head = (int)(end - c->in) + 4;
  *end = 0;
  int status = c->in_size > 12 && strncmp(c->in, "HTTP/1.1 ", 9) == 0 ? atoi(c->in + 9) : 0;
  const char *length = header(c->in, "Content-Length");
  const char *connection = header(c->in, "Connection");
  int size = length ? atoi(length) : -1;
  int closes = connection && strncasecmp(connection + strspn(connection, " "), "close", 5) == 0;
  *end = '\r';
  if (size < 0 || head + size > ROOM - 1) {
    fail(w, c);
    return;
  }
  if (c->in_size < head + size) return;
  uint64_t at = now();
  int isWrong = status != c->status || size != c->length || c->in_size != head + size || closes;
  if (at >= from && at < until) {
    if (isWrong) w->errors++;
    else {
      uint64_t took = at - c->sent;
      w->requests++;
      w->buckets[bucket(took)]++;
      if (took > w->most) w->most = took;
    }
  }
  c->in_size = 0;
  if (closes) {
    close_connection(c);
    open_connection(w, c);
  }
  send_next(w, c);
}

static double processor_of_thread(void) {
  struct timespec t;
  clock_gettime(CLOCK_THREAD_CPUTIME_ID, &t);
  return (double)t.tv_sec + (double)t.tv_nsec / 1e9;
}

static void *work(void *argument) {
  Worker *w = argument;
  for (int i = 0; i < w->count; i++) send_next(w, &w->connections[i]);
  int measuring = 0;
  double before = 0;
  for (;;) {
    uint64_t at = now();
    if (at >= until) break;
    if (!measuring && at >= from) {
      measuring = 1;
      before = processor_of_thread();
    }
    int ready;
#ifdef __linux__
    struct epoll_event events[256];
    ready = epoll_wait(w->queue, events, 256, 10);
    for (int i = 0; i < ready; i++) {
      Connection *c = events[i].data.ptr;
      if (events[i].events & EPOLLOUT) flush(w, c);
      if (events[i].events & (EPOLLIN | EPOLLHUP | EPOLLERR)) receive(w, c);
    }
#else
    struct kevent events[256];
    struct timespec wait = {0, 10000000};
    ready = kevent(w->queue, NULL, 0, events, 256, &wait);
    for (int i = 0; i < ready; i++) {
      Connection *c = events[i].udata;
      if (events[i].filter == EVFILT_WRITE) flush(w, c);
      else receive(w, c);
    }
#endif
  }
  w->processor = processor_of_thread() - before;
  // A request from before the measured time that still has no answer.
  for (int i = 0; i < w->count; i++)
    if (w->connections[i].sent < from) w->errors++;
  return NULL;
}

static void sleep_until(uint64_t time) {
  for (uint64_t at = now(); at < time; at = now()) {
    uint64_t left = time - at;
    struct timespec t = {(time_t)(left / 1000000000u), (long)(left % 1000000000u)};
    nanosleep(&t, NULL);
  }
}

int main(int argc, char **argv) {
  static const char *const names[] = {"one", "list", "post", "health", "mix"};
  int connections = 64, threads = 4, option;
  double warmup = 0.5, seconds = 2;
  while ((option = getopt(argc, argv, "p:s:c:w:d:t:")) != -1) {
    if (option == 'p') port = atoi(optarg);
    else if (option == 'c') connections = atoi(optarg);
    else if (option == 'w') warmup = atof(optarg);
    else if (option == 'd') seconds = atof(optarg);
    else if (option == 't') threads = atoi(optarg);
    else if (option == 's')
      for (int i = 0; i < 5; i++)
        if (strcmp(optarg, names[i]) == 0) scenario = i;
  }
  if (port <= 0 || scenario < 0 || connections < 1 || threads < 1 || seconds <= 0) {
    fprintf(stderr, "usage: load -p PORT -s one|list|post|health|mix [-c N] [-w SECONDS] [-d SECONDS] [-t THREADS]\n");
    return 2;
  }
  if (threads > connections) threads = connections;
  signal(SIGPIPE, SIG_IGN);
  struct rlimit files;
  getrlimit(RLIMIT_NOFILE, &files);
  if (files.rlim_cur < (rlim_t)connections + 64) {
    files.rlim_cur = (rlim_t)connections + 64;
    if (setrlimit(RLIMIT_NOFILE, &files) != 0) {
      perror("load: can't open enough files");
      return 2;
    }
  }
  for (int id = 1; id <= COUNT; id++) user_lengths[id] = user_length(id);
  list_length = 2 + LIMIT - 1;
  for (int id = 1; id <= LIMIT; id++) list_length += user_lengths[id];

  Worker *workers = calloc((size_t)threads, sizeof *workers);
  Connection *all = calloc((size_t)connections, sizeof *all);
  int next = 0;
  for (int i = 0; i < threads; i++) {
    Worker *w = &workers[i];
    w->count = connections / threads + (i < connections % threads);
    w->connections = all + next;
    next += w->count;
    w->random = 0x9e3779b97f4a7c15u * (uint64_t)(i + 1);
#ifdef __linux__
    w->queue = epoll_create1(0);
#else
    w->queue = kqueue();
#endif
    // One after the other, so that the server's queue of new connections doesn't overflow.
    for (int j = 0; j < w->count; j++) open_connection(w, &w->connections[j]);
  }
  from = now() + (uint64_t)(warmup * 1e9);
  until = from + (uint64_t)(seconds * 1e9);
  for (int i = 0; i < threads; i++) pthread_create(&workers[i].thread, NULL, work, &workers[i]);
  sleep_until(from);
  puts("start");
  fflush(stdout);
  sleep_until(until);
  puts("stop");
  fflush(stdout);

  static uint64_t buckets[BUCKETS];
  uint64_t requests = 0, errors = 0, most = 0;
  double busiest = 0, processor = 0;
  for (int i = 0; i < threads; i++) {
    pthread_join(workers[i].thread, NULL);
    for (int b = 0; b < BUCKETS; b++) buckets[b] += workers[i].buckets[b];
    requests += workers[i].requests;
    errors += workers[i].errors;
    if (workers[i].most > most) most = workers[i].most;
    if (workers[i].processor > busiest) busiest = workers[i].processor;
    processor += workers[i].processor;
  }
  for (int i = 0; i < connections; i++) close_connection(&all[i]);

  static const double at[] = {0.5, 0.9, 0.99, 0.999};
  double percentiles[4] = {0};
  uint64_t seen = 0;
  int k = 0;
  for (int b = 0; b < BUCKETS && k < 4; b++) {
    seen += buckets[b];
    while (k < 4 && requests > 0 && (double)seen >= at[k] * (double)requests) percentiles[k++] = value_of(b) / 1000;
  }
  printf("{\"requests\":%llu,\"errors\":%llu,\"seconds\":%g,\"rate\":%.0f,\"p50\":%.1f,\"p90\":%.1f,\"p99\":%.1f,"
         "\"p999\":%.1f,\"max\":%.1f,\"busiest\":%.2f,\"processor\":%.2f}\n",
         (unsigned long long)requests, (unsigned long long)errors, seconds, (double)requests / seconds, percentiles[0],
         percentiles[1], percentiles[2], percentiles[3], (double)most / 1000, busiest / seconds, processor);
  return 0;
}
