// The part of every jez program that is written in C. The compiler links it in.

#include <math.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void jez_write_text(const char *text, int64_t length) {
  fwrite(text, 1, (size_t)length, stdout);
}

void jez_write_bool(bool value) { fputs(value ? "true" : "false", stdout); }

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
  fwrite(start, 1, (size_t)(buffer + sizeof buffer - start), stdout);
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
    fputs("0.", stdout);
    for (int i = whole; i < 0; i++) putchar('0');
    fwrite(digits, 1, (size_t)count, stdout);
  } else {
    for (int i = 0; i < whole; i++) putchar(i < count ? digits[i] : '0');
    putchar('.');
    if (count > whole)
      fwrite(digits + whole, 1, (size_t)(count - whole), stdout);
    else
      putchar('0');
  }
  if (!plain) printf("E%d", exponent);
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

static bool reads_back(const char *text, double value, bool single) {
  return single ? strtof(text, NULL) == (float)value : strtod(text, NULL) == value;
}

// Looks for the fewest digits that read back as the same number. It starts at
// two digits because Scala does: the smallest double is 4.9E-324.
static void write_decimal(double value, bool single) {
  if (isnan(value)) {
    fputs("NaN", stdout);
    return;
  }
  if (signbit(value)) {
    putchar('-');
    value = -value;
  }
  if (isinf(value)) {
    fputs("Infinity", stdout);
    return;
  }
  if (value == 0) {
    fputs("0.0", stdout);
    return;
  }
  char text[32];
  int most = single ? 8 : 16;
  for (int decimals = 1; decimals <= most; decimals++) {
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

_Noreturn void jez_stop(const char *message, int64_t length) {
  fflush(stdout);
  fwrite(message, 1, (size_t)length, stderr);
  fputc('\n', stderr);
  exit(1);
}
