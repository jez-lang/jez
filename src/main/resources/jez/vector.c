// The functions of 'jez.math.vector' that go through a whole array. Each
// program gets only those that it uses: this file is compiled once for each,
// with its name as 'FUNCTION'.
//
// The calculations have no branches and use no tables, so clang turns the loops
// into SIMD instructions. They don't use FMA either. So the results are the
// same for every width of these instructions, and on every system. The few
// numbers that the calculation doesn't work for go to CORE-MATH.
//
// 'exp' is a polynomial (minimax, degree 9 after the first two terms). 'log',
// 'sin' and 'cos' use the coefficients of FreeBSD's msun, which has this notice:
//
//   Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
//   Developed at SunPro, a Sun Microsystems, Inc. business.
//   Permission to use, copy, modify, and distribute this software is freely
//   granted, provided that this notice is preserved.

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#pragma STDC FP_CONTRACT OFF

// The start of an array, as in 'runtime.c'.
typedef struct {
  int32_t references;
  int32_t number;
  int32_t length;
  int32_t capacity;
} Array;

#define INLINE static inline __attribute__((always_inline))

INLINE uint64_t bits_of(double x) {
  uint64_t bits;
  memcpy(&bits, &x, sizeof bits);
  return bits;
}

INLINE double number_of(uint64_t bits) {
  double x;
  memcpy(&x, &bits, sizeof x);
  return x;
}

INLINE double without_sign(double x) { return number_of(bits_of(x) & ~(1ull << 63)); }

// Adding this rounds a number to a whole one, which is then in the lowest bits.
#define SHIFT 0x1.8p52
#define LN2_HIGH 0x1.62e42feep-1 // k * LN2_HIGH is exact
#define LN2_LOW 0x1.a39ef35793c76p-33

// Splits x into k * ln(2) + r and gives exp(r) - 1.
INLINE double exp_rest(double x, uint64_t *k) {
  double shifted = x * 0x1.71547652b82fep0 + SHIFT, whole = shifted - SHIFT;
  double high = x - whole * LN2_HIGH, low = whole * LN2_LOW, r = high - low;
  double error = (high - r) - low;
  double r2 = r * r, r4 = r2 * r2;
  double p = ((0x1.0000000000001p-1 + 0x1.5555555555556p-3 * r) + r2 * (0x1.5555555553d5ap-5 + 0x1.11111111109b0p-7 * r))
    + r4 * ((0x1.6c16c1788f756p-10 + 0x1.a01a01a7c6560p-13 * r) + r2 * (0x1.a019b8ff24c9bp-16 + 0x1.71de0da5c30dbp-19 * r)
      + r4 * (0x1.2891960d969fep-22 + 0x1.af38be34c9e9cp-26 * r));
  *k = bits_of(shifted) << 52;
  return r + (r2 * p + error);
}

// Each function tells whether the calculation doesn't work for its number.

INLINE double one_exp(double x, bool *fails) {
  *fails = !(without_sign(x) < 708.0);
  uint64_t k;
  double rest = exp_rest(x, &k);
  return number_of(bits_of(1.0 + rest) + k);
}

INLINE double one_tanh(double x, bool *fails) {
  *fails = false;
  double size = without_sign(x);
  uint64_t k;
  double rest = exp_rest(2.0 * (size > 22.0 ? 22.0 : size), &k);
  double power = number_of(bits_of(1.0) + k);
  double t = (power - 1.0) + power * rest;
  return number_of(bits_of(t / (t + 2.0)) | (bits_of(x) & (1ull << 63)));
}

INLINE double one_log(double x, bool *fails) {
  *fails = !(x >= 0x1p-1022 && x <= 0x1.fffffffffffffp1023);
  // Splits x into 2^k * (1 + f), with 1 + f from sqrt(1/2) to sqrt(2).
  uint64_t t = bits_of(x) - 0x3fe6a09e00000000ull + (1023ull << 52);
  double k = number_of((t >> 52) | 0x4330000000000000ull) - (0x1p52 + 1023.0);
  double f = number_of((t & 0xfffffffffffffull) + 0x3fe6a09e00000000ull) - 1.0;
  double half = 0.5 * f * f, s = f / (2.0 + f), z = s * s, w = z * z;
  double a = w * (3.999999999940941908e-01 + w * (2.222219843214978396e-01 + w * 1.531383769920937332e-01));
  double b = z * (6.666666666666735130e-01
    + w * (2.857142874366239149e-01 + w * (1.818357216161805012e-01 + w * 1.479819860511658591e-01)));
  return k * 6.93147180369123816490e-01 - ((half - (s * (half + a + b) + k * 1.90821492927058770002e-10)) - f);
}

INLINE double one_angle(double x, uint64_t quarters, bool *fails) {
  // Takes the closest multiple of pi/2 off, which leaves y + e.
  double shifted = x * 0x1.45f306dc9c883p-1 + SHIFT, k = shifted - SHIFT;
  double t = x - k * 1.57079632673412561417e+00, w = k * 6.07710050630396597660e-11, r = t - w;
  w = k * 2.02226624879595063154e-21 - ((t - r) - w);
  double y = r - w, e = (r - y) - w;
  // Large numbers, and those that are so close to a multiple that 'e' isn't enough.
  *fails = !(without_sign(x) < 1e5) | ((without_sign(y) < 0x1p-30) & (k != 0.0));
  double z = y * y, v = z * y;
  double p = 8.33333333332248946124e-03 + z * (-1.98412698298579493134e-04
    + z * (2.75573137070700676789e-06 + z * (-2.50507602534068634195e-08 + z * 1.58969099521155010221e-10)));
  double sine = y - ((z * (0.5 * e - v * p) - e) + v * 1.66666666666666324348e-01);
  double q = z * (4.16666666666666019037e-02 + z * (-1.38888888888741095749e-03 + z * (2.48015872894767294178e-05
    + z * (-2.75573143513906633035e-07 + z * (2.08757232129817482790e-09 + z * -1.13596475577881948265e-11)))));
  double half = 0.5 * z, rest = 1.0 - half;
  double cosine = rest + (((1.0 - rest) - half) + (z * q - y * e));
  quarters += bits_of(shifted);
  uint64_t is_cosine = 0 - (quarters & 1);
  return number_of(((bits_of(sine) & ~is_cosine) | (bits_of(cosine) & is_cosine)) ^ ((quarters & 2) << 62));
}

INLINE double one_sin(double x, bool *fails) { return one_angle(x, 0, fails); }
INLINE double one_cos(double x, bool *fails) { return one_angle(x, 1, fails); }

INLINE double one_sqrt(double x, bool *fails) {
  *fails = !(x >= 0.0);
  return __builtin_sqrt(x);
}
#define cr_sqrt sqrt
#define cr_sqrtf sqrtf

#define JOIN_NAMES(a, b, c) a##b##c
#define JOIN(a, b, c) JOIN_NAMES(a, b, c)
#define ONE JOIN(one_, FUNCTION, )
#define PUBLIC(suffix) JOIN(jez_vector_, FUNCTION, suffix)
#define BLOCK 256

// Fills 'results', which is as long as 'numbers'. Returns the first index where
// there is no result though there was a number, or -1.
#define DEFINE(name, attributes, number, exact)                                         \
  number exact(number);                                                                 \
  attributes static int32_t name(const Array *numbers, Array *results) {                \
    const number *restrict from = (const number *)(numbers + 1);                        \
    number *restrict to = (number *)(results + 1);                                      \
    int32_t missing = -1;                                                               \
    for (int64_t start = 0; start < numbers->length; start += BLOCK) {                  \
      int64_t rest = numbers->length - start, size = rest < BLOCK ? rest : BLOCK;       \
      uint64_t any = 0;                                                                 \
      for (int64_t i = start; i < start + size; i++) {                                  \
        bool fails;                                                                     \
        to[i] = (number)ONE((double)from[i], &fails);                                   \
        any |= fails;                                                                   \
      }                                                                                 \
      if (__builtin_expect(any == 0, 1)) continue;                                      \
      for (int64_t i = start; i < start + size; i++) {                                  \
        bool fails;                                                                     \
        ONE((double)from[i], &fails);                                                   \
        if (!fails) continue;                                                           \
        to[i] = exact(from[i]);                                                         \
        if (missing < 0 && to[i] != to[i] && from[i] == from[i]) missing = (int32_t)i;  \
      }                                                                                 \
    }                                                                                   \
    return missing;                                                                     \
  }

DEFINE(all, , double, JOIN(cr_, FUNCTION, ))
DEFINE(all_float, , float, JOIN(cr_, FUNCTION, f))

#if defined(__x86_64__) && !defined(JEZ_NO_FMA)
#define WIDE __attribute__((target("avx2")))
DEFINE(all_wide, WIDE, double, JOIN(cr_, FUNCTION, ))
DEFINE(all_float_wide, WIDE, float, JOIN(cr_, FUNCTION, f))
#define CHOOSE(wide, narrow) (__builtin_cpu_supports("avx2") ? wide : narrow)
#else
#define CHOOSE(wide, narrow) narrow
#endif

int32_t PUBLIC()(const Array *numbers, Array *results) { return CHOOSE(all_wide, all)(numbers, results); }
int32_t PUBLIC(f)(const Array *numbers, Array *results) { return CHOOSE(all_float_wide, all_float)(numbers, results); }
