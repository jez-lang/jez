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
