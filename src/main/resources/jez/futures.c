// Runs the work of 'Future's. Only programs with JEZ_THREADS have this.
//
// Each `Future` that has started is a fiber: a lightweight thread with a stack
// of its own. Workers, one thread per processor core, run the fibers. When a
// fiber has to wait, its worker saves where it is and goes on with another one.
// A fiber stays on the worker that started it, so code can keep the address of
// the thread's data. Work that no worker has started yet can go to any of them.
//
// `main` runs on the first thread of the program, which runs nothing else. So
// `main` goes on as soon as what it waits for is there.

#ifdef JEZ_THREADS

#include <errno.h>
#include <sys/mman.h>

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

// Lies at the upper end of its own stack.
struct Fiber {
  void *position;  // of the stack, while it doesn't run
  Worker *worker;
  Fiber *next;  // in a list
  char *stack;
  void *task;
  int64_t wakes_at;
#ifdef JEZ_FINDS_RACES
  void *race_fiber;
#endif
};

struct Worker {
  pthread_mutex_t lock;  // for the fields up to `is_called`
  pthread_cond_t changed;
  void **tasks;  // a ring of work that hasn't started
  int64_t capacity, first;
  _Atomic int64_t count;
  Fiber *ready, *last_ready;  // fibers that can go on
  bool is_called;             // there is new work somewhere

  // Only for the thread itself.
  Fiber *current;
  Fiber *finished;
  void *position;  // of the thread's own stack, while a fiber runs
  Fiber *unused;   // stacks of finished fibers
  int unused_count;
  Fiber **sleeping;  // a heap, with the one that wakes first at 0
  int64_t sleeping_count, sleeping_capacity;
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
  _Atomic int64_t unfinished;  // tasks
  pthread_mutex_t idle_lock;
  Worker *idle;
  _Atomic int idle_count;
  _Atomic bool ends;
  pthread_mutex_t end_lock;
  bool main_waits;
  Fiber main;
} pool = {.idle_lock = PTHREAD_MUTEX_INITIALIZER, .end_lock = PTHREAD_MUTEX_INITIALIZER};

static int64_t clock_steady(void) {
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

static void run_fiber(void) {
  Worker *worker = own->worker;
  jez_run_task(worker->current->task);
  end_fiber(worker);
  abort();
}

static void protect_end(char *stack) {
  size_t page = (size_t)sysconf(_SC_PAGESIZE);
#ifdef __linux__
  // New systems can do this without counting it as another area, of which a program can only have 65,530.
  if (madvise(stack, page, 102) == 0) return;
#endif
  if (mprotect(stack, page, PROT_NONE) != 0) jez_stop("too many Futures wait at the same time", 38);
}

static Fiber *new_fiber(Worker *worker, void *task) {
  Fiber *fiber = worker->unused;
  char *stack;
  if (fiber != NULL) {
    worker->unused = fiber->next;
    worker->unused_count--;
    stack = fiber->stack;
  } else {
    stack = mmap(NULL, STACK_BYTES, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON | MAP_NORESERVE, -1, 0);
    if (stack == MAP_FAILED) jez_stop("too many Futures wait at the same time", 38);
    protect_end(stack);
    fiber = (Fiber *)(stack + STACK_BYTES - (sizeof(Fiber) + 15) / 16 * 16);
  }
  void **saved = (void **)((char *)fiber - SAVED_BYTES);
  memset(saved, 0, SAVED_BYTES);
  saved[SAVED_RETURN] = (void *)run_fiber;
  *fiber = (Fiber){.position = saved, .worker = worker, .stack = stack, .task = task};
#ifdef JEZ_FINDS_RACES
  fiber->race_fiber = __tsan_create_fiber(0);
#endif
  return fiber;
}

static void reuse_stack(Worker *worker, Fiber *fiber) {
#ifdef JEZ_FINDS_RACES
  __tsan_destroy_fiber(fiber->race_fiber);
#endif
  if (worker->unused_count == 64) {
    munmap(fiber->stack, STACK_BYTES);
    return;
  }
  fiber->next = worker->unused;
  worker->unused = fiber;
  worker->unused_count++;
}

// Lets a fiber run until it waits or ends.
static void run(Worker *worker, Fiber *fiber) {
  worker->current = fiber;
#ifdef JEZ_FINDS_RACES
  __tsan_switch_to_fiber(fiber->race_fiber, 0);
#endif
  jez_switch(&worker->position, fiber->position);
  worker->current = NULL;
  if (worker->finished != NULL) {
    reuse_stack(worker, worker->finished);
    worker->finished = NULL;
  }
}

static void leave_fiber(Worker *worker, Fiber *fiber) {
#ifdef JEZ_FINDS_RACES
  __tsan_switch_to_fiber(worker->race_fiber, 0);
#endif
  jez_switch(&fiber->position, worker->position);
}

// Waiting

static Fiber *pop_ready(Worker *worker) {
  Fiber *fiber = worker->ready;
  if (fiber != NULL) worker->ready = fiber->next;
  return fiber;
}

// Lets a fiber that waits go on. Any thread can call this, also before the fiber has left its stack.
static void wake(Fiber *fiber) {
  Worker *worker = fiber->worker;
  fiber->next = NULL;
  pthread_mutex_lock(&worker->lock);
  if (worker->ready == NULL) worker->ready = fiber;
  else worker->last_ready->next = fiber;
  worker->last_ready = fiber;
  pthread_cond_signal(&worker->changed);
  pthread_mutex_unlock(&worker->lock);
}

// Waits until something calls `wake` for this fiber.
static void wait_for_wake(Worker *worker) {
  Fiber *fiber = worker->current;
  if (fiber == &pool.main) {
    pthread_mutex_lock(&worker->lock);
    while (pop_ready(worker) == NULL) pthread_cond_wait(&worker->changed, &worker->lock);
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
  leave_fiber(worker, fiber);
  if (was_capturing) {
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
}

static void add_sleeping(Worker *worker, Fiber *fiber) {
  if (worker->sleeping_count == worker->sleeping_capacity) {
    worker->sleeping_capacity = worker->sleeping_capacity * 2 + 16;
    worker->sleeping = realloc(worker->sleeping, (size_t)worker->sleeping_capacity * sizeof(Fiber *));
    if (worker->sleeping == NULL) out_of_memory();
  }
  int64_t i = worker->sleeping_count++;
  worker->sleeping[i] = fiber;
  for (; i > 0 && worker->sleeping[(i - 1) / 2]->wakes_at > worker->sleeping[i]->wakes_at; i = (i - 1) / 2)
    swap_sleeping(worker, i, (i - 1) / 2);
}

static Fiber *pop_sleeping(Worker *worker) {
  Fiber *first = worker->sleeping[0];
  worker->sleeping[0] = worker->sleeping[--worker->sleeping_count];
  for (int64_t i = 0;;) {
    int64_t next = i * 2 + 1;
    if (next >= worker->sleeping_count) break;
    if (next + 1 < worker->sleeping_count && worker->sleeping[next + 1]->wakes_at < worker->sleeping[next]->wakes_at) next++;
    if (worker->sleeping[i]->wakes_at <= worker->sleeping[next]->wakes_at) break;
    swap_sleeping(worker, i, next);
    i = next;
  }
  return first;
}

// Returns whether a fiber has slept. Otherwise, the whole thread has to.
static bool sleep_in_fiber(int64_t seconds, int32_t nanoseconds) {
  Worker *worker = own->worker;
  if (worker == NULL || worker->current == &pool.main) return false;
  Fiber *fiber = worker->current;
  int64_t now = clock_steady();
  // 292 years at most.
  fiber->wakes_at = seconds > (INT64_MAX - now) / 1000000000 - 1 ? INT64_MAX : now + seconds * 1000000000 + nanoseconds;
  add_sleeping(worker, fiber);
  wait_for_wake(worker);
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
    wake(fiber);
    pthread_mutex_lock(&helpers.lock);
  }
  return unused;
}

// Calls a function that can take long and doesn't use the thread's data.
static void block(void (*work)(void *), void *data) {
  Worker *worker = own->worker;
  if (worker == NULL || worker->current == &pool.main) {
    work(data);
    return;
  }
  Job job = {work, data, worker->current, NULL};
  pthread_mutex_lock(&helpers.lock);
  if (helpers.first == NULL) helpers.first = &job;
  else helpers.last->next = &job;
  helpers.last = &job;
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
  wait_for_wake(worker);
}

// Workers

static void *pop_task(Worker *worker, bool newest) {
  void *task = NULL;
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
static void *steal(Worker *worker) {
  int self = (int)(worker - pool.workers);
  for (int i = 1; i < pool.count; i++) {
    Worker *other = &pool.workers[(self + i) % pool.count];
    if (other->count == 0) continue;
    void *task = pop_task(other, false);
    if (task != NULL) return task;
  }
  return NULL;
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
  pthread_cond_signal(&worker->changed);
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

static void wait_until(Worker *worker, int64_t time) {
  int64_t left = time - clock_steady();
  if (left <= 0) return;
  // A day at most, because some systems reject long times.
  if (left > 86400000000000) left = 86400000000000;
#ifdef __APPLE__
  struct timespec rest = {left / 1000000000, left % 1000000000};
  pthread_cond_timedwait_relative_np(&worker->changed, &worker->lock, &rest);
#else
  int64_t end = clock_steady() + left;
  struct timespec until = {end / 1000000000, end % 1000000000};
  pthread_cond_timedwait(&worker->changed, &worker->lock, &until);
#endif
}

static void *work(void *data) {
  Worker *worker = data;
  jez_enter_thread();
  own->worker = worker;
#ifdef JEZ_FINDS_RACES
  worker->race_fiber = __tsan_get_current_fiber();
#endif
  for (;;) {
    if (worker->sleeping_count > 0) {
      int64_t now = clock_steady();
      while (worker->sleeping_count > 0 && worker->sleeping[0]->wakes_at <= now) wake(pop_sleeping(worker));
    }
    pthread_mutex_lock(&worker->lock);
    Fiber *ready = pop_ready(worker);
    pthread_mutex_unlock(&worker->lock);
    if (ready != NULL) {
      run(worker, ready);
      continue;
    }
    void *task = pop_task(worker, true);
    if (task == NULL) task = steal(worker);
    // Work often comes in short intervals, and sleeping takes longer than looking again.
    for (int i = 0; task == NULL && i < 50 && worker->sleeping_count == 0; i++) {
      sched_yield();
      task = steal(worker);
    }
    if (task == NULL) {
      set_idle(worker, true);
      task = steal(worker);
      if (task == NULL) {
        pthread_mutex_lock(&worker->lock);
        if (worker->ready == NULL && !worker->is_called && !pool.ends) {
          if (worker->sleeping_count > 0) wait_until(worker, worker->sleeping[0]->wakes_at);
          else pthread_cond_wait(&worker->changed, &worker->lock);
        }
        worker->is_called = false;
        pthread_mutex_unlock(&worker->lock);
      }
      set_idle(worker, false);
      if (task == NULL) {
        if (pool.ends) break;
        continue;
      }
    }
    run(worker, new_fiber(worker, task));
  }
  while (worker->unused != NULL) {
    Fiber *fiber = worker->unused;
    worker->unused = fiber->next;
    munmap(fiber->stack, STACK_BYTES);
  }
  jez_leave_thread();
  return NULL;
}

// `JEZ_WORKERS` is for tests.
static void start_workers(void) {
  const char *chosen = getenv("JEZ_WORKERS");
  long cores = chosen != NULL ? atol(chosen) : sysconf(_SC_NPROCESSORS_ONLN);
  pool.count = 1 + (cores < 1 ? 1 : cores > 1024 ? 1024 : (int)cores);
  pool.workers = calloc((size_t)pool.count, sizeof(Worker));
  if (pool.workers == NULL) out_of_memory();
  pthread_condattr_t attributes;
  pthread_condattr_init(&attributes);
#ifndef __APPLE__
  pthread_condattr_setclock(&attributes, CLOCK_MONOTONIC);
#endif
  for (int i = 0; i < pool.count; i++) {
    pthread_mutex_init(&pool.workers[i].lock, NULL);
    pthread_cond_init(&pool.workers[i].changed, &attributes);
  }
  pthread_condattr_destroy(&attributes);
  pool.main.worker = &pool.workers[0];
  pool.workers[0].current = &pool.main;
  own->worker = &pool.workers[0];
  for (int i = 1; i < pool.count; i++)
    if (pthread_create(&pool.workers[i].thread, NULL, work, &pool.workers[i]) != 0) jez_stop("the system has no more threads", 30);
}

static void end_fiber(Worker *worker) {
  if (atomic_fetch_sub(&pool.unfinished, 1) == 1) {
    pthread_mutex_lock(&pool.end_lock);
    if (pool.main_waits) {
      pool.main_waits = false;
      wake(&pool.main);
    }
    pthread_mutex_unlock(&pool.end_lock);
  }
  worker->finished = worker->current;
  leave_fiber(worker, worker->current);
}

// Waits for all work, and then ends the threads.
static void end_workers(void) {
  pthread_mutex_lock(&pool.end_lock);
  pool.main_waits = pool.unfinished > 0;
  bool has_to_wait = pool.main_waits;
  pthread_mutex_unlock(&pool.end_lock);
  if (has_to_wait) wait_for_wake(&pool.workers[0]);
  pool.ends = true;
  for (int i = 1; i < pool.count; i++) call_worker(&pool.workers[i]);
  for (int i = 1; i < pool.count; i++) {
    pthread_join(pool.workers[i].thread, NULL);
    free(pool.workers[i].sleeping);
    free(pool.workers[i].tasks);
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

// What 'library.jez' calls. The state of a `Future` is the first number of an
// array: 0 at first, 1 when the result is there, and otherwise the address of a
// list of the fibers that wait for it.

typedef struct Waiting {
  Fiber *fiber;
  struct Waiting *next;
} Waiting;

static _Atomic uintptr_t *state_of(Array *array) { return (_Atomic uintptr_t *)(array + 1); }

// Takes over the task.
void jez_future_start(void *task) {
  if (pool.workers == NULL) start_workers();
  pool.unfinished++;
  Worker *worker = own->worker;
  pthread_mutex_lock(&worker->lock);
  if (worker->count == worker->capacity) {
    int64_t capacity = worker->capacity == 0 ? 64 : worker->capacity * 2;
    void **tasks = malloc((size_t)capacity * sizeof(void *));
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
  call_idle();
}

void jez_future_wait(Array *array) {
  _Atomic uintptr_t *state = state_of(array);
  uintptr_t seen = atomic_load_explicit(state, memory_order_acquire);
  if (seen == 1) return;
  Worker *worker = own->worker;
  Waiting waiting = {.fiber = worker->current};
  do {
    if (seen == 1) return;
    waiting.next = (Waiting *)seen;
  } while (!atomic_compare_exchange_weak(state, &seen, (uintptr_t)&waiting));
  wait_for_wake(worker);
}

void jez_future_finish(Array *array) {
  Waiting *waiting = (Waiting *)atomic_exchange(state_of(array), 1);
  while (waiting != NULL) {
    // It is on the stack of the fiber, which can go on as soon as it wakes.
    Waiting *next = waiting->next;
    wake(waiting->fiber);
    waiting = next;
  }
}

#else

static void block(void (*work)(void *), void *data) { work(data); }

#endif
