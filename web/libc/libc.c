// The part of the C library that the runtime needs in a browser.

#include "libc.h"

#define IMPORT(name) __attribute__((import_module("web"), import_name(#name)))

// What the page does, in 'runtime.js'.
IMPORT(write) void web_write(int32_t file, const void *data, size_t size);
IMPORT(exit) _Noreturn void web_exit(int32_t status);
IMPORT(clock) double web_clock(int32_t clock);  // in milliseconds
IMPORT(random) void web_random(void *data, size_t size);
IMPORT(number) double web_number(const char *text, size_t size);
IMPORT(single) float web_single(const char *text, size_t size);
IMPORT(digits) int32_t web_digits(double value, int32_t digits, char *to);  // as `%.*e`
IMPORT(line) int32_t web_line(void);  // the size of the next line of the input, or -1
IMPORT(take) void web_take(void *to);
IMPORT(zone) int32_t web_zone(char *to, int32_t size);

IMPORT(grown) void web_grown(void);

void __wasm_call_ctors(void);
void _initialize(void) { __wasm_call_ctors(); }

int errno, signgam;

// Texts

void *memcpy(void *restrict to, const void *restrict from, size_t size) { return __builtin_memcpy(to, from, size); }
void *memmove(void *to, const void *from, size_t size) { return __builtin_memmove(to, from, size); }
void *memset(void *to, int byte, size_t size) { return __builtin_memset(to, byte, size); }

static uint64_t word_at(const void *data) {
  uint64_t word;
  __builtin_memcpy(&word, data, 8);
  return word;
}

int memcmp(const void *a, const void *b, size_t size) {
  const unsigned char *x = a, *y = b;
  for (; size >= 8 && word_at(x) == word_at(y); size -= 8) x += 8, y += 8;
  for (; size > 0; size--, x++, y++)
    if (*x != *y) return *x - *y;
  return 0;
}

void *memchr(const void *from, int byte, size_t size) {
  for (const unsigned char *x = from; size > 0; size--, x++)
    if (*x == (unsigned char)byte) return (void *)x;
  return NULL;
}

size_t strlen(const char *text) {
  const char *end = text;
  while (*end != 0) end++;
  return (size_t)(end - text);
}

int strncmp(const char *a, const char *b, size_t size) {
  for (; size > 0; size--, a++, b++)
    if (*a != *b || *a == 0) return (unsigned char)*a - (unsigned char)*b;
  return 0;
}

int strcmp(const char *a, const char *b) { return strncmp(a, b, SIZE_MAX); }

static int lower(char c) { return c >= 'A' && c <= 'Z' ? c + 32 : (unsigned char)c; }

int strncasecmp(const char *a, const char *b, size_t size) {
  for (; size > 0; size--, a++, b++)
    if (lower(*a) != lower(*b) || *a == 0) return lower(*a) - lower(*b);
  return 0;
}

int strcasecmp(const char *a, const char *b) { return strncasecmp(a, b, SIZE_MAX); }

char *strchr(const char *text, int byte) {
  for (;; text++) {
    if (*text == (char)byte) return (char *)text;
    if (*text == 0) return NULL;
  }
}

char *strrchr(const char *text, int byte) {
  const char *found = NULL;
  for (;; text++) {
    if (*text == (char)byte) found = text;
    if (*text == 0) return (char *)found;
  }
}

char *strstr(const char *text, const char *part) {
  size_t size = strlen(part);
  for (;; text++) {
    if (strncmp(text, part, size) == 0) return (char *)text;
    if (*text == 0) return NULL;
  }
}

char *strcpy(char *restrict to, const char *restrict from) { return memcpy(to, from, strlen(from) + 1); }

size_t strcspn(const char *text, const char *bytes) {
  size_t size = 0;
  while (text[size] != 0 && strchr(bytes, text[size]) == NULL) size++;
  return size;
}

size_t strspn(const char *text, const char *bytes) {
  size_t size = 0;
  while (text[size] != 0 && strchr(bytes, text[size]) != NULL) size++;
  return size;
}

char *strerror(int error) { return (void)error, (char *)"there are no files in the playground"; }

// Memory. Each piece has one of four sizes between two powers of 2, and the free ones of each size are in a list.
// A piece starts with 16 bytes, the last 4 of which are the number of its size.

static char *memory_start, *memory_end;
static void *free_pieces[128];
static int32_t used_pieces;

static size_t size_of_class(int32_t number) { return (size_t)(4 + (number & 3)) << (number >> 2) << 2; }

static int32_t class_of(size_t size) {
  if (size < 16) size = 16;
  int32_t power = 31 - __builtin_clzl(size);
  int32_t number = (power - 4) * 4 + (int32_t)((size >> (power - 2)) & 3);
  return size_of_class(number) < size ? number + 1 : number;
}

extern char __heap_base;

static char *new_memory(size_t size, size_t alignment) {
  if (memory_start == NULL) {
    memory_start = &__heap_base;
    memory_end = (char *)(__builtin_wasm_memory_size(0) << 16);
  }
  uintptr_t start = ((uintptr_t)memory_start + 16 + alignment - 1) & ~(uintptr_t)(alignment - 1);
  if (size > (size_t)INT32_MAX || start + size > (size_t)INT32_MAX) return NULL;
  if (start + size > (uintptr_t)memory_end) {
    size_t pages = (start + size - (uintptr_t)memory_end + 65535) >> 16;
    // More than needed, so that this happens seldom.
    size_t wanted = pages + (__builtin_wasm_memory_size(0) >> 2);
    if (__builtin_wasm_memory_grow(0, wanted) == SIZE_MAX) {
      if (__builtin_wasm_memory_grow(0, pages) == SIZE_MAX) return NULL;
    }
    memory_end = (char *)(__builtin_wasm_memory_size(0) << 16);
    web_grown();
  }
  memory_start = (char *)start + size;
  return (char *)start;
}

static void *allocate(size_t size, size_t alignment) {
  if (size > (size_t)INT32_MAX) return NULL;
  int32_t number = class_of(size);
  void *data = alignment == 16 ? free_pieces[number] : NULL;
  if (data != NULL) {
    free_pieces[number] = *(void **)data;
    used_pieces++;
    return data;
  }
  // The size of a class isn't always a multiple of 16.
  data = new_memory((size_of_class(number) + 15) & ~(size_t)15, alignment);
  if (data == NULL) return NULL;
  ((int32_t *)data)[-1] = number;
  used_pieces++;
  return data;
}

void *malloc(size_t size) { return allocate(size, 16); }
void *aligned_alloc(size_t alignment, size_t size) { return allocate(size, alignment < 16 ? 16 : alignment); }

void free(void *data) {
  if (data == NULL) return;
  int32_t number = ((int32_t *)data)[-1];
  *(void **)data = free_pieces[number];
  free_pieces[number] = data;
  used_pieces--;
}

void *calloc(size_t count, size_t size) {
  size_t all;
  if (__builtin_mul_overflow(count, size, &all)) return NULL;
  void *data = malloc(all);
  if (data != NULL) memset(data, 0, all);
  return data;
}

char *strdup(const char *text) {
  size_t size = strlen(text) + 1;
  char *result = malloc(size);
  return result == NULL ? NULL : memcpy(result, text, size);
}

size_t malloc_usable_size(void *data) { return data == NULL ? 0 : size_of_class(((int32_t *)data)[-1]); }

void *realloc(void *data, size_t size) {
  size_t room = malloc_usable_size(data);
  if (data != NULL && size <= room) return data;
  void *larger = malloc(size);
  if (larger == NULL) return NULL;
  memcpy(larger, data, room);
  free(data);
  return larger;
}

// For tests.
int32_t jez_web_used(void) { return used_pieces; }

// The end of the program

_Noreturn void exit(int status) { web_exit(status); }
_Noreturn void _exit(int status) { web_exit(status); }
_Noreturn void abort(void) { __builtin_trap(); }

// The compiler makes calls of these for `setjmp` and `longjmp`, which use the exceptions of WebAssembly.

void __wasm_setjmp(void *buffer, uint32_t label, void *function) {
  (*(jmp_buf *)buffer)->function = function;
  (*(jmp_buf *)buffer)->label = label;
}

uint32_t __wasm_setjmp_test(void *buffer, void *function) {
  return (*(jmp_buf *)buffer)->function == function ? (*(jmp_buf *)buffer)->label : 0;
}

_Noreturn void __wasm_longjmp(void *buffer, int value) {
  (*(jmp_buf *)buffer)->thrown.buffer = buffer;
  (*(jmp_buf *)buffer)->thrown.value = value != 0 ? value : 1;
  __builtin_wasm_throw(1, &(*(jmp_buf *)buffer)->thrown);
}

// Numbers

static size_t number_size(const char *text) { return strspn(text, "0123456789+-.eE"); }

double strtod(const char *text, char **end) {
  size_t size = number_size(text);
  if (end != NULL) *end = (char *)text + size;
  return web_number(text, size);
}

float strtof(const char *text, char **end) {
  size_t size = number_size(text);
  if (end != NULL) *end = (char *)text + size;
  return web_single(text, size);
}

long long strtoll(const char *text, char **end, int base) {
  (void)base;
  while (*text == ' ') text++;
  bool is_negative = *text == '-';
  if (*text == '-' || *text == '+') text++;
  unsigned long long result = 0;
  for (; *text >= '0' && *text <= '9'; text++) result = result * 10 + (unsigned long long)(*text - '0');
  if (end != NULL) *end = (char *)text;
  return (long long)(is_negative ? 0 - result : result);
}

long strtol(const char *text, char **end, int base) { return (long)strtoll(text, end, base); }
int atoi(const char *text) { return (int)strtoll(text, NULL, 10); }
long atol(const char *text) { return (long)strtoll(text, NULL, 10); }
long long atoll(const char *text) { return strtoll(text, NULL, 10); }

// The heap sort, which needs no more memory. None of its callers need equal elements to keep their order.
void qsort(void *data, size_t count, size_t size, int (*compare)(const void *, const void *)) {
  char *all = data;
  for (size_t start = count / 2, end = count; end > 1;) {
    if (start > 0) start--;
    else {
      end--;
      for (size_t i = 0; i < size; i++) {
        char byte = all[i];
        all[i] = all[end * size + i];
        all[end * size + i] = byte;
      }
    }
    for (size_t at = start;;) {
      size_t next = at * 2 + 1;
      if (next >= end) break;
      if (next + 1 < end && compare(all + next * size, all + (next + 1) * size) < 0) next++;
      if (compare(all + at * size, all + next * size) >= 0) break;
      for (size_t i = 0; i < size; i++) {
        char byte = all[at * size + i];
        all[at * size + i] = all[next * size + i];
        all[next * size + i] = byte;
      }
      at = next;
    }
  }
}

double sqrt(double x) { return __builtin_sqrt(x); }
float sqrtf(float x) { return __builtin_sqrtf(x); }
double floor(double x) { return __builtin_floor(x); }
double ceil(double x) { return __builtin_ceil(x); }
double rint(double x) { return __builtin_rint(x); }
double copysign(double x, double y) { return __builtin_copysign(x, y); }
double fabs(double x) { return __builtin_fabs(x); }
float fabsf(float x) { return __builtin_fabsf(x); }

double round(double x) {
  double size = __builtin_fabs(x), whole = __builtin_floor(size);
  return __builtin_copysign(size - whole >= 0.5 ? whole + 1 : whole, x);
}

float roundf(float x) { return (float)round(x); }
double fmin(double x, double y) { return x != x ? y : y != y || x < y ? x : y; }
double fmax(double x, double y) { return x != x ? y : y != y || x > y ? x : y; }
float fminf(float x, float y) { return (float)fmin(x, y); }
float fmaxf(float x, float y) { return (float)fmax(x, y); }
double nan(const char *text) { return (void)text, __builtin_nan(""); }
float nanf(const char *text) { return (void)text, __builtin_nanf(""); }

static double power_of_2(int power) {
  uint64_t bits = (uint64_t)(power + 1023) << 52;
  double result;
  memcpy(&result, &bits, 8);
  return result;
}

double ldexp(double x, int power) {
  for (; power > 1000; power -= 1000) {
    x *= 0x1p1000;
    if (x == 0 || !isfinite(x)) return x;
  }
  // The last step is the only one that can round.
  for (; power < -1000; power += 1000) {
    if (x == 0) return x;
    if (power < -2200) return __builtin_copysign(0, x);
    int32_t exponent;
    uint64_t bits;
    memcpy(&bits, &x, 8);
    exponent = (int32_t)(bits >> 52 & 0x7ff) - 1023;
    if (exponent - 1000 < -1022) return x * 0x1p-1000 * power_of_2(power + 1000);
    x *= 0x1p-1000;
  }
  return x * power_of_2(power);
}

// Rounds once, after the exact result.
double fma(double x, double y, double z) {
  if (!isfinite(x) || !isfinite(y) || !isfinite(z) || x == 0 || y == 0 || z == 0) return x * y + z;
  uint64_t bits[3];
  memcpy(&bits[0], &x, 8), memcpy(&bits[1], &y, 8), memcpy(&bits[2], &z, 8);
  uint64_t size[3];
  int32_t power[3];
  for (int i = 0; i < 3; i++) {
    int32_t exponent = (int32_t)(bits[i] >> 52 & 0x7ff);
    size[i] = (bits[i] & 0xfffffffffffff) | (exponent == 0 ? 0 : (uint64_t)1 << 52);
    int32_t shift = __builtin_clzll(size[i]) - 11;
    size[i] <<= shift;
    power[i] = (exponent == 0 ? 1 : exponent) - 1075 - shift;
  }
  // Both numbers get their first bit at 125 or right below it, so that their sum still fits.
  unsigned __int128 a = (unsigned __int128)size[0] * size[1] << 20, b = (unsigned __int128)size[2] << 72;
  int32_t of_a = power[0] + power[1] - 20, of_b = power[2] - 72;
  bool a_negative = (bits[0] ^ bits[1]) >> 63, b_negative = bits[2] >> 63;
  if (of_a < of_b) {
    unsigned __int128 other = a;
    a = b, b = other;
    int32_t old = of_a;
    of_a = of_b, of_b = old;
    bool was_negative = a_negative;
    a_negative = b_negative, b_negative = was_negative;
  }
  int32_t apart = of_a - of_b;
  // What falls out only matters as a last bit.
  if (apart > 126) b = 1;
  else if (apart > 0) b = b >> apart | ((b & (((unsigned __int128)1 << apart) - 1)) != 0);
  unsigned __int128 sum;
  bool is_negative = a_negative;
  if (a_negative == b_negative) sum = a + b;
  else if (a >= b) sum = a - b;
  else sum = b - a, is_negative = b_negative;
  if (sum == 0) return 0;
  uint64_t high = (uint64_t)(sum >> 64);
  int32_t width = high != 0 ? 128 - __builtin_clzll(high) : 64 - __builtin_clzll((uint64_t)sum);
  int32_t cut = width - 53 > -1074 - of_a ? width - 53 : -1074 - of_a;
  uint64_t kept;
  if (cut > 127) return is_negative ? -0.0 : 0.0;
  if (cut > 0) {
    kept = (uint64_t)(sum >> cut);
    unsigned __int128 rest = sum & (((unsigned __int128)1 << cut) - 1), half = (unsigned __int128)1 << (cut - 1);
    if (rest > half || (rest == half && (kept & 1) != 0)) kept++;
  } else kept = (uint64_t)sum, cut = 0;
  double result = (double)kept;
  int32_t scale = of_a + cut;
  for (; scale > 1000; scale -= 1000) result *= 0x1p1000;
  for (; scale < -1000; scale += 1000) result *= 0x1p-1000;
  uint64_t factor = (uint64_t)(scale + 1023) << 52;
  double last;
  memcpy(&last, &factor, 8);
  result *= last;
  return is_negative ? -result : result;
}

float fmaf(float x, float y, float z) {
  double product = (double)x * y, sum = product + z;
  if (!isfinite(sum)) return (float)sum;
  double part = sum - product, error = (product - (sum - part)) + (z - part);
  uint64_t bits;
  memcpy(&bits, &sum, 8);
  // An odd last bit tells the second rounding that something was cut off.
  if (error != 0 && (bits & 1) == 0) bits += (sum > 0) == (error > 0) ? 1 : -1;
  memcpy(&sum, &bits, 8);
  return (float)sum;
}

// Numbers of 128 bits, for which the compiler calls these.

typedef union {
  unsigned __int128 all;
  struct { uint64_t low, high; };
} Wide;

__int128 __multi3(__int128 a, __int128 b) {
  Wide x = {.all = (unsigned __int128)a}, y = {.all = (unsigned __int128)b}, result;
  uint64_t mask = 0xffffffff;
  uint64_t x0 = x.low & mask, x1 = x.low >> 32, y0 = y.low & mask, y1 = y.low >> 32;
  uint64_t first = x0 * y0, second = x1 * y0 + (first >> 32), third = x0 * y1 + (second & mask);
  result.low = third << 32 | (first & mask);
  result.high = x1 * y1 + (second >> 32) + (third >> 32) + x.low * y.high + x.high * y.low;
  return (__int128)result.all;
}

__int128 __ashlti3(__int128 a, int by) {
  Wide x = {.all = (unsigned __int128)a};
  if (by >= 64) x.high = x.low << (by - 64), x.low = 0;
  else if (by > 0) x.high = x.high << by | x.low >> (64 - by), x.low <<= by;
  return (__int128)x.all;
}

unsigned __int128 __lshrti3(unsigned __int128 a, int by) {
  Wide x = {.all = a};
  if (by >= 64) x.low = x.high >> (by - 64), x.high = 0;
  else if (by > 0) x.low = x.low >> by | x.high << (64 - by), x.high >>= by;
  return x.all;
}

__int128 __ashrti3(__int128 a, int by) {
  Wide x = {.all = (unsigned __int128)a};
  if (by >= 64) x.low = (uint64_t)((int64_t)x.high >> (by - 64)), x.high = (uint64_t)((int64_t)x.high >> 63);
  else if (by > 0) x.low = x.low >> by | x.high << (64 - by), x.high = (uint64_t)((int64_t)x.high >> by);
  return (__int128)x.all;
}

unsigned __int128 __udivmodti4(unsigned __int128 a, unsigned __int128 b, unsigned __int128 *rest) {
  Wide x = {.all = a}, y = {.all = b}, quotient = {.all = 0}, left = {.all = 0};
  if (x.high == 0 && y.high == 0) {
    quotient.low = x.low / y.low;
    left.low = x.low % y.low;
  } else {
    int start = x.high != 0 ? 127 - __builtin_clzll(x.high) : 63 - __builtin_clzll(x.low | 1);
    for (int i = start; i >= 0; i--) {
      uint64_t bit = i >= 64 ? x.high >> (i - 64) & 1 : x.low >> i & 1;
      left.high = left.high << 1 | left.low >> 63;
      left.low = left.low << 1 | bit;
      if (left.high > y.high || (left.high == y.high && left.low >= y.low)) {
        left.high -= y.high + (left.low < y.low);
        left.low -= y.low;
        if (i >= 64) quotient.high |= (uint64_t)1 << (i - 64);
        else quotient.low |= (uint64_t)1 << i;
      }
    }
  }
  if (rest != NULL) *rest = left.all;
  return quotient.all;
}

unsigned __int128 __udivti3(unsigned __int128 a, unsigned __int128 b) { return __udivmodti4(a, b, NULL); }

unsigned __int128 __umodti3(unsigned __int128 a, unsigned __int128 b) {
  unsigned __int128 rest;
  __udivmodti4(a, b, &rest);
  return rest;
}

// Output. The page collects the pieces.

// The only files are those of `keep.c`, and they are in memory.
struct File {
  const char *name;
  char *bytes;
  size_t length, room, at;
  bool is_there;
};
static struct File files[] = {{.name = "./values"}, {.name = "./next"}, {.name = "./notes"}};
static bool keeps_values;
#define IS_FILE(file) ((file) >= files && (file) < files + 3)

// From now on, the program is one of 'jez repl', and these are the values from before, if there are any.
void jez_web_keeps(char *bytes, size_t size) {
  keeps_values = true;
  if (size > 0) files[0] = (struct File){.name = files[0].name, .bytes = bytes, .length = size, .room = size, .is_there = true};
}
char *jez_web_file(int32_t index) { return files[index].is_there ? files[index].bytes : NULL; }
size_t jez_web_file_size(int32_t index) { return files[index].length; }

static size_t write_file(FILE *file, const void *data, size_t size) {
  if (file->length + size > file->room) {
    file->room = (file->length + size) * 2 + 1024;
    file->bytes = realloc(file->bytes, file->room);
    if (file->bytes == NULL) return 0;
  }
  memcpy(file->bytes + file->length, data, size);
  file->length += size;
  return size;
}

size_t fwrite(const void *data, size_t size, size_t count, FILE *file) {
  if (IS_FILE(file)) return size == 0 ? count : write_file(file, data, size * count) / size;
  if (size * count > 0) web_write(file == stdout ? 1 : 2, data, size * count);
  return count;
}

int fputs(const char *text, FILE *file) { return (int)fwrite(text, 1, strlen(text), file); }

int fputc(int byte, FILE *file) {
  char c = (char)byte;
  fwrite(&c, 1, 1, file);
  return byte;
}

int fflush(FILE *file) { return (void)file, 0; }
FILE *fopen(const char *name, const char *mode) {
  for (struct File *file = files; keeps_values && file < files + 3; file++) {
    if (strcmp(file->name, name) != 0) continue;
    file->at = 0;
    if (mode[0] == 'w') {
      file->length = 0;
      file->is_there = true;
    }
    // So that an empty one has an address too.
    if (file->is_there && file->bytes == NULL) file->bytes = malloc(file->room = 1024);
    if (file->is_there) return file;
  }
  return errno = ENOENT, NULL;
}
size_t fread(void *data, size_t size, size_t count, FILE *file) {
  if (!IS_FILE(file) || size == 0) return 0;
  size_t left = (file->length - file->at) / size;
  if (count > left) count = left;
  memcpy(data, file->bytes + file->at, size * count);
  file->at += size * count;
  return count;
}
char *fgets(char *to, int size, FILE *file) { return (void)to, (void)size, (void)file, NULL; }
int fclose(FILE *file) { return (void)file, 0; }
int ferror(FILE *file) { return (void)file, 0; }
int fseek(FILE *file, long place, int from) { return (void)file, (void)place, (void)from, -1; }
long ftell(FILE *file) { return (void)file, -1; }
void rewind(FILE *file) { (void)file; }

ssize_t getline(char **line, size_t *capacity, FILE *file) {
  (void)file;
  int32_t size = web_line();
  if (size < 0) return -1;
  if (*capacity < (size_t)size + 1) {
    *capacity = (size_t)size + 1;
    *line = realloc(*line, *capacity);
    if (*line == NULL) return -1;
  }
  web_take(*line);
  (*line)[size] = 0;
  return size;
}

typedef struct {
  char *to;
  size_t room, size;
} Printed;

static void print(Printed *out, const char *bytes, size_t size) {
  for (size_t i = 0; i < size; i++, out->size++)
    if (out->size + 1 < out->room) out->to[out->size] = bytes[i];
}

// What the runtime uses: %s, %c, %d, %u, %x and %e, with a width, a precision and the sizes 'l', 'll' and 'z'.
int vsnprintf(char *to, size_t room, const char *format, va_list arguments) {
  Printed out = {to, room, 0};
  while (*format != 0) {
    if (*format != '%') {
      print(&out, format++, 1);
      continue;
    }
    format++;
    bool has_zeros = *format == '0';
    int width = 0, precision = -1, longs = 0;
    for (; *format >= '0' && *format <= '9'; format++) width = width * 10 + (*format - '0');
    if (*format == '.') {
      format++;
      if (*format == '*') precision = va_arg(arguments, int), format++;
      else for (precision = 0; *format >= '0' && *format <= '9'; format++) precision = precision * 10 + (*format - '0');
    }
    for (; *format == 'l' || *format == 'z'; format++) longs++;
    char made[64];
    const char *start = made;
    size_t size = 0;
    char kind = *format++;
    if (kind == 's') {
      start = va_arg(arguments, const char *);
      while ((precision < 0 || size < (size_t)precision) && start[size] != 0) size++;
    } else if (kind == 'c') {
      made[0] = (char)va_arg(arguments, int);
      size = 1;
    } else if (kind == 'e') {
      double value = va_arg(arguments, double);
      size = (size_t)web_digits(value, precision < 0 ? 6 : precision, made);
    } else if (kind == 'd' || kind == 'u' || kind == 'x') {
      unsigned long long value;
      bool is_negative = false;
      if (kind == 'd') {
        long long whole = longs > 1 ? va_arg(arguments, long long) : va_arg(arguments, int);
        is_negative = whole < 0;
        value = is_negative ? 0 - (unsigned long long)whole : (unsigned long long)whole;
      } else value = longs > 1 ? va_arg(arguments, unsigned long long) : va_arg(arguments, unsigned);
      char *at = made + sizeof made;
      unsigned base = kind == 'x' ? 16 : 10;
      do *--at = "0123456789abcdef"[value % base], value /= base;
      while (value != 0);
      if (has_zeros) while (made + sizeof made - at + is_negative < width) *--at = '0';
      if (is_negative) *--at = '-';
      start = at;
      size = (size_t)(made + sizeof made - at);
    } else made[0] = kind, size = 1;
    for (size_t i = size; i < (size_t)width; i++) print(&out, " ", 1);
    print(&out, start, size);
  }
  if (room > 0) to[out.size < room ? out.size : room - 1] = 0;
  return (int)out.size;
}

int snprintf(char *to, size_t size, const char *format, ...) {
  va_list arguments;
  va_start(arguments, format);
  int result = vsnprintf(to, size, format, arguments);
  va_end(arguments);
  return result;
}

int fprintf(FILE *file, const char *format, ...) {
  // The names of types in the notes of `keep.c` can be long.
  char text[4096];
  va_list arguments;
  va_start(arguments, format);
  int result = vsnprintf(text, sizeof text, format, arguments);
  va_end(arguments);
  fputs(text, file);
  return result;
}

// Time and the system

int clock_gettime(clockid_t clock, struct timespec *now) {
  int64_t nanoseconds = (int64_t)(web_clock(clock) * 1e6);
  *now = (struct timespec){nanoseconds / 1000000000, (long)(nanoseconds % 1000000000)};
  return 0;
}

// 'runtime.js' waits in another way.
int nanosleep(const struct timespec *wanted, struct timespec *rest) { return (void)wanted, (void)rest, 0; }

time_t time(time_t *now) {
  time_t result = (time_t)(web_clock(CLOCK_REALTIME) / 1000);
  if (now != NULL) *now = result;
  return result;
}

struct tm *gmtime_r(const time_t *time, struct tm *result) {
  int64_t days = *time / 86400, seconds = *time % 86400;
  if (seconds < 0) seconds += 86400, days--;
  // Years that begin in March, in groups of 400.
  int64_t from = days + 719468, era = (from >= 0 ? from : from - 146096) / 146097, day = from - era * 146097;
  int64_t year = (day - day / 1460 + day / 36524 - day / 146096) / 365, rest = day - (365 * year + year / 4 - year / 100);
  int64_t month = (5 * rest + 2) / 153;
  result->tm_mday = (int)(rest - (153 * month + 2) / 5 + 1);
  result->tm_mon = (int)(month < 10 ? month + 2 : month - 10);
  result->tm_year = (int)(year + era * 400 + (month >= 10) - 1900);
  result->tm_wday = (int)(((days + 4) % 7 + 7) % 7);
  result->tm_yday = 0;
  result->tm_isdst = 0;
  result->tm_hour = (int)(seconds / 3600);
  result->tm_min = (int)(seconds / 60 % 60);
  result->tm_sec = (int)(seconds % 60);
  return result;
}

int getentropy(void *data, size_t size) { return web_random(data, size), 0; }

// The only variables are the time zone of the reader, and the folder of `keep.c`.
char *getenv(const char *name) {
  static char zone[64], folder[] = ".";
  if (strcmp(name, "JEZ_REPL") == 0) return keeps_values ? folder : NULL;
  if (strcmp(name, "TZ") != 0) return NULL;
  return web_zone(zone, sizeof zone) > 0 ? zone : NULL;
}

// The program doesn't start others.
int unsetenv(const char *name) { return (void)name, 0; }
