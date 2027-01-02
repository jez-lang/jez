// Runs the work of 'Future's. Only programs with JEZ_THREADS have this.
//
// Each `Future` that has started is a fiber: a lightweight thread with a stack
// of its own. Workers, one thread per processor core, run the fibers. When a
// fiber has to wait, its worker saves where it is and goes on with another one.
// Work that no worker has started yet can go to any of them. A fiber that could
// go on, but waits behind another one that runs for long, moves to a worker that
// has nothing to do, see `rescue`. So after everything that can wait, code has to
// look again which thread it is on. Without JEZ_MOVES_WORK, as on Windows, a
// fiber stays on the worker that started it.
//
// Cancelling only sets a mark and wakes the fiber if it waits. The compiler's
// code asks for the mark after every call that can wait, and then returns from
// all functions, which frees their data.
//
// `main` runs on the first thread of the program, which runs nothing else. So
// `main` goes on as soon as what it waits for is there.
//
// A worker that has to wait for the network gets a poll: a `kqueue` or `epoll`,
// in which it then waits for everything when it has nothing to do.

#include <errno.h>
#include <time.h>

// For a program that hasn't started a `Future`. Nobody else could finish what it waits for,
// so without a limit it is stuck, and otherwise the time just passes. Returns the status.
static int32_t wait_alone(int64_t seconds, int32_t nanoseconds) {
  if (seconds < 0) return 3;
  fflush(stdout);
  struct timespec rest = {(time_t)seconds, nanoseconds};
  while (nanosleep(&rest, &rest) != 0 && errno == EINTR) {
  }
  return 0;
}

#ifdef JEZ_THREADS

#include <errno.h>
#include <fcntl.h>
#ifdef __APPLE__
#include <sys/event.h>
#include <sys/mman.h>
#elif !defined _WIN32  // where 'windows.c' has all of this
#include <sys/mman.h>
#include <poll.h>
#include <signal.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
// The headers only have this with _GNU_SOURCE, which would change what `strerror_r` does.
int ppoll(struct pollfd *files, nfds_t count, const struct timespec *limit, const sigset_t *signals);
#endif

#if defined __has_feature
#if __has_feature(thread_sanitizer)
#define JEZ_FINDS_RACES
void *__tsan_get_current_fiber(void);
void *__tsan_create_fiber(unsigned flags);
void __tsan_destroy_fiber(void *fiber);
void __tsan_switch_to_fiber(void *fiber, unsigned flags);
#endif
#endif

typedef struct Fiber Fiber;
typedef struct Worker Worker;
typedef struct Limit Limit;

typedef struct {
  void *task;
  Array *state;
  int64_t deadline;
} Task;

// Work that has to start on a certain worker.
typedef struct Placed {
  Task task;
  struct Placed *next;
} Placed;

// Lies at the upper end of its own stack.
struct Fiber {
  void *position;  // of the stack, while it doesn't run
  Worker *worker;  // Another one can take it over, but only between `wake` and the time when it goes on.
  _Atomic bool has_left;  // its stack, so that another worker could let it go on
  bool is_tied;    // to its worker, because it holds a lock of the thread
  Fiber *next;  // in a list
  char *stack;
  Fiber *older, *newer;  // among those of the worker that haven't ended, with `lock_lists`
  void *task;
  Array *state;           // of its `Future`
  _Atomic bool waits;     // Whoever sets it back has to call `wake`.
  bool needs_others;      // while it waits, because only they can wake it
  bool goes_on;           // even if something cancels it now
  _Atomic bool is_marked;  // as cancelled
  int held;               // how many functions can't be left early
  int usings;             // how many calls of `using` haven't ended
  int cleanups;           // how many of them clean up now
  int64_t cleans_until;   // if it is cancelled, or 0 if nobody has asked yet
  Limit *limits;          // the innermost one
  int64_t deadline;       // of those around the start of its `Future`, or 0. It is only for `Deadline.left`.
  int64_t wakes_at;
  int64_t place;  // among the sleeping ones, or -1, with `lock_lists`
  // Work that can go on in its place, see `rescue`. While it is ready to go on, these belong to the lock of the worker.
  Task offer;
  bool is_open;   // for that, as long as it waits for a new request
  bool is_taken;  // The offer has started.
#ifdef JEZ_FINDS_RACES
  void *race_fiber;
#endif
};

struct Worker {
  pthread_mutex_t lock;  // for the fields up to `is_called`
  pthread_cond_t changed;
  Task *tasks;  // a ring of work that hasn't started
  int64_t capacity, first;
  _Atomic int64_t count;
  Fiber *ready, *last_ready;  // fibers that can go on
  Placed *placed, **last_placed;  // work that only this worker starts
  _Atomic bool has_placed;    // also read without the lock
  bool is_called;             // there is new work somewhere
  _Atomic bool has_poll;
  _Atomic bool is_in_poll;  // Only the thread itself sets it back, without the lock.
#ifdef _WIN32
  HANDLE poll, afd;  // `afd` watches sockets, and says so in `poll`
#else
  int poll, bell;  // `bell` ends the wait in an `epoll`
#endif
  bool has_files;           // for the poll, with `poll_lock`

  _Atomic int64_t load;     // how many fibers it has, also those in `placed`
  _Atomic bool is_running;  // one of them
  _Atomic int64_t spent;    // nanoseconds in which fibers ran, if `gathering.is_on`
  _Atomic int64_t answers;  // of servers
  _Atomic int64_t began;    // when it let the current fiber go on, if `gathering.is_on`
  _Atomic uint32_t run_count;  // how often it has let one go on
  // What idle workers have seen here, see `runs_long` and `is_behind`.
  _Atomic uint32_t seen_run;
  _Atomic int64_t seen_at, behind_since, looked_at;

  _Atomic bool has_lists;  // Some thread uses the next four, see `lock_lists`.
  Fiber *newest;  // of those that haven't ended
  Fiber **sleeping;  // a heap, with the one that wakes first at 0
  _Atomic int64_t sleeping_count;  // also read without the lock
  int64_t sleeping_capacity;

  // Only for the thread itself.
  bool offers;   // The next work that it starts only begins if something takes the offer.
  bool spreads;  // the next work that it starts
  bool moves;    // That work is for a connection that leaves this worker.
  Fiber *current;
  Fiber *finished;
  void *position;  // of the thread's own stack, while a fiber runs
  uint32_t runs;   // of fibers
  Fiber *unused;   // stacks of finished fibers
  int unused_count;
  int spare_count;     // how many of them nothing has needed since `looks_at` was set
  int64_t looks_at;    // when to give these back, or 0 if there are none
  bool has_called_all;  // after `main`
  bool has_called_usings;
  Worker *next_idle;
  bool is_idle;  // with `idle_lock`
  pthread_t thread;
#ifdef JEZ_FINDS_RACES
  void *race_fiber;
#endif
};

static struct {
  Worker *workers;  // the first one is for `main`
  int count;
  // How many tasks haven't ended, plus `ACTIVE` for each of them and `main` that
  // doesn't wait for others. If none is left, nothing can ever go on.
  _Atomic int64_t counts;
  _Atomic bool is_stuck;
  pthread_mutex_t idle_lock;
  Worker *idle;
  _Atomic int idle_count;
  _Atomic bool cancels_all;
  // At the end, work with a `using` is cancelled first, because its cleanup can need the rest.
  _Atomic bool cancels_usings;
  _Atomic int64_t usings;
  int64_t cleans_until;  // set before `cancels_usings`
  int64_t cancels_at;  // for tests
  _Atomic bool ends;
  pthread_mutex_t end_lock;
  bool main_waits;
  Fiber main;
} pool = {.idle_lock = PTHREAD_MUTEX_INITIALIZER, .end_lock = PTHREAD_MUTEX_INITIALIZER};

#define ACTIVE ((int64_t)1 << 32)

#ifdef JEZ_MOVES_WORK
#define MOVES_WORK true

// Others only need this for a moment, and nearly always nobody does. Whoever has it can take the `lock` of the worker
// too, but never the other way round.
static void lock_lists(Worker *worker) {
  for (int tries = 1; atomic_exchange_explicit(&worker->has_lists, true, memory_order_acquire); tries++)
    if (tries % 64 == 0) sched_yield();
}

static void unlock_lists(Worker *worker) { atomic_store_explicit(&worker->has_lists, false, memory_order_release); }
#else
#define MOVES_WORK false
static void lock_lists(Worker *worker) { (void)worker; }
static void unlock_lists(Worker *worker) { (void)worker; }
#endif

// How many workers have the connections of servers, see `gather`.
static struct {
  _Atomic bool is_on;        // after the first answer
  _Atomic bool has_moved;    // Without it, all workers have had them since the start.
  _Atomic int count;         // the workers from 1 to this one, or 0 for all
  _Atomic bool is_long;      // A fiber has run for long since the last look.
  _Atomic int64_t looks_at;  // the time of the next look
  _Atomic int64_t hurries_until;  // All workers have got connections again, and the few from before have too many requests.
  bool always_moves;         // for tests, also fibers that don't have to wait for long
  _Atomic bool is_watched;   // An idle worker looks for requests that are late.
  _Atomic bool has_run;      // Something has run since it looked last.
  pthread_mutex_t lock;      // for the rest
  int64_t since, spent, answers;  // when this part began, and what the workers had then
  int looks;                 // in this part
  int before;                // the number before the one that is tried now, or 0
  double rate;               // with that number, or at the last try
  bool wants_more;           // whether the next try is with more workers
  int rests, waits;          // how many parts to wait after the next try that fails, and until the next one
  int64_t pause, pauses_until;
} gathering = {.lock = PTHREAD_MUTEX_INITIALIZER};

// More than this at a time holds up the other connections of a worker.
#define LONG_RUN ((int64_t)2000000)
// What has to wait for longer than this behind something else goes to another worker.
#define LATE ((int64_t)1000000)

// Only the tests with '@simulated' have this. One worker runs all fibers, including the one of the test itself,
// and chooses each time which one goes on. When all of them wait, its clock jumps to the next time that one waits for.
#ifdef JEZ_SIMULATES
static struct {
  bool is_on;
  _Atomic int64_t time;  // in nanoseconds since 1970, for both clocks
  Fiber *front;          // of the test, which takes the place of `main`
} simulation;

// The start of the year 2000 in UTC.
#define SIMULATED_START ((int64_t)946684800000000000)
// How long the clock waits for the network and other programs before it jumps.
#define REAL_TIME ((int64_t)50000000)
#define IS_SIMULATED simulation.is_on
#define FRONT (simulation.front != NULL ? simulation.front : &pool.main)
#else
#define IS_SIMULATED false
#define FRONT (&pool.main)
#endif

static int64_t clock_steady(void) {
#ifdef JEZ_SIMULATES
  if (IS_SIMULATED) return simulation.time;
#endif
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

// Stacks

// Saves the registers that a function has to keep and the position of the stack
// in `*from`, and goes on where `to` was saved.
void jez_switch(void **from, void *to);

#ifdef __APPLE__
#define SYMBOL(name) "_" name
#else
#define SYMBOL(name) name
#endif

#if defined __aarch64__
#define SAVED_BYTES 160
#define SAVED_RETURN 11
__asm__(".text\n.globl " SYMBOL("jez_switch") "\n.p2align 2\n" SYMBOL("jez_switch") ":\n"
        "  sub sp, sp, #160\n"
        "  stp x19, x20, [sp]\n"
        "  stp x21, x22, [sp, #16]\n"
        "  stp x23, x24, [sp, #32]\n"
        "  stp x25, x26, [sp, #48]\n"
        "  stp x27, x28, [sp, #64]\n"
        "  stp x29, x30, [sp, #80]\n"
        "  stp d8, d9, [sp, #96]\n"
        "  stp d10, d11, [sp, #112]\n"
        "  stp d12, d13, [sp, #128]\n"
        "  stp d14, d15, [sp, #144]\n"
        "  mov x9, sp\n"
        "  str x9, [x0]\n"
        "  mov sp, x1\n"
        "  ldp x19, x20, [sp]\n"
        "  ldp x21, x22, [sp, #16]\n"
        "  ldp x23, x24, [sp, #32]\n"
        "  ldp x25, x26, [sp, #48]\n"
        "  ldp x27, x28, [sp, #64]\n"
        "  ldp x29, x30, [sp, #80]\n"
        "  ldp d8, d9, [sp, #96]\n"
        "  ldp d10, d11, [sp, #112]\n"
        "  ldp d12, d13, [sp, #128]\n"
        "  ldp d14, d15, [sp, #144]\n"
        "  add sp, sp, #160\n"
        "  ret\n");
#elif defined __x86_64__ && defined _WIN32
// Windows has more registers that a function has to keep, and wants 32 bytes of room above each return address. It
// also has to know the stack, which it makes larger by itself: from where the memory begins, and where all of it lies.
#define SAVED_BYTES 296
#define SAVED_RETURN 31
#define SAVED_WHOLE 20
#define SAVED_BEGIN 21
#define SAVED_END 22
__asm__(".text\n.globl jez_switch\n.p2align 4\njez_switch:\n"
        "  pushq %rbp\n"
        "  pushq %rbx\n"
        "  pushq %rdi\n"
        "  pushq %rsi\n"
        "  pushq %r12\n"
        "  pushq %r13\n"
        "  pushq %r14\n"
        "  pushq %r15\n"
        "  pushq %gs:0x8\n"
        "  pushq %gs:0x10\n"
        "  pushq %gs:0x1478\n"
        "  subq $160, %rsp\n"
        "  movups %xmm6, (%rsp)\n"
        "  movups %xmm7, 16(%rsp)\n"
        "  movups %xmm8, 32(%rsp)\n"
        "  movups %xmm9, 48(%rsp)\n"
        "  movups %xmm10, 64(%rsp)\n"
        "  movups %xmm11, 80(%rsp)\n"
        "  movups %xmm12, 96(%rsp)\n"
        "  movups %xmm13, 112(%rsp)\n"
        "  movups %xmm14, 128(%rsp)\n"
        "  movups %xmm15, 144(%rsp)\n"
        "  movq %rsp, (%rcx)\n"
        "  movq %rdx, %rsp\n"
        "  movups (%rsp), %xmm6\n"
        "  movups 16(%rsp), %xmm7\n"
        "  movups 32(%rsp), %xmm8\n"
        "  movups 48(%rsp), %xmm9\n"
        "  movups 64(%rsp), %xmm10\n"
        "  movups 80(%rsp), %xmm11\n"
        "  movups 96(%rsp), %xmm12\n"
        "  movups 112(%rsp), %xmm13\n"
        "  movups 128(%rsp), %xmm14\n"
        "  movups 144(%rsp), %xmm15\n"
        "  addq $160, %rsp\n"
        "  popq %gs:0x1478\n"
        "  popq %gs:0x10\n"
        "  popq %gs:0x8\n"
        "  popq %r15\n"
        "  popq %r14\n"
        "  popq %r13\n"
        "  popq %r12\n"
        "  popq %rsi\n"
        "  popq %rdi\n"
        "  popq %rbx\n"
        "  popq %rbp\n"
        "  retq\n");
#elif defined __x86_64__
// One more than the seven, so that the stack is aligned as after a call.
#define SAVED_BYTES 64
#define SAVED_RETURN 6
__asm__(".text\n.globl " SYMBOL("jez_switch") "\n.p2align 4\n" SYMBOL("jez_switch") ":\n"
        "  pushq %rbp\n"
        "  pushq %rbx\n"
        "  pushq %r12\n"
        "  pushq %r13\n"
        "  pushq %r14\n"
        "  pushq %r15\n"
        "  movq %rsp, (%rdi)\n"
        "  movq %rsi, %rsp\n"
        "  popq %r15\n"
        "  popq %r14\n"
        "  popq %r13\n"
        "  popq %r12\n"
        "  popq %rbx\n"
        "  popq %rbp\n"
        "  retq\n");
#else
#error "jez has no code that changes stacks for this processor"
#endif

// As much as `main` usually has. The system only gives memory to the part that is used.
#define STACK_BYTES ((size_t)8 << 20)

static void end_fiber(Worker *worker);
void jez_run_task(void *task);  // in the compiler's code. It takes over the task.

static void begin_work(Fiber *fiber);
static void end_work(Fiber *fiber);

static void delete_drafts(const void *writer);  // in 'io.c'

static void run_fiber(void) {
  Fiber *fiber = own->worker->current;
  begin_work(fiber);
  jez_run_task(fiber->task);
  // If it was cancelled while it wrote a file.
  delete_drafts(fiber);
  end_work(fiber);
  end_fiber(fiber->worker);  // It can have moved.
  abort();
}

#ifdef _WIN32
// The upper end has memory. Below it is a page that tells Windows to add more when the program gets there.
static char *new_stack(void) {
  enum { AT_FIRST = 1 << 14, PAGE = 1 << 12 };
  char *stack = VirtualAlloc(NULL, STACK_BYTES, MEM_RESERVE, PAGE_READWRITE);
  DWORD before;
  if (stack == NULL || VirtualAlloc(stack + STACK_BYTES - AT_FIRST - PAGE, AT_FIRST + PAGE, MEM_COMMIT, PAGE_READWRITE) == NULL ||
      !VirtualProtect(stack + STACK_BYTES - AT_FIRST - PAGE, PAGE, PAGE_READWRITE | PAGE_GUARD, &before))
    jez_stop("too many Futures wait at the same time", 38);
  Fiber *fiber = (Fiber *)(stack + STACK_BYTES - (sizeof(Fiber) + 15) / 16 * 16);
  fiber->position = (char *)fiber - SAVED_BYTES;
  ((void **)fiber->position)[SAVED_BEGIN] = stack + STACK_BYTES - AT_FIRST;
  return stack;
}

static void free_stack(char *stack) { VirtualFree(stack, 0, MEM_RELEASE); }
#else
static void protect_end(char *stack) {
  size_t page = (size_t)sysconf(_SC_PAGESIZE);
#ifdef __linux__
  // New systems can do this without counting it as another area, of which a program can only have 65,530.
  if (madvise(stack, page, 102) == 0) return;
#endif
  if (mprotect(stack, page, PROT_NONE) != 0) jez_stop("too many Futures wait at the same time", 38);
}

static char *new_stack(void) {
  char *stack = mmap(NULL, STACK_BYTES, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON | MAP_NORESERVE, -1, 0);
  if (stack == MAP_FAILED) jez_stop("too many Futures wait at the same time", 38);
  protect_end(stack);
  return stack;
}

static void free_stack(char *stack) { munmap(stack, STACK_BYTES); }
#endif

static void add_fiber(Worker *worker, Fiber *fiber) {
  lock_lists(worker);
  fiber->older = worker->newest;
  fiber->newer = NULL;
  if (worker->newest != NULL) worker->newest->newer = fiber;
  worker->newest = fiber;
  worker->load++;
  unlock_lists(worker);
}

// Needs `lock_lists`.
static void remove_fiber(Worker *worker, Fiber *fiber) {
  if (fiber->older != NULL) fiber->older->newer = fiber->newer;
  if (fiber->newer != NULL) fiber->newer->older = fiber->older;
  else worker->newest = fiber->older;
  worker->load--;
}

static Fiber *new_fiber(Worker *worker, Task work) {
  Fiber *fiber = worker->unused;
  char *stack;
  if (fiber != NULL) {
    worker->unused = fiber->next;
    worker->unused_count--;
    if (worker->unused_count < worker->spare_count) worker->spare_count = worker->unused_count;
    stack = fiber->stack;
  } else {
    stack = new_stack();
    fiber = (Fiber *)(stack + STACK_BYTES - (sizeof(Fiber) + 15) / 16 * 16);
  }
  void **saved = (void **)((char *)fiber - SAVED_BYTES);
#ifdef _WIN32
  // A stack that was used before can have more memory by now.
  void *begin = ((void **)fiber->position)[SAVED_BEGIN];
#endif
  memset(saved, 0, SAVED_BYTES);
#ifdef _WIN32
  saved[SAVED_WHOLE] = stack;
  saved[SAVED_BEGIN] = begin;
  saved[SAVED_END] = stack + STACK_BYTES;
#endif
  saved[SAVED_RETURN] = (void *)run_fiber;
  *fiber = (Fiber){.position = saved, .worker = worker, .stack = stack, .task = work.task, .state = work.state, .deadline = work.deadline, .place = -1};
  add_fiber(worker, fiber);
#ifdef JEZ_FINDS_RACES
  fiber->race_fiber = __tsan_create_fiber(0);
#endif
  return fiber;
}

static void reuse_stack(Worker *worker, Fiber *fiber) {
  lock_lists(worker);
  remove_fiber(worker, fiber);
  unlock_lists(worker);
#ifdef JEZ_FINDS_RACES
  __tsan_destroy_fiber(fiber->race_fiber);
#endif
  if (worker->unused_count == 64) {
    free_stack(fiber->stack);
    return;
  }
  fiber->next = worker->unused;
  worker->unused = fiber;
  worker->unused_count++;
}

// Gives back the memory of stacks that weren't needed for a second. Each keeps what it has used at most, which can be
// a lot after deep recursion. Returns when to do that again, or 0.
static int64_t free_spare_stacks(Worker *worker) {
  if (worker->unused_count == 0) return worker->looks_at = 0;
  int64_t now = clock_steady();
  if (worker->looks_at != 0 && now < worker->looks_at) return worker->looks_at;
  if (worker->looks_at != 0)
    for (int i = 0; i < worker->spare_count; i++) {
      Fiber *fiber = worker->unused;
      worker->unused = fiber->next;
      worker->unused_count--;
      free_stack(fiber->stack);
    }
  worker->spare_count = worker->unused_count;
  return worker->looks_at = worker->unused_count == 0 ? 0 : now + 1000000000;
}

static void call_idle(void);

// Lets a fiber run until it waits or ends.
static void run(Worker *worker, Fiber *fiber) {
  worker->current = fiber;
#ifdef JEZ_FINDS_RACES
  __tsan_switch_to_fiber(fiber->race_fiber, 0);
#endif
  int64_t start = gathering.is_on ? clock_steady() : 0;
  atomic_store_explicit(&worker->began, start, memory_order_relaxed);
  atomic_store_explicit(&worker->run_count, atomic_load_explicit(&worker->run_count, memory_order_relaxed) + 1, memory_order_relaxed);
  worker->is_running = true;
  // Others could have to wait for it.
  if (start != 0 || (MOVES_WORK && worker->load > 1)) {
    if (!gathering.has_run) gathering.has_run = true;
    if (!gathering.is_watched && pool.idle_count > 0) call_idle();
  }
  fiber->has_left = false;
  jez_switch(&worker->position, fiber->position);
  if (start != 0) {
    int64_t time = clock_steady() - start;
    atomic_fetch_add_explicit(&worker->spent, time, memory_order_relaxed);
    if (time > LONG_RUN) {
      gathering.is_long = true;
      gathering.looks_at = 0;
    }
  }
  worker->is_running = false;
  worker->current = NULL;
  if (worker->finished != NULL) {
    reuse_stack(worker, worker->finished);
    worker->finished = NULL;
  } else fiber->has_left = true;  // From now on, another worker can let it go on, so nothing here uses it any more.
}

static void leave_fiber(Worker *worker, Fiber *fiber) {
#ifdef JEZ_FINDS_RACES
  __tsan_switch_to_fiber(worker->race_fiber, 0);
#endif
  jez_switch(&fiber->position, worker->position);
}

// Waiting

static void wait_until(Worker *worker, int64_t time) {
  int64_t left = time - clock_steady();
  if (left <= 0) return;
  // A day at most, because some systems reject long times.
  if (left > 86400000000000) left = 86400000000000;
#ifdef __APPLE__
  struct timespec rest = {left / 1000000000, left % 1000000000};
  pthread_cond_timedwait_relative_np(&worker->changed, &worker->lock, &rest);
#elif defined _WIN32
  SleepConditionVariableSRW(&worker->changed, &worker->lock, (DWORD)((left + 999999) / 1000000), 0);
#else
  int64_t end = clock_steady() + left;
  struct timespec until = {end / 1000000000, end % 1000000000};
  pthread_cond_timedwait(&worker->changed, &worker->lock, &until);
#endif
}

// In 'net.c'. A `watch` is one request to say when a socket is ready.
#ifdef _WIN32
static void watch_event(void *watch);
#else
static void socket_event(void *socket, bool can_read, bool can_write);
#endif

static pthread_mutex_t poll_lock = PTHREAD_MUTEX_INITIALIZER;

// Returns false if the system has no more files.
static bool open_poll(Worker *worker) {
#ifdef _WIN32
  // Windows only hands out events while fewer threads than this run that have asked here last. With 1, `rescue` would
  // get nothing for a worker that calculates, and a worker would wait for the one that has rescued something from it.
  HANDLE port = CreateIoCompletionPort(INVALID_HANDLE_VALUE, NULL, 0, 1 << 16);
  worker->afd = port == NULL ? NULL : open_afd(port);
  if (worker->afd == NULL) {
    win_failed();
    if (port != NULL) CloseHandle(port);
    return false;
  }
  worker->poll = port;
  worker->has_files = true;
  return true;
#else
#ifdef __APPLE__
  int poll = kqueue(), bell = -1;
  if (poll < 0) return false;
  fcntl(poll, F_SETFD, FD_CLOEXEC);
  struct kevent add;
  EV_SET(&add, 1, EVFILT_USER, EV_ADD | EV_CLEAR, 0, 0, NULL);
  bool is_made = kevent(poll, &add, 1, NULL, 0, NULL) == 0;
#else
  int poll = epoll_create1(EPOLL_CLOEXEC);
  if (poll < 0) return false;
  int bell = eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
  struct epoll_event add = {.events = EPOLLIN | EPOLLET, .data.ptr = NULL};
  bool is_made = bell >= 0 && epoll_ctl(poll, EPOLL_CTL_ADD, bell, &add) == 0;
#endif
  if (!is_made) {
    int error = errno;
    close(poll);
    if (bell >= 0) close(bell);
    errno = error;
    return false;
  }
  worker->poll = poll;
  worker->bell = bell;
  worker->has_files = true;
  return true;
#endif
}

static void close_poll(Worker *worker) {
  if (!worker->has_files) return;
#ifdef _WIN32
  CloseHandle(worker->afd);
  CloseHandle(worker->poll);
#else
  close(worker->poll);
  if (worker->bell >= 0) close(worker->bell);
#endif
}

// Gives a poll to the worker that this runs on. The first call opens the files for
// all of them, because later the connections could have used up all files.
static bool make_poll(Worker *worker) {
  if (worker->has_poll) return true;
  pthread_mutex_lock(&poll_lock);
  bool is_open = worker->has_files || open_poll(worker);
  int error = errno;
  for (int i = 0; is_open && i < pool.count; i++)
    if (!pool.workers[i].has_files && !open_poll(&pool.workers[i])) break;
  pthread_mutex_unlock(&poll_lock);
  if (!is_open) {
    errno = error;
    return false;
  }
  // Only from now on, `ring` uses it.
  pthread_mutex_lock(&worker->lock);
  worker->has_poll = true;
  pthread_mutex_unlock(&worker->lock);
  return true;
}

static void ring_poll(Worker *worker) {
#ifdef __APPLE__
  struct kevent call;
  EV_SET(&call, 1, EVFILT_USER, 0, NOTE_TRIGGER, 0, NULL);
  kevent(worker->poll, &call, 1, NULL, 0, NULL);
#elif defined _WIN32
  PostQueuedCompletionStatus(worker->poll, 0, 0, NULL);
#else
  uint64_t one = 1;
  if (write(worker->bell, &one, sizeof one) < 0) return;  // It rings already.
#endif
}

// Ends the wait of a worker. Needs its lock.
static void ring(Worker *worker) {
  if (!worker->has_poll) {
    pthread_cond_signal(&worker->changed);
    return;
  }
  // Otherwise, it looks at everything again before it waits.
  if (worker->is_in_poll) ring_poll(worker);
}

// Wakes the fibers whose sockets are ready. If there are none, it waits for this
// many nanoseconds, or without a limit if that is negative. The worker can be another
// one than that of this thread, which then doesn't wait.
static void look_at_poll(Worker *worker, int64_t left) {
  enum { MOST = 128 };
  bool is_own = worker == own->worker, has_rung = false;
#ifdef __APPLE__
  struct kevent events[MOST];
  // A day at most, because some systems reject long times.
  if (left > 86400000000000) left = 86400000000000;
  struct timespec rest = {left / 1000000000, left % 1000000000};
  int count = kevent(worker->poll, NULL, 0, events, MOST, left < 0 ? NULL : &rest);
  if (is_own) worker->is_in_poll = false;
  for (int i = 0; i < count; i++)
    if (events[i].filter == EVFILT_USER) has_rung = true;
    else socket_event(events[i].udata, events[i].filter == EVFILT_READ, events[i].filter == EVFILT_WRITE);
#elif defined _WIN32
  OVERLAPPED_ENTRY events[MOST];
  ULONG count = 0;
  if (left > 86400000000000) left = 86400000000000;
  BOOL is_right = GetQueuedCompletionStatusEx(worker->poll, events, MOST, &count, left < 0 ? INFINITE : (DWORD)((left + 999999) / 1000000), FALSE);
  if (is_own) worker->is_in_poll = false;
  for (ULONG i = 0; is_right && i < count; i++)
    if (events[i].lpOverlapped == NULL) has_rung = true;
    else watch_event(events[i].lpOverlapped);
#else
  struct epoll_event events[MOST];
  if (left > 0 && left < 10000000) {
    // `epoll_wait` only knows milliseconds.
    struct timespec rest = {0, left};
    struct pollfd all = {.fd = worker->poll, .events = POLLIN};
    ppoll(&all, 1, &rest, NULL);
    left = 0;
  }
  if (left > 86400000000000) left = 86400000000000;
  int count = epoll_wait(worker->poll, events, MOST, left < 0 ? -1 : (int)((left + 999999) / 1000000));
  if (is_own) worker->is_in_poll = false;
  for (int i = 0; i < count; i++) {
    uint32_t found = events[i].events;
    if (events[i].data.ptr == NULL) has_rung = true;
    else
      socket_event(events[i].data.ptr, found & (EPOLLIN | EPOLLRDHUP | EPOLLHUP | EPOLLERR), found & (EPOLLOUT | EPOLLHUP | EPOLLERR));
  }
#endif
  // That was for the other worker, which could be about to wait.
  if (has_rung && !is_own) ring_poll(worker);
}

// Waits until something calls `ring`, until one of its sockets is ready or until
// this time, if it isn't 0. It can end too early. Needs the lock, which others can have in the meantime.
static void rest(Worker *worker, int64_t time) {
  if (worker->has_poll) {
    int64_t left = time == 0 ? -1 : time - clock_steady();
    if (time != 0 && left < 0) left = 0;
    worker->is_in_poll = true;
    pthread_mutex_unlock(&worker->lock);
    look_at_poll(worker, left);
    pthread_mutex_lock(&worker->lock);
  } else if (time != 0) wait_until(worker, time);
  else pthread_cond_wait(&worker->changed, &worker->lock);
}

// Whether a fiber can go on here. Other workers can take it at any time.
static bool has_ready(Worker *worker) {
  pthread_mutex_lock(&worker->lock);
  bool found = worker->ready != NULL;
  pthread_mutex_unlock(&worker->lock);
  return found;
}

static Fiber *pop_ready(Worker *worker) {
  Fiber *fiber = worker->ready;
  if (fiber != NULL) worker->ready = fiber->next;
  return fiber;
}

// Lets a fiber go on that has called `leave`. Any thread can call this, also before the fiber has left its stack.
static void wake(Fiber *fiber) {
  Worker *worker = fiber->worker;
  fiber->next = NULL;
  pthread_mutex_lock(&worker->lock);
  if (worker->ready == NULL) worker->ready = fiber;
  else worker->last_ready->next = fiber;
  worker->last_ready = fiber;
  ring(worker);
  pthread_mutex_unlock(&worker->lock);
}

// Lets a fiber go on that waits for several things, if none of the others has done it.
static void wake_waiting(Fiber *fiber) {
  if (!atomic_exchange(&fiber->waits, false)) return;
  if (fiber->needs_others) pool.counts += ACTIVE;
  wake(fiber);
}

// `main` then stops the program, because it can say where it waits.
static void end_stuck(void) {
  if (pool.cancels_all) return;
  pool.is_stuck = true;
  wake_waiting(FRONT);
}

static bool is_stuck(Fiber *fiber) { return fiber == FRONT && pool.is_stuck; }

// Whoever wakes the fiber adds it again, before it can wait itself.
static void count_wait(Fiber *fiber) {
  if (fiber->needs_others && atomic_fetch_sub(&pool.counts, ACTIVE) < 2 * ACTIVE) end_stuck();
}

// How long cleanup in cancelled work can wait, in all its calls of `using` together.
#define CLEANUP_TIME ((int64_t)5000000000)

// What a `Scope` and its tasks know about each other. It lies in an array of 'library.jez'.
typedef struct {
  _Atomic int64_t is_over;  // because a task has failed
  Fiber *fiber;             // of the function of the scope, while it can still be cancelled. It needs the lock.
} Scope;

// Something around work that ends it like cancelling, but only up to there: a time limit, or a scope whose time has no end.
struct Limit {
  Limit *outer;
  Scope *scope;  // or NULL
  int64_t ends_at;
  int64_t cleans_until;  // if the time is up, or 0 if nobody has asked yet
  int cleanups;          // of the fiber when this began. Only later ones have more time.
};

static bool is_called_off(Fiber *fiber) {
  return fiber != &pool.main && (fiber->is_marked || pool.cancels_all || (fiber->usings > 0 && pool.cancels_usings));
}

static __attribute__((noinline)) int64_t known_end(Fiber *fiber, bool is_off) {
  if (fiber->held > 0) return 0;
  if (is_off && fiber->cleanups == 0) return 1;
  int64_t now = clock_steady(), end = 0;
  if (is_off) {
    if (fiber->cleans_until == 0) {
      fiber->cleans_until = now + CLEANUP_TIME;
      if (pool.cancels_usings && pool.cleans_until < fiber->cleans_until) fiber->cleans_until = pool.cleans_until;
    }
    end = fiber->cleans_until;
  }
  for (Limit *limit = fiber->limits; limit != NULL; limit = limit->outer) {
    int64_t at = limit->scope == NULL ? limit->ends_at : limit->scope->is_over ? 1 : INT64_MAX;
    if (at == INT64_MAX) continue;
    if (now >= at && fiber->cleanups > limit->cleanups) {
      if (limit->cleans_until == 0) limit->cleans_until = now + CLEANUP_TIME;
      at = limit->cleans_until;
    }
    if (end == 0 || at < end) end = at;
  }
  return end;
}

// The time from which on the fiber is cancelled, as far as that is known now, or 0. Only for the fiber itself, like the next one.
static inline int64_t end_of(Fiber *fiber) {
  // Nearly always, nothing ends the work.
  bool is_off = is_called_off(fiber);
  if (!is_off && fiber->limits == NULL) return 0;
  return known_end(fiber, is_off);
}

static inline bool is_cancelled(Fiber *fiber) {
  int64_t end = end_of(fiber);
  return end == 1 || (end != 0 && clock_steady() >= end);
}

// Waits until something calls `wake` for this fiber. `main` stops at a time, if it is not 0.
static void leave(Fiber *fiber, int64_t time) {
  Worker *worker = fiber->worker;
  if (fiber == &pool.main) {
    pthread_mutex_lock(&worker->lock);
    while (pop_ready(worker) == NULL) {
      if (time == 0 || clock_steady() < time) rest(worker, time);
      else if (atomic_exchange(&fiber->waits, false)) break;
      else time = 0;  // Something else was faster.
    }
    pthread_mutex_unlock(&worker->lock);
    return;
  }
  // Another fiber can put together a text in the meantime.
  Own *mine = own;
  bool was_capturing = mine->is_capturing;
  char *captured = mine->captured;
  size_t start = mine->captured_start, length = mine->captured_length, capacity = mine->captured_capacity;
  if (was_capturing) {
    mine->is_capturing = false;
    mine->captured = NULL;
    mine->captured_start = mine->captured_length = mine->captured_capacity = 0;
  }
  fiber->is_tied = mine->locks > 0;
  leave_fiber(worker, fiber);
  if (was_capturing) {
    mine = own;
    free(mine->captured);
    mine->is_capturing = true;
    mine->captured = captured;
    mine->captured_start = start;
    mine->captured_length = length;
    mine->captured_capacity = capacity;
  }
}

static void swap_sleeping(Worker *worker, int64_t a, int64_t b) {
  Fiber *old = worker->sleeping[a];
  worker->sleeping[a] = worker->sleeping[b];
  worker->sleeping[b] = old;
  worker->sleeping[a]->place = a;
  old->place = b;
}

// Puts a fiber where it belongs after its time or its place has changed.
static void sort_sleeping(Worker *worker, int64_t i) {
  Fiber **sleeping = worker->sleeping;
  for (; i > 0 && sleeping[(i - 1) / 2]->wakes_at > sleeping[i]->wakes_at; i = (i - 1) / 2) swap_sleeping(worker, i, (i - 1) / 2);
  for (;;) {
    int64_t next = i * 2 + 1;
    if (next >= worker->sleeping_count) break;
    if (next + 1 < worker->sleeping_count && sleeping[next + 1]->wakes_at < sleeping[next]->wakes_at) next++;
    if (sleeping[i]->wakes_at <= sleeping[next]->wakes_at) break;
    swap_sleeping(worker, i, next);
    i = next;
  }
}

static void add_sleeping(Worker *worker, Fiber *fiber) {
  lock_lists(worker);
  if (worker->sleeping_count == worker->sleeping_capacity) {
    worker->sleeping_capacity = worker->sleeping_capacity * 2 + 16;
    worker->sleeping = realloc(worker->sleeping, (size_t)worker->sleeping_capacity * sizeof(Fiber *));
    if (worker->sleeping == NULL) out_of_memory();
  }
  int64_t i = worker->sleeping_count++;
  worker->sleeping[i] = fiber;
  fiber->place = i;
  sort_sleeping(worker, i);
  unlock_lists(worker);
}

// Needs `lock_lists`.
static void remove_sleeping(Worker *worker, Fiber *fiber) {
  int64_t i = fiber->place;
  if (i < 0) return;
  Fiber *last = worker->sleeping[--worker->sleeping_count];
  fiber->place = -1;
  if (last == fiber) return;
  worker->sleeping[i] = last;
  last->place = i;
  sort_sleeping(worker, i);
}

// Lets the fibers go on whose time has come.
static void wake_sleeping(Worker *worker) {
  if (worker->sleeping_count == 0) return;
  int64_t now = clock_steady();
  lock_lists(worker);
  while (worker->sleeping_count > 0 && worker->sleeping[0]->wakes_at <= now) {
    Fiber *fiber = worker->sleeping[0];
    remove_sleeping(worker, fiber);
    wake_waiting(fiber);
  }
  unlock_lists(worker);
}

// When the first of them goes on, or 0 if there is none.
static int64_t next_to_wake(Worker *worker) {
  if (worker->sleeping_count == 0) return 0;
  lock_lists(worker);
  int64_t time = worker->sleeping_count == 0 ? 0 : worker->sleeping[0]->wakes_at;
  unlock_lists(worker);
  return time;
}

// Before a fiber waits, it calls `begin_wait`, tells everything that can wake it
// about itself, and then calls `wait_for_call`. The time is one of `clock_steady`, or 0 for no limit.
// It can wake too early, so it has to look whether what it waits for is there.
// Afterwards, it can be on another worker.

// `needs_others` is false if time or something outside of the program can wake it.
static void begin_wait(Fiber *fiber, bool needs_others) {
  fiber->needs_others = needs_others && end_of(fiber) == 0;
  fiber->waits = true;
}

static void wait_for_call(Fiber *fiber, int64_t time) {
  // If something has woken it already, it has to leave, so that `wake` doesn't count for the next time.
  // The same goes if something has cancelled it since `begin_wait` and cleanup now has a limit.
  int64_t end = end_of(fiber);
  if ((is_cancelled(fiber) || (end != 0 && fiber->needs_others)) && atomic_exchange(&fiber->waits, false)) return;
  if (end != 0 && (time == 0 || end < time)) time = end;
  if (time != 0 && fiber != &pool.main) {
    fiber->wakes_at = time;
    add_sleeping(fiber->worker, fiber);
  }
  count_wait(fiber);
  leave(fiber, time);
  if (time == 0) return;
  Worker *worker = fiber->worker;
  lock_lists(worker);
  remove_sleeping(worker, fiber);
  unlock_lists(worker);
}

static void end_wait_early(Fiber *fiber) {
  if (atomic_exchange(&fiber->waits, false)) return;
  count_wait(fiber);
  leave(fiber, 0);
}

static int64_t time_after(int64_t seconds, int32_t nanoseconds) {
  int64_t now = clock_steady();
  // 292 years at most.
  return seconds > (INT64_MAX - now) / 1000000000 - 1 ? INT64_MAX : now + seconds * 1000000000 + nanoseconds;
}

// Returns whether a fiber has slept. Otherwise, the whole thread has to.
static bool sleep_in_fiber(int64_t seconds, int32_t nanoseconds) {
  Worker *worker = own->worker;
  if (worker == NULL || (worker->current == &pool.main && worker->current->limits == NULL)) return false;
  Fiber *fiber = worker->current;
  int64_t end = time_after(seconds, nanoseconds);
  while (!is_cancelled(fiber) && clock_steady() < end) {
    begin_wait(fiber, false);
    wait_for_call(fiber, end);
  }
  return true;
}

// Work that waits for the system, such as reading a file, would stop all fibers
// of the worker. So it runs on a thread that has nothing else to do.

typedef struct Job {
  void (*work)(void *);
  void *data;
  Fiber *fiber;
  struct Job *next;
} Job;

static struct {
  pthread_mutex_t lock;
  pthread_cond_t changed;
  Job *first, *last;
  int waiting;  // jobs
  int threads, idle;
} helpers = {.lock = PTHREAD_MUTEX_INITIALIZER, .changed = PTHREAD_COND_INITIALIZER};

static void *help(void *unused) {
  pthread_mutex_lock(&helpers.lock);
  for (;;) {
    while (helpers.first == NULL) {
      helpers.idle++;
      pthread_cond_wait(&helpers.changed, &helpers.lock);
      helpers.idle--;
    }
    Job *job = helpers.first;
    helpers.first = job->next;
    helpers.waiting--;
    pthread_mutex_unlock(&helpers.lock);
    // The job is on the stack of the fiber, which can end as soon as it wakes.
    Fiber *fiber = job->fiber;
    job->work(job->data);
    if (fiber != NULL) wake(fiber);
    pthread_mutex_lock(&helpers.lock);
  }
  return unused;
}

// The job must stay where it is until its work is done.
static void start_job(Job *job) {
  pthread_mutex_lock(&helpers.lock);
  if (helpers.first == NULL) helpers.first = job;
  else helpers.last->next = job;
  helpers.last = job;
  helpers.waiting++;
  // An idle thread that was called for another job still counts as idle until it runs.
  bool needs_thread = helpers.waiting > helpers.idle && helpers.threads < 64;
  if (needs_thread) helpers.threads++;
  pthread_cond_signal(&helpers.changed);
  pthread_mutex_unlock(&helpers.lock);
  if (needs_thread) {
    pthread_t thread;
    if (pthread_create(&thread, NULL, help, NULL) != 0) jez_stop("the system has no more threads", 30);
    pthread_detach(thread);
  }
}

// Calls a function that can take long and doesn't use the thread's data. Cancelling doesn't end it.
static void block(void (*work)(void *), void *data) {
  Worker *worker = own->worker;
  // With a lock, nothing else can run on this thread, because it could need the lock.
  if (worker == NULL || worker->current == &pool.main || own->locks > 0 || IS_SIMULATED) {
    work(data);
    return;
  }
  Job job = {work, data, worker->current, NULL};
  start_job(&job);
  leave(job.fiber, 0);
}

// What several threads know about a `Future`. It lies in an array of 'library.jez'.
typedef struct {
  _Atomic int64_t status;
  int64_t is_marked;  // as cancelled. This and the rest need a lock.
  Fiber *fiber;       // while it works
  struct Waiting *waiting;
} State;

enum { RUNS = 0, DONE = 1, CANCELLED = 2, STUCK = 3 };

typedef struct Waiting {
  Fiber *fiber;
  struct Waiting *next;
  bool is_listed;
} Waiting;

// Each lock is for the states at some addresses.
#define STATE_LOCKS 64
static pthread_mutex_t state_locks[STATE_LOCKS];

static State *state_of(Array *array) { return (State *)(array + 1); }

static pthread_mutex_t *lock_of(State *state) { return &state_locks[((uintptr_t)state >> 4) * 0x9E3779B97F4A7C15 >> 58]; }

static void remove_waiting(Waiting **place, Waiting *waiting) {
  if (!waiting->is_listed) return;
  while (*place != waiting) place = &(*place)->next;
  *place = waiting->next;
  waiting->is_listed = false;
}

// Tells all that wait. Needs the lock.
static void set_status(State *state, int64_t status) {
  state->fiber = NULL;
  state->status = status;
  while (state->waiting != NULL) {
    // It is on the stack of the fiber, which first needs the lock when it wakes.
    Waiting *waiting = state->waiting;
    remove_waiting(&state->waiting, waiting);
    wake_waiting(waiting->fiber);
  }
}

static void begin_work(Fiber *fiber) {
  State *state = state_of(fiber->state);
  pthread_mutex_lock(lock_of(state));
  state->fiber = fiber;
  if (state->is_marked) fiber->is_marked = true;
  pthread_mutex_unlock(lock_of(state));
}

static void end_work(Fiber *fiber) {
  State *state = state_of(fiber->state);
  if (state->status == RUNS) {
    pthread_mutex_lock(lock_of(state));
    set_status(state, CANCELLED);
    pthread_mutex_unlock(lock_of(state));
    // It can have ended in the middle of a text.
    own->is_capturing = false;
    own->captured_start = own->captured_length = 0;
  }
  if (jez_drop_shared(fiber->state)) jez_release_sized(fiber->state, (int64_t)sizeof(Array) + fiber->state->capacity * 8);
}

// Workers

static void push_task(Worker *worker, Task task) {
  pthread_mutex_lock(&worker->lock);
  if (worker->count == worker->capacity) {
    int64_t capacity = worker->capacity == 0 ? 64 : worker->capacity * 2;
    Task *tasks = malloc((size_t)capacity * sizeof(Task));
    if (tasks == NULL) out_of_memory();
    for (int64_t i = 0; i < worker->count; i++) tasks[i] = worker->tasks[(worker->first + i) & (worker->capacity - 1)];
    free(worker->tasks);
    worker->tasks = tasks;
    worker->capacity = capacity;
    worker->first = 0;
  }
  worker->tasks[(worker->first + worker->count) & (worker->capacity - 1)] = task;
  worker->count++;
  pthread_mutex_unlock(&worker->lock);
}

static Task pop_task(Worker *worker, bool newest) {
  Task task = {NULL, NULL, 0};
  pthread_mutex_lock(&worker->lock);
  if (worker->count > 0) {
    int64_t at = newest ? worker->first + worker->count - 1 : worker->first++;
    task = worker->tasks[at & (worker->capacity - 1)];
    worker->count--;
  }
  pthread_mutex_unlock(&worker->lock);
  return task;
}

// The oldest task of another worker, which often is the largest one.
static Task steal(Worker *worker) {
  int self = (int)(worker - pool.workers);
  for (int i = 1; i < pool.count; i++) {
    Worker *other = &pool.workers[(self + i) % pool.count];
    if (other->count == 0) continue;
    Task task = pop_task(other, false);
    if (task.task != NULL) return task;
  }
  return (Task){NULL, NULL, 0};
}

static void set_idle(Worker *worker, bool is_idle) {
  pthread_mutex_lock(&pool.idle_lock);
  if (is_idle && !worker->is_idle) {
    worker->next_idle = pool.idle;
    pool.idle = worker;
    pool.idle_count++;
  } else if (!is_idle && worker->is_idle) {
    Worker **place = &pool.idle;
    while (*place != worker) place = &(*place)->next_idle;
    *place = worker->next_idle;
    pool.idle_count--;
  }
  worker->is_idle = is_idle;
  pthread_mutex_unlock(&pool.idle_lock);
}

static void call_worker(Worker *worker) {
  pthread_mutex_lock(&worker->lock);
  worker->is_called = true;
  ring(worker);
  pthread_mutex_unlock(&worker->lock);
}

// Wakes a worker for a new task. The addition of 0 makes sure that either this
// sees the idle worker, or that the worker sees the task when it looks again.
static void call_idle(void) {
  if (atomic_fetch_add(&pool.idle_count, 0) == 0) return;
  pthread_mutex_lock(&pool.idle_lock);
  Worker *worker = pool.idle;
  if (worker != NULL) {
    pool.idle = worker->next_idle;
    worker->is_idle = false;
    pool.idle_count--;
  }
  pthread_mutex_unlock(&pool.idle_lock);
  if (worker != NULL) call_worker(worker);
}

// A fiber stays on its worker unless it has to wait there for long. So a connection would stay with whoever was the
// fastest to take it, and that is often the same one. That is why new connections go to the worker with the fewest
// fibers. It has to have nothing to do at the moment, because a route can calculate for long. The one that this runs on
// soon waits for the next connection, so it counts as free. Returns false if there is none. Then the first worker that
// is done with something takes the work, as for any other.
static bool place(Task task) {
  Worker *best = NULL;
  int few = gathering.count;
  // A connection that leaves a crowded worker must not stay there only because the others have something to do now.
  bool takes_any = few != 0 || own->worker->moves || (gathering.hurries_until != 0 && clock_steady() < gathering.hurries_until);
  own->worker->moves = false;
  // The first one only runs `main`. If only a few have connections, nothing there takes long.
  for (int i = 1; i < (few == 0 ? pool.count : few + 1); i++) {
    Worker *worker = &pool.workers[i];
    bool is_free = takes_any || worker == own->worker || !worker->is_running;
    if (is_free && (best == NULL || worker->load < best->load)) best = worker;
  }
  if (best == NULL) return false;
  Placed *placed = malloc(sizeof *placed);
  if (placed == NULL) out_of_memory();
  *placed = (Placed){task, NULL};
  best->load++;
  pthread_mutex_lock(&best->lock);
  if (best->placed == NULL) best->last_placed = &best->placed;
  *best->last_placed = placed;
  best->last_placed = &placed->next;
  best->has_placed = true;
  best->is_called = true;
  ring(best);
  pthread_mutex_unlock(&best->lock);
  return true;
}

static void use_workers(int count) {
  int all = pool.count - 1;
  gathering.count = count >= all ? 0 : count;
  gathering.has_moved = true;
}

// With many short answers on all workers, each of them sleeps and wakes up for almost every request, and they get in
// each other's way in the system. That can take more time than the answers. How much depends on the system, so this
// tries it: with fewer workers as long as they answer as much, and with more if that helps. At least two have
// connections. As soon as something runs for long, all have them again for a while, because it would hold up too many others.
static void gather(int64_t now) {
  enum { LOOK = 20000000, LOOKS = 5, MANY = 10000, FEW = 2000 };  // `MANY` and `FEW` are answers per second.
  if (pthread_mutex_trylock(&gathering.lock) != 0) return;
  gathering.looks_at = now + LOOK;
  int all = pool.count - 1, count = gathering.count == 0 ? all : gathering.count;
  if (atomic_exchange(&gathering.is_long, false)) {
    if (count < all) gathering.pause = gathering.pause == 0 ? 10000000000 : gathering.pause < 3600000000000 ? gathering.pause * 2 : gathering.pause;
    gathering.pauses_until = now + (gathering.pause == 0 ? 1000000000 : gathering.pause);
    if (count < all) {
      use_workers(all);
      gathering.hurries_until = now + 1000000000;
    }
    gathering.looks = gathering.before = 0;
  }
  // The first look of a part is when the connections have moved. After a break, a new part begins.
  bool begins = gathering.looks == 0 || now - gathering.since > 2 * LOOKS * (int64_t)LOOK;
  if (!begins && ++gathering.looks <= LOOKS) goto end;
  int64_t spent = 0, answers = 0;
  for (int i = 1; i <= all; i++) {
    spent += pool.workers[i].spent;
    answers += pool.workers[i].answers;
  }
  if (!begins) {
    double time = (double)(now - gathering.since), busy = (double)(spent - gathering.spent) / time;
    double rate = (double)(answers - gathering.answers) * 1e9 / time;
    bool is_short = busy * 1e9 < 100000 * rate;
    begins = true;
    if (now < gathering.pauses_until || !is_short || rate < (count == all ? MANY : FEW)) {
      if (count < all) use_workers(all);
      gathering.before = gathering.rests = gathering.waits = 0;
      gathering.wants_more = false;
    } else if (gathering.before != 0) {
      bool helps = rate >= gathering.rate * (count > gathering.before ? 1.05 : 0.97);
      if (helps) gathering.rests = 0;
      else {
        use_workers(gathering.before);
        gathering.wants_more = !gathering.wants_more;
        gathering.rests = gathering.rests == 0 ? 4 : gathering.rests < 100 ? gathering.rests * 2 : gathering.rests;
        gathering.waits = gathering.rests;
      }
      gathering.before = 0;
      // The next part shows the rate to compare the next try with.
    } else if (gathering.waits > 0 && rate < gathering.rate * 1.25 && rate > gathering.rate * 0.75) gathering.waits--;
    else {
      gathering.waits = 0;
      if (gathering.wants_more && (count == all || busy < 0.8 * count)) gathering.wants_more = false;
      int next = gathering.wants_more ? count * 3 / 2 : count * 2 / 3;
      if (next < 2) next = 2;
      if (next > all) next = all;
      if (next == count) gathering.wants_more = true;
      else {
        gathering.before = count;
        gathering.rate = rate;
        use_workers(next);
      }
    }
    if (gathering.before != 0 || gathering.waits == gathering.rests) {
      gathering.looks = 0;
      goto end;
    }
  }
  gathering.since = now;
  gathering.spent = spent;
  gathering.answers = answers;
  gathering.looks = 1;
end:
  pthread_mutex_unlock(&gathering.lock);
}

// A server calls this after each answer. Returns whether the rest of the connection's work belongs on another worker.
static bool should_move(Worker *worker) {
  if (IS_SIMULATED || worker == NULL || worker == &pool.workers[0] || pool.count <= 2) return false;
  if (gathering.always_moves) return worker->moves = true;
  if (!gathering.is_on) gathering.is_on = true;
  atomic_fetch_add_explicit(&worker->answers, 1, memory_order_relaxed);
  int64_t now = clock_steady();
  // The others that wait here can't wait until the end of this run.
  if (worker->began != 0 && now - worker->began > LONG_RUN) {
    gathering.is_long = true;
    gathering.looks_at = 0;
  }
  if (now >= gathering.looks_at) gather(now);
  if (!gathering.has_moved) return false;
  int count = gathering.count == 0 ? pool.count - 1 : gathering.count;
  if (worker - pool.workers > count) return worker->moves = true;
  int64_t least = INT64_MAX;
  for (int i = 1; i <= count; i++)
    if (pool.workers[i].load < least) least = pool.workers[i].load;
  return worker->moves = worker->load > least + least / 4 + 1;
}

// A server calls this when a request has arrived. Returns whether it should go to another worker before its answer,
// because others wait here too. So they only wait for the one that runs now, and not for all before them.
static bool should_hurry(Worker *worker) {
  if (IS_SIMULATED || worker == NULL || worker == &pool.workers[0] || pool.count <= 2) return false;
  if (gathering.always_moves) return worker->moves = true;
  int64_t until = gathering.hurries_until;
  if (until == 0 || (worker->count == 0 && !worker->has_placed && !has_ready(worker))) return false;
  if (clock_steady() > until) {
    atomic_compare_exchange_strong(&gathering.hurries_until, &until, 0);
    return false;
  }
  int64_t least = INT64_MAX;
  for (int i = 1; i < pool.count; i++)
    if (pool.workers[i].load < least) least = pool.workers[i].load;
  return worker->moves = worker->load > least + least / 4 + 1;
}

static Task pop_placed(Worker *worker) {
  if (!worker->has_placed) return (Task){NULL, NULL, 0};
  pthread_mutex_lock(&worker->lock);
  Placed *placed = worker->placed;
  if (placed == NULL) {  // Another worker has taken it.
    pthread_mutex_unlock(&worker->lock);
    return (Task){NULL, NULL, 0};
  }
  worker->placed = placed->next;
  worker->has_placed = worker->placed != NULL;
  pthread_mutex_unlock(&worker->lock);
  Task task = placed->task;
  free(placed);
  worker->load--;  // `new_fiber` counts it again.
  return task;
}

// Takes work from a fiber that can go on but has to wait for the one that runs now.
static Task take_offer(Worker *worker) {
  Task task = {NULL, NULL, 0};
  pthread_mutex_lock(&worker->lock);
  for (Fiber *fiber = worker->ready; fiber != NULL && task.task == NULL; fiber = fiber->next) {
    if (!fiber->is_open || fiber->is_marked) continue;
    task = fiber->offer;
    fiber->offer = (Task){NULL, NULL, 0};
    fiber->is_open = false;
    fiber->is_taken = true;
  }
  pthread_mutex_unlock(&worker->lock);
  if (task.task != NULL) pool.counts += ACTIVE + 1;
  return task;
}

// Whether the same fiber has run here for a while. Without servers, nothing writes down when it began, and it counts
// from the first look of an idle worker.
static bool runs_long(Worker *other, int64_t now) {
  if (gathering.always_moves) return true;
  int64_t began = atomic_load_explicit(&other->began, memory_order_relaxed);
  if (began != 0) return now - began >= LATE;
  uint32_t run = other->run_count;
  if (run != other->seen_run || other->seen_at == 0) {
    other->seen_run = run;
    other->seen_at = now;
  }
  return now - other->seen_at >= LATE;
}

#ifdef JEZ_MOVES_WORK
// Whether fibers that could go on have always waited here in the last looks of idle workers, even if each of them only
// does for a short time. So there is more work here than one worker can do. With few workers for connections, `gather`
// decides about that.
static bool is_behind(Worker *other, int64_t now) {
  bool is_waiting = has_ready(other);
  bool is_new = other->behind_since == 0 || now - other->looked_at > 3 * LATE;
  other->looked_at = now;
  if (!is_waiting) other->behind_since = 0;
  else if (is_new) other->behind_since = now;
  if (!is_waiting || gathering.count != 0 || now - other->behind_since < 3 * LATE) return false;
  other->behind_since = now;  // One has to be enough for a while.
  return true;
}

// Takes over a fiber that can go on but has to wait for the one that runs now.
static Fiber *take_ready(Worker *worker, Worker *other) {
  pthread_mutex_lock(&other->lock);
  Fiber **place = &other->ready, *before = NULL;
  while (*place != NULL && (!(*place)->has_left || (*place)->is_tied)) {
    before = *place;
    place = &before->next;
  }
  Fiber *fiber = *place;
  if (fiber != NULL) {
    *place = fiber->next;
    if (other->last_ready == fiber) other->last_ready = before;
  }
  pthread_mutex_unlock(&other->lock);
  if (fiber == NULL) return NULL;
  lock_lists(other);
  remove_sleeping(other, fiber);
  remove_fiber(other, fiber);
  unlock_lists(other);
  add_fiber(worker, fiber);
  fiber->worker = worker;
  return fiber;
}
#else
static bool is_behind(Worker *other, int64_t now) { return (void)other, (void)now, false; }
static Fiber *take_ready(Worker *worker, Worker *other) { return (void)worker, (void)other, NULL; }
#endif

// What can go on has to wait while another fiber calculates on its worker for long. So a worker that has nothing to do
// looks for fibers and new connections at those that have run the same thing for a while, or that always have more to
// do. It also looks at their clocks and polls, because they don't do it themselves now. Where fibers can't move, a
// server offers work before it waits for the next request, which can answer it just as well.
// Returns a fiber that goes on here, or puts new work into `*task`, or neither.
static Fiber *rescue(Worker *worker, Task *task) {
  if ((!MOVES_WORK && !gathering.is_on) || pool.cancels_all) return NULL;
  int self = (int)(worker - pool.workers);
  int64_t now = clock_steady();
  for (int i = 1; i < pool.count; i++) {
    Worker *other = &pool.workers[(self + i) % pool.count];
    if (other == &pool.workers[0] || !other->is_running || other->load < 2) continue;
    bool late = runs_long(other, now), behind = is_behind(other, now);
    if (!late && !behind) continue;
    *task = pop_placed(other);
    if (task->task != NULL) return NULL;
    if (MOVES_WORK) wake_sleeping(other);
    Fiber *fiber = take_ready(worker, other);
    if (fiber != NULL) return fiber;
    *task = take_offer(other);
    // On Windows, its own poll then tells about other sockets that are in the same answer.
    if (task->task == NULL && other->has_poll && make_poll(worker)) {
      look_at_poll(other, 0);
      fiber = take_ready(worker, other);
      if (fiber != NULL) return fiber;
      *task = take_offer(other);
    }
    if (task->task != NULL) return NULL;
  }
  return NULL;
}

static bool does_run(void) {
  for (int i = 1; i < pool.count; i++)
    if (pool.workers[i].is_running && (gathering.is_on || pool.workers[i].load > 1)) return true;
  return false;
}

// Nobody tells an idle worker that something is late, so one of them looks again and again, as long as something runs
// that others could have to wait for.
static bool begin_watch(void) { return (MOVES_WORK || gathering.is_on) && gathering.has_run && !atomic_exchange(&gathering.is_watched, true); }

// Starts work that nothing has taken, as cancelled, so that its data is freed.
static void drop_offer(Worker *worker, Fiber *fiber) {
  Task task = fiber->offer;
  if (task.task == NULL) return;
  fiber->offer = (Task){NULL, NULL, 0};
  State *state = state_of(task.state);
  pthread_mutex_lock(lock_of(state));
  state->is_marked = true;
  pthread_mutex_unlock(lock_of(state));
  pool.counts += ACTIVE + 1;
  push_task(worker, task);
}

#ifdef JEZ_SIMULATES
static int64_t count_ready(Worker *worker) {
  int64_t count = 0;
  for (Fiber *fiber = worker->ready; fiber != NULL; fiber = fiber->next) count++;
  return count;
}

// Takes one of the fibers that can go on, or of the tasks behind them. Returns NULL if there is none.
static Fiber *choose_fiber(Worker *worker) {
  pthread_mutex_lock(&worker->lock);
  int64_t ready = count_ready(worker), count = ready + worker->count;
  pthread_mutex_unlock(&worker->lock);
  // Nobody else changes them, because the test is in a fiber of this worker too.
  if (count == 0) return NULL;
  int64_t chosen = count == 1 ? 0 : (int64_t)choose((uint64_t)count);
  if (chosen < ready) {
    pthread_mutex_lock(&worker->lock);
    Fiber **place = &worker->ready, *before = NULL;
    for (; chosen > 0; chosen--) {
      before = *place;
      place = &before->next;
    }
    Fiber *fiber = *place;
    *place = fiber->next;
    if (worker->last_ready == fiber) worker->last_ready = before;
    pthread_mutex_unlock(&worker->lock);
    return fiber;
  }
  pthread_mutex_lock(&worker->lock);
  int64_t at = worker->first + chosen - ready, end = worker->first + worker->count, mask = worker->capacity - 1;
  Task task = worker->tasks[at & mask];
  for (; at + 1 < end; at++) worker->tasks[at & mask] = worker->tasks[(at + 1) & mask];
  worker->count--;
  pthread_mutex_unlock(&worker->lock);
  return new_fiber(worker, task);
}

// Lets others go on first, or not. Mistakes in the order of tasks show where they use the same thing.
static void maybe_switch(void) {
  Worker *worker = own->worker;
  if (!IS_SIMULATED || worker == NULL || worker->current == &pool.main || own->locks > 0) return;
  if (worker->ready == NULL && worker->count == 0) return;
  if (choose(2) == 0) return;
  wake(worker->current);
  leave(worker->current, 0);
}

// Runs one fiber until it waits, or waits itself. Returns false at the end of the program.
static bool simulate(Worker *worker) {
  Fiber *fiber = choose_fiber(worker);
  if (fiber == NULL) {
    Task task = steal(worker);  // from `main`, which starts the test
    if (task.task != NULL) fiber = new_fiber(worker, task);
  }
  if (fiber != NULL) {
    run(worker, fiber);
    return true;
  }
  set_idle(worker, true);
  if (pool.workers[0].count == 0) {
    pthread_mutex_lock(&worker->lock);
    if (worker->ready == NULL && !worker->is_called && !pool.ends) {
      if (worker->sleeping_count == 0) rest(worker, 0);
      else {
        // The network and other programs take real time. They get some before the clock jumps.
        // An event that wakes nobody can end each `rest`.
        bool is_real = worker->has_poll || helpers.threads > 0;
        int64_t end = is_real ? real_clock() + REAL_TIME : 0;
        for (int64_t left = REAL_TIME; is_real && left > 0 && worker->ready == NULL && !worker->is_called; left = end - real_clock())
          rest(worker, simulation.time + left);
        if (worker->ready == NULL && !worker->is_called) simulation.time = worker->sleeping[0]->wakes_at;
      }
    }
    worker->is_called = false;
    pthread_mutex_unlock(&worker->lock);
  }
  set_idle(worker, false);
  return !pool.ends || worker->ready != NULL;
}

void jez_simulation_begin(void) {
  if (pool.workers != NULL) return;
  simulation.is_on = true;
  if (simulation.time == 0) simulation.time = SIMULATED_START;
}

void jez_simulation_enter(void) { simulation.front = own->worker->current; }

// Lets all others go on until they wait or end, so that the next run doesn't have them.
void jez_simulation_settle(void) {
  Worker *worker = own->worker;
  while (worker->ready != NULL || worker->count > 0) {
    wake(worker->current);
    leave(worker->current, 0);
  }
  simulation.front = NULL;
}

static void begin_simulated_run(void) { simulation.time = SIMULATED_START; }
#else
static void maybe_switch(void) {}
static void begin_simulated_run(void) {}
void jez_simulation_begin(void) {}
void jez_simulation_enter(void) {}
void jez_simulation_settle(void) {}
#endif

// Freeing long arrays
//
// The workers with nothing else to do help a thread that frees a long array. It waits for them,
// so everything is gone afterwards, as with short arrays.
//
// Most data is counted without atomic operations, because only one thread uses it. If it has
// just one reference, then only who frees the object with that reference can get to it, so any
// thread may free it. If it has several, two threads could count at once. So all of them, the first
// one too, leave these references alone. The first thread gives them up at the end.

#define APART ((int32_t)4096)  // elements that a thread takes at once

// The references that one thread has left.
typedef struct KeptBack {
  void **all;
  int64_t count, capacity;
  struct KeptBack *next;
} KeptBack;

typedef struct {
  Array *array;
  int32_t begin;  // of the first part
  int32_t parts;
  _Atomic int32_t next;
  _Atomic int32_t helpers;
  _Atomic bool stops;  // because too many references were left
  KeptBack *_Atomic left;
} Freeing;

// Not part of `Own`, because the packages in C know that.
static _Thread_local KeptBack *kept_back = NULL;

// The one that needs help. Several at the same time would seldom find free workers.
static Freeing *_Atomic freeing = NULL;
static pthread_mutex_t freeing_lock = PTHREAD_MUTEX_INITIALIZER;

void jez_free_part(Array *array, int32_t from, int32_t to);  // in the compiler's code, like the next one
void jez_give_up_later(void *data);

// The compiler's code calls this for a reference that is left for the end.
void jez_leave_apart(void *data) {
  KeptBack *left = kept_back;
  if (left->count == left->capacity) {
    left->capacity = left->capacity == 0 ? 256 : left->capacity * 2;
    left->all = realloc(left->all, (size_t)left->capacity * sizeof *left->all);
    if (left->all == NULL) out_of_memory();
  }
  left->all[left->count++] = data;
}

static void free_parts(Freeing *job) {
  KeptBack *left = calloc(1, sizeof *left);
  if (left == NULL) out_of_memory();
  kept_back = left;
  for (int64_t done = APART; !job->stops; done += APART) {
    int32_t part = atomic_fetch_add(&job->next, 1);
    if (part >= job->parts) break;
    int64_t from = job->begin + (int64_t)part * APART, to = from + APART;
    jez_free_part(job->array, (int32_t)from, to < job->array->length ? (int32_t)to : job->array->length);
    if (left->count > done / 4) job->stops = true;
  }
  kept_back = NULL;
  left->next = job->left;
  while (!atomic_compare_exchange_weak(&job->left, &left->next, left)) {}
}

static void help_free(void) {
  if (atomic_load_explicit(&freeing, memory_order_relaxed) == NULL) return;
  pthread_mutex_lock(&freeing_lock);
  Freeing *job = freeing;
  if (job != NULL) job->helpers++;
  pthread_mutex_unlock(&freeing_lock);
  if (job == NULL) return;
  free_parts(job);
  job->helpers--;  // The job can be gone after this.
}

// Drops the elements at the start of a long array, and returns how many. The compiler's code does the rest.
int32_t jez_free_apart(Array *array) {
  Own *mine = own;
  if (mine->worker == NULL || IS_SIMULATED || pool.count <= 2 || freeing != NULL || kept_back != NULL) return 0;
  // What this thread is about to free has to wait, because `jez_free` starts without any.
  void **dead_start = mine->dead_start, **dead_top = mine->dead_top, **dead_end = mine->dead_end;
  mine->dead_start = mine->dead_top = mine->dead_end = NULL;
  Freeing job = {.array = array, .begin = 64};
  KeptBack first = {0};
  // The first elements show whether many references would be left.
  kept_back = &first;
  jez_free_part(array, 0, job.begin);
  kept_back = NULL;
  int64_t done = job.begin;
  if (first.count < job.begin / 8) {
    job.parts = (int32_t)(((int64_t)array->length - job.begin + APART - 1) / APART);
    Freeing *none = NULL;
    bool is_first = atomic_compare_exchange_strong(&freeing, &none, &job);
    if (is_first)
      for (int32_t i = 0; i < job.parts / 8 && i < pool.count && pool.idle_count > 0; i++) call_idle();
    free_parts(&job);
    if (is_first) {
      pthread_mutex_lock(&freeing_lock);
      freeing = NULL;
      pthread_mutex_unlock(&freeing_lock);
      for (int tries = 1; job.helpers > 0; tries++)
        if (tries % 64 == 0) sched_yield();
    }
    int32_t taken = job.next < job.parts ? job.next : job.parts;
    done += (int64_t)taken * APART;
    if (done > array->length) done = array->length;
  }
  free(mine->dead_start);
  mine->dead_start = dead_start;
  mine->dead_top = dead_top;
  mine->dead_end = dead_end;
  for (int64_t i = 0; i < first.count; i++) jez_give_up_later(first.all[i]);
  free(first.all);
  for (KeptBack *left = job.left; left != NULL;) {
    for (int64_t i = 0; i < left->count; i++) jez_give_up_later(left->all[i]);
    KeptBack *next = left->next;
    free(left->all);
    free(left);
    left = next;
  }
  return (int32_t)done;
}

static void *work(void *data) {
  Worker *worker = data;
  bool watches = false;
  int quiet = 0;  // how often nothing had run while it watched
  jez_enter_thread();
  own->worker = worker;
#ifdef JEZ_FINDS_RACES
  worker->race_fiber = __tsan_get_current_fiber();
#endif
  for (;;) {
    if (pool.cancels_all && !worker->has_called_all) {
      worker->has_called_all = true;
      lock_lists(worker);
      for (Fiber *fiber = worker->newest; fiber != NULL; fiber = fiber->older) wake_waiting(fiber);
      unlock_lists(worker);
    }
    if (pool.cancels_usings && !worker->has_called_usings) {
      worker->has_called_usings = true;
      lock_lists(worker);
      for (Fiber *fiber = worker->newest; fiber != NULL; fiber = fiber->older)
        if (fiber->usings > 0) wake_waiting(fiber);
      unlock_lists(worker);
    }
    wake_sleeping(worker);
#ifdef JEZ_SIMULATES
    if (IS_SIMULATED) {
      if (worker->has_poll && ++worker->runs % 64 == 0) look_at_poll(worker, 0);
      if (!simulate(worker)) break;
      continue;
    }
#endif
    pthread_mutex_lock(&worker->lock);
    Fiber *ready = pop_ready(worker);
    pthread_mutex_unlock(&worker->lock);
    // Sockets also get their turn while there is always something else to do.
    if (worker->has_poll && (ready == NULL || ++worker->runs % 64 == 0)) {
      look_at_poll(worker, 0);
      if (ready == NULL) {
        pthread_mutex_lock(&worker->lock);
        ready = pop_ready(worker);
        pthread_mutex_unlock(&worker->lock);
      }
    }
    if (ready != NULL) {
      if (watches) watches = gathering.is_watched = false;
      run(worker, ready);
      // Otherwise, a worker that always has something to do would never start it.
      Task placed = pop_placed(worker);
      if (placed.task != NULL) run(worker, new_fiber(worker, placed));
      continue;
    }
    Task task = pop_placed(worker);
    if (task.task == NULL) task = pop_task(worker, true);
    if (task.task == NULL) task = steal(worker);
    if (task.task == NULL) help_free();
    // Work often comes in short intervals, and sleeping takes longer than looking again.
    bool is_ready = false;
    for (int i = 0; task.task == NULL && i < 50 && worker->sleeping_count == 0 && !watches; i++) {
      sched_yield();
      // With more threads than cores, each of these can take milliseconds, so what goes on here can't wait for all.
      if ((is_ready = has_ready(worker))) break;
      help_free();
      task = pop_placed(worker);
      if (task.task == NULL) task = steal(worker);
    }
    if (is_ready) continue;
    if (task.task == NULL) {
      set_idle(worker, true);
      task = steal(worker);
      Fiber *moved = task.task == NULL ? rescue(worker, &task) : NULL;
      if (moved != NULL) {
        set_idle(worker, false);
        if (watches) watches = gathering.is_watched = false;
        run(worker, moved);
        continue;
      }
      if (watches) {
        quiet = atomic_exchange(&gathering.has_run, false) || does_run() ? 0 : quiet + 1;
        if (quiet == 20) watches = gathering.is_watched = false;
      } else if (task.task == NULL && begin_watch()) {
        watches = true;
        quiet = 0;
      }
      // Whoever frees an array looks for idle workers after it has set this.
      if (task.task == NULL && freeing == NULL) {
        // Nothing here adds a time now.
        int64_t looks_at = free_spare_stacks(worker), until = next_to_wake(worker);
        pthread_mutex_lock(&worker->lock);
        if (worker->ready == NULL && !worker->is_called && !pool.ends) {
          if (watches) {
            int64_t next = clock_steady() + LATE;
            if (until == 0 || next < until) until = next;
          }
          if (looks_at != 0 && (until == 0 || looks_at < until)) until = looks_at;
          rest(worker, until);
        }
        worker->is_called = false;
        pthread_mutex_unlock(&worker->lock);
      }
      set_idle(worker, false);
      if (task.task == NULL) {
        if (pool.ends) break;
        continue;
      }
    }
    // `run` then lets another idle worker watch.
    if (watches) watches = gathering.is_watched = false;
    run(worker, new_fiber(worker, task));
  }
  while (worker->unused != NULL) {
    Fiber *fiber = worker->unused;
    worker->unused = fiber->next;
    free_stack(fiber->stack);
  }
  jez_leave_thread();
  return NULL;
}

#ifndef _WIN32
static long processor_count(void) { return sysconf(_SC_NPROCESSORS_ONLN); }
#endif

// `JEZ_WORKERS` is for tests.
static int count_workers(void) {
  const char *chosen = getenv("JEZ_WORKERS");
  long cores = chosen != NULL ? atol(chosen) : processor_count();
  return cores < 1 ? 1 : cores > 1024 ? 1024 : (int)cores;
}

static void start_workers(void) {
#ifdef _WIN32
  timeBeginPeriod(1);  // Otherwise, each wait can take 15 milliseconds too long.
#endif
  pool.count = 1 + (IS_SIMULATED ? 1 : count_workers());
  pool.workers = calloc((size_t)pool.count, sizeof(Worker));
  if (pool.workers == NULL) out_of_memory();
  pthread_condattr_t attributes;
  pthread_condattr_init(&attributes);
#if !defined __APPLE__ && !defined _WIN32
  pthread_condattr_setclock(&attributes, CLOCK_MONOTONIC);
#endif
  for (int i = 0; i < pool.count; i++) {
    pthread_mutex_init(&pool.workers[i].lock, NULL);
    pthread_cond_init(&pool.workers[i].changed, &attributes);
  }
  pthread_condattr_destroy(&attributes);
  for (int i = 0; i < STATE_LOCKS; i++) pthread_mutex_init(&state_locks[i], NULL);
  pool.main.worker = &pool.workers[0];
  pool.main.place = -1;
  // For tests: connections get another 'Future' after each answer, and idle workers take over all that they can.
  gathering.always_moves = getenv("JEZ_MOVES") != NULL;
  const char *cancels_at = getenv("JEZ_CANCEL_AT");
  if (cancels_at != NULL) pool.cancels_at = atoll(cancels_at);
  pool.workers[0].current = &pool.main;
  pool.counts = ACTIVE;
  own->worker = &pool.workers[0];
  for (int i = 1; i < pool.count; i++)
    if (pthread_create(&pool.workers[i].thread, NULL, work, &pool.workers[i]) != 0) jez_stop("the system has no more threads", 30);
}

static void wake_main(void) {
  pthread_mutex_lock(&pool.end_lock);
  if (pool.main_waits) {
    pool.main_waits = false;
    wake_waiting(&pool.main);
  }
  pthread_mutex_unlock(&pool.end_lock);
}

static void count_end(void) {
  int64_t before = atomic_fetch_sub(&pool.counts, ACTIVE + 1);
  if ((int32_t)before == 1) wake_main();
  if (before < 2 * ACTIVE) end_stuck();
}

static void end_fiber(Worker *worker) {
  drop_offer(worker, worker->current);
  count_end();
  worker->finished = worker->current;
  leave_fiber(worker, worker->current);
}

// Cancels the work with a `using`, and waits for its cleanup. Everything else goes on in the meantime.
static void end_usings(void) {
  pool.cleans_until = clock_steady() + CLEANUP_TIME;
  pool.cancels_usings = true;
  if (pool.usings == 0) return;
  for (int i = 1; i < pool.count; i++) call_worker(&pool.workers[i]);
  pthread_mutex_lock(&pool.end_lock);
  while (pool.usings > 0 && clock_steady() < pool.cleans_until) {
    begin_wait(&pool.main, false);
    pool.main_waits = true;
    pthread_mutex_unlock(&pool.end_lock);
    wait_for_call(&pool.main, pool.cleans_until);
    pthread_mutex_lock(&pool.end_lock);
  }
  pool.main_waits = false;
  pthread_mutex_unlock(&pool.end_lock);
}

// Cancels all work that is left, waits until it has ended, and then ends the threads.
static void end_workers(void) {
  end_usings();
  pool.cancels_all = true;
  for (int i = 1; i < pool.count; i++) call_worker(&pool.workers[i]);
  pthread_mutex_lock(&pool.end_lock);
  // The end of the last `using` can still wake this one, after `end_usings` has seen it.
  while ((int32_t)pool.counts > 0) {
    begin_wait(&pool.main, false);
    pool.main_waits = true;
    pthread_mutex_unlock(&pool.end_lock);
    wait_for_call(&pool.main, 0);
    pthread_mutex_lock(&pool.end_lock);
  }
  pool.main_waits = false;
  pthread_mutex_unlock(&pool.end_lock);
  pool.ends = true;
  for (int i = 1; i < pool.count; i++) call_worker(&pool.workers[i]);
  for (int i = 1; i < pool.count; i++) {
    pthread_join(pool.workers[i].thread, NULL);
    free(pool.workers[i].sleeping);
    free(pool.workers[i].tasks);
  }
  for (int i = 0; i < pool.count; i++) {
    close_poll(&pool.workers[i]);
  }
  free(pool.workers[0].tasks);
  free(pool.workers);
  own->worker = NULL;
}

// Runs the program's `main`. The tests have another one, which runs it in many threads.
__attribute__((weak)) int32_t jez_run(int32_t (*body)(void)) {
  int32_t status = body();
  if (pool.workers != NULL) end_workers();
  return status;
}

// What the compiler's code and 'library.jez' call.

// When the first of all limits around the fiber ends, or 0.
static int64_t deadline_of(Fiber *fiber) {
  int64_t result = fiber->deadline;
  for (Limit *limit = fiber->limits; limit != NULL; limit = limit->outer)
    if (limit->scope == NULL && (result == 0 || limit->ends_at < result)) result = limit->ends_at;
  return result;
}

// Takes over both.
void jez_future_start(void *task, Array *state) {
  if (pool.workers == NULL) start_workers();
  Worker *worker = own->worker;
  if (worker->offers) {
    worker->offers = false;
    worker->current->offer = (Task){task, state, deadline_of(worker->current)};
    return;
  }
  pool.counts += ACTIVE + 1;
  bool spreads = worker->spreads && !IS_SIMULATED;
  worker->spreads = false;
  if (spreads && place((Task){task, state, deadline_of(worker->current)})) return;
  push_task(worker, (Task){task, state, deadline_of(worker->current)});
  call_idle();
  maybe_switch();
}

// After `main`, everything is cancelled. If a fiber can't be left early, there is
// nothing that it could go on with, so it stays here while the program ends.
static void stay_until_end(Fiber *fiber) {
  if (fiber == &pool.main || fiber->held == 0 || !pool.cancels_all) return;
  count_end();
  for (;;) leave(fiber, 0);
}

// Waits until the status changes, or until `end` if that isn't 0. It can return too early.
static void wait_for_status(State *state, int64_t end) {
  Fiber *fiber = own->worker->current;
  Waiting waiting = {fiber, NULL, true};
  begin_wait(fiber, end == 0);
  pthread_mutex_lock(lock_of(state));
  if (state->status == RUNS) {
    waiting.next = state->waiting;
    state->waiting = &waiting;
    pthread_mutex_unlock(lock_of(state));
    wait_for_call(fiber, end);
    pthread_mutex_lock(lock_of(state));
    remove_waiting(&state->waiting, &waiting);
    pthread_mutex_unlock(lock_of(state));
  } else {
    pthread_mutex_unlock(lock_of(state));
    end_wait_early(fiber);
  }
}

static int32_t status_for(Fiber *fiber, State *state) {
  return state->status == RUNS && is_stuck(fiber) ? STUCK : (int32_t)state->status;
}

// Waits for a result, or for this time if it isn't negative. Returns the status.
int32_t jez_future_wait(Array *array, int64_t seconds, int32_t nanoseconds) {
  State *state = state_of(array);
  if (state->status == DONE) return DONE;
  if (own->worker == NULL) return wait_alone(seconds, nanoseconds);
  Fiber *fiber = own->worker->current;
  int64_t end = seconds < 0 ? 0 : time_after(seconds, nanoseconds);
  while (state->status == RUNS && !is_cancelled(fiber) && !is_stuck(fiber) && (end == 0 || clock_steady() < end)) wait_for_status(state, end);
  if (state->status == CANCELLED) {
    stay_until_end(fiber);
    // At the end of the program, this one ends too, because nothing is left that it could wait for.
    if (fiber != &pool.main && (pool.cancels_all || pool.cancels_usings)) {
      fiber->is_marked = true;
      if (fiber->cleanups > 0) fiber->cleans_until = 1;
    }
  }
  return status_for(fiber, state);
}

void jez_future_finish(Array *array) {
  State *state = state_of(array);
  pthread_mutex_lock(lock_of(state));
  set_status(state, DONE);
  pthread_mutex_unlock(lock_of(state));
}

// The compiler's code also calls this when it frees a `Future`.
void jez_future_cancel(Array *array) {
  State *state = state_of(array);
  if (state->status != RUNS) return;
  pthread_mutex_lock(lock_of(state));
  if (state->status == RUNS && !state->is_marked) {
    state->is_marked = true;
    if (state->fiber != NULL) {
      state->fiber->is_marked = true;
      wake_waiting(state->fiber);
    }
  }
  pthread_mutex_unlock(lock_of(state));
}

// The compiler's code asks for the mark after this, as after all functions that can wait.
void jez_future_check(void) {}

bool jez_is_cancelled(void) {
  Worker *worker = own->worker;
#ifdef JEZ_CHECK_MEMORY
  // For tests: cancels everything when this is called for the time in JEZ_CANCEL_AT.
  static _Atomic int64_t calls = 0;
  if (worker != NULL && worker->current != &pool.main && pool.cancels_at != 0 && ++calls == pool.cancels_at) {
    pool.cancels_all = true;
    for (int i = 1; i < pool.count; i++) call_worker(&pool.workers[i]);
  }
#endif
  if (worker == NULL) return false;
  if (worker->current->goes_on) {
    worker->current->goes_on = false;
    return false;
  }
  if (!is_cancelled(worker->current)) return false;
  // It stays cancelled when it has left the `using`.
  if (is_called_off(worker->current)) worker->current->is_marked = true;
  return true;
}

// The fiber that calls this, unless nothing can cancel it.
static Fiber *cancelled_fiber(void) {
  Worker *worker = own->worker;
  return worker == NULL || worker->current == &pool.main ? NULL : worker->current;
}

void jez_using_begin(void) {
  Fiber *fiber = cancelled_fiber();
  if (fiber == NULL) return;
  fiber->usings++;
  pool.usings++;
}

// Returns whether it counts. Without other threads, there is nothing that could end the cleanup, but it can start some.
bool jez_using_closes(void) {
  if (own->worker == NULL) return false;
  own->worker->current->cleanups++;
  return true;
}

// The compiler's code asks for the mark after this. A result that is there counts, even if something cancels it now.
void jez_using_end(bool is_finished, bool counts) {
  if (own->worker == NULL) return;
  Fiber *fiber = own->worker->current;
  if (counts) fiber->cleanups--;
  if (is_finished && fiber->held == 0) fiber->goes_on = true;
  if (fiber == &pool.main) return;
  fiber->usings--;
  if (atomic_fetch_sub(&pool.usings, 1) == 1 && pool.cancels_usings) wake_main();
}

// Needs the threads, because they make all waits end in time.
static void begin_limit(Scope *scope, int64_t ends_at) {
  if (pool.workers == NULL) start_workers();
  Fiber *fiber = own->worker->current;
  Limit *limit = malloc(sizeof(Limit));
  if (limit == NULL) out_of_memory();
  *limit = (Limit){fiber->limits, scope, ends_at, 0, fiber->cleanups};
  fiber->limits = limit;
}

static void end_limit(Fiber *fiber) {
  Limit *limit = fiber->limits;
  fiber->limits = limit->outer;
  free(limit);
}

void jez_limit_begin(int64_t seconds, int32_t nanoseconds) { begin_limit(NULL, time_after(seconds, nanoseconds)); }

// Returns whether the work has ended because of this limit. Otherwise, a result that is there counts, and
// without one, an outer limit or something else has ended it. The compiler's code asks for that next.
bool jez_limit_end(bool is_finished) {
  Fiber *fiber = own->worker->current;
  end_limit(fiber);
  if (is_finished && fiber->held == 0) fiber->goes_on = true;
  return !is_finished && !is_cancelled(fiber);
}

static Scope *scope_of(Array *array) { return (Scope *)(array + 1); }

void jez_scope_begin(Array *array) {
  Scope *scope = scope_of(array);
  begin_limit(scope, INT64_MAX);
  // The lock is for a part of an array, as for a `State`.
  pthread_mutex_lock(lock_of((State *)scope));
  scope->fiber = own->worker->current;
  pthread_mutex_unlock(lock_of((State *)scope));
}

// Ends the function of the scope as soon as it waits. Any thread can call this.
void jez_scope_stop(Array *array) {
  Scope *scope = scope_of(array);
  pthread_mutex_lock(lock_of((State *)scope));
  scope->is_over = true;
  if (scope->fiber != NULL) wake_waiting(scope->fiber);
  pthread_mutex_unlock(lock_of((State *)scope));
}

void jez_scope_end(Array *array) {
  Scope *scope = scope_of(array);
  pthread_mutex_lock(lock_of((State *)scope));
  scope->fiber = NULL;
  pthread_mutex_unlock(lock_of((State *)scope));
  end_limit(own->worker->current);
}

// For who waits for a task that has failed: ends what the scope of the task has ended already, also its cleanup.
// A `Future` outside of it is cancelled. The compiler's code asks for that next.
void jez_scope_leave(void) {
  Fiber *fiber = own->worker->current;
  for (Limit *limit = fiber->limits; limit != NULL; limit = limit->outer) {
    if (limit->scope == NULL || !limit->scope->is_over) continue;
    if (fiber->cleanups > limit->cleanups) limit->cleans_until = 1;
    return;
  }
  if (fiber == &pool.main) return;
  fiber->is_marked = true;
  if (fiber->cleanups > 0) fiber->cleans_until = 1;
}

bool jez_future_ended(Array *array) { return state_of(array)->status != RUNS; }

// In nanoseconds, or -1 without a limit.
int64_t jez_limit_left(void) {
  if (own->worker == NULL) return -1;
  int64_t end = deadline_of(own->worker->current);
  if (end == 0) return -1;
  int64_t left = end - clock_steady();
  return left < 0 ? 0 : left;
}

// Between these two, the fiber goes on as if nothing had cancelled it.
void jez_hold_cancel(void) {
  Worker *worker = own->worker;
  if (worker != NULL) worker->current->held++;
}

void jez_release_cancel(void) {
  Worker *worker = own->worker;
  if (worker != NULL && worker->current->held > 0) worker->current->held--;
}

#else

static void block(void (*work)(void *), void *data) { work(data); }
static void maybe_switch(void) {}
static void begin_simulated_run(void) {}

void jez_using_begin(void) {}
bool jez_using_closes(void) { return false; }
void jez_using_end(bool is_finished, bool counts) { (void)is_finished, (void)counts; }
int64_t jez_limit_left(void) { return -1; }

#endif

// Marks a function in which cancelled work ends, see 'Cancelling.scala'.
void jez_border(void) {}

// The lock of a `Shared`, in an array of 'library.jez'. Its data is counted like
// that of one thread, because only the thread that has the lock uses it.

typedef struct {
  Own *_Atomic owner;
#ifdef JEZ_THREADS
  pthread_mutex_t mutex;
#endif
} Lock;

_Static_assert(sizeof(Lock) <= 10 * 8, "'library.jez' has too little room for a lock");

static Lock *lock_in(Array *array) { return (Lock *)(array + 1); }

void jez_lock_make(Array *array) {
#ifdef JEZ_THREADS
  if (pthread_mutex_init(&lock_in(array)->mutex, NULL) != 0) out_of_memory();
#else
  (void)array;
#endif
}

// Returns false if this thread already has the lock.
bool jez_lock_take(Array *array) {
  maybe_switch();
  Lock *lock = lock_in(array);
  Own *mine = own;
  if (atomic_load_explicit(&lock->owner, memory_order_relaxed) == mine) return false;
#ifdef JEZ_THREADS
  pthread_mutex_lock(&lock->mutex);
#endif
  atomic_store_explicit(&lock->owner, mine, memory_order_relaxed);
  mine->locks++;
  return true;
}

void jez_lock_give(Array *array) {
  Lock *lock = lock_in(array);
  Own *mine = own;
  mine->locks--;
  atomic_store_explicit(&lock->owner, NULL, memory_order_relaxed);
#ifdef JEZ_THREADS
  pthread_mutex_unlock(&lock->mutex);
#endif
}

// What a `Channel` needs to know, in an array of 'library.jez', which has the values.

typedef struct {
  int64_t size, first, count;
  bool is_closed;
#ifdef JEZ_THREADS
  pthread_mutex_t mutex;  // for all of this and the values
  Waiting *senders, *receivers;  // the first one has waited longest
#endif
} Channel;

_Static_assert(sizeof(Channel) <= 16 * 8, "'library.jez' has too little room for a channel");

static Channel *channel_in(Array *array) { return (Channel *)(array + 1); }

static bool can_use(Channel *channel, bool sends) {
  return channel->is_closed || (sends ? channel->count < channel->size : channel->count > 0);
}

#ifdef JEZ_THREADS
static void lock_channel(Channel *channel) { pthread_mutex_lock(&channel->mutex); }
static void unlock_channel(Channel *channel) { pthread_mutex_unlock(&channel->mutex); }

// Wakes the fiber that has waited longest. Needs the lock.
static void wake_first(Waiting **list) {
  Waiting *waiting = *list;
  if (waiting == NULL) return;
  // It is on the stack of the fiber, which first needs the lock when it wakes.
  Fiber *fiber = waiting->fiber;
  remove_waiting(list, waiting);
  wake_waiting(fiber);
}

static void add_last(Waiting **list, Waiting *waiting) {
  while (*list != NULL) list = &(*list)->next;
  waiting->next = NULL;
  waiting->is_listed = true;
  *list = waiting;
}
#else
static void lock_channel(Channel *channel) { (void)channel; }
static void unlock_channel(Channel *channel) { (void)channel; }
#endif

void jez_channel_make(Array *array, int32_t size) {
  Channel *channel = channel_in(array);
  channel->size = size;
#ifdef JEZ_THREADS
  if (pthread_mutex_init(&channel->mutex, NULL) != 0) out_of_memory();
#endif
}

// Waits until a value fits in, or until there is one. Another fiber can still be
// faster. Returns false if that will never happen, because everything waits.
bool jez_channel_wait(Array *array, bool sends) {
  Channel *channel = channel_in(array);
  bool is_possible = true;
  lock_channel(channel);
#ifdef JEZ_THREADS
  Worker *worker = own->worker;
  if (worker == NULL) is_possible = can_use(channel, sends);
  else {
    Fiber *fiber = worker->current;
    Waiting **list = sends ? &channel->senders : &channel->receivers;
    Waiting waiting = {fiber, NULL, false};
    while (!can_use(channel, sends) && !is_cancelled(fiber) && !is_stuck(fiber)) {
      if (!waiting.is_listed) add_last(list, &waiting);
      begin_wait(fiber, true);
      unlock_channel(channel);
      wait_for_call(fiber, 0);
      if (fiber->held > 0 && pool.cancels_all) {
        lock_channel(channel);
        remove_waiting(list, &waiting);
        unlock_channel(channel);
        stay_until_end(fiber);
      }
      lock_channel(channel);
    }
    remove_waiting(list, &waiting);
    is_possible = !is_stuck(fiber) || can_use(channel, sends);
    // Something may have woken this one for a value that it doesn't take any more.
    if (is_cancelled(fiber)) {
      if (can_use(channel, sends)) wake_first(list);
    } else if ((fiber != &pool.main || fiber->limits != NULL) && fiber->held == 0) {
      // Being cancelled right now must not lose a call either. So the compiler's
      // code, which asks for that next, only hears of it the next time.
      fiber->goes_on = true;
    }
  }
#else
  is_possible = can_use(channel, sends);
#endif
  unlock_channel(channel);
  return is_possible;
}

// Returns the place for the next value, or of the one to take. After that, only
// this thread can use the channel until it calls `jez_channel_end`. There is no
// place if the result is -1, and there never will be if it is -2.
int32_t jez_channel_begin(Array *array, bool sends) {
  maybe_switch();
  Channel *channel = channel_in(array);
  lock_channel(channel);
  if (sends ? !channel->is_closed && channel->count < channel->size : channel->count > 0) {
    // Starting again at 0 needs less memory.
    if (channel->count == 0) channel->first = 0;
    return (int32_t)(sends ? (channel->first + channel->count) % channel->size : channel->first);
  }
  int32_t result = channel->is_closed ? -2 : -1;
  unlock_channel(channel);
  return result;
}

void jez_channel_end(Array *array, bool sends) {
  Channel *channel = channel_in(array);
  if (sends) channel->count++;
  else {
    channel->first = (channel->first + 1) % channel->size;
    channel->count--;
  }
#ifdef JEZ_THREADS
  wake_first(sends ? &channel->receivers : &channel->senders);
#endif
  unlock_channel(channel);
}

void jez_channel_close(Array *array) {
  Channel *channel = channel_in(array);
  lock_channel(channel);
  channel->is_closed = true;
#ifdef JEZ_THREADS
  while (channel->senders != NULL) wake_first(&channel->senders);
  while (channel->receivers != NULL) wake_first(&channel->receivers);
#endif
  unlock_channel(channel);
}

// For parallel collections and datasets

int64_t jez_parallel_clock(void) {
#ifdef JEZ_THREADS
  if (IS_SIMULATED) return clock_steady();
#endif
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

int32_t jez_parallel_threads(void) {
#ifdef JEZ_THREADS
  // With a lock, this thread must not wait for others, because they could need it.
  if (own->locks > 0) return 1;
  return pool.workers != NULL ? pool.count - 1 : count_workers();
#else
  return 1;
#endif
}

// How many parts have been given out before, and how many have ended.
int32_t jez_parallel_next(Array *counts) { return (int32_t)atomic_fetch_add(&((_Atomic int64_t *)(counts + 1))[0], 1); }
int32_t jez_parallel_end(Array *counts) { return (int32_t)atomic_fetch_add(&((_Atomic int64_t *)(counts + 1))[1], 1) + 1; }

#ifdef JEZ_THREADS
void jez_parallel_start(void *task, Array *state) { jez_future_start(task, state); }

// Like `jez_future_check`.
void jez_parallel_check(void) {}

// Waits until all parts have ended. After `main`, the ones that take parts are
// cancelled, and if they `can_wait`, that can be in the middle of a part.
int32_t jez_parallel_wait(Array *array, bool can_wait) {
  State *state = state_of(array);
  Fiber *fiber = own->worker->current;
  while (state->status == RUNS && !is_cancelled(fiber) && !is_stuck(fiber)) {
    if (can_wait) stay_until_end(fiber);
    wait_for_status(state, 0);
  }
  return status_for(fiber, state);
}
#else
// With one thread, parallel collections and datasets do everything themselves.
void jez_parallel_start(void *task, Array *state) {
  (void)task, (void)state;
  abort();
}
void jez_parallel_check(void) {}
int32_t jez_parallel_wait(Array *array, bool can_wait) {
  (void)array, (void)can_wait;
  return 1;
}

// A type can have room for a `Future` in a program that never starts one.
void jez_future_cancel(Array *array) { (void)array; }

// The same goes for something that others could wait for, such as a `Topic`. Only this thread
// could finish it, so whoever waits without a limit is stuck.
void jez_future_finish(Array *array) { *(int64_t *)(array + 1) = 1; }

int32_t jez_future_wait(Array *array, int64_t seconds, int32_t nanoseconds) {
  if (*(int64_t *)(array + 1) == 1) return 1;
  return wait_alone(seconds, nanoseconds);
}
#endif

// Whether only one place refers to this. Then whoever else had it is gone.
bool jez_is_alone(const Array *array) {
#ifdef JEZ_THREADS
  int32_t references = __atomic_load_n(&array->references, __ATOMIC_ACQUIRE);
#else
  int32_t references = array->references;
#endif
  return references == 1 || references == -1;
}

// The same for an element of an array, which takes no reference of its own to look at it.
bool jez_is_alone_at(const Array *all, int32_t index) { return jez_is_alone(((Array *const *)(all + 1))[index]); }
