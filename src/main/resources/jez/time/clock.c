// The clocks of 'jez.time'.

static int64_t read_clock(clockid_t clock) {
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
