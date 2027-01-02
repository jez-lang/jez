// The part of every jez program that is written in C. The compiler links it in.

#ifdef __APPLE__
#include <malloc/malloc.h>
#include <sys/random.h>
#else
#include <malloc.h>
#endif

#ifndef JEZ_THREADS
Own jez_own;
#elif !defined JEZ_OWN_SLOT
_Thread_local Own jez_own;
#ifdef JEZ_MOVES_WORK
int32_t jez_own_moves;  // never changes, see `own` in 'jez.h'
#endif
#else
static pthread_key_t own_key;
int64_t jez_own_offset;

// Runs before everything else that uses this file.
__attribute__((constructor(101))) static void prepare_first_thread(void) {
  static Own first;
  if (pthread_key_create(&own_key, NULL) != 0 || pthread_setspecific(own_key, &first) != 0) abort();
  jez_own_offset = (int64_t)own_key * 8;
  if (own != &first) abort();
}
#endif

// Where the functions below write to: the standard output, or the text that is
// being put together between `jez_begin_text` and `jez_end_text`. A value can
// put together texts while it is written into another one, so `captured` can hold
// several unfinished texts, each after the start of the one around it.

void put(const char *text, size_t length) {
  Own *mine = own;
  if (!mine->is_capturing) {
    fwrite(text, 1, length, stdout);
    return;
  }
  if (mine->captured_capacity - mine->captured_length < length) {
    mine->captured_capacity = (mine->captured_length + length) * 2;
    mine->captured = realloc(mine->captured, mine->captured_capacity);
    if (mine->captured == NULL) out_of_memory();
  }
  memcpy(mine->captured + mine->captured_length, text, length);
  mine->captured_length += length;
}

void put_text(const char *text) { put(text, strlen(text)); }

void put_char(char c) { put(&c, 1); }

void jez_write_text(const char *text, int64_t length) { put(text, (size_t)length); }

void jez_write_bool(bool value) { put_text(value ? "true" : "false"); }

static void put_whole(uint64_t rest, bool is_negative) {
  char buffer[20];
  char *start = buffer + sizeof buffer;
  do {
    *--start = (char)('0' + rest % 10);
    rest /= 10;
  } while (rest != 0);
  if (is_negative) *--start = '-';
  put(start, (size_t)(buffer + sizeof buffer - start));
}

// Negating as unsigned also works for the smallest number.
void jez_write_int64(int64_t value) { put_whole(value < 0 ? -(uint64_t)value : (uint64_t)value, value < 0); }
void jez_write_uint64(int64_t value) { put_whole((uint64_t)value, false); }

// Gives an object in a program of `jez repl` the same number as in the one before.
static int64_t (*identity_of)(const void *) = NULL;

// Writes a hash of an object's address. Objects start at a multiple of 16, and
// each step can be undone, so two objects within 64 GB never get the same hash.
void jez_write_identity(const void *data) {
  uintptr_t address = identity_of != NULL ? (uintptr_t)identity_of(data) : (uintptr_t)data;
  uint32_t hash = (uint32_t)(address >> 4);
  hash = (hash ^ hash >> 16) * 0x45d9f3bu;
  hash = (hash ^ hash >> 16) * 0x45d9f3bu;
  char text[9];
  snprintf(text, sizeof text, "%08x", hash ^ hash >> 16);
  put(text, 8);
}

void jez_write_float64(double value) {
  char text[26];
  int length = decimal_to_text(value, text);
  put(text, (size_t)length);
}

void jez_write_float32(float value) {
  char text[26];
  int length = single_to_text(value, text);
  put(text, (size_t)length);
}

// Numbers with 16 bits. The processor converts them, except in the first x86-64 processors.
static inline uint32_t bits_of_single(float value) {
  uint32_t bits;
  memcpy(&bits, &value, sizeof bits);
  return bits;
}

static inline float single_of_bits(uint32_t bits) {
  float value;
  memcpy(&value, &bits, sizeof value);
  return value;
}

static inline float half_to_single(uint16_t half) {
  // The factor corrects the exponent, also for numbers that have none of their own.
  uint32_t bits = bits_of_single(single_of_bits((half & 0x7fffu) << 13) * 0x1p112f);
  uint32_t special = (half & 0x7c00u) == 0x7c00u ? 0x7f800000u : 0;
  return single_of_bits(bits | special | (half & 0x8000u) << 16);
}

// Gives the closest number, and the even one of two that are equally close.
static inline uint16_t single_to_half(float value) {
  uint32_t bits = bits_of_single(value), size = bits & 0x7fffffffu;
  uint32_t normal = size - (112u << 23), rounded = (normal + 0xfffu + (normal >> 13 & 1)) >> 13;
  uint32_t tiny = bits_of_single(single_of_bits(size) + 0.5f) - 0x3f000000u;
  uint32_t special = size > 0x7f800000u ? 0x7e00u : 0x7c00u;
  uint32_t result = size >= 0x47800000u ? special : size < 0x38800000u ? tiny : rounded;
  return (uint16_t)(result | (bits >> 16 & 0x8000u));
}

#if defined(__x86_64__)
// Clang calls these for the first x86-64 processors. Older systems don't have them.
__attribute__((weak)) float __extendhfsf2(_Float16 value) {
  uint16_t bits;
  memcpy(&bits, &value, sizeof bits);
  return half_to_single(bits);
}

__attribute__((weak)) _Float16 __truncsfhf2(float value) {
  uint16_t bits = single_to_half(value);
  _Float16 result;
  memcpy(&result, &bits, sizeof result);
  return result;
}

__attribute__((weak)) _Float16 __truncdfhf2(double value) {
  // Rounding twice is only right if the last bit tells that something was cut off.
  float single = (float)value;
  if ((double)single != value && value == value && value - value == 0) {
    uint32_t bits = bits_of_single(single);
    if (fabs((double)single) > fabs(value)) bits--;
    single = single_of_bits(bits | 1);
  }
  return __truncsfhf2(single);
}
#endif

// Writes the fewest digits that give the same number with 16 bits.
void jez_write_float16(float value) {
  uint16_t half = single_to_half(value);
  if (value - value == 0) {
    for (int digits = 0; digits < 5; digits++) {
      char text[24];
      snprintf(text, sizeof text, "%.*e", digits, (double)value);
      float shorter = strtof(text, NULL);
      if (single_to_half(shorter) != half) continue;
      value = shorter;
      break;
    }
  }
  jez_write_float32(value);
}

// Only one thread can stop the program. Others that try it wait until it has ended.
static void begin_to_stop(void) {
  static pthread_mutex_t stopping = PTHREAD_MUTEX_INITIALIZER;
  pthread_mutex_lock(&stopping);
}

// A debugger waits for this function, once the reason has been printed.
__attribute__((noinline)) _Noreturn void jez_stopped(void) { exit(1); }

_Noreturn void jez_stop(const char *message, int64_t length) {
  begin_to_stop();
  fflush(stdout);
  fwrite(message, 1, (size_t)length, stderr);
  fputc('\n', stderr);
  jez_stopped();
}

_Noreturn void jez_stop_at_index(const char *message, int64_t length, int32_t index, int32_t size) {
  begin_to_stop();
  fflush(stdout);
  fwrite(message, 1, (size_t)length, stderr);
  fprintf(stderr, "there is no element %d, because the size is %d\n", index, size);
  jez_stopped();
}

void out_of_memory(void) { jez_stop("out of memory", 13); }

// Memory for objects that are too large for a size class, and for all objects
// in a program that is compiled with JEZ_CHECK_MEMORY. Such a program never
// reuses memory, overwrites what it frees, and reports what it did not free.
// It stops at 4 GB, so that a mistake doesn't take all the memory of the computer.
// With clang's AddressSanitizer, it does give memory back, because that finds
// everything that reads it later. On Linux, it would also report it as lost.

#if defined __has_feature
#if __has_feature(address_sanitizer)
#define JEZ_FINDS_LATE_READS
#endif
#endif

#ifdef JEZ_CHECK_MEMORY
static _Atomic int64_t live_objects = 0;
static _Atomic int64_t allocated_bytes = 0;

// The compiler's code: calls `use` with each reference in an object, and the index of its field.
typedef void Visit(void *data, void (*use)(int32_t field, void *data));

static void show_circles(void);
static Visit *visit = NULL;
static const char *shown_cases;

// Called at the end of the program, when only what refers to itself can be left.
void jez_look_for_circles(const char *names, Visit *visits) {
  shown_cases = names;
  visit = visits;
}

__attribute__((destructor)) static void report_live_objects(void) {
  if (live_objects == 0) return;
  fprintf(stderr, "%lld objects not freed\n", (long long)live_objects);
  if (visit != NULL) show_circles();
}

// All objects that were ever made. Their memory isn't used again, so it still tells which of them are left.
static pthread_mutex_t made_lock = PTHREAD_MUTEX_INITIALIZER;
static void **made = NULL;
static int64_t made_count = 0, made_room = 0;

static void remember(void *data) {
#ifndef JEZ_FINDS_LATE_READS
  pthread_mutex_lock(&made_lock);
  if (made_count == made_room) {
    made_room = made_room == 0 ? 1024 : made_room * 2;
    made = realloc(made, (size_t)made_room * sizeof *made);
    if (made == NULL) out_of_memory();
  }
  made[made_count++] = data;
  pthread_mutex_unlock(&made_lock);
#else
  (void)data;
#endif
}
#endif

void *jez_allocate(int64_t size) {
#ifdef JEZ_CHECK_MEMORY
  if ((allocated_bytes += size) > 4ll << 30) jez_stop("this test needs more than 4 GB of memory", 40);
#endif
  void *data = malloc((size_t)size);
  if (data == NULL) out_of_memory();
#ifdef JEZ_CHECK_MEMORY
  live_objects++;
  remember(data);
#endif
  return data;
}

void jez_release(void *data) {
#ifdef JEZ_CHECK_MEMORY
  live_objects--;
#endif
#if defined JEZ_CHECK_MEMORY && !defined JEZ_FINDS_LATE_READS
  memset(data, 0xDD, 16);  // no object is smaller
#else
  free(data);
#endif
}

// Memory for small objects. Class n is for objects of up to n * 16 bytes. The
// compiler's code takes objects from the thread's `free_lists` and puts them back.
//
// The last object that was freed is the next one to be used, because it is still in
// the cache. But if a program frees a lot, for example a large tree, then such a list
// goes back and forth through all of the memory, and so would the data that is made
// next: going through a list was 30 times slower then. So a thread counts what it
// frees, and sets a long list aside. In programs with threads, only the first object in
// every 16 KB counts, which its address tells. What it had set aside before goes back
// to the blocks of 64 KB where the objects are. Later, the objects of one block are
// handed out together, in the order of their addresses. A thread that frees and
// creates objects in turn gets its own list back each time, and needs no block.
//
// The blocks belong to all threads. An object can be freed by another thread than the
// one that created it. If the objects always go the same way, one thread would
// otherwise get more and more free memory, and the other one always need new.
// Objects that several threads used at once are collected in `returned` first.

#define BLOCK_SIZE ((uintptr_t)1 << 16)
#define CHUNK_SIZE ((uintptr_t)1 << 20)

#ifdef JEZ_THREADS
#define SHARED _Atomic
#else
#define SHARED
#endif

// Memory for objects of one size class. A chunk starts with these, one for each of its blocks.
typedef struct Block {
  void *SHARED free;
  struct Block *next;  // while the block waits for its objects to be used again
} Block;

// The blocks with free objects for each size class, the first of which waits for the longest time.
static struct {
  Block *SHARED first;
  Block *last;
} waiting_blocks[17];

#ifdef JEZ_THREADS
static pthread_mutex_t blocks_lock = PTHREAD_MUTEX_INITIALIZER;
static void lock_blocks(void) { pthread_mutex_lock(&blocks_lock); }
static void unlock_blocks(void) { pthread_mutex_unlock(&blocks_lock); }
#else
static void lock_blocks(void) {}
static void unlock_blocks(void) {}
#endif

static inline uintptr_t block_start(const void *data) { return (uintptr_t)data & ~(BLOCK_SIZE - 1); }

// Gives a list of objects back to the blocks where they are.
static void give_back(void *list, int64_t size_class) {
  while (list != NULL) {
    // Neighbors in the list are often in the same block.
    uintptr_t start = block_start(list), chunk = start & ~(CHUNK_SIZE - 1);
    void *first = list, *last = list;
    while ((list = *(void **)last) != NULL && block_start(list) == start) last = list;
    Block *block = (Block *)chunk + (start - chunk) / BLOCK_SIZE;
#ifdef JEZ_THREADS
    void *before = atomic_load_explicit(&block->free, memory_order_relaxed);
    do *(void **)last = before;
    while (!atomic_compare_exchange_weak_explicit(&block->free, &before, first, memory_order_release, memory_order_relaxed));
#else
    void *before = block->free;
    *(void **)last = before;
    block->free = first;
#endif
    if (before != NULL) continue;
    lock_blocks();
    block->next = NULL;
    if (waiting_blocks[size_class].first == NULL) waiting_blocks[size_class].first = block;
    else waiting_blocks[size_class].last->next = block;
    waiting_blocks[size_class].last = block;
    unlock_blocks();
  }
}

// Returns the free objects of a block as a list, in the order of their addresses, or NULL.
static void *take_block(int64_t size_class) {
  if (waiting_blocks[size_class].first == NULL) return NULL;
  lock_blocks();
  Block *block = waiting_blocks[size_class].first;
  if (block != NULL) waiting_blocks[size_class].first = block->next;
  unlock_blocks();
  if (block == NULL) return NULL;
#ifdef JEZ_THREADS
  void *list = atomic_exchange_explicit(&block->free, NULL, memory_order_acquire);
#else
  void *list = block->free;
  block->free = NULL;
#endif
  // One bit for each place where an object can start.
  uint64_t places[BLOCK_SIZE / 16 / 64] = {0};
  uintptr_t start = block_start(list);
  for (void *object = list; object != NULL; object = *(void **)object) {
    uintptr_t place = ((uintptr_t)object - start) / 16;
    places[place / 64] |= 1ull << (place % 64);
  }
  void *first = NULL, **end = &first;
  for (uintptr_t i = 0; i < BLOCK_SIZE / 16 / 64; i++) {
    for (uint64_t rest = places[i]; rest != 0; rest &= rest - 1) {
      void **object = (void **)(start + (i * 64 + (uintptr_t)__builtin_ctzll(rest)) * 16);
      *end = object;
      end = object;
    }
  }
  *end = NULL;
  return first;
}

void jez_set_aside(int64_t size_class) {
  Own *mine = own;
  void *before = mine->set_aside[size_class];
  mine->set_aside[size_class] = mine->free_lists[size_class];
  mine->free_lists[size_class] = NULL;
  mine->freed[size_class] = 0;
  give_back(before, size_class);
}

#ifdef JEZ_THREADS
// Called for the first object in every 16 KB, which stands for all of them.
void jez_count_freed(int64_t size_class) {
  if (++own->freed[size_class] >= 64) jez_set_aside(size_class);
}
#endif

// Whether a list goes back and forth through the memory. The start of the list is
// enough to know, and is still in the cache.
static bool is_scattered(void **list) {
  int far = 0;
  for (int i = 0; i < 64; i++) {
    void **next = list == NULL ? NULL : *list;
    if (next == NULL) return false;
    uintptr_t distance = next > list ? (uintptr_t)next - (uintptr_t)list : (uintptr_t)list - (uintptr_t)next;
    if (distance > 128) far++;
    list = next;
  }
  return far >= 4;
}

// The compiler's code calls this each time it has freed 4096 objects at once. It doesn't
// count the others one by one, because that would make programs up to 20% slower.
// Lists in a good order stay, because their objects are still in the cache. Returns its
// argument, so that the caller needn't keep it.
void *jez_sort_freed(void *rest) {
  for (int64_t size_class = 1; size_class <= 16; size_class++)
    if (is_scattered(own->free_lists[size_class])) jez_set_aside(size_class);
  return rest;
}

#ifdef JEZ_THREADS
void jez_return(void *data, int64_t size_class) {
  Own *mine = own;
  *(void **)data = mine->returned[size_class];
  mine->returned[size_class] = data;
  if (++mine->returned_count[size_class] < 4096 / (size_class * 16)) return;
  mine->returned[size_class] = NULL;
  mine->returned_count[size_class] = 0;
  give_back(data, size_class);
}
#endif

// Returns a list of objects that were used before, or NULL.
static void *take_returned(int64_t size_class) {
  Own *mine = own;
  void *list = mine->set_aside[size_class];
  if (list != NULL) {
    mine->set_aside[size_class] = NULL;
    return list;
  }
#ifdef JEZ_THREADS
  list = mine->returned[size_class];
  if (list != NULL) {
    mine->returned[size_class] = NULL;
    mine->returned_count[size_class] = 0;
    return list;
  }
#endif
  return take_block(size_class);
}

// Called when a list is empty. Returns one object and adds some more to the
// list, but not too many, because that would touch memory before it is needed.
void *jez_refill(int64_t size_class) {
  Own *mine = own;
  void **list = take_returned(size_class);
  if (list != NULL) {
    mine->free_lists[size_class] = *list;
    return list;
  }
  size_t size = (size_t)size_class * 16;
  size_t wanted = 4096 / size * size;
  if (mine->block_left[size_class] < wanted) {
    size_t used = 0;
    if (mine->chunk_left == 0) {
      mine->chunk_left = CHUNK_SIZE;
#ifdef _WIN32
      mine->chunk = _aligned_malloc(CHUNK_SIZE, CHUNK_SIZE);
#else
      mine->chunk = aligned_alloc(CHUNK_SIZE, CHUNK_SIZE);
#endif
      if (mine->chunk == NULL) out_of_memory();
      used = CHUNK_SIZE / BLOCK_SIZE * sizeof(Block);
      memset(mine->chunk, 0, used);
    }
    mine->block[size_class] = mine->chunk + used;
    mine->block_left[size_class] = BLOCK_SIZE - used;
    mine->chunk += BLOCK_SIZE;
    mine->chunk_left -= BLOCK_SIZE;
  }
  char *first = mine->block[size_class], *end = first + wanted;
  mine->block[size_class] = end;
  mine->block_left[size_class] -= wanted;
  for (char *object = first + size; object < end; object += size)
    *(void **)object = object + size < end ? object + size : NULL;
  mine->free_lists[size_class] = first + size;
  return first;
}

// A stack of objects that nothing refers to any more, but that are not freed
// yet. The compiler's code pushes and pops them.
void jez_grow_dead(void) {
  Own *mine = own;
  size_t used = (size_t)(mine->dead_top - mine->dead_start);
  size_t capacity = used == 0 ? 256 : used * 2;
  mine->dead_start = realloc(mine->dead_start, capacity * sizeof *mine->dead_start);
  if (mine->dead_start == NULL) out_of_memory();
  mine->dead_top = mine->dead_start + used;
  mine->dead_end = mine->dead_start + capacity;
}

#ifdef JEZ_THREADS
// Every thread besides the first one calls these at its start and at its end.

void jez_enter_thread(void) {
#ifdef JEZ_OWN_SLOT
  Own *data = calloc(1, sizeof *data);
  if (data == NULL || pthread_setspecific(own_key, data) != 0) out_of_memory();
#endif
}

void jez_give_up_own(void);  // in the compiler's code

// The free memory of the thread is lost, because threads only end together with the program.
void jez_leave_thread(void) {
  jez_give_up_own();
  Own *mine = own;
  free(mine->dead_start);
  free(mine->captured);
  free(mine->line_bytes);
  free(mine->net_bytes);
#ifdef JEZ_OWN_SLOT
  pthread_setspecific(own_key, NULL);
  free(mine);
#endif
}
#endif

// Memory for arrays and texts, whose size is only known when the program runs.

// Whether the size classes are for objects of this size.
static bool is_small(int64_t size) {
#ifdef JEZ_CHECK_MEMORY
  (void)size;
  return false;
#else
  return size <= 256;
#endif
}

static void *new_sized(int64_t size) {
  if (is_small(size)) {
    int64_t size_class = (size + 15) / 16;
    Own *mine = own;
    void *first = mine->free_lists[size_class];
    if (first == NULL) return jez_refill(size_class);
    mine->free_lists[size_class] = *(void **)first;
    return first;
  }
  return jez_allocate(size);
}

void jez_release_sized(void *data, int64_t size) {
  if (is_small(size)) {
    int64_t size_class = (size + 15) / 16;
#ifdef JEZ_THREADS
    if (*(int32_t *)data < 0) {  // several threads used it
      jez_return(data, size_class);
      return;
    }
#endif
    Own *mine = own;
    *(void **)data = mine->free_lists[size_class];
    mine->free_lists[size_class] = data;
#ifdef JEZ_THREADS
    if (((uintptr_t)data & 16383) < (uintptr_t)size_class * 16) jez_count_freed(size_class);
#endif
    return;
  }
  jez_release(data);
}

#ifdef JEZ_THREADS
// Weak references to data that several threads can use. They all refer to one link, which
// has the address of the data until that is freed. The lowest bit of the address is a lock,
// which a thread holds only for a few instructions.
typedef struct {
  _Atomic int32_t references;
  int32_t number;
  _Atomic uintptr_t target;
} Link;

// Takes the lock and returns the address, or 0 without the lock if the data is gone.
static uintptr_t lock_link(Link *link) {
  for (int32_t tries = 1;; tries++) {
    uintptr_t target = atomic_load_explicit(&link->target, memory_order_relaxed);
    if (target == 0) return 0;
    if ((target & 1) == 0 && atomic_compare_exchange_weak_explicit(&link->target, &target, target | 1, memory_order_acquire, memory_order_relaxed)) return target;
    if (tries % 64 == 0) sched_yield();
  }
}

// Returns a new reference to the data, or 1 if nothing else refers to it any more. The
// data can't be freed in here, because `jez_link_end` waits for the lock.
void *jez_link_take(Link *link) {
  uintptr_t target = lock_link(link);
  if (target == 0) return (void *)1;
  _Atomic int32_t *references = (_Atomic int32_t *)target;
  int32_t seen = atomic_load_explicit(references, memory_order_relaxed);
  // Whoever gives up the last reference leaves 0 and then `Threads.dead` behind.
  bool is_alive = true;
  while (true) {
    is_alive = seen != 0 && seen != INT32_MIN / 2 - 1;
    if (!is_alive || seen < INT32_MIN / 2) break;
    if (atomic_compare_exchange_weak_explicit(references, &seen, seen - 1, memory_order_relaxed, memory_order_relaxed)) break;
  }
  atomic_store_explicit(&link->target, target, memory_order_release);
  return is_alive ? (void *)target : (void *)1;
}

// Tells the weak references that the data is freed now.
void jez_link_end(Link *link) {
  if (lock_link(link) != 0) atomic_store_explicit(&link->target, 0, memory_order_release);
}
#endif

// The number of references to new data. It is below 0 for data that several
// threads can use. JEZ_ALL_SHARED treats all data like that, for tests.
#ifdef JEZ_ALL_SHARED
#define ONE_REFERENCE (-1)
#else
#define ONE_REFERENCE 1
#endif

void *jez_new_array(int64_t capacity, int64_t element_size, int32_t number, int32_t length) {
  Array *array = new_sized((int64_t)sizeof(Array) + capacity * element_size);
  *array = (Array){ONE_REFERENCE, number, length, (int32_t)capacity};
  return array;
}

// Moves the elements of an array that nothing else refers to into a larger one.
void *jez_grow_array(Array *array, int64_t element_size) {
  int64_t capacity = array->capacity < 4 ? 8 : (int64_t)array->capacity * 2;
  if (capacity > INT32_MAX) capacity = INT32_MAX;
  if (capacity == array->length) out_of_memory();
#ifndef JEZ_CHECK_MEMORY
  // Large memory often grows without a copy, because the system only moves its addresses.
  if (!is_small((int64_t)sizeof(Array) + array->capacity * element_size)) {
    array = realloc(array, (size_t)((int64_t)sizeof(Array) + capacity * element_size));
    if (array == NULL) out_of_memory();
    array->capacity = (int32_t)capacity;
    return array;
  }
#endif
  Array *larger = jez_new_array(capacity, element_size, array->number, array->length);
  memcpy(larger + 1, array + 1, (size_t)(array->length * element_size));
  jez_release_sized(array, (int64_t)sizeof(Array) + array->capacity * element_size);
  return larger;
}

// Texts

#ifdef JEZ_THREADS
bool jez_drop_shared(void *data);  // in the compiler's code. Returns whether it was the last reference.
#endif

static int64_t text_size(int64_t length) { return (int64_t)sizeof(Text) + length; }

// The memory that a text of some size has at least. Large ones get a bit more than they
// need, so that adding to one doesn't have to ask the system each time how much it has.
static int64_t text_room(int64_t size) { return is_small(size) ? (size + 15) / 16 * 16 : (size + 63) / 64 * 64; }

Text *new_text(int64_t length, int64_t characters) {
  if (length > INT32_MAX) jez_stop("a string can't have more than 2147483647 bytes", 46);
  Text *text = new_sized(text_room(text_size(length)));
  text->references = ONE_REFERENCE;
  text->number = 0;
  text->length = (int32_t)length;
  text->characters = (int32_t)characters;
  return text;
}

static int32_t count_characters(const char *bytes, size_t length) {
  int32_t count = 0;
  // All bytes of a character except the first look like 10xxxxxx.
  for (size_t i = 0; i < length; i++) count += (bytes[i] & 0xC0) != 0x80;
  return count;
}

void jez_write_string(const Text *text) { put(text->bytes, (size_t)text->length); }

static size_t encode(int32_t c, char *bytes) {
  if (c < 0x80) {
    bytes[0] = (char)c;
    return 1;
  }
  if (c < 0x800) {
    bytes[0] = (char)(0xC0 | c >> 6);
    bytes[1] = (char)(0x80 | (c & 0x3F));
    return 2;
  }
  if (c < 0x10000) {
    bytes[0] = (char)(0xE0 | c >> 12);
    bytes[1] = (char)(0x80 | (c >> 6 & 0x3F));
    bytes[2] = (char)(0x80 | (c & 0x3F));
    return 3;
  }
  bytes[0] = (char)(0xF0 | c >> 18);
  bytes[1] = (char)(0x80 | (c >> 12 & 0x3F));
  bytes[2] = (char)(0x80 | (c >> 6 & 0x3F));
  bytes[3] = (char)(0x80 | (c & 0x3F));
  return 4;
}

void jez_write_character(int32_t c) {
  char bytes[4];
  put(bytes, encode(c, bytes));
}

void jez_begin_text(void) {
  // No text starts at 0, because the start of the one around it comes before it.
  Own *mine = own;
  size_t around = mine->captured_start;
  mine->is_capturing = true;
  put((const char *)&around, sizeof around);
  mine->captured_start = mine->captured_length;
}

Text *jez_end_text(void) {
  Own *mine = own;
  const char *bytes = mine->captured + mine->captured_start;
  size_t length = mine->captured_length - mine->captured_start;
  Text *text = new_text((int64_t)length, count_characters(bytes, length));
  memcpy(text->bytes, bytes, length);
  leave_text(mine);
  return text;
}

#if defined JEZ_THREADS || defined JEZ_WEB
// The parts of a line are put together first, so that lines of several threads don't mix.

void jez_begin_line(void) { jez_begin_text(); }

void jez_end_line(void) {
  Own *mine = own;
  size_t start = mine->captured_start, length = mine->captured_length - start;
  leave_text(mine);
  // Inside a text, the line goes there, a few bytes before where it is now.
  if (mine->is_capturing) {
    memmove(mine->captured + mine->captured_length, mine->captured + start, length);
    mine->captured_length += length;
  } else fwrite(mine->captured + start, 1, length, stdout);
}
#endif

// Decodes the character that starts at a position in bytes.
int32_t jez_character_from(const Text *text, int32_t position) {
  const unsigned char *b = (const unsigned char *)text->bytes + position;
  if (b[0] < 0x80) return b[0];
  if (b[0] < 0xE0) return (b[0] & 0x1F) << 6 | (b[1] & 0x3F);
  if (b[0] < 0xF0) return (b[0] & 0x0F) << 12 | (b[1] & 0x3F) << 6 | (b[2] & 0x3F);
  return (b[0] & 0x07) << 18 | (b[1] & 0x3F) << 12 | (b[2] & 0x3F) << 6 | (b[3] & 0x3F);
}

// Finds a character by its index, which must be in range.
int32_t jez_character_at(const Text *text, int32_t index) {
  int32_t position = 0;
  for (;; position++)
    if ((text->bytes[position] & 0xC0) != 0x80 && index-- == 0) return jez_character_from(text, position);
}

bool jez_text_equal(const Text *a, const Text *b) {
  if (a == b) return true;
  int32_t length = a->length;
  if (length != b->length) return false;
  if (length < 8 || length > 16) return memcmp(a->bytes, b->bytes, (size_t)length) == 0;
  // Two parts that can overlap.
  return ((read_8(a->bytes) ^ read_8(b->bytes)) | (read_8(a->bytes + length - 8) ^ read_8(b->bytes + length - 8))) == 0;
}

// Returns a negative number, 0 or a positive number. The order of the bytes is the order of the characters.
int32_t jez_text_compare(const Text *a, const Text *b) {
  int order = memcmp(a->bytes, b->bytes, (size_t)(a->length < b->length ? a->length : b->length));
  return order != 0 ? order : (a->length > b->length) - (a->length < b->length);
}

// Eight bytes of a text from a position on, as a number whose order is that of
// the bytes. Where the text has ended, they are 0.
int64_t jez_text_start(const Text *text, int32_t from) {
  int32_t left = text->length - from;
  if (left <= 0) return INT64_MIN;
  uint64_t bytes;
  if (left >= 8) bytes = __builtin_bswap64(read_8(text->bytes + from));
  else {
    // The last eight bytes, which can begin in what is stored before the text.
    memcpy(&bytes, (const char *)text + offsetof(Text, bytes) + text->length - 8, 8);
    bytes = __builtin_bswap64(bytes) << (8 - left) * 8;
  }
  return (int64_t)(bytes ^ UINT64_C(1) << 63);
}

// How many bytes two texts share at their start, up to a limit that is not above the size of the first.
int32_t jez_text_shared(const Text *a, const Text *b, int32_t limit) {
  int32_t end = b->length < limit ? b->length : limit, at = 0;
  for (; at + 8 <= end; at += 8) {
    uint64_t differences = read_8(a->bytes + at) ^ read_8(b->bytes + at);
    if (differences != 0) return at + (__builtin_ctzll(differences) >> 3);
  }
  while (at < end && a->bytes[at] == b->bytes[at]) at++;
  return at;
}

// The memory that a large text really has, which can be more than it needs. Only whole
// steps of 64 bytes count: `text_room` relies on them once the text has grown into them.
static int64_t large_room(Text *text) {
#ifdef __APPLE__
  size_t size = malloc_size(text);
#elif defined _WIN32
  size_t size = _msize(text);
#else
  size_t size = malloc_usable_size(text);
#endif
  return (int64_t)(size / 64 * 64);
}

// Like memcpy, but faster for a few bytes.
static inline void copy_bytes(char *to, const char *from, size_t length) {
  if (length > 16) {
    memcpy(to, from, length);
  } else if (length >= 8) {
    uint64_t first = read_8(from), last = read_8(from + length - 8);
    memcpy(to, &first, 8);
    memcpy(to + length - 8, &last, 8);
  } else if (length >= 4) {
    uint32_t first = read_4(from), last = read_4(from + length - 4);
    memcpy(to, &first, 4);
    memcpy(to + length - 4, &last, 4);
  } else if (length > 0) {
    char first = from[0], middle = from[length / 2], last = from[length - 1];
    to[0] = first;
    to[length / 2] = middle;
    to[length - 1] = last;
  }
}

// Another thread can be changing the count, but only if it is below 0.
static inline bool is_only_reference(const Text *text) { return __atomic_load_n(&text->references, __ATOMIC_RELAXED) == 1; }

// Gives up a reference to a text that has others, or that several threads use.
static void give_up_text(Text *text) {
#ifdef JEZ_THREADS
  if (__atomic_load_n(&text->references, __ATOMIC_RELAXED) < 0) {
    if (jez_drop_shared(text)) jez_release_sized(text, text_size(text->length));
    return;
  }
#endif
  text->references--;
}

// Takes over `a`. If nothing else refers to it, the bytes are added at its end,
// with some room for more, so that adding to a text again and again stays fast.
static inline Text *add_bytes(Text *a, const char *bytes, int32_t more, int32_t characters) {
  int64_t length = (int64_t)a->length + more;
  int64_t before = text_size(a->length);
  int64_t after = text_size(length);
  bool is_only = is_only_reference(a);
  if (is_only && (after <= text_room(before) || (!is_small(before) && after <= large_room(a)))) {
    copy_bytes(a->bytes + a->length, bytes, (size_t)more);
    a->length = (int32_t)length;
    a->characters += characters;
    return a;
  }
  Text *joined;
  if (is_only && !is_small(after) && length < INT32_MAX / 2) {
    joined = jez_allocate(text_room(after + after / 2));
    *joined = (Text){ONE_REFERENCE, 0, (int32_t)length, a->characters + characters};
  } else {
    joined = new_text(length, (int64_t)a->characters + characters);
  }
  copy_bytes(joined->bytes, a->bytes, (size_t)a->length);
  copy_bytes(joined->bytes + a->length, bytes, (size_t)more);
  if (is_only)
    jez_release_sized(a, before);
  else
    give_up_text(a);
  return joined;
}

Text *jez_text_join(Text *a, const Text *b) { return add_bytes(a, b->bytes, b->length, b->characters); }

Text *jez_text_join_character(Text *a, int32_t c) {
  // The most common case: a small text with room left in its size class.
  int64_t before = text_size(a->length);
  if (is_only_reference(a) && c < 0x80 && is_small(before) && before % 16 != 0) {
    a->bytes[a->length++] = (char)c;
    a->characters++;
    return a;
  }
  char bytes[4];
  size_t length = encode(c, bytes);
  return add_bytes(a, bytes, (int32_t)length, 1);
}

Text *text_of(const char *bytes, int64_t length) {
  Text *text = new_text(length, count_characters(bytes, (size_t)length));
  if (length > 0) memcpy(text->bytes, bytes, (size_t)length);
  return text;
}

char *copy_of(const Text *text) {
  char *copy = malloc((size_t)text->length + 1);
  if (copy == NULL) out_of_memory();
  memcpy(copy, text->bytes, (size_t)text->length);
  copy[text->length] = 0;
  return copy;
}

bool is_utf8(const unsigned char *b, int32_t length) {
  int32_t i = 0;
  while (i < length) {
    // Most texts have long parts of plain characters, whose highest bit is 0.
    uint64_t next[2];
    while (length - i >= (int32_t)sizeof next && (memcpy(next, b + i, sizeof next), ((next[0] | next[1]) & 0x8080808080808080) == 0)) i += (int32_t)sizeof next;
    if (i == length) break;
    if (b[i] < 0x80) {
      i++;
      continue;
    }
    int32_t more = b[i] >= 0xC2 && b[i] < 0xE0 ? 1 : (b[i] & 0xF0) == 0xE0 ? 2 : b[i] >= 0xF0 && b[i] < 0xF5 ? 3 : 0;
    if (more == 0 || length - i <= more) return false;
    for (int32_t j = 1; j <= more; j++)
      if ((b[i + j] & 0xC0) != 0x80) return false;
    // No longer forms of small numbers, no halves of pairs, and nothing above 10FFFF.
    if ((b[i] == 0xE0 && b[i + 1] < 0xA0) || (b[i] == 0xED && b[i + 1] > 0x9F) || (b[i] == 0xF0 && b[i + 1] < 0x90) ||
        (b[i] == 0xF4 && b[i + 1] > 0x8F))
      return false;
    i += more + 1;
  }
  return true;
}

// Different for every run of a program, so that nobody can prepare many texts with the same hash.
static uint64_t hash_seed;

__attribute__((constructor)) static void choose_seed(void) {
  if (getentropy(&hash_seed, sizeof hash_seed) != 0) hash_seed = (uint64_t)time(NULL);
}

// Equal texts have the same hash.
int32_t jez_text_hash(const Text *text) { return (int32_t)hash_bytes(text->bytes, (uint64_t)text->length, hash_seed); }

uint64_t hash_of(const char *bytes, uint64_t length) { return hash_bytes(bytes, length, hash_seed); }

// The same in each run and on every system.
int64_t jez_text_long_hash(const Text *text) { return (int64_t)hash_bytes(text->bytes, (uint64_t)text->length, 0); }

// The functions that jez's library calls. Positions are in bytes, except where it says something else.

_Noreturn void jez_stop_with(const Text *place, const Text *message) {
  begin_to_stop();
  fflush(stdout);
  fwrite(place->bytes, 1, (size_t)place->length, stderr);
  fwrite(message->bytes, 1, (size_t)message->length, stderr);
  fputc('\n', stderr);
  jez_stopped();
}

_Noreturn void jez_stop_with_index(const Text *place, int32_t index, int32_t size) {
  jez_stop_at_index(place->bytes, place->length, index, size);
}

int32_t jez_text_bytes(const Text *text) { return text->length; }

// Counts the characters that start before a position.
int32_t jez_text_characters(const Text *text, int32_t end) {
  return text->characters == text->length ? end : count_characters(text->bytes, (size_t)end);
}

Text *jez_text_cut(const Text *text, int32_t start, int32_t end) { return text_of(text->bytes + start, end - start); }

// Another text with the same content, for a thread that uses it often. Several
// threads that count references to one text have to wait for each other.
Text *jez_text_copy(const Text *text) { return text_of(text->bytes, (size_t)text->length); }

// The position of a character. The position after the last one is that of the end.
static int32_t position_of(const Text *text, int32_t index) {
  if (text->characters == text->length) return index;
  int32_t position = 0;
  for (; position < text->length; position++)
    if ((text->bytes[position] & 0xC0) != 0x80 && index-- == 0) break;
  return position;
}

// The characters from the index `start` up to the index `end`, as far as they exist.
Text *jez_text_part(const Text *text, int32_t start, int32_t end) {
  if (start < 0) start = 0;
  if (end > text->characters) end = text->characters;
  if (start >= end) return new_text(0, 0);
  int32_t first = position_of(text, start);
  int32_t last = position_of(text, end);
  Text *part = new_text(last - first, end - start);
  memcpy(part->bytes, text->bytes + first, (size_t)(last - first));
  return part;
}

// Returns -1 if the part isn't there. An empty part is everywhere.
// Looks from 'from' to 'end' without ever going back in the text, as Knuth, Morris and Pratt do.
static const char *find_steadily(const char *from, const char *end, const char *part, int32_t length) {
  // How much of the part's start is still right if the character behind the first `i` of them is wrong.
  int32_t *shorter = malloc((size_t)length * sizeof *shorter);
  if (shorter == NULL) out_of_memory();
  shorter[0] = 0;
  for (int32_t i = 1, right = 0; i < length; i++) {
    while (right > 0 && part[i] != part[right]) right = shorter[right - 1];
    if (part[i] == part[right]) right++;
    shorter[i] = right;
  }
  const char *found = NULL;
  for (int32_t right = 0; from < end && found == NULL; from++) {
    while (right > 0 && *from != part[right]) right = shorter[right - 1];
    if (*from == part[right]) right++;
    if (right == length) found = from - length + 1;
  }
  free(shorter);
  return found;
}

static int32_t find_bytes(const char *bytes, int32_t start, int32_t stop, const char *part, int32_t length) {
  if (length == 0) return start;
  const char *from = bytes + start;
  const char *end = bytes + stop;
  // Fast for usual texts. In one such as "aaaaaaaa", most places look right at first, so that is given up after some work.
  int64_t work = 0;
  while (end - from >= length) {
    from = memchr(from, part[0], (size_t)(end - from - length + 1));
    if (from == NULL) return -1;
    int32_t right = 1;
    while (right < length && from[right] == part[right]) right++;
    if (right == length) return (int32_t)(from - bytes);
    from++;
    work += right;
    if (work > 4096 && work / 16 > from - bytes - start) {
      const char *found = find_steadily(from, end, part, length);
      return found == NULL ? -1 : (int32_t)(found - bytes);
    }
  }
  return -1;
}

static int32_t find_between(const char *bytes, int32_t start, int32_t stop, const Text *part) { return find_bytes(bytes, start, stop, part->bytes, part->length); }

// A pattern such as "$key = $value" has the texts "", " = " and "", which are in 'texts' with a 0 between them. Each text is
// taken where it comes first, and the last one at the end. Returns where the hole with this index starts and ends, or -1 if
// the text doesn't fit. The last hole is the one that needs all texts.
int64_t jez_text_hole(const Text *text, const Text *texts, int32_t index) {
  const char *part = texts->bytes;
  const char *end = part + texts->length;
  const char *last = end;
  while (last[-1] != 0) last--;
  int32_t stop = text->length - (int32_t)(end - last);
  const char *next = memchr(part, 0, (size_t)(end - part));
  int32_t start = (int32_t)(next - part);
  if (stop < start || memcmp(text->bytes, part, (size_t)start) != 0 || memcmp(text->bytes + stop, last, (size_t)(end - last)) != 0) return -1;
  for (;; index--) {
    part = next + 1;
    if (part == last) return (int64_t)start << 32 | stop;
    next = memchr(part, 0, (size_t)(end - part));
    int32_t length = (int32_t)(next - part);
    int32_t found = find_bytes(text->bytes, start, stop, part, length);
    if (found < 0) return -1;
    if (index == 0) return (int64_t)start << 32 | found;
    start = found + length;
  }
}

int32_t jez_text_find(const Text *text, const Text *part, int32_t start) { return find_between(text->bytes, start, text->length, part); }

bool jez_text_starts(const Text *text, const Text *part) {
  return text->length >= part->length && memcmp(text->bytes, part->bytes, (size_t)part->length) == 0;
}

bool jez_text_ends(const Text *text, const Text *part) {
  int32_t start = text->length - part->length;
  return start >= 0 && memcmp(text->bytes + start, part->bytes, (size_t)part->length) == 0;
}

static Text *in_other_case(const Text *text, int32_t (*change)(int32_t)) {
  jez_begin_text();
  for (int32_t i = 0; i < text->length; i++)
    if ((text->bytes[i] & 0xC0) != 0x80) jez_write_character(change(jez_character_from(text, i)));
  return jez_end_text();
}

Text *jez_text_upper(const Text *text) { return in_other_case(text, jez_character_upper); }

Text *jez_text_lower(const Text *text) { return in_other_case(text, jez_character_lower); }

Text *jez_text_trim(const Text *text) {
  int32_t start = 0;
  int32_t end = text->length;
  while (start < end) {
    if ((text->bytes[start] & 0xC0) != 0x80 && !jez_character_is_space(jez_character_from(text, start))) break;
    start++;
  }
  while (start < end) {
    int32_t last = end - 1;
    while ((text->bytes[last] & 0xC0) == 0x80) last--;
    if (!jez_character_is_space(jez_character_from(text, last))) break;
    end = last;
  }
  return text_of(text->bytes + start, end - start);
}

Text *jez_text_replace(const Text *text, const Text *old, const Text *by) {
  jez_begin_text();
  int32_t position = 0;
  if (old->length == 0) {
    // There is an empty text before every character and at the end.
    for (; position < text->length; position++) {
      if ((text->bytes[position] & 0xC0) != 0x80) jez_write_string(by);
      put_char(text->bytes[position]);
    }
    jez_write_string(by);
    return jez_end_text();
  }
  for (;;) {
    int32_t found = jez_text_find(text, old, position);
    if (found < 0) break;
    put(text->bytes + position, (size_t)(found - position));
    jez_write_string(by);
    position = found + old->length;
  }
  put(text->bytes + position, (size_t)(text->length - position));
  return jez_end_text();
}

static bool is_digit(char c) { return c >= '0' && c <= '9'; }

static bool read_whole(const char *bytes, int32_t length, int32_t bits, int64_t *result) {
  int32_t position = length > 0 && (bytes[0] == '-' || bytes[0] == '+');
  bool is_negative = position == 1 && bytes[0] == '-';
  if (position == length) return false;
  uint64_t largest = largest_whole(bits, is_negative);
  uint64_t value = 0;
  for (; position < length; position++) {
    if (!is_digit(bytes[position])) return false;
    uint64_t digit = (uint64_t)(bytes[position] - '0');
    if (digit > largest || value > (largest - digit) / 10) return false;
    value = value * 10 + digit;
  }
  *result = (int64_t)(is_negative ? 0 - value : value);
  return true;
}

bool jez_text_is_whole(const Text *text, int32_t bits) {
  int64_t result;
  return read_whole(text->bytes, text->length, bits, &result);
}

// Numbers that only fit in 64 bits without a sign give these bits.
static int64_t to_whole(const char *bytes, int32_t length) {
  int64_t result = 0;
  if (!read_whole(bytes, length, 64, &result)) read_whole(bytes, length, -64, &result);
  return result;
}

int64_t jez_text_to_whole(const Text *text) { return to_whole(text->bytes, text->length); }

// Whether the text is a number as jez writes it, or one like it.
static bool is_decimal(const char *at, int32_t length) {
  const char *end = at + length;
  if (at < end && (*at == '-' || *at == '+')) at++;
  size_t left = (size_t)(end - at);
  if ((left == 8 && memcmp(at, "Infinity", 8) == 0) || (left == 3 && memcmp(at, "NaN", 3) == 0)) return true;
  int digits = 0;
  for (; at < end && is_digit(*at); at++) digits = 1;
  if (at < end && *at == '.')
    for (at++; at < end && is_digit(*at); at++) digits = 1;
  if (digits == 0) return false;
  if (at < end && (*at == 'e' || *at == 'E')) {
    at++;
    if (at < end && (*at == '-' || *at == '+')) at++;
    if (at == end) return false;
    while (at < end && is_digit(*at)) at++;
  }
  return at == end;
}

bool jez_text_is_decimal(const Text *text) { return is_decimal(text->bytes, text->length); }

static double to_decimal(const char *bytes, int32_t length) {
  return text_to_decimal(bytes, length);
}

double jez_text_to_decimal(const Text *text) { return to_decimal(text->bytes, text->length); }

// Views. The compiler's step 'Views' calls these for the bytes of a text from 'start' up to 'end', instead of the
// functions above for a copy of them.

static inline bool is_ascii(const Text *text) { return text->characters == text->length; }

int32_t jez_view_size(const Text *text, int32_t start, int32_t end) {
  if (start == 0 && end == text->length) return text->characters;
  return is_ascii(text) ? end - start : count_characters(text->bytes + start, (size_t)(end - start));
}

void jez_view_write(const Text *text, int32_t start, int32_t end) { put(text->bytes + start, (size_t)(end - start)); }

int32_t jez_view_hash(const Text *text, int32_t start, int32_t end) {
  return (int32_t)hash_bytes(text->bytes + start, (uint64_t)(end - start), hash_seed);
}

int64_t jez_view_long_hash(const Text *text, int32_t start, int32_t end) {
  return (int64_t)hash_bytes(text->bytes + start, (uint64_t)(end - start), 0);
}

static inline bool same_bytes(const char *a, const char *b, int32_t length) {
  if (length < 8 || length > 16) return memcmp(a, b, (size_t)length) == 0;
  return ((read_8(a) ^ read_8(b)) | (read_8(a + length - 8) ^ read_8(b + length - 8))) == 0;
}

bool jez_view_equal(const Text *text, int32_t start, int32_t end, const Text *other) {
  return end - start == other->length && same_bytes(text->bytes + start, other->bytes, other->length);
}

bool jez_view_equal_view(const Text *text, int32_t start, int32_t end, const Text *other, int32_t from, int32_t to) {
  return end - start == to - from && same_bytes(text->bytes + start, other->bytes + from, to - from);
}

bool jez_view_starts(const Text *text, int32_t start, int32_t end, const Text *part) {
  return end - start >= part->length && memcmp(text->bytes + start, part->bytes, (size_t)part->length) == 0;
}

bool jez_view_ends(const Text *text, int32_t start, int32_t end, const Text *part) {
  return end - start >= part->length && memcmp(text->bytes + end - part->length, part->bytes, (size_t)part->length) == 0;
}

int32_t jez_view_find(const Text *text, int32_t start, int32_t end, const Text *part, int32_t from) {
  int32_t found = find_between(text->bytes, start + from, end, part);
  return found < 0 ? -1 : found - start;
}

int32_t jez_view_characters(const Text *text, int32_t start, int32_t end, int32_t before) {
  (void)end;
  return is_ascii(text) ? before : count_characters(text->bytes + start, (size_t)before);
}

// The position of a character of the view, up to its end.
int32_t jez_view_position(const Text *text, int32_t start, int32_t end, int32_t index) {
  if (index <= 0) return start;
  if (is_ascii(text)) return index < end - start ? start + index : end;
  int32_t position = start;
  for (; position < end; position++)
    if ((text->bytes[position] & 0xC0) != 0x80 && index-- == 0) break;
  return position;
}

// The same, but never before 'least'.
int32_t jez_view_position_after(const Text *text, int32_t start, int32_t end, int32_t index, int32_t least) {
  int32_t position = jez_view_position(text, start, end, index);
  return position < least ? least : position;
}

int32_t jez_view_character_at(const Text *text, int32_t start, int32_t end, int32_t index) {
  return jez_character_from(text, jez_view_position(text, start, end, index));
}

int32_t jez_view_trim_start(const Text *text, int32_t start, int32_t end) {
  while (start < end) {
    if ((text->bytes[start] & 0xC0) != 0x80 && !jez_character_is_space(jez_character_from(text, start))) break;
    start++;
  }
  return start;
}

int32_t jez_view_trim_end(const Text *text, int32_t start, int32_t end) {
  while (start < end) {
    int32_t last = end - 1;
    while ((text->bytes[last] & 0xC0) == 0x80) last--;
    if (!jez_character_is_space(jez_character_from(text, last))) break;
    end = last;
  }
  return end;
}

bool jez_view_is_whole(const Text *text, int32_t start, int32_t end, int32_t bits) {
  int64_t result;
  return read_whole(text->bytes + start, end - start, bits, &result);
}

int64_t jez_view_to_whole(const Text *text, int32_t start, int32_t end) { return to_whole(text->bytes + start, end - start); }

bool jez_view_is_decimal(const Text *text, int32_t start, int32_t end) { return is_decimal(text->bytes + start, end - start); }

double jez_view_to_decimal(const Text *text, int32_t start, int32_t end) { return to_decimal(text->bytes + start, end - start); }

// What 'split' finds. An empty separator is between all characters.
int32_t jez_view_parts(const Text *text, int32_t start, int32_t end, const Text *separator) {
  if (separator->length == 0) return jez_view_size(text, start, end);
  int32_t count = 1;
  if (separator->length == 1) {
    // The processor compares many bytes at once.
    for (int32_t i = start; i < end; i++) count += text->bytes[i] == separator->bytes[0];
    return count;
  }
  for (int32_t found; (found = find_between(text->bytes, start, end, separator)) >= 0; start = found + separator->length) count++;
  return count;
}

void jez_view_split(const Text *text, int32_t start, int32_t end, const Text *separator, Array *places) {
  uint64_t *next = (uint64_t *)(places + 1);
  if (separator->length == 0) {
    while (start < end) {
      int32_t after = start + 1;
      while (after < end && (text->bytes[after] & 0xC0) == 0x80) after++;
      *next++ = (uint64_t)after << 32 | (uint32_t)start;
      start = after;
    }
    return;
  }
  for (int32_t found; (found = find_between(text->bytes, start, end, separator)) >= 0; start = found + separator->length)
    *next++ = (uint64_t)found << 32 | (uint32_t)start;
  *next = (uint64_t)end << 32 | (uint32_t)start;
}

// Ends what a `_Handle` stands for.
void jez_handle_drop(int64_t at) {
  if (at != 0) ((Handle *)(intptr_t)at)->end((void *)(intptr_t)at);
}

#ifdef JEZ_CHECK_MEMORY

// What is left at the end of a program refers to itself in a circle, or a circle refers to it.
// This finds the groups of objects in which each one leads to all others, with Tarjan's
// algorithm. It then shows one of the shortest circles of each group, and counts equal ones.

typedef struct {
  int64_t to;
  int32_t field;
} Edge;

typedef struct {
  char *data;
  int64_t made;        // how many objects were made before
  int64_t first_edge;  // up to the first one of the next object
  int64_t next_edge;   // while the search is at this object
  int64_t order, lowest, group;
  int64_t before;       // where a search came from
  int32_t field;        // and through which field
} Left;

typedef struct {
  char *text;
  int64_t count;
} Circle;

static Left *left;
static int64_t left_count = 0;
static Edge *edges = NULL;
static int64_t edge_count = 0, edge_room = 0;

static void *room_for(int64_t count, size_t size) {
  void *room = calloc((size_t)count + 1, size);
  if (room == NULL) out_of_memory();
  return room;
}

static int32_t number_of(int64_t at) { return ((Array *)left[at].data)->number; }

static int by_address(const void *a, const void *b) {
  uintptr_t x = (uintptr_t)((const Left *)a)->data, y = (uintptr_t)((const Left *)b)->data;
  return (x > y) - (x < y);
}

// Texts of the program itself and cases without fields aren't among the objects.
static void add_edge(int32_t field, void *data) {
  int64_t start = 0, end = left_count;
  while (start < end) {
    int64_t middle = start + (end - start) / 2;
    if ((uintptr_t)left[middle].data < (uintptr_t)data) start = middle + 1;
    else end = middle;
  }
  if (start == left_count || left[start].data != (char *)data) return;
  if (edge_count == edge_room) {
    edge_room = edge_room == 0 ? 1024 : edge_room * 2;
    edges = realloc(edges, (size_t)edge_room * sizeof *edges);
    if (edges == NULL) out_of_memory();
  }
  edges[edge_count++] = (Edge){start, field};
}

// Gives all objects of a group the same number, from 1 on. Returns the number of groups.
static int64_t find_groups(void) {
  int64_t *path = room_for(left_count, sizeof *path), *open = room_for(left_count, sizeof *open);
  int64_t open_count = 0, order = 0, groups = 0;
  for (int64_t start = 0; start < left_count; start++) {
    if (left[start].order != 0) continue;
    int64_t depth = 0;
    path[depth++] = start;
    while (depth > 0) {
      int64_t at = path[depth - 1];
      Left *one = &left[at];
      if (one->order == 0) {
        one->order = one->lowest = ++order;
        one->next_edge = one->first_edge;
        open[open_count++] = at;
      }
      if (one->next_edge < left[at + 1].first_edge) {
        int64_t to = edges[one->next_edge++].to;
        if (left[to].order == 0) path[depth++] = to;
        else if (left[to].group == 0 && left[to].order < one->lowest) one->lowest = left[to].order;
        continue;
      }
      depth--;
      if (depth > 0 && one->lowest < left[path[depth - 1]].lowest) left[path[depth - 1]].lowest = one->lowest;
      if (one->lowest != one->order) continue;
      groups++;
      int64_t last;
      do {
        last = open[--open_count];
        left[last].group = groups;
      } while (last != at);
    }
  }
  free(path);
  free(open);
  return groups;
}

// Whether to show the types of the library too, for a circle without any others.
static bool shows_library = false;

// The line of `shown_cases` for an object. It is empty for what isn't shown, such as arrays.
static const char *shown_as(const char **lines, int64_t line_count, int64_t at) {
  int32_t number = number_of(at);
  if (number < 1 || number > line_count) return "";
  const char *line = lines[number - 1];
  if (*line != '*') return line;
  return shows_library ? line + 1 : "";
}

static void add_part(char **text, size_t *length, size_t *room, const char *part, size_t size) {
  if (*room - *length <= size) {
    *room = (*length + size + 1) * 2;
    *text = realloc(*text, *room);
    if (*text == NULL) out_of_memory();
  }
  memcpy(*text + *length, part, size);
  *length += size;
  (*text)[*length] = 0;
}

// Compares the same circle from two starts, so that equal circles are always shown from the same one.
static bool starts_earlier(const int64_t *circle, const int32_t *fields, int64_t size, int64_t a, int64_t b) {
  for (int64_t i = 0; i < size; i++) {
    int64_t x = (a + i) % size, y = (b + i) % size;
    if (number_of(circle[x]) != number_of(circle[y])) return number_of(circle[x]) < number_of(circle[y]);
    if (fields[x] != fields[y]) return fields[x] < fields[y];
  }
  return false;
}

#define MOST_STEPS 12

// One of the shortest circles through an object, such as `Parent.child -> Child.parent -> Parent`, or NULL.
static char *circle_through(int64_t start, int64_t *waiting, const char **lines, int64_t line_count) {
  int64_t first = 0, count = 0, last = -1;
  int32_t last_field = 0;
  waiting[count++] = start;
  left[start].before = start;
  while (first < count && last < 0) {
    int64_t at = waiting[first++];
    for (int64_t i = left[at].first_edge; i < left[at + 1].first_edge; i++) {
      int64_t to = edges[i].to;
      if (to == start) {
        last = at;
        last_field = edges[i].field;
        break;
      }
      if (left[to].group != left[start].group || left[to].before >= 0) continue;
      left[to].before = at;
      left[to].field = edges[i].field;
      waiting[count++] = to;
    }
  }
  if (last < 0) return NULL;
  int64_t size = 1;
  for (int64_t at = last; at != start; at = left[at].before) size++;
  int64_t *circle = room_for(size, sizeof *circle);
  int32_t *fields = room_for(size, sizeof *fields);
  int32_t field = last_field;
  int64_t at = last;
  for (int64_t i = size - 1; i >= 0; i--) {
    circle[i] = at;
    fields[i] = field;
    field = left[at].field;
    at = left[at].before;
  }
  // A long circle mostly has the same few types again and again, so comparing all its starts would take too long.
  // It starts with a type, if there is one, and not with a function.
  int64_t best = -1;
  bool is_best_function = false;
  for (int64_t i = 0; i < size && i < 1000; i++) {
    const char *name = shown_as(lines, line_count, circle[i]);
    if (*name == 0) continue;
    bool is_function = strncmp(name, "a function ", 11) == 0;
    if (best >= 0 && is_function && !is_best_function) continue;
    if (best < 0 || is_function != is_best_function || starts_earlier(circle, fields, size < 1000 ? size : 1000, i, best)) {
      best = i;
      is_best_function = is_function;
    }
  }
  char *text = NULL;
  size_t length = 0, room = 0;
  const char *first_name = NULL;
  size_t first_size = 0;
  int64_t steps = 0;
  size_t step = 0, step_size = 0;  // where the last one is in the text
  for (int64_t i = 0; best >= 0 && i < size; i++) {
    const char *name = shown_as(lines, line_count, circle[(best + i) % size]);
    if (*name == 0) continue;
    if (steps == MOST_STEPS) {
      add_part(&text, &length, &room, "... -> ", 7);
      break;
    }
    size_t name_size = strcspn(name, "\t\n");
    if (first_name == NULL) {
      first_name = name;
      first_size = name_size;
    }
    size_t before = length;
    add_part(&text, &length, &room, name, name_size);
    const char *part = name + name_size;
    for (int32_t skipped = fields[(best + i) % size]; skipped > 0 && *part == '\t'; skipped--) part += 1 + strcspn(part + 1, "\t\n");
    if (*part == '\t') {
      add_part(&text, &length, &room, ".", 1);
      add_part(&text, &length, &room, part + 1, strcspn(part + 1, "\t\n"));
    }
    add_part(&text, &length, &room, " -> ", 4);
    if (length - before == step_size && memcmp(text + step, text + before, step_size) == 0) {
      length = before;  // such as the next object of a linked list
      continue;
    }
    step = before;
    step_size = length - before;
    steps++;
  }
  if (first_name != NULL) add_part(&text, &length, &room, first_name, first_size);
  free(circle);
  free(fields);
  return text;
}

static int by_text(const void *a, const void *b) { return strcmp(((const Circle *)a)->text, ((const Circle *)b)->text); }

static void show_circles(void) {
  left = room_for(made_count, sizeof *left);
  // 0xDD stands in what was freed.
  for (int64_t i = 0; i < made_count; i++)
    if (((Array *)made[i])->number != (int32_t)0xDDDDDDDD) left[left_count++] = (Left){.data = made[i], .made = i};
  if (left_count == 0) return;
  qsort(left, (size_t)left_count, sizeof *left, by_address);
  for (int64_t i = 0; i < left_count; i++) {
    left[i].before = -1;
    left[i].first_edge = edge_count;
    visit(left[i].data, add_edge);
  }
  left[left_count].first_edge = edge_count;

  int64_t line_count = 0;
  for (const char *c = shown_cases; *c != 0; c++) line_count += *c == '\n';
  const char **lines = room_for(line_count, sizeof *lines);
  const char *line = shown_cases;
  for (int64_t i = 0; i < line_count; i++) {
    lines[i] = line;
    line += strcspn(line, "\n") + 1;
    if (*lines[i] == '\n') lines[i] = "";
  }

  int64_t groups = find_groups(), found = 0;
  Circle *circles = room_for(groups, sizeof *circles);
  bool *is_done = room_for(groups, sizeof *is_done);
  int64_t *waiting = room_for(left_count, sizeof *waiting);
  // From the oldest object on, so that a program shows the same each time.
  int64_t *by_age = room_for(made_count, sizeof *by_age);
  for (int64_t i = 0; i < left_count; i++) by_age[left[i].made] = i + 1;
  for (int round = 0; round < 2; round++) {
    shows_library = round == 1;
    for (int64_t i = 0; i < made_count; i++) {
      int64_t at = by_age[i] - 1;
      // The circle has to go through an object with a name.
      if (at < 0 || is_done[left[at].group - 1] || *shown_as(lines, line_count, at) == 0) continue;
      is_done[left[at].group - 1] = true;
      char *text = circle_through(at, waiting, lines, line_count);
      if (text != NULL) circles[found++] = (Circle){text, 1};
    }
  }
  qsort(circles, (size_t)found, sizeof *circles, by_text);
  for (int64_t i = 0, next; i < found; i = next) {
    for (next = i + 1; next < found && strcmp(circles[i].text, circles[next].text) == 0;) next++;
    fprintf(stderr, "  %s", circles[i].text);
    if (next - i > 1) fprintf(stderr, " (%lld times)", (long long)(next - i));
    fprintf(stderr, "\n");
  }
}
#endif
