// The clocks of 'jez.time'.

static int64_t read_clock(clockid_t clock) {
#ifdef JEZ_THREADS
  if (IS_SIMULATED) return clock_steady();
#endif
  struct timespec now;
  clock_gettime(clock, &now);
  return (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

// Nanoseconds since 1970.
int64_t jez_clock_now(void) { return read_clock(CLOCK_REALTIME); }

// Nanoseconds since some moment. This clock never jumps, and also counts while the computer sleeps.
int64_t jez_clock_steady(void) {
#ifdef __APPLE__
  return read_clock(CLOCK_MONOTONIC);
#else
  return read_clock(CLOCK_BOOTTIME);
#endif
}

int32_t jez_clock_sleep(int64_t seconds, int32_t nanoseconds) {
  fflush(stdout);
#ifdef JEZ_THREADS
  if (sleep_in_fiber(seconds, nanoseconds)) return 0;
#endif
  struct timespec rest = {(time_t)seconds, nanoseconds};
  while (nanosleep(&rest, &rest) != 0 && errno == EINTR) {
  }
  return 0;
}

// The usual texts for dates and times. 'jez.time' does the rest, such as errors and patterns.

static int32_t digits_at(const char *at, int32_t count) {
  int32_t result = 0;
  for (int32_t i = 0; i < count; i++) {
    if (!is_digit(at[i])) return -1;
    result = result * 10 + (at[i] - '0');
  }
  return result;
}

// Reads '2026-12-24' as 20261224. A time has to follow, unless this is the `whole` text. Returns -1 for all others.
int32_t jez_text_iso_date(const Text *text, bool whole) {
  const char *at = text->bytes;
  if (whole ? text->length != 10 : text->length < 11 || (at[10] != 'T' && at[10] != ' ')) return -1;
  int32_t year = digits_at(at, 4), month = digits_at(at + 5, 2), day = digits_at(at + 8, 2);
  if (year < 0 || at[4] != '-' || month < 1 || month > 12 || at[7] != '-' || day < 1) return -1;
  // Later days need a look at the month, and get it in 'jez.time' for the 29th of February.
  int32_t most = month == 2 ? 28 : month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31;
  return day > most ? -1 : year * 10000 + month * 100 + day;
}

// Reads '18:30', '18:30:05' or '18:30:05.123' from a position on, as nanoseconds since midnight.
int64_t jez_text_iso_time(const Text *text, int32_t start, bool has_z) {
  const char *at = text->bytes + start, *end = text->bytes + text->length - has_z;
  if (end - at < 5 || (has_z && *end != 'Z')) return -1;
  int32_t hour = digits_at(at, 2), minute = digits_at(at + 3, 2), second = 0, nanos = 0;
  if (hour < 0 || hour > 23 || at[2] != ':' || minute < 0 || minute > 59) return -1;
  at += 5;
  if (at < end) {
    if (end - at < 3 || *at != ':' || (second = digits_at(at + 1, 2)) < 0 || second > 59) return -1;
    at += 3;
  }
  if (at < end) {
    if (*at != '.' || end - at < 2 || end - at > 10) return -1;
    at++;
    if ((nanos = digits_at(at, (int32_t)(end - at))) < 0) return -1;
    for (int64_t i = end - at; i < 9; i++) nanos *= 10;
  }
  return ((hour * 60 + minute) * 60 + (int64_t)second) * 1000000000 + nanos;
}

// '2026-12-24', for a year from 0 to 9999.
Text *jez_text_of_date(int32_t year, int32_t month, int32_t day) {
  char bytes[10] = {(char)('0' + year / 1000), (char)('0' + year / 100 % 10), (char)('0' + year / 10 % 10), (char)('0' + year % 10), '-',
                    (char)('0' + month / 10), (char)('0' + month % 10), '-', (char)('0' + day / 10), (char)('0' + day % 10)};
  return text_of(bytes, 10);
}

// '18:30:05', or '18:30'.
Text *jez_text_of_time(int32_t hour, int32_t minute, int32_t second, bool has_seconds) {
  char bytes[8] = {(char)('0' + hour / 10), (char)('0' + hour % 10), ':', (char)('0' + minute / 10), (char)('0' + minute % 10), ':',
                   (char)('0' + second / 10), (char)('0' + second % 10)};
  return text_of(bytes, has_seconds ? 8 : 5);
}
