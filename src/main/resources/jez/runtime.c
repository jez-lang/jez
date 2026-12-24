// The part of every jez program that is written in C. The compiler links it in.

#ifdef __APPLE__
#include <malloc/malloc.h>
#include <sys/random.h>
#else
#include <malloc.h>
#endif
#include <math.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

// What each thread has for itself. The compiler's code uses the fields up to
// `dead_end`, so `Emitter.scala` has to know their order. The others are explained
// below, where they are used.
//
// The gaps make programs up to 80% faster. Without them, clang reads two of the
// fields at once, and the processor waits if one of them was only just written.
typedef struct {
  void *free_lists[17];
  void **dead_start, *gap_1, **dead_top, *gap_2, **dead_end;
  char *chunk;
  size_t chunk_left;
  void *returned[17];
  int32_t returned_count[17];
  bool is_capturing;
  char *captured;
  size_t captured_start, captured_length, captured_capacity;
  char *read_bytes;
  size_t read_size;
  char *line_bytes;
  size_t line_capacity, line_length;
  struct Worker *worker;  // in `futures.c`
  int32_t locks;          // how many `Shared`s it uses at the moment
  int32_t uses;           // since the last look at `free_lists`
} Own;

// Only a program with JEZ_THREADS has several threads. On Macs, a variable of a
// thread costs a call each time, because the system creates it when it is needed.
// JEZ_OWN_SLOT reads the thread's address of its data directly instead, as Go does.
#ifndef JEZ_THREADS
Own jez_own;
#define own (&jez_own)
#elif !defined JEZ_OWN_SLOT
_Thread_local Own jez_own;
#define own (&jez_own)
#else
static pthread_key_t own_key;
int64_t jez_own_offset;

static inline Own *own_data(void) {
  uintptr_t slots;
  __asm__("mrs %0, TPIDRRO_EL0" : "=r"(slots));
  return *(Own **)((slots & ~(uintptr_t)7) + (uintptr_t)jez_own_offset);
}
#define own own_data()

// Runs before everything else that uses this file.
__attribute__((constructor(101))) static void prepare_first_thread(void) {
  static Own first;
  if (pthread_key_create(&own_key, NULL) != 0 || pthread_setspecific(own_key, &first) != 0) abort();
  jez_own_offset = (int64_t)own_key * 8;
  if (own != &first) abort();
}
#endif

static void out_of_memory(void);

// Where the functions below write to: the standard output, or the text that is
// being put together between `jez_begin_text` and `jez_end_text`. A value can
// put together texts while it is written into another one, so `captured` can hold
// several unfinished texts, each after the start of the one around it.

static void put(const char *text, size_t length) {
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

static void put_text(const char *text) { put(text, strlen(text)); }

static void put_char(char c) { put(&c, 1); }

void jez_write_text(const char *text, int64_t length) { put(text, (size_t)length); }

void jez_write_bool(bool value) { put_text(value ? "true" : "false"); }

void jez_write_int64(int64_t value) {
  char buffer[20];
  char *start = buffer + sizeof buffer;
  // Negating as unsigned also works for the smallest number.
  uint64_t rest = value < 0 ? -(uint64_t)value : (uint64_t)value;
  do {
    *--start = (char)('0' + rest % 10);
    rest /= 10;
  } while (rest != 0);
  if (value < 0) *--start = '-';
  put(start, (size_t)(buffer + sizeof buffer - start));
}

// Writes a hash of an object's address. Objects start at a multiple of 16, and
// each step can be undone, so two objects within 64 GB never get the same hash.
void jez_write_identity(const void *data) {
  uint32_t hash = (uint32_t)((uintptr_t)data >> 4);
  hash = (hash ^ hash >> 16) * 0x45d9f3bu;
  hash = (hash ^ hash >> 16) * 0x45d9f3bu;
  char text[9];
  snprintf(text, sizeof text, "%08x", hash ^ hash >> 16);
  put(text, 8);
}

// Writes a positive number the way Scala does, given as `%e` text such as "1.250e+03".
// Numbers from 0.001 up to 10 million are written out, and others get an exponent.
static void write_scientific(char *text) {
  char *exponent_mark = strchr(text, 'e');
  int exponent = atoi(exponent_mark + 1);
  *exponent_mark = '\0';

  // Leaves only the digits, without the point and the zeros at the end.
  char *digits = text + 1;
  digits[0] = text[0];
  int count = (int)strlen(digits);
  while (count > 1 && digits[count - 1] == '0') count--;

  bool plain = exponent >= -3 && exponent < 7;
  int whole = plain ? exponent + 1 : 1;  // how many digits stand before the point
  if (whole <= 0) {
    put_text("0.");
    for (int i = whole; i < 0; i++) put_char('0');
    put(digits, (size_t)count);
  } else {
    for (int i = 0; i < whole; i++) put_char(i < count ? digits[i] : '0');
    put_char('.');
    if (count > whole)
      put(digits + whole, (size_t)(count - whole));
    else
      put_char('0');
  }
  if (!plain) {
    char mark[16];
    snprintf(mark, sizeof mark, "E%d", exponent);
    put_text(mark);
  }
}

// Changes "1.25e+03" to "1.26e+03". Returns false if all digits are 9.
static bool next_digits(char *text) {
  for (char *digit = strchr(text, 'e') - 1; digit >= text; digit--) {
    if (*digit >= '0' && *digit < '9') {
      ++*digit;
      return true;
    }
    if (*digit == '9') *digit = '0';
  }
  return false;
}

// Writes a number from 0.001 up to 10 million if it has at most 15 digits. Among
// those, only one reads back as the number, so this finds the right one. It is much
// faster than the functions of C, which also make threads wait for each other.
static bool write_short(double value) {
  double power = 1;
  for (int decimals = 1; decimals <= 18; decimals++) {
    power *= 10;
    double digits = rint(value * power);
    if (digits > 1e15) break;
    if (digits / power != value) continue;
    uint64_t whole = (uint64_t)digits / (uint64_t)power, rest = (uint64_t)digits % (uint64_t)power;
    char text[20];
    text[0] = '.';
    for (int i = decimals; i > 0; i--) {
      text[i] = (char)('0' + rest % 10);
      rest /= 10;
    }
    jez_write_int64((int64_t)whole);
    put(text, (size_t)decimals + 1);
    return true;
  }
  return false;
}

static bool reads_back(const char *text, double value, bool single) {
  return single ? strtof(text, NULL) == (float)value : strtod(text, NULL) == value;
}

// Looks for the fewest digits that read back as the same number. It starts at
// two digits because Scala does: the smallest double is 4.9E-324.
static void write_decimal(double value, bool single) {
  if (isnan(value)) {
    put_text("NaN");
    return;
  }
  if (signbit(value)) {
    put_char('-');
    value = -value;
  }
  if (isinf(value)) {
    put_text("Infinity");
    return;
  }
  if (value == 0) {
    put_text("0.0");
    return;
  }
  int decimals = 1;
  if (!single && value >= 0.001 && value < 1e7) {
    if (write_short(value)) return;
    decimals = 14;
  }
  char text[32];
  int most = single ? 8 : 16;
  for (; decimals <= most; decimals++) {
    snprintf(text, sizeof text, "%.*e", decimals, value);
    if (reads_back(text, value, single)) break;
    // Above a power of two, numbers lie further apart than below it. There the
    // next digits can still read back when the closest ones, just below, don't.
    if (next_digits(text) && reads_back(text, value, single)) break;
  }
  write_scientific(text);
}

void jez_write_float64(double value) { write_decimal(value, false); }

void jez_write_float32(float value) { write_decimal(value, true); }

// Only one thread can stop the program. Others that try it wait until it has ended.
static void begin_to_stop(void) {
  static pthread_mutex_t stopping = PTHREAD_MUTEX_INITIALIZER;
  pthread_mutex_lock(&stopping);
}

_Noreturn void jez_stop(const char *message, int64_t length) {
  begin_to_stop();
  fflush(stdout);
  fwrite(message, 1, (size_t)length, stderr);
  fputc('\n', stderr);
  exit(1);
}

_Noreturn void jez_stop_at_index(const char *message, int64_t length, int32_t index, int32_t size) {
  begin_to_stop();
  fflush(stdout);
  fwrite(message, 1, (size_t)length, stderr);
  fprintf(stderr, "there is no element %d, because the size is %d\n", index, size);
  exit(1);
}

static void out_of_memory(void) { jez_stop("out of memory", 13); }

// Memory for objects that are too large for a size class, and for all objects
// in a program that is compiled with JEZ_CHECK_MEMORY. Such a program never
// reuses memory, overwrites what it frees, and reports what it did not free.
// It stops at 4 GB, so that a mistake doesn't take all the memory of the computer.

#ifdef JEZ_CHECK_MEMORY
static _Atomic int64_t live_objects = 0;
static _Atomic int64_t allocated_bytes = 0;

__attribute__((destructor)) static void report_live_objects(void) {
  if (live_objects != 0) fprintf(stderr, "%lld objects not freed\n", (long long)live_objects);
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
#endif
  return data;
}

void jez_release(void *data) {
#ifdef JEZ_CHECK_MEMORY
  live_objects--;
  memset(data, 0xDD, 16);  // no object is smaller
#else
  free(data);
#endif
}

// Memory for small objects. Class n is for objects of up to n * 16 bytes. The
// compiler's code takes objects from the thread's `free_lists` and puts them back.

// An object that several threads used can be freed by another thread than the one
// that created it. If the objects always go the same way, one thread gets more and
// more free memory, and the other one always needs new. So such objects are
// collected in `returned`, and full lists of them go to `returned_lists`, where all
// threads can take them. The second word of an object there links whole lists.
#ifdef JEZ_THREADS
static pthread_mutex_t returned_lock = PTHREAD_MUTEX_INITIALIZER;
static void *_Atomic returned_lists[17];

void jez_return(void *data, int64_t size_class) {
  Own *mine = own;
  *(void **)data = mine->returned[size_class];
  mine->returned[size_class] = data;
  if (++mine->returned_count[size_class] < 4096 / (size_class * 16)) return;
  pthread_mutex_lock(&returned_lock);
  ((void **)data)[1] = returned_lists[size_class];
  returned_lists[size_class] = data;
  pthread_mutex_unlock(&returned_lock);
  mine->returned[size_class] = NULL;
  mine->returned_count[size_class] = 0;
}

// Returns a list of objects, or NULL.
static void *take_returned(int64_t size_class) {
  Own *mine = own;
  void *list = mine->returned[size_class];
  if (list != NULL) {
    mine->returned[size_class] = NULL;
    mine->returned_count[size_class] = 0;
    return list;
  }
  if (returned_lists[size_class] == NULL) return NULL;
  pthread_mutex_lock(&returned_lock);
  list = returned_lists[size_class];
  if (list != NULL) returned_lists[size_class] = ((void **)list)[1];
  pthread_mutex_unlock(&returned_lock);
  return list;
}
#endif

// Called when a list is empty. Returns one object and adds some more to the
// list, but not too many, because that would touch memory before it is needed.
void *jez_refill(int64_t size_class) {
  Own *mine = own;
#ifdef JEZ_THREADS
  void **list = take_returned(size_class);
  if (list != NULL) {
    mine->free_lists[size_class] = *list;
    return list;
  }
#endif
  size_t size = (size_t)size_class * 16;
  size_t wanted = 4096 / size * size;
  if (mine->chunk_left < wanted) {
    mine->chunk_left = 1 << 20;
    mine->chunk = malloc(mine->chunk_left);
    if (mine->chunk == NULL) out_of_memory();
  }
  char *first = mine->chunk, *end = first + wanted;
  mine->chunk = end;
  mine->chunk_left -= wanted;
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
    return;
  }
  jez_release(data);
}

// The number of references to new data. It is below 0 for data that several
// threads can use. JEZ_ALL_SHARED treats all data like that, for tests.
#ifdef JEZ_ALL_SHARED
#define ONE_REFERENCE (-1)
#else
#define ONE_REFERENCE 1
#endif

// How arrays and texts start. The compiler's code relies on this.
typedef struct {
  int32_t references;
  int32_t number;  // tells the compiler's code what this is, and is 0 for a text
  int32_t length;  // of a text, in bytes
  int32_t capacity;
} Array;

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

typedef struct {
  int32_t references;
  int32_t number;
  int32_t length;  // in bytes
  int32_t characters;
  char bytes[];
} Text;

#ifdef JEZ_THREADS
bool jez_drop_shared(void *data);  // in the compiler's code. Returns whether it was the last reference.
#endif

static int64_t text_size(int64_t length) { return (int64_t)sizeof(Text) + length; }

static Text *new_text(int64_t length, int64_t characters) {
  if (length > INT32_MAX) jez_stop("a string can't have more than 2147483647 bytes", 46);
  Text *text = new_sized(text_size(length));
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
  mine->captured_length = mine->captured_start - sizeof mine->captured_start;
  memcpy(&mine->captured_start, mine->captured + mine->captured_length, sizeof mine->captured_start);
  mine->is_capturing = mine->captured_start > 0;
  return text;
}

#ifdef JEZ_THREADS
// The parts of a line are put together first, so that lines of several threads don't mix.

void jez_begin_line(void) { jez_begin_text(); }

void jez_end_line(void) {
  Own *mine = own;
  size_t start = mine->captured_start, length = mine->captured_length - start;
  mine->captured_length = start - sizeof start;
  memcpy(&mine->captured_start, mine->captured + mine->captured_length, sizeof start);
  mine->is_capturing = mine->captured_start > 0;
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

// The memory that a large text really has, which can be more than it needs.
static int64_t large_room(Text *text) {
#ifdef __APPLE__
  return (int64_t)malloc_size(text);
#else
  return (int64_t)malloc_usable_size(text);
#endif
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
  int64_t room = !is_only ? 0 : is_small(before) ? (before + 15) / 16 * 16 : large_room(a);
  if (after <= room) {
    copy_bytes(a->bytes + a->length, bytes, (size_t)more);
    a->length = (int32_t)length;
    a->characters += characters;
    return a;
  }
  Text *joined;
  if (is_only && !is_small(after) && length < INT32_MAX / 2) {
    joined = jez_allocate(after + after / 2);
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


static Text *text_of(const char *bytes, int64_t length) {
  Text *text = new_text(length, count_characters(bytes, (size_t)length));
  if (length > 0) memcpy(text->bytes, bytes, (size_t)length);
  return text;
}

// Different for every run of a program, so that nobody can prepare many texts with the same hash.
static uint64_t hash_seed;

__attribute__((constructor)) static void choose_seed(void) {
  if (getentropy(&hash_seed, sizeof hash_seed) != 0) hash_seed = (uint64_t)time(NULL);
}

// Equal texts have the same hash.
int32_t jez_text_hash(const Text *text) { return (int32_t)hash_bytes(text->bytes, (uint64_t)text->length, hash_seed); }

int32_t jez_decimal_hash(double value) {
  if (value == 0) return 0; // also for -0.0, which is equal to 0.0
  uint64_t bits;
  memcpy(&bits, &value, sizeof bits);
  return (int32_t)mixed(bits ^ hash_secret[0], hash_secret[1]);
}

// The functions that jez's library calls. Positions are in bytes, except where it says something else.

_Noreturn void jez_stop_with(const Text *place, const Text *message) {
  begin_to_stop();
  fflush(stdout);
  fwrite(place->bytes, 1, (size_t)place->length, stderr);
  fwrite(message->bytes, 1, (size_t)message->length, stderr);
  fputc('\n', stderr);
  exit(1);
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
int32_t jez_text_find(const Text *text, const Text *part, int32_t start) {
  if (part->length == 0) return start;
  const char *from = text->bytes + start;
  const char *end = text->bytes + text->length;
  while (end - from >= part->length) {
    from = memchr(from, part->bytes[0], (size_t)(end - from - part->length + 1));
    if (from == NULL) return -1;
    if (memcmp(from, part->bytes, (size_t)part->length) == 0) return (int32_t)(from - text->bytes);
    from++;
  }
  return -1;
}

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

// Reads a whole number that takes up the whole text. Returns false if there is none, or if it is too large.
static bool read_whole(const char *bytes, int32_t length, int32_t bits, int64_t *result) {
  int32_t position = length > 0 && (bytes[0] == '-' || bytes[0] == '+');
  bool is_negative = position == 1 && bytes[0] == '-';
  if (position == length) return false;
  uint64_t largest = ((uint64_t)1 << (bits - 1)) - !is_negative;
  uint64_t value = 0;
  for (; position < length; position++) {
    if (!is_digit(bytes[position])) return false;
    uint64_t digit = (uint64_t)(bytes[position] - '0');
    if (value > (largest - digit) / 10) return false;
    value = value * 10 + digit;
  }
  *result = (int64_t)(is_negative ? 0 - value : value);
  return true;
}

bool jez_text_is_whole(const Text *text, int32_t bits) {
  int64_t result;
  return read_whole(text->bytes, text->length, bits, &result);
}

int64_t jez_text_to_whole(const Text *text) {
  int64_t result = 0;
  read_whole(text->bytes, text->length, 64, &result);
  return result;
}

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
  char small[64];
  // C needs a 0 at the end.
  char *copy = length < (int32_t)sizeof small ? small : malloc((size_t)length + 1);
  if (copy == NULL) out_of_memory();
  memcpy(copy, bytes, (size_t)length);
  copy[length] = 0;
  double result = strtod(copy, NULL);
  if (copy != small) free(copy);
  return result;
}

double jez_text_to_decimal(const Text *text) { return to_decimal(text->bytes, text->length); }
