// Whole numbers in 'jez.math'.

#define FIRST_ONE(number) __builtin_ctzll(number)

// The result is only too big, and then negative, if one number is the smallest
// Long and the other one is that too, or 0.
int64_t jez_math_gcd(int64_t first, int64_t second) {
  uint64_t a = first < 0 ? 0 - (uint64_t)first : (uint64_t)first;
  uint64_t b = second < 0 ? 0 - (uint64_t)second : (uint64_t)second;
  if (a == 0 || b == 0) return (int64_t)(a | b);
  // Takes common factors of 2 out, and then subtracts odd numbers, which leaves an even one.
  int shift = FIRST_ONE(a | b);
  b >>= FIRST_ONE(b);
  while (a != 0) {
    a >>= FIRST_ONE(a);
    uint64_t difference = a > b ? a - b : b - a;
    b = a < b ? a : b;
    a = difference;
  }
  return (int64_t)(b << shift);
}

static bool find_lcm(int64_t first, int64_t second, uint64_t *result) {
  *result = 0;
  if (first == 0 || second == 0) return true;
  uint64_t a = first < 0 ? 0 - (uint64_t)first : (uint64_t)first;
  uint64_t b = second < 0 ? 0 - (uint64_t)second : (uint64_t)second;
  return !__builtin_mul_overflow(a / (uint64_t)jez_math_gcd(first, second), b, result) && *result <= INT64_MAX;
}

int64_t jez_math_lcm(int64_t first, int64_t second) {
  uint64_t result;
  find_lcm(first, second, &result);
  return (int64_t)result;
}

bool jez_math_lcm_fits(int64_t first, int64_t second) {
  uint64_t result;
  return find_lcm(first, second, &result);
}

// Sums for 'jez.math.vector'. Each of the 16 parts adds every 16th number, so
// SIMD instructions of any width give the same result. FMA would change it.

#define PARTS 16

static double sum_of_parts(double *parts) {
  for (int size = PARTS / 2; size > 0; size /= 2) {
    for (int i = 0; i < size; i++) parts[i] += parts[i + size];
  }
  return parts[0];
}

#define DEFINE_SUM(name, parameters, length, term)                      \
  double name parameters {                                              \
    _Pragma("STDC FP_CONTRACT OFF")                                     \
    double parts[PARTS] = {0};                                          \
    int64_t start = 0;                                                  \
    for (; start + PARTS <= length; start += PARTS) {                   \
      for (int64_t i = 0; i < PARTS; i++) parts[i] += term(start + i);  \
    }                                                                   \
    for (int64_t i = start; i < length; i++) parts[i - start] += term(i); \
    return sum_of_parts(parts);                                         \
  }

#define DOUBLE_AT(array, i) ((const double *)((array) + 1))[i]
#define FLOAT_AT(array, i) (double)((const float *)((array) + 1))[i]
#define ONE_DOUBLE(i) DOUBLE_AT(a, i)
#define ONE_FLOAT(i) FLOAT_AT(a, i)
#define TWO_DOUBLES(i) DOUBLE_AT(a, i) * DOUBLE_AT(b, i)
#define TWO_FLOATS(i) FLOAT_AT(a, i) * FLOAT_AT(b, i)

DEFINE_SUM(jez_math_sum, (const Array *a), a->length, ONE_DOUBLE)
DEFINE_SUM(jez_math_sumf, (const Array *a), a->length, ONE_FLOAT)
DEFINE_SUM(jez_math_dot, (const Array *a, const Array *b), a->length, TWO_DOUBLES)
DEFINE_SUM(jez_math_dotf, (const Array *a, const Array *b), a->length, TWO_FLOATS)

// Arrays of 'Half'. The results are 'Float', because sums can get larger than a 'Half'.
#if defined(__aarch64__)
#define HALF_AT(array, i) (float)((const __fp16 *)((array) + 1))[i]
#else
#define HALF_AT(array, i) half_to_single(((const uint16_t *)((array) + 1))[i])
#endif
#define ONE_HALF(i) (double)HALF_AT(a, i)
#define TWO_HALVES(i) (double)HALF_AT(a, i) * (double)HALF_AT(b, i)

static DEFINE_SUM(half_sum, (const Array *a), a->length, ONE_HALF)
static DEFINE_SUM(half_dot, (const Array *a, const Array *b), a->length, TWO_HALVES)
float jez_math_half_sum(const Array *a) { return (float)half_sum(a); }
float jez_math_half_dot(const Array *a, const Array *b) { return (float)half_dot(a, b); }

void jez_math_from_halves(const Array *numbers, Array *results) {
  float *restrict to = (float *)(results + 1);
  for (int64_t i = 0; i < numbers->length; i++) to[i] = HALF_AT(numbers, i);
}

void jez_math_to_halves(const Array *numbers, Array *results) {
  const float *from = (const float *)(numbers + 1);
#if defined(__aarch64__)
  __fp16 *restrict to = (__fp16 *)(results + 1);
  for (int64_t i = 0; i < numbers->length; i++) to[i] = (__fp16)from[i];
#else
  uint16_t *restrict to = (uint16_t *)(results + 1);
  for (int64_t i = 0; i < numbers->length; i++) to[i] = single_to_half(from[i]);
#endif
}
