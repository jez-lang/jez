// The package 'jez.net': sockets, on which 'Future's wait.
//
// No call here waits for the network except `jez_net_wait`. The others answer
// `NOT_YET` if there is nothing to do at the moment, and 'net.jez' then waits and
// calls again. So nothing that a function has made can get lost when its work is
// cancelled.
//
// Each socket belongs to an object of the class `_Socket`, which has its address
// as a number. When the object is freed, the socket is closed. 'tls.c' comes before
// this file, and has the results below 0.

#ifndef _WIN32  // where 'windows.c' has all of this
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <signal.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#define close_net close
#ifdef __APPLE__
#include <sys/sysctl.h>
#else
int accept4(int file, struct sockaddr *address, socklen_t *size, int flags);
#endif
#endif

typedef union {
  struct sockaddr any;
  struct sockaddr_in v4;
  struct sockaddr_in6 v6;
} Address;

enum { READING = 0, WRITING = 1 };

// For a socket that has a path instead of a port. A listener deletes the file at its path when it closes, if that is
// still its own.
typedef struct {
  struct sockaddr_un address;
  bool is_listener;
  uint64_t device, node;
} Local;

typedef struct Lookup Lookup;
typedef struct Watch Watch;
typedef struct Child Child;  // in 'process.c'

typedef struct Socket {
  // How many calls use the socket now, plus these two. After the first one, no new
  // call uses it, and the last one closes the file. After the second one, nothing
  // refers to the socket any more, and the last one gives it back.
  _Atomic int64_t uses;
  _Atomic int file;  // -1 without one
  struct Socket *next;
  Lookup *lookup;    // instead of a file
  SSL_CTX *context;  // instead of a file, for TLS on others
  Child *child;      // a process, which ends with the socket
  Local *local;
  bool is_pipe;
  bool is_file;  // on Windows, where a socket is none
  _Atomic(Tls *) tls;  // set once at most, while the file is open
  Address here, there;
  _Atomic int duty;  // for a server that ends, see `IS_BUSY`
  // How often it has become ready. A call that finds nothing to do waits until
  // this is another number than before, so that nothing gets lost in between.
  _Atomic uint32_t events[2];
#ifdef JEZ_THREADS
  pthread_mutex_t lock;  // for the rest
  Waiting *waiting[2];
#ifdef _WIN32
  Watch *watch;  // what the system has to answer, in the poll of `home`
  Worker *home;
#else
  Worker *homes[2];  // whose polls tell about it
#endif
#endif
} Socket;

#define CLOSED ((int64_t)1 << 32)
#define DROPPED ((int64_t)1 << 33)

struct Lookup {
#ifdef JEZ_THREADS
  Job job;
#endif
  Socket *socket;
  char *name;
  char port[8];
  bool listens;
  struct addrinfo *found;
  int32_t error;
  _Atomic bool is_done;
};

// They are never freed, because a poll can still have an old event with the address
// of one. It then only wakes something for nothing.
static struct {
  pthread_mutex_t lock;
  Socket *unused;
  bool has_raised;
} sockets = {.lock = PTHREAD_MUTEX_INITIALIZER};

// What the last call has read is in `net_bytes` of the thread, and the number of
// events before the last call in `net_events`. Only for the time until 'net.jez'
// takes them, in which nothing else runs on the thread.
enum { READ_BYTES = 1 << 16 };

static void set_events_before(uint32_t events) { own->net_events = events; }

#ifdef _WIN32
static void raise_files(void) {}  // There is no such limit.
#else
// Systems often allow only 256 or 1,024 files at first, and many more if a program asks.
static void raise_files(void) {
  struct rlimit files;
  if (getrlimit(RLIMIT_NOFILE, &files) != 0) return;
  rlim_t most = files.rlim_max;
#ifdef __APPLE__
  int allowed = 0;
  size_t size = sizeof allowed;
  if (sysctlbyname("kern.maxfilesperproc", &allowed, &size, NULL, 0) != 0) allowed = OPEN_MAX;
  if (most > (rlim_t)allowed) most = (rlim_t)allowed;
#endif
  if (files.rlim_cur >= most) return;
  files.rlim_cur = most;
  setrlimit(RLIMIT_NOFILE, &files);
}
#endif

static Socket *new_socket(int file) {
  pthread_mutex_lock(&sockets.lock);
  if (sockets.unused == NULL) {
    enum { COUNT = 32 };
    Socket *more = calloc(COUNT, sizeof(Socket));
    if (more == NULL) out_of_memory();
    for (int i = 0; i < COUNT; i++) {
#ifdef JEZ_THREADS
      pthread_mutex_init(&more[i].lock, NULL);
#endif
      more[i].next = sockets.unused;
      sockets.unused = &more[i];
    }
  }
  Socket *socket = sockets.unused;
  sockets.unused = socket->next;
  pthread_mutex_unlock(&sockets.lock);
  socket->file = file;
  socket->lookup = NULL;
  socket->context = NULL;
  socket->child = NULL;
  socket->local = NULL;
  socket->is_pipe = socket->is_file = false;
  socket->tls = NULL;
  socket->duty = 0;
  socket->here = socket->there = (Address){0};
#ifdef JEZ_THREADS
  pthread_mutex_lock(&socket->lock);
#ifdef _WIN32
  socket->watch = NULL;
#else
  socket->homes[READING] = socket->homes[WRITING] = NULL;
#endif
  pthread_mutex_unlock(&socket->lock);
#endif
  socket->uses = 0;
  return socket;
}

static void leave_child(Child *child);

static void free_lookup(Lookup *lookup) {
  if (lookup->found != NULL) freeaddrinfo(lookup->found);
  free(lookup->name);
  free(lookup);
}

static void forget_path(const Local *local) {
  struct stat about;
  if (local->is_listener && lstat(local->address.sun_path, &about) == 0 && (uint64_t)about.st_dev == local->device && (uint64_t)about.st_ino == local->node) unlink(local->address.sun_path);
}

// `uses` is what is left now. Several calls can see that nothing uses a closed
// socket, but only one gets its file.
static void clean_up(Socket *socket, int64_t uses) {
  if (uses == CLOSED || uses == (CLOSED | DROPPED)) {
    int file = atomic_exchange(&socket->file, -1);
    if (file >= 0) {
      // Before the file is closed, so that nobody sees a socket without a listener there.
      if (socket->local != NULL) forget_path(socket->local);
      Tls *tls = atomic_exchange(&socket->tls, NULL);
      if (tls != NULL) free_tls(tls);
      if (socket->is_file) close(file);
      else close_net(file);
    }
  }
  if (uses != (CLOSED | DROPPED)) return;
  if (socket->lookup != NULL) free_lookup(socket->lookup);
  socket->lookup = NULL;
  if (socket->context != NULL) ssl.SSL_CTX_free(socket->context);
  socket->context = NULL;
  if (socket->child != NULL) leave_child(socket->child);
  socket->child = NULL;
  free(socket->local);
  socket->local = NULL;
  pthread_mutex_lock(&sockets.lock);
  socket->next = sockets.unused;
  sockets.unused = socket;
  pthread_mutex_unlock(&sockets.lock);
}

static void end_use(Socket *socket) { clean_up(socket, atomic_fetch_sub(&socket->uses, 1) - 1); }

// Returns NULL if the socket is closed. Otherwise, it stays open until `end_use`.
static Socket *use_socket(int64_t id) {
  Socket *socket = (Socket *)(intptr_t)id;
  if ((atomic_fetch_add(&socket->uses, 1) & CLOSED) == 0) return socket;
  end_use(socket);
  return NULL;
}

// Waiting

static void tell_socket(Socket *socket, int way) {
#ifdef JEZ_THREADS
  pthread_mutex_lock(&socket->lock);
  socket->events[way]++;
  while (socket->waiting[way] != NULL) wake_first(&socket->waiting[way]);
  pthread_mutex_unlock(&socket->lock);
#else
  socket->events[way]++;
#endif
}

#if defined JEZ_THREADS && defined _WIN32
// One request to the system. It ends as soon as the socket is ready, and has to stay in memory until then, also when
// nobody waits for it any more or the socket is closed. A socket only has one for both ways, because Windows tells
// the first of several about what another one waits for.
struct Watch {
  IO_STATUS_BLOCK status;
  AfdPoll about;
  Socket *socket;
  bool ways[2];
};

// Makes the poll of this worker tell when the socket is ready for this way, and for those that it already has to tell
// about. Returns 0 or an error. Needs the lock.
static int watch_socket(Socket *socket, int way, Worker *worker) {
  Watch *old = socket->watch;
  if (old != NULL && old->ways[way] && socket->home == worker) return 0;
  Watch *watch = calloc(1, sizeof *watch);
  if (watch == NULL) out_of_memory();
  watch->socket = socket;
  watch->ways[way] = true;
  if (old != NULL) {
    watch->ways[1 - way] = old->ways[1 - way];
    // An OVERLAPPED begins like the status. If it was ready already, so is the new one.
    CancelIoEx(socket->home->afd, (OVERLAPPED *)&old->status);
  }
  // Other programs can put a layer around sockets, which the driver doesn't know.
  SOCKET base = (SOCKET)socket->file;
  DWORD size;
  if (WSAIoctl((SOCKET)socket->file, SIO_BASE_HANDLE, NULL, 0, &base, sizeof base, &size, NULL, NULL) != 0) base = (SOCKET)socket->file;
  ULONG events = (watch->ways[READING] ? AFD_READS : 0) | (watch->ways[WRITING] ? AFD_WRITES : 0);
  watch->about = (AfdPoll){.time.QuadPart = INT64_MAX, .count = 1, .file = (HANDLE)base, .events = events};
  socket->watch = watch;
  socket->home = worker;
  NTSTATUS result = NtDeviceIoControlFile(worker->afd, NULL, NULL, watch, &watch->status, AFD_POLL_CODE, &watch->about, sizeof watch->about, &watch->about, sizeof watch->about);
  if (result >= 0) return 0;
  socket->watch = NULL;
  free(watch);
  SetLastError(RtlNtStatusToDosError(result));
  win_failed();
  return errno;
}

static void watch_event(void *data) {
  Watch *watch = data;
  Socket *socket = watch->socket;
  pthread_mutex_lock(&socket->lock);
  bool is_ready[2] = {false, false};
  if (socket->watch == watch) {
    socket->watch = NULL;
    static const ULONG wanted[2] = {AFD_READS, AFD_WRITES};
    // Without an event, something went wrong, and whoever waits finds out what.
    ULONG events = watch->status.Status >= 0 && watch->about.count > 0 ? watch->about.events : AFD_READS | AFD_WRITES;
    for (int way = 0; way < 2; way++) is_ready[way] = watch->ways[way] && (events & wanted[way]) != 0;
    // Who waits for the other way uses the socket, so it is still open.
    for (int way = 0; way < 2; way++)
      if (watch->ways[way] && !is_ready[way] && socket->waiting[way] != NULL && watch_socket(socket, way, own->worker) != 0) is_ready[way] = true;
  }
  pthread_mutex_unlock(&socket->lock);
  for (int way = 0; way < 2; way++)
    if (is_ready[way]) tell_socket(socket, way);
  free(watch);
}
#elif defined JEZ_THREADS
static void socket_event(void *socket, bool can_read, bool can_write) {
  if (can_read) tell_socket(socket, READING);
  if (can_write) tell_socket(socket, WRITING);
}

// Makes the poll of a worker tell about the socket, and no other one. It then also
// tells if the socket is ready already. Returns 0 or an error. Needs the lock.
static int move_home(Socket *socket, int way, Worker *worker) {
  Worker *old = socket->homes[way];
#ifdef __APPLE__
  int16_t filter = way == READING ? EVFILT_READ : EVFILT_WRITE;
  struct kevent change;
  EV_SET(&change, (uintptr_t)socket->file, filter, EV_ADD | EV_CLEAR, 0, 0, socket);
  if (kevent(worker->poll, &change, 1, NULL, 0, NULL) != 0) return errno;
  if (old != NULL) {
    EV_SET(&change, (uintptr_t)socket->file, filter, EV_DELETE, 0, 0, NULL);
    kevent(old->poll, &change, 1, NULL, 0, NULL);
  }
#else
  static const uint32_t wanted[2] = {EPOLLIN | EPOLLRDHUP, EPOLLOUT};
  // A poll has each file only once, for both ways.
  bool has_other = socket->homes[1 - way] == worker;
  struct epoll_event change = {.events = EPOLLET | wanted[way] | (has_other ? wanted[1 - way] : 0), .data.ptr = socket};
  if (epoll_ctl(worker->poll, has_other ? EPOLL_CTL_MOD : EPOLL_CTL_ADD, socket->file, &change) != 0) return errno;
  if (old != NULL) {
    bool stays = socket->homes[1 - way] == old;
    change.events = EPOLLET | wanted[1 - way];
    epoll_ctl(old->poll, stays ? EPOLL_CTL_MOD : EPOLL_CTL_DEL, socket->file, &change);
  }
#endif
  socket->homes[way] = worker;
  return 0;
}
#endif

#ifdef JEZ_THREADS
static int32_t wait_in_fiber(Worker *worker, Socket *socket, int way, uint32_t before, int64_t end) {
  Fiber *fiber = worker->current;
  if (socket->lookup == NULL && !make_poll(worker)) return system_error(errno);
  Waiting waiting = {fiber, NULL, false};
  int32_t result = 1;
  pthread_mutex_lock(&socket->lock);
#ifndef _WIN32
  if (socket->lookup == NULL && socket->homes[way] != worker) {
    int error = move_home(socket, way, worker);
    if (error != 0) result = system_error(error);
  }
#endif
  while (result == 1 && socket->events[way] == before && !is_cancelled(fiber)) {
    if (socket->uses & CLOSED) result = IS_CLOSED;
    else if (clock_steady() >= end) result = 0;
    else {
#ifdef _WIN32
      int error = socket->lookup == NULL ? watch_socket(socket, way, worker) : 0;  // Nothing moves on Windows.
      if (error != 0) {
        result = system_error(error);
        break;
      }
#endif
      if (!waiting.is_listed) add_last(&socket->waiting[way], &waiting);
      begin_wait(fiber, false);
      pthread_mutex_unlock(&socket->lock);
      wait_for_call(fiber, end);
      if (fiber->held > 0 && pool.cancels_all) {
        pthread_mutex_lock(&socket->lock);
        remove_waiting(&socket->waiting[way], &waiting);
        pthread_mutex_unlock(&socket->lock);
        stay_until_end(fiber);
      }
      pthread_mutex_lock(&socket->lock);
      if (fiber->is_taken) result = IS_CLOSED;
    }
  }
  remove_waiting(&socket->waiting[way], &waiting);
  pthread_mutex_unlock(&socket->lock);
  return result;
}
#endif

#ifndef _WIN32
static int poll_one(int file, bool writes, int milliseconds) {
  struct pollfd one = {.fd = file, .events = writes ? POLLOUT : POLLIN};
  return poll(&one, 1, milliseconds);
}
#endif

// Without other threads, nothing else can end the wait.
static int32_t wait_in_thread(Socket *socket, int way, int64_t end) {
  for (;;) {
    int64_t left = end - jez_clock_steady();
    if (left < 0) left = 0;
    int count = poll_one(socket->file, way == WRITING, left > 86400000000000 ? 86400000 : (int)((left + 999999) / 1000000));
    if (count > 0) return 1;
    if (count < 0 && errno != EINTR) return system_error(errno);
    // Windows can wait a little less than it was asked to.
    if (count == 0 && jez_clock_steady() >= end) return 0;
  }
}

// Waits until the last call can be made again. Returns 1, 0 if the time is up, or an error.
int32_t jez_net_wait(int64_t id, bool writes, int64_t seconds, int32_t nanoseconds) {
  uint32_t before = own->net_events;
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  // What the program has printed is there while it waits.
  fflush(stdout);
  int way = writes ? WRITING : READING;
  int32_t result;
#ifdef JEZ_THREADS
  Worker *worker = own->worker;
  if (worker != NULL) result = wait_in_fiber(worker, socket, way, before, time_after(seconds, nanoseconds));
  else
#endif
  {
    (void)before;
    int64_t now = jez_clock_steady();
    result = wait_in_thread(socket, way, seconds > (INT64_MAX - now) / 1000000000 - 1 ? INT64_MAX : now + seconds * 1000000000 + nanoseconds);
  }
  end_use(socket);
  return result;
}

// The next `Future` of this thread is for a connection, and goes to the worker that has the fewest.
void jez_net_spread(void) {
#ifdef JEZ_THREADS
  if (pool.workers == NULL) start_workers();
  own->worker->spreads = true;
#endif
}

// A server asks after each answer whether the connection goes on with another `Future`, on another worker.
bool jez_net_moves(void) {
#ifdef JEZ_THREADS
  return should_move(own->worker);
#else
  return false;
#endif
}

// The next `Future` of this work only starts when a request for it is late, and then takes its place.
// Returns false if there are no others that could do it, or if this work itself can move to them.
bool jez_net_offers(void) {
#ifdef JEZ_THREADS
  return !MOVES_WORK && !IS_SIMULATED && own->worker != NULL && own->worker != &pool.workers[0] && pool.count > 2 && (own->worker->offers = true);
#else
  return false;
#endif
}

// A server calls this before it waits for the next request.
void jez_net_opens(void) {
#ifdef JEZ_THREADS
  if (own->worker == NULL) return;
  Fiber *fiber = own->worker->current;
  fiber->is_open = fiber->offer.task != NULL;
#endif
}

// And this after it. Returns whether the other work has started.
bool jez_net_taken(void) {
#ifdef JEZ_THREADS
  if (own->worker == NULL) return false;
  Fiber *fiber = own->worker->current;
  fiber->is_open = false;
  return fiber->is_taken;
#else
  return false;
#endif
}

// It asks this when a request has arrived, but before it reads and answers it.
bool jez_net_hurries(void) {
#ifdef JEZ_THREADS
  return should_hurry(own->worker);
#else
  return false;
#endif
}

// Names of hosts

static void look_up(void *data) {
  Lookup *lookup = data;
  struct addrinfo wanted = {.ai_family = AF_UNSPEC, .ai_socktype = SOCK_STREAM, .ai_flags = AI_NUMERICSERV | (lookup->listens ? AI_PASSIVE : 0)};
#ifdef _WIN32
  start_net();
#endif
  int error = getaddrinfo(lookup->name, lookup->port, &wanted, &lookup->found);
#ifdef EAI_SYSTEM
  if (error == EAI_SYSTEM) lookup->error = system_error(errno);
  else
#endif
      if (error != 0) lookup->error = NAME_ERROR - (error < 0 ? -error : error);
  lookup->is_done = true;
  Socket *socket = lookup->socket;
  tell_socket(socket, READING);
  end_use(socket);
}

// Starts to look for the addresses of a host. The result is a socket without a file, for the next calls.
int64_t jez_net_look_up(const Text *name, int32_t port, bool listens) {
  Lookup *lookup = calloc(1, sizeof *lookup);
  if (lookup == NULL) out_of_memory();
  Socket *socket = new_socket(-1);
  lookup->socket = socket;
  lookup->name = copy_of(name);
  lookup->listens = listens;
  snprintf(lookup->port, sizeof lookup->port, "%d", port);
  socket->lookup = lookup;
  socket->uses = 1;
  if (strlen(lookup->name) != (size_t)name->length || name->length == 0) {
    lookup->error = NAME_ERROR - (EAI_NONAME < 0 ? -EAI_NONAME : EAI_NONAME);
    lookup->is_done = true;
    end_use(socket);
    return (int64_t)(intptr_t)socket;
  }
#ifdef JEZ_THREADS
  if (own->worker != NULL) {
    lookup->job = (Job){look_up, lookup, NULL, NULL};
    start_job(&lookup->job);
    return (int64_t)(intptr_t)socket;
  }
#endif
  look_up(lookup);
  return (int64_t)(intptr_t)socket;
}

// How many addresses there are, or an error.
int32_t jez_net_addresses(int64_t id) {
  Socket *socket = (Socket *)(intptr_t)id;
  Lookup *lookup = socket->lookup;
  set_events_before(socket->events[READING]);
  if (!lookup->is_done) return NOT_YET;
  if (lookup->error != 0) return lookup->error;
  int32_t count = 0;
  for (struct addrinfo *one = lookup->found; one != NULL; one = one->ai_next) count++;
  return count;
}

// Connections

#ifndef _WIN32
static bool is_socket_file(const char *path) {
  struct stat about;
  return lstat(path, &about) == 0 && S_ISSOCK(about.st_mode);
}
#endif

// Returns the file, or -1 with `errno`.
static int new_file(int family) {
  pthread_mutex_lock(&sockets.lock);
  if (!sockets.has_raised) raise_files();
  sockets.has_raised = true;
  pthread_mutex_unlock(&sockets.lock);
#ifdef _WIN32
  return new_net_file(family);
#elif defined __APPLE__
  return socket(family, SOCK_STREAM, 0);
#else
  return socket(family, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
#endif
}

// From now on, no call waits for it, and other programs don't get it.
static void make_quick(int file) {
#ifdef _WIN32
  u_long yes = 1;
  ioctlsocket((SOCKET)file, FIONBIO, &yes);
#else
  fcntl(file, F_SETFL, O_NONBLOCK);
  fcntl(file, F_SETFD, FD_CLOEXEC);
#endif
}

static bool prepare(int file, bool is_connection) {
  int one = 1;
#ifdef __APPLE__
  if (fcntl(file, F_SETFL, O_NONBLOCK) != 0 || fcntl(file, F_SETFD, FD_CLOEXEC) != 0) return false;
  setsockopt(file, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof one);
#endif
  // Small messages don't wait for more.
  if (is_connection) setsockopt(file, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
  return true;
}

static int64_t fail_with_file(int file) {
  int error = errno;
  close_net(file);
  return system_error(error);
}

static void find_here(Socket *socket) {
  socklen_t size = sizeof socket->here;
  getsockname(socket->file, &socket->here.any, &size);
}

// Starts to connect to one of the addresses, or listens there. Returns a socket or an error.
int64_t jez_net_open(int64_t id, int32_t index, bool listens) {
  struct addrinfo *address = ((Socket *)(intptr_t)id)->lookup->found;
  while (index-- > 0) address = address->ai_next;
  if (address->ai_addrlen > sizeof(Address)) return system_error(EAFNOSUPPORT);
  int file = new_file(address->ai_family);
  if (file < 0) return system_error(errno);
  if (!prepare(file, !listens)) return fail_with_file(file);
  if (listens) {
    int one = 1, none = 0;
#ifdef _WIN32
    // The other option would let two programs listen at the same port.
    setsockopt(file, SOL_SOCKET, SO_EXCLUSIVEADDRUSE, &one, sizeof one);
#else
    // A server that starts again doesn't have to wait until old connections are forgotten.
    setsockopt(file, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
#endif
    if (address->ai_family == AF_INET6) setsockopt(file, IPPROTO_IPV6, IPV6_V6ONLY, &none, sizeof none);
    if (bind(file, address->ai_addr, address->ai_addrlen) != 0 || listen(file, 4096) != 0) return fail_with_file(file);
  } else if (connect(file, address->ai_addr, address->ai_addrlen) != 0 && errno != EINPROGRESS && errno != EINTR) return fail_with_file(file);
  Socket *socket = new_socket(file);
  if (listens) find_here(socket);
  else memcpy(&socket->there, address->ai_addr, address->ai_addrlen);
  return (int64_t)(intptr_t)socket;
}

// Whether a program that is gone has left a socket at this path, where nobody listens any more.
static bool is_left(const struct sockaddr_un *address) {
  if (!is_socket_file(address->sun_path)) return false;
  int file = new_file(AF_UNIX);
  if (file < 0) return false;
  bool result = connect(file, (const struct sockaddr *)address, sizeof *address) != 0 && errno == ECONNREFUSED;
  close_net(file);
  return result;
}

// Connects to the socket with this path, or listens there. Returns a socket or an error.
int64_t jez_net_open_path(const Text *path, bool listens) {
  if (memchr(path->bytes, 0, (size_t)path->length) != NULL || path->length == 0) return system_error(ENOENT);
  Local *local = calloc(1, sizeof *local);
  if (local == NULL) out_of_memory();
  if ((size_t)path->length >= sizeof local->address.sun_path) {
    free(local);
    return system_error(ENAMETOOLONG);
  }
  local->address.sun_family = AF_UNIX;
  memcpy(local->address.sun_path, path->bytes, (size_t)path->length);
  const struct sockaddr *address = (const struct sockaddr *)&local->address;
  int file = new_file(AF_UNIX);
  int error = file < 0 || !prepare(file, false) ? errno : 0;
  if (error == 0 && listens) {
    if (bind(file, address, sizeof local->address) != 0) {
      error = errno;
      if (error == EADDRINUSE && is_left(&local->address)) error = unlink(local->address.sun_path) == 0 && bind(file, address, sizeof local->address) == 0 ? 0 : errno;
    }
    struct stat about;
    if (error == 0) {
      local->is_listener = lstat(local->address.sun_path, &about) == 0;
      if (local->is_listener) local->device = (uint64_t)about.st_dev, local->node = (uint64_t)about.st_ino;
      if (listen(file, 4096) != 0) {
        error = errno;
        forget_path(local);
      }
    }
  } else if (error == 0) {
    int result;
    do result = connect(file, address, sizeof local->address);
    while (result != 0 && errno == EINTR);
    // A listener takes its file away when it closes, so this means the same.
    if (result != 0 && errno != EINPROGRESS && errno != EISCONN) error = errno == ENOENT ? ECONNREFUSED : errno;
  }
  if (error != 0) {
    if (file >= 0) close_net(file);
    free(local);
    return system_error(error);
  }
  Socket *socket = new_socket(file);
  socket->local = local;
  return (int64_t)(intptr_t)socket;
}

// Whether the connection is there: 0, or an error.
int32_t jez_net_connected(int64_t id) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[WRITING]);
  int32_t result = NOT_YET;
  if (poll_one(socket->file, true, 0) > 0) {
    int error = 0;
    socklen_t size = sizeof error;
    if (getsockopt(socket->file, SOL_SOCKET, SO_ERROR, &error, &size) != 0) error = errno;
    result = error == 0 ? 0 : system_error(error);
    if (error == 0 && socket->local == NULL) find_here(socket);
  }
  end_use(socket);
  return result;
}

// The next connection, or an error.
int64_t jez_net_accept(int64_t id) {
  Socket *listener = use_socket(id);
  if (listener == NULL) return IS_CLOSED;
  set_events_before(listener->events[READING]);
  Address there = {0};
  int file;
#ifdef __APPLE__
  // Without a free file, macOS would drop the connection. So this looks for one first.
  int free_file = dup(listener->file);
  if (free_file < 0) {
    int error = errno;
    end_use(listener);
    return system_error(error);
  }
  close(free_file);
#endif
  do {
    socklen_t size = sizeof there;
#ifdef __APPLE__
    file = accept(listener->file, &there.any, &size);
#elif defined _WIN32
    // For a socket with a path, Windows writes 110 bytes, however little room there is.
    file = listener->local != NULL ? win_accept(listener->file, NULL, NULL) : win_accept(listener->file, &there.any, &size);
#else
    file = accept4(listener->file, &there.any, &size, SOCK_NONBLOCK | SOCK_CLOEXEC);
#endif
    // Whoever wanted to connect can be gone again. Linux also reports old errors of the network here.
  } while (file < 0 && (errno == EINTR || errno == ECONNABORTED || errno == EPROTO || errno == ENETDOWN || errno == EHOSTUNREACH || errno == ENETUNREACH || 
#ifdef _WIN32
                        errno == ECONNRESET ||
#else
                        errno == EHOSTDOWN ||
#endif
                        errno == ENOPROTOOPT));
  int64_t result;
  if (file < 0) result = is_too_early(errno) ? NOT_YET : system_error(errno);
  else if (!prepare(file, true)) result = fail_with_file(file);
  else {
    Socket *socket = new_socket(file);
    if (listener->local != NULL) {
      socket->local = malloc(sizeof *socket->local);
      if (socket->local == NULL) out_of_memory();
      *socket->local = *listener->local;
      socket->local->is_listener = false;
    } else {
      socket->there = there;
      find_here(socket);
    }
    result = (int64_t)(intptr_t)socket;
  }
  end_use(listener);
  return result;
}

// Whether `accept` can work again later, when something else has closed its files.
bool jez_net_is_full(int32_t error) {
  int found = SYSTEM_ERROR - error;
  return found == EMFILE || found == ENFILE || found == ENOBUFS || found == ENOMEM;
}

#ifdef _WIN32
// Those of other programs are sockets too, see 'process/windows.c'.
static ssize_t receive(const Socket *socket, char *bytes, size_t size) { return recv(socket->file, bytes, size, 0); }
static ssize_t write_pipe(int file, const char *bytes, size_t size) { return send(file, bytes, size, 0); }
#else
static ssize_t receive(const Socket *socket, char *bytes, size_t size) { return socket->is_pipe ? read(socket->file, bytes, size) : recv(socket->file, bytes, size, 0); }

// If nobody reads a pipe any more, this gives an error instead of the signal that would end the program.
static ssize_t write_pipe(int file, const char *bytes, size_t size) {
#ifdef __APPLE__
  // `new_pipe` has asked for that.
  ssize_t count;
  do count = write(file, bytes, size);
  while (count < 0 && errno == EINTR);
  return count;
#else
  sigset_t pipe, before, waiting;
  sigemptyset(&pipe);
  sigaddset(&pipe, SIGPIPE);
  sigpending(&waiting);
  bool was_waiting = sigismember(&waiting, SIGPIPE) == 1;
  pthread_sigmask(SIG_BLOCK, &pipe, &before);
  ssize_t count;
  do count = write(file, bytes, size);
  while (count < 0 && errno == EINTR);
  int error = errno;
  if (count < 0 && error == EPIPE && !was_waiting) sigtimedwait(&pipe, NULL, &(struct timespec){0});
  pthread_sigmask(SIG_SETMASK, &before, NULL);
  errno = error;
  return count;
#endif
}
#endif

static char *own_bytes(void) {
  char *bytes = own->net_bytes;
  if (bytes == NULL) {
    bytes = own->net_bytes = malloc(READ_BYTES);
    if (bytes == NULL) out_of_memory();
  }
  return bytes;
}

// Reads at most this many bytes, for `jez_net_bytes`. Returns how many, 0 at the end, or an error.
int32_t jez_net_read(int64_t id, int32_t most) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[READING]);
  char *bytes = own_bytes();
  if (most > READ_BYTES) most = READ_BYTES;
  int32_t result;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = read_tls(tls, bytes, most);
    pthread_mutex_unlock(&tls->lock);
  } else {
    ssize_t count;
    do count = receive(socket, bytes, (size_t)most);
    while (count < 0 && errno == EINTR);
    result = count >= 0 ? (int32_t)count : is_too_early(errno) ? NOT_YET : system_error(errno);
  }
  end_use(socket);
  return result;
}

// The same, but right into the array, from this place on up to its end.
int32_t jez_net_read_into(int64_t id, Array *to, int32_t from) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[READING]);
  char *bytes = (char *)(to + 1) + from;
  int32_t result;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = read_tls(tls, bytes, to->length - from);
    pthread_mutex_unlock(&tls->lock);
  } else {
    ssize_t count;
    do count = receive(socket, bytes, (size_t)(to->length - from));
    while (count < 0 && errno == EINTR);
    result = count >= 0 ? (int32_t)count : is_too_early(errno) ? NOT_YET : system_error(errno);
  }
  end_use(socket);
  return result;
}

// The hash of the other side's certificate, as `certificate_hash` says. Returns how much of the 64 bytes it takes.
int32_t jez_net_certificate_hash(int64_t id, Array *to) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return 0;
  int32_t size = 0;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    size = certificate_hash(tls, (unsigned char *)(to + 1));
    pthread_mutex_unlock(&tls->lock);
  }
  end_use(socket);
  return size;
}

void jez_net_bytes(Array *to) { memcpy(to + 1, own->net_bytes, (size_t)to->length); }

// Writes as much as there is room for. Returns how many bytes, or an error.
static int32_t write_some(int64_t id, const char *bytes, int32_t size) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[WRITING]);
  int32_t result;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = write_tls(tls, bytes, size);
    pthread_mutex_unlock(&tls->lock);
  } else {
    ssize_t count = socket->is_pipe ? write_pipe(socket->file, bytes, (size_t)size) : send_now(socket->file, bytes, (size_t)size);
    result = count >= 0 ? (int32_t)count : is_too_early(errno) ? NOT_YET : system_error(errno);
  }
  end_use(socket);
  return result;
}

int32_t jez_net_write(int64_t id, const Array *bytes, int32_t from) { return write_some(id, (const char *)(bytes + 1) + from, bytes->length - from); }
int32_t jez_net_write_text(int64_t id, const Text *text, int32_t from) { return write_some(id, text->bytes + from, text->length - from); }

// Whether the system has taken everything: 0, NOT_YET, or an error.
int32_t jez_net_flush(int64_t id) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[WRITING]);
  int32_t result = 0;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = flush_tls(tls);
    pthread_mutex_unlock(&tls->lock);
  }
  end_use(socket);
  return result;
}

void jez_net_close(int64_t id);

// The other side then reads the end, but can still send. Returns 0, NOT_YET, or an error.
int32_t jez_net_finish(int64_t id) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  set_events_before(socket->events[WRITING]);
  int32_t result = 0;
  Tls *tls = socket->tls;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = finish_tls(tls);
    pthread_mutex_unlock(&tls->lock);
  }
  if (result == 0 && !socket->is_pipe && shutdown(socket->file, SHUT_WR) != 0) result = system_error(errno);
  // A pipe only has this one way.
  if (socket->is_pipe) jez_net_close(id);
  end_use(socket);
  return result;
}

// TLS

// Whether a file can be read: 0 or an error.
int32_t jez_net_file_error(const Text *name) {
  char *path = copy_of(name);
  errno = ENOENT;
  int file = strlen(path) != (size_t)name->length ? -1 : open(path, O_RDONLY | O_CLOEXEC | O_NONBLOCK);
  int32_t result = file < 0 ? system_error(errno) : 0;
  if (file >= 0) close(file);
  free(path);
  return result;
}

// Reads files with certificates: for a server with a key, or for a client without
// one. Returns a socket without a file that has them, or an error.
int64_t jez_net_certificates(const Text *file, const Text *key) {
  char *file_name = copy_of(file), *key_name = copy_of(key);
  SSL_CTX *context = NULL;
  int32_t error = load_context(file_name, key->length == 0 ? NULL : key_name, &context);
  free(file_name);
  free(key_name);
  if (error != 0) return error;
  Socket *socket = new_socket(-1);
  socket->context = context;
  return (int64_t)(intptr_t)socket;
}

// Prepares TLS on a connection. `certificates` is a result of `jez_net_certificates`,
// or 0 for a client that trusts what the system trusts. A server has no `host`.
// `protocols` is what 'jez.http' speaks, as in 'tls.c'.
int32_t jez_net_secure(int64_t id, int64_t certificates, const Text *host, bool is_server, int32_t protocols) {
  SSL_CTX *context = NULL;
  int32_t error = 0;
  if (certificates != 0) context = ((Socket *)(intptr_t)certificates)->context;
  else error = usual_context(&context);
  if (error != 0) return error;
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  char *name = copy_of(host);
  // A name with a zero in it would be checked only up to there.
  Tls *tls = strlen(name) != (size_t)host->length ? NULL : new_tls(context, socket->file, is_server ? NULL : name, protocols, &error);
  if (tls == NULL && error == 0) error = IS_BROKEN;
  free(name);
  Tls *none = NULL;
  if (tls != NULL && !atomic_compare_exchange_strong(&socket->tls, &none, tls)) {
    free_tls(tls);
    error = IS_BROKEN;
  }
  end_use(socket);
  return error;
}

// Agrees on keys with the other side. Returns 0, NOT_YET, NEEDS_ROOM, or an error.
int32_t jez_net_greet(int64_t id) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return IS_CLOSED;
  uint32_t before[2] = {socket->events[READING], socket->events[WRITING]};
  Tls *tls = socket->tls;
  pthread_mutex_lock(&tls->lock);
  int32_t result = greet(tls);
  pthread_mutex_unlock(&tls->lock);
  set_events_before(before[result == NEEDS_ROOM ? WRITING : READING]);
  end_use(socket);
  return result;
}

// Whether both sides have agreed on HTTP/2.
bool jez_net_is_two(int64_t id) {
  Socket *socket = use_socket(id);
  if (socket == NULL) return false;
  Tls *tls = socket->tls;
  bool result = false;
  if (tls != NULL) {
    pthread_mutex_lock(&tls->lock);
    result = tls->is_ready && speaks_h2(tls);
    pthread_mutex_unlock(&tls->lock);
  }
  end_use(socket);
  return result;
}

// Ends all calls that use the socket, and closes it after the last one.
void jez_net_close(int64_t id) {
  Socket *socket = (Socket *)(intptr_t)id;
  atomic_fetch_add(&socket->uses, 1);
  if ((atomic_fetch_or(&socket->uses, CLOSED) & CLOSED) == 0) {
    tell_socket(socket, READING);
    tell_socket(socket, WRITING);
  }
  end_use(socket);
}

// The compiler's code calls this when it frees a `_Socket`.
void jez_net_drop(int64_t id) {
  Socket *socket = (Socket *)(intptr_t)id;
  if (socket == NULL) return;
  clean_up(socket, atomic_fetch_or(&socket->uses, CLOSED | DROPPED) | CLOSED | DROPPED);
}

// The clean end of a server: connections that wait for a request are closed, and the
// others after the answer to the one that they have.
enum { IS_BUSY = 1, SHOULD_END = 2 };

// A request has started. Returns false if it is too late for that.
bool jez_net_begin(int64_t id) { return (atomic_fetch_or(&((Socket *)(intptr_t)id)->duty, IS_BUSY) & SHOULD_END) == 0; }
// The answer is out. Returns whether there can be another request.
bool jez_net_rest(int64_t id) { return (atomic_fetch_and(&((Socket *)(intptr_t)id)->duty, ~IS_BUSY) & SHOULD_END) == 0; }
bool jez_net_should_end(int64_t id) { return (((Socket *)(intptr_t)id)->duty & SHOULD_END) != 0; }
void jez_net_ask_end(int64_t id) {
  if ((atomic_fetch_or(&((Socket *)(intptr_t)id)->duty, SHOULD_END) & IS_BUSY) == 0) jez_net_close(id);
}

// Signals that ask the program to end. They write a byte to each of these sockets,
// because a handler can't do much else.
enum { SIGNAL_SOCKETS = 16 };
static _Atomic int signal_files[SIGNAL_SOCKETS];  // one more than the number of the file, or 0
static _Atomic int signal_count;

#ifdef _WIN32
static int64_t net_ends_seen;

// Windows calls this in a thread of its own.
static BOOL WINAPI on_signal(DWORD kind) {
  // The second time, the program ends at once.
  if (InterlockedIncrement64(&net_ends_seen) > 1 && kind <= CTRL_BREAK_EVENT) return FALSE;
  for (int i = 0; i < SIGNAL_SOCKETS; i++)
    if (signal_files[i] > 0) send(signal_files[i] - 1, "", 1, 0);
  // When the window closes, the program ends as soon as this returns, but at the latest after some seconds.
  if (kind > CTRL_BREAK_EVENT) Sleep(INFINITE);
  return TRUE;
}

static void watch_signals(void) {
  net_ends_seen = 0;
  // Who has started the program can have turned Ctrl+C off for it.
  SetConsoleCtrlHandler(NULL, FALSE);
  SetConsoleCtrlHandler(on_signal, TRUE);
}

static void forget_signals(void) { SetConsoleCtrlHandler(on_signal, FALSE); }
#else
static int new_pair(int files[2]) { return socketpair(AF_UNIX, SOCK_STREAM, 0, files); }

static void on_signal(int number) {
  int error = errno;
  for (int i = 0; i < SIGNAL_SOCKETS; i++)
    if (signal_files[i] > 0) (void)!write(signal_files[i] - 1, "", 1);
  // The second time, the program ends at once.
  signal(number, SIG_DFL);
  errno = error;
}

static void watch_signals(void) {
  struct sigaction action = {.sa_handler = on_signal, .sa_flags = SA_RESTART};
  sigaction(SIGTERM, &action, NULL);
  sigaction(SIGINT, &action, NULL);
}

static void forget_signals(void) {
  signal(SIGTERM, SIG_DFL);
  signal(SIGINT, SIG_DFL);
}
#endif

// Returns a socket that can be read as soon as the system or Ctrl-C asks for the end, or an error.
int64_t jez_net_signals(void) {
  int files[2];
  if (new_pair(files) != 0) return system_error(errno);
  int place = 0, none = 0;
  while (place < SIGNAL_SOCKETS && !atomic_compare_exchange_strong(&signal_files[place], &none, files[1] + 1)) {
    place++;
    none = 0;
  }
  if (place == SIGNAL_SOCKETS || !prepare(files[0], false) || !prepare(files[1], false)) {
    if (place < SIGNAL_SOCKETS) signal_files[place] = 0;
    close_net(files[0]);
    close_net(files[1]);
    return system_error(EMFILE);
  }
  // `prepare` relies on `accept4` for this on Linux.
  for (int i = 0; i < 2; i++) make_quick(files[i]);
  atomic_fetch_add(&signal_count, 1);
  watch_signals();
  Socket *socket = new_socket(files[0]);
  socket->there.any.sa_family = AF_UNIX;
  socket->here.v4.sin_port = (in_port_t)place;
  return (int64_t)(intptr_t)socket;
}

void jez_net_signals_end(int64_t id) {
  int place = ((Socket *)(intptr_t)id)->here.v4.sin_port;
  if (atomic_fetch_sub(&signal_count, 1) == 1) forget_signals();
  int file = atomic_exchange(&signal_files[place], 0) - 1;
  if (file >= 0) close_net(file);
}

// Files

// Opens a file for reading. Returns a socket that only has the file, or an error, also for a folder.
int64_t jez_net_file(const Text *name) {
  char *path = copy_of(name);
  errno = ENOENT;
  // Without O_NONBLOCK, a pipe would make this wait.
  int file = strlen(path) != (size_t)name->length ? -1 : open(path, O_RDONLY | O_CLOEXEC | O_NONBLOCK);
  int error = errno;
  free(path);
  if (file < 0) return system_error(error);
  struct stat about;
  if (fstat(file, &about) != 0) {
    error = errno;
    close(file);
    return system_error(error);
  }
  if (!S_ISREG(about.st_mode)) {
    close(file);
    return system_error(S_ISDIR(about.st_mode) ? EISDIR : ENOENT);
  }
  Socket *socket = new_socket(file);
  socket->is_file = true;
  return (int64_t)(intptr_t)socket;
}

bool jez_net_is_folder(int64_t error) { return error == system_error(EISDIR); }

int64_t jez_net_file_size(int64_t id) {
  struct stat about;
  return fstat(((Socket *)(intptr_t)id)->file, &about) == 0 ? (int64_t)about.st_size : 0;
}

int64_t jez_net_file_time(int64_t id) {
  struct stat about;
  if (fstat(((Socket *)(intptr_t)id)->file, &about) != 0) return 0;
#ifdef __APPLE__
  struct timespec time = about.st_mtimespec;
#else
  struct timespec time = about.st_mtim;
#endif
  return (int64_t)time.tv_sec * 1000000000 + time.tv_nsec;
}

// Reads for `jez_net_bytes`. Returns how many bytes, or 0 at the end or after an error.
int32_t jez_net_file_read(int64_t id, int64_t from, int32_t most) {
  char *bytes = own_bytes();
  int32_t size = 0;
  if (most > READ_BYTES) most = READ_BYTES;
  while (size < most) {
    ssize_t count = pread(((Socket *)(intptr_t)id)->file, bytes + size, (size_t)(most - size), from + size);
    if (count < 0 && errno == EINTR) continue;
    if (count <= 0) break;
    size += (int32_t)count;
  }
  return size;
}

// Texts

static const Address *address_of(int64_t id, bool is_here) {
  Socket *socket = (Socket *)(intptr_t)id;
  return is_here ? &socket->here : &socket->there;
}

Text *jez_net_host(int64_t id, bool is_here) {
  const Local *local = ((Socket *)(intptr_t)id)->local;
  if (local != NULL) return readable_text(local->address.sun_path, strlen(local->address.sun_path));
  const Address *address = address_of(id, is_here);
  char text[INET6_ADDRSTRLEN] = "";
  if (address->any.sa_family == AF_INET) inet_ntop(AF_INET, &address->v4.sin_addr, text, sizeof text);
  // Those of version 4 look the same, also if the listener is for both.
  else if (address->any.sa_family == AF_INET6 && IN6_IS_ADDR_V4MAPPED(&address->v6.sin6_addr)) inet_ntop(AF_INET, &address->v6.sin6_addr.s6_addr[12], text, sizeof text);
  else if (address->any.sa_family == AF_INET6) inet_ntop(AF_INET6, &address->v6.sin6_addr, text, sizeof text);
  return text_of(text, (int64_t)strlen(text));
}

int32_t jez_net_port(int64_t id, bool is_here) {
  if (((Socket *)(intptr_t)id)->local != NULL) return 0;
  const Address *address = address_of(id, is_here);
  return ntohs(address->any.sa_family == AF_INET6 ? address->v6.sin6_port : address->v4.sin_port);
}

static bool is_name_error(int32_t error) { return error <= NAME_ERROR && error > CERTIFICATE_ERROR; }

// The number of a case of `NetProblem`.
int32_t jez_net_problem(int32_t error) {
  if (is_name_error(error)) return 0;
  if (error <= CERTIFICATE_ERROR && error > TLS_ERROR) return 5;
  switch (SYSTEM_ERROR - error) {
    case ECONNREFUSED: return 1;
    case ETIMEDOUT: return 2;
    case EPIPE:
    case ECONNRESET:
    case ENOTCONN: return 3;
    case EADDRINUSE: return 4;
    default: return error == IS_CLOSED || error == WITHOUT_END ? 3 : 6;
  }
}

Text *jez_net_reason(int32_t error) {
  if (is_name_error(error)) {
    int found = NAME_ERROR - error;
    if (found == (EAI_NONAME < 0 ? -EAI_NONAME : EAI_NONAME)) return text_of("there is no such host", 21);
#ifdef _WIN32
    const char *reason = found == WSATRY_AGAIN ? "the servers for names don't answer" : "the name can't be looked up";
#else
    const char *reason = gai_strerror(EAI_NONAME < 0 ? -found : found);
#endif
    return text_of(reason, (int64_t)strlen(reason));
  }
  if (error == IS_CLOSED) return text_of("it is closed", 12);
  if (error > SYSTEM_ERROR || error <= CERTIFICATE_ERROR) return tls_reason(error);
  return reason_of(SYSTEM_ERROR - error);
}

// Only so that the object with this socket is still there.
void jez_net_keep(int64_t id) { (void)id; }

int32_t jez_net_text_size(const Text *text) { return text->length; }
