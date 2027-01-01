// The part of the C library that the runtime needs in a browser. All headers of the system lead here.
#ifndef JEZ_WEB_LIBC_H
#define JEZ_WEB_LIBC_H

#include <limits.h>
#include <stdarg.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef long ssize_t;
typedef long off_t;
typedef int64_t time_t;
typedef int clockid_t;
typedef int mode_t;

// <string.h>, <strings.h>
void *memcpy(void *restrict to, const void *restrict from, size_t size);
void *memmove(void *to, const void *from, size_t size);
void *memset(void *to, int byte, size_t size);
int memcmp(const void *a, const void *b, size_t size);
void *memchr(const void *from, int byte, size_t size);
size_t strlen(const char *text);
int strcmp(const char *a, const char *b);
int strncmp(const char *a, const char *b, size_t size);
int strncasecmp(const char *a, const char *b, size_t size);
int strcasecmp(const char *a, const char *b);
char *strchr(const char *text, int byte);
char *strrchr(const char *text, int byte);
char *strstr(const char *text, const char *part);
char *strdup(const char *text);
char *strcpy(char *restrict to, const char *restrict from);
size_t strspn(const char *text, const char *bytes);
size_t strcspn(const char *text, const char *bytes);
char *strerror(int error);

// <stdlib.h>, <malloc.h>
void *malloc(size_t size);
void *calloc(size_t count, size_t size);
void *realloc(void *data, size_t size);
void *aligned_alloc(size_t alignment, size_t size);
void free(void *data);
size_t malloc_usable_size(void *data);
#define EXIT_FAILURE 1
_Noreturn void exit(int status);
_Noreturn void _exit(int status);
_Noreturn void abort(void);
double strtod(const char *text, char **end);
float strtof(const char *text, char **end);
long strtol(const char *text, char **end, int base);
long long strtoll(const char *text, char **end, int base);
int atoi(const char *text);
long atol(const char *text);
long long atoll(const char *text);
char *getenv(const char *name);
int unsetenv(const char *name);
void qsort(void *data, size_t count, size_t size, int (*compare)(const void *, const void *));

// <stdio.h>
typedef struct File FILE;
#define stdin ((FILE *)1)
#define stdout ((FILE *)2)
#define stderr ((FILE *)3)
#define SEEK_SET 0
#define SEEK_END 2
size_t fwrite(const void *data, size_t size, size_t count, FILE *file);
size_t fread(void *data, size_t size, size_t count, FILE *file);
int fputs(const char *text, FILE *file);
int fputc(int byte, FILE *file);
int fflush(FILE *file);
FILE *fopen(const char *name, const char *mode);
char *fgets(char *to, int size, FILE *file);
int fclose(FILE *file);
int ferror(FILE *file);
int fseek(FILE *file, long place, int from);
long ftell(FILE *file);
void rewind(FILE *file);
ssize_t getline(char **line, size_t *capacity, FILE *file);
int fprintf(FILE *file, const char *format, ...) __attribute__((format(printf, 2, 3)));
#define printf(...) fprintf(stdout, __VA_ARGS__)
int snprintf(char *to, size_t size, const char *format, ...) __attribute__((format(printf, 3, 4)));
int vsnprintf(char *to, size_t size, const char *format, va_list arguments);
#define flockfile(file) ((void)(file))
#define funlockfile(file) ((void)(file))

// <errno.h>
extern int errno;
#define ENOENT 2
#define EINTR 4
#define EACCES 13
#define ENOTDIR 20
#define EISDIR 21

// <time.h>
struct timespec { time_t tv_sec; long tv_nsec; };
struct tm { int tm_sec, tm_min, tm_hour, tm_mday, tm_mon, tm_year, tm_wday, tm_yday, tm_isdst; };
#define CLOCK_REALTIME 0
#define CLOCK_MONOTONIC 1
#define CLOCK_BOOTTIME 1
int clock_gettime(clockid_t clock, struct timespec *now);
int nanosleep(const struct timespec *time, struct timespec *rest);
time_t time(time_t *now);
struct tm *gmtime_r(const time_t *time, struct tm *result);

// <unistd.h>, <fcntl.h>, without any files
#define O_RDONLY 0
#define O_WRONLY 1
#define O_CREAT 64
#define O_TRUNC 512
#define O_CLOEXEC 0
#define PATH_MAX 1024
static inline int open(const char *name, int flags, ...) { return (void)name, (void)flags, errno = ENOENT, -1; }
static inline int close(int file) { return (void)file, 0; }
static inline ssize_t write(int file, const void *data, size_t size) { return (void)file, (void)data, (void)size, -1; }
static inline ssize_t read(int file, void *data, size_t size) { return (void)file, (void)data, (void)size, -1; }
static inline off_t lseek(int file, off_t place, int from) { return (void)file, (void)place, (void)from, -1; }
static inline ssize_t readlink(const char *name, char *to, size_t size) { return (void)name, (void)to, (void)size, -1; }
static inline char *realpath(const char *name, char *to) { return (void)name, (void)to, (char *)NULL; }
int getentropy(void *data, size_t size);

// <pthread.h>, for one thread
typedef int pthread_mutex_t, pthread_once_t;
#define PTHREAD_MUTEX_INITIALIZER 0
#define PTHREAD_ONCE_INIT 0
static inline int pthread_mutex_lock(pthread_mutex_t *lock) { return (void)lock, 0; }
static inline int pthread_mutex_unlock(pthread_mutex_t *lock) { return (void)lock, 0; }
static inline int pthread_once(pthread_once_t *once, void (*work)(void)) {
  if (*once == 0) *once = 1, work();
  return 0;
}

// <math.h>, <fenv.h>. There is only one way to round.
#define NAN __builtin_nanf("")
#define INFINITY __builtin_inff()
#define HUGE_VAL __builtin_inf()
#define HUGE_VALF __builtin_inff()
#define isfinite(x) __builtin_isfinite(x)
#define isnan(x) __builtin_isnan(x)
#define isinf(x) __builtin_isinf(x)
#define signbit(x) __builtin_signbit(x)
double fabs(double x);
float fabsf(float x);
double sqrt(double x);
float sqrtf(float x);
double floor(double x);
double ceil(double x);
double rint(double x);
double copysign(double x, double y);
double round(double x);
float roundf(float x);
double fmin(double x, double y);
double fmax(double x, double y);
float fminf(float x, float y);
float fmaxf(float x, float y);
double ldexp(double x, int power);
double nan(const char *text);
float nanf(const char *text);
extern int signgam;
double fma(double x, double y, double z);
float fmaf(float x, float y, float z);
#define FE_TONEAREST 0
#define FE_UPWARD 1
#define FE_DOWNWARD 2
#define FE_TOWARDZERO 3
#define FE_INEXACT 0
#define FE_UNDERFLOW 0
#define FE_OVERFLOW 0
#define FE_INVALID 0
#define FE_DIVBYZERO 0
#define FE_ALL_EXCEPT 0
typedef int fenv_t, fexcept_t;
#define feraiseexcept(x) ((void)(x), 0)
#define feclearexcept(x) ((void)(x), 0)
#define fetestexcept(x) ((void)(x), 0)
#define feholdexcept(x) ((void)(x), 0)
#define feupdateenv(x) ((void)(x), 0)
#define fegetround() 0
#define fesetround(x) ((void)(x), 0)
#define fegetexceptflag(flag, x) ((void)(flag), (void)(x), 0)
#define fesetexceptflag(flag, x) ((void)(flag), (void)(x), 0)

// <inttypes.h>
#define PRId64 "lld"
#define PRIu64 "llu"
#define PRIx64 "llx"

// <setjmp.h>
typedef struct { void *function; uint32_t label; struct { void *buffer; int value; } thrown; } jmp_buf[1];
int setjmp(jmp_buf buffer) __attribute__((returns_twice));
_Noreturn void longjmp(jmp_buf buffer, int value);

#define assert(x) ((void)0)

#endif
