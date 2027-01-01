// The product of two matrices for 'jez.math.tensor'. Only programs that use it contain it.
//
// Each number of the result is the sum of its products one after the other, and each step is one 'fma', which rounds
// only once. So neither the size of the blocks, the width of the SIMD instructions nor the number of threads
// changes the result: it is the same on every system. Processors without FMA calculate it in software, which is slow.
//
// The order of the work is that of GotoBLAS: blocks of both matrices are copied so that the innermost loop reads
// them one after the other. It keeps 6 rows and 8 columns (16 of 'float') of the result in registers.

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#pragma STDC FP_CONTRACT OFF

// The start of an array, as in 'runtime.c'.
typedef struct {
  int32_t references;
  int32_t number;
  int32_t length;
  int32_t capacity;
} Array;

#define ROWS 6
#define DEPTH 256          // steps of the sums in one block
#define HEIGHT (16 * ROWS) // rows of the left matrix in one block
#define WIDTH 1024         // columns of the right matrix in one block

#define JOIN_NAMES(a, b) a##b
#define JOIN(a, b) JOIN_NAMES(a, b)

// For both: a[i, k] is at a[i * down_a + k * right_a], and b[k, j] at b[k * down_b + j * right_b].
#define DEFINE(suffix, number, COLUMNS, fma_of)                                                                         \
  typedef number JOIN(Wide, suffix) __attribute__((vector_size(32), aligned(sizeof(number))));                         \
  /* Adds to 6 rows, which are 'next' numbers apart. */                                                                \
  TARGET static void JOIN(kernel, suffix)(int64_t depth, const number *restrict a, const number *restrict b, number *restrict into, int64_t next) { \
    enum { LANES = 32 / sizeof(number), PARTS = COLUMNS / LANES };                                                      \
    JOIN(Wide, suffix) sums[ROWS][PARTS], row[PARTS];                                                                   \
    for (int i = 0; i < ROWS; i++) memcpy(sums[i], into + i * next, sizeof sums[i]);                                    \
    for (int64_t k = 0; k < depth; k++) {                                                                               \
      memcpy(row, b + k * COLUMNS, sizeof row);                                                                         \
      _Pragma("clang loop unroll(full)")                                                                                \
      for (int i = 0; i < ROWS; i++) {                                                                                  \
        number one = a[k * ROWS + i];                                                                                   \
        _Pragma("clang loop unroll(full)")                                                                              \
        for (int p = 0; p < PARTS; p++) ADD_PRODUCT(sums[i][p], one, row[p], LANES, fma_of);                            \
      }                                                                                                                 \
    }                                                                                                                   \
    for (int i = 0; i < ROWS; i++) memcpy(into + i * next, sums[i], sizeof sums[i]);                                    \
  }                                                                                                                     \
  TARGET static void JOIN(product, suffix)(const number *a, int64_t down_a, int64_t right_a, const number *b, int64_t down_b, int64_t right_b, \
                                           number *into, int64_t rows, int64_t middle, int64_t columns, number *room_a, number *room_b) { \
    for (int64_t left = 0; left < columns; left += WIDTH) {                                                             \
      int64_t width = columns - left < WIDTH ? columns - left : WIDTH;                                                  \
      for (int64_t from = 0; from < middle; from += DEPTH) {                                                            \
        int64_t depth = middle - from < DEPTH ? middle - from : DEPTH;                                                  \
        for (int64_t j = 0; j < width; j += COLUMNS) {                                                                  \
          number *to = room_b + j * depth;                                                                              \
          int64_t some = width - j < COLUMNS ? width - j : COLUMNS;                                                     \
          for (int64_t k = 0; k < depth; k++) {                                                                         \
            const number *row = b + (from + k) * down_b + (left + j) * right_b;                                         \
            for (int64_t i = 0; i < some; i++) to[k * COLUMNS + i] = row[i * right_b];                                  \
            for (int64_t i = some; i < COLUMNS; i++) to[k * COLUMNS + i] = 0;                                           \
          }                                                                                                             \
        }                                                                                                               \
        for (int64_t top = 0; top < rows; top += HEIGHT) {                                                              \
          int64_t height = rows - top < HEIGHT ? rows - top : HEIGHT;                                                   \
          for (int64_t i = 0; i < height; i += ROWS) {                                                                  \
            number *to = room_a + i * depth;                                                                            \
            int64_t some = height - i < ROWS ? height - i : ROWS;                                                       \
            for (int64_t r = 0; r < ROWS; r++) {                                                                        \
              const number *row = a + (top + i + r) * down_a + from * right_a;                                          \
              if (r < some) for (int64_t k = 0; k < depth; k++) to[k * ROWS + r] = row[k * right_a];                    \
              else for (int64_t k = 0; k < depth; k++) to[k * ROWS + r] = 0;                                            \
            }                                                                                                           \
          }                                                                                                             \
          for (int64_t j = 0; j < width; j += COLUMNS) {                                                                \
            int64_t wide = width - j < COLUMNS ? width - j : COLUMNS;                                                   \
            for (int64_t i = 0; i < height; i += ROWS) {                                                                \
              int64_t high = height - i < ROWS ? height - i : ROWS;                                                     \
              number *to = into + (top + i) * columns + left + j;                                                       \
              if (wide == COLUMNS && high == ROWS) {                                                                    \
                JOIN(kernel, suffix)(depth, room_a + i * depth, room_b + j * depth, to, columns);                       \
                continue;                                                                                               \
              }                                                                                                         \
              number edge[ROWS * COLUMNS] = {0};                                                                        \
              for (int64_t r = 0; r < high; r++) memcpy(edge + r * COLUMNS, to + r * columns, (size_t)wide * sizeof(number)); \
              JOIN(kernel, suffix)(depth, room_a + i * depth, room_b + j * depth, edge, COLUMNS);                       \
              for (int64_t r = 0; r < high; r++) memcpy(to + r * columns, edge + r * COLUMNS, (size_t)wide * sizeof(number)); \
            }                                                                                                           \
          }                                                                                                             \
        }                                                                                                               \
      }                                                                                                                 \
    }                                                                                                                   \
  }

// A loop over the numbers of a vector with 'fma' is one instruction where the processor has it.
#define ADD_PRODUCT(sum, one, others, lanes, fma_of) \
  for (int l = 0; l < (lanes); l++) (sum)[l] = fma_of(one, (others)[l], (sum)[l])

#define TARGET
DEFINE(_plain, double, 8, __builtin_fma)
DEFINE(_plain_float, float, 16, __builtin_fmaf)
#if defined(__x86_64__)
#undef TARGET
#define TARGET __attribute__((target("avx2,fma")))
DEFINE(_wide, double, 8, __builtin_fma)
DEFINE(_wide_float, float, 16, __builtin_fmaf)
#define CHOOSE(wide, plain) (__builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma") ? wide : plain)
#else
#define CHOOSE(wide, plain) plain
#endif

#define DEFINE_PUBLIC(name, number, COLUMNS, wide, plain)                                                               \
  void name(const Array *a, int32_t start_a, int32_t down_a, int32_t right_a, const Array *b, int32_t start_b, int32_t down_b, int32_t right_b, \
            Array *into, int32_t start, int32_t rows, int32_t middle, int32_t columns) {                                \
    if (rows <= 0 || middle <= 0 || columns <= 0) return;                                                               \
    int64_t depth = middle < DEPTH ? middle : DEPTH, height = rows < HEIGHT ? rows : HEIGHT, width = columns < WIDTH ? columns : WIDTH; \
    size_t size_a = (size_t)((height + ROWS) * depth), size_b = (size_t)((width + COLUMNS) * depth);                    \
    number *room = malloc((size_a + size_b) * sizeof(number));                                                          \
    if (room == NULL) abort();                                                                                          \
    CHOOSE(wide, plain)((const number *)(a + 1) + start_a, down_a, right_a, (const number *)(b + 1) + start_b, down_b, right_b, \
                        (number *)(into + 1) + start, rows, middle, columns, room, room + size_a);                      \
    free(room);                                                                                                         \
  }

DEFINE_PUBLIC(jez_matrix_add, double, 8, product_wide, product_plain)
DEFINE_PUBLIC(jez_matrix_addf, float, 16, product_wide_float, product_plain_float)
