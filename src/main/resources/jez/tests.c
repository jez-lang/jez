// Tests that run several times, each time with other inputs or another order of tasks.
//
// Whatever can differ between two runs is a choice: a number below some bound. A run is the
// list of its choices, so the same list gives the same run again. 'TestRunner.scala' looks for
// a shorter list with smaller numbers that still fails. That is why 0 always stands for the
// simplest answer, such as an empty collection or the task that has waited longest.
//
// The arguments of the program are the index of the test, and then either the first seed, the
// number of runs and a file, or '=', a file with choices and a file. The last file gets the number of the run,
// and with a single run also its choices.

#include <errno.h>
#include <fcntl.h>
#include <time.h>

typedef struct {
  uint64_t value, bound;  // The bound is 0 for all 64 bits.
} Choice;

static struct {
  pthread_mutex_t lock;
  bool is_known;  // whether the arguments have been read
  bool is_given;  // whether the choices are
  int64_t seed, count, run;
  uint64_t state;
  int64_t made;  // choices in this run
  Choice *given;
  int64_t given_count;
  int file;
  int64_t ends_at;
} choices = {.lock = PTHREAD_MUTEX_INITIALIZER, .run = -1, .count = 1, .file = -1};

// After this many, everything is the simplest.
#define MOST_CHOICES 100000
// What follows the given choices is the simplest too. Such a run may never end, so this is the most.
#define MOST_ADDED 10000000
#define TOO_SHORT 97
#define MOST_TIME ((int64_t)10000000000)

static int64_t real_clock(void) {
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  return (int64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

// SplitMix64
static uint64_t next_random(void) {
  uint64_t x = choices.state += 0x9E3779B97F4A7C15;
  x = (x ^ x >> 30) * 0xBF58476D1CE4E5B9;
  x = (x ^ x >> 27) * 0x94D049BB133111EB;
  return x ^ x >> 31;
}

static void record(const void *data, size_t size) {
  if (choices.file >= 0 && write(choices.file, data, (unsigned)size) != (int64_t)size) jez_stop("can't write the choices of a test", 34);
}

static void read_choices(const char *name) {
  FILE *file = fopen(name, "rb");
  if (file == NULL) jez_stop("can't read the choices of a test", 33);
  fseek(file, 0, SEEK_END);
  long size = ftell(file);
  rewind(file);
  choices.given = malloc((size_t)size + 1);
  if (choices.given == NULL) out_of_memory();
  choices.given_count = (int64_t)(fread(choices.given, 1, (size_t)size, file) / sizeof(Choice));
  fclose(file);
}

// Takes `random` if nothing has been decided yet. Needs the lock.
static uint64_t choose_one(uint64_t bound, uint64_t random) {
  int64_t at = choices.made++;
  uint64_t value = 0;
  if (choices.is_given) {
    if (at < choices.given_count) value = choices.given[at].value;
    else if (at - choices.given_count > MOST_ADDED) _exit(TOO_SHORT);
    if (bound != 0 && value >= bound) value = bound - 1;
  } else if (at < MOST_CHOICES) value = random;
  if (choices.count == 1 && at < MOST_CHOICES) record(&(Choice){value, bound}, sizeof(Choice));
  return value;
}

static uint64_t choose(uint64_t bound) {
  pthread_mutex_lock(&choices.lock);
  uint64_t random = next_random();
  uint64_t result = choose_one(bound, bound == 0 ? random : random % bound);
  pthread_mutex_unlock(&choices.lock);
  return result;
}

static void begin_simulated_run(void);  // in 'futures.c'
int64_t jez_test_status(void);          // in 'input.c', like the next one
static const char *argument_at(int32_t index);

// Begins the next run of a test. Returns false after the last one, or if one has failed.
bool jez_test_next(void) {
  if (!choices.is_known) {
    choices.is_known = true;
    const char *first = argument_at(2), *second = argument_at(3), *file = argument_at(4);
    if (file != NULL) {
      choices.is_given = strcmp(first, "=") == 0;
      if (choices.is_given) read_choices(second);
      else {
        choices.seed = atoll(first);
        choices.count = atoll(second);
      }
      choices.file = open(file, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    }
    choices.ends_at = real_clock() + MOST_TIME;
  } else if (jez_test_status() != 0) return false;
  int64_t next = choices.run + 1;
  bool is_over = next > 0 && (next >= choices.count || real_clock() >= choices.ends_at);
  if (choices.file >= 0 && !(is_over && choices.count == 1)) {
    lseek(choices.file, 0, SEEK_SET);
    record(&next, sizeof next);
  }
  if (is_over) return false;
  choices.run = next;
  choices.made = 0;
  choices.state = (uint64_t)(choices.seed + next) * 0xD1342543DE82EF95;
  begin_simulated_run();
  return true;
}

// Whether somebody will see what this run prints.
bool jez_test_shows(void) { return argument_at(5) != NULL; }

// A number from 0 until this one.
int64_t jez_test_choose(int64_t count) { return (int64_t)choose((uint64_t)count); }

// Whether a collection gets another element. Collections in others are smaller.
bool jez_test_more(int32_t depth) {
  pthread_mutex_lock(&choices.lock);
  uint64_t random = next_random() % 100;
  uint64_t result = choose_one(2, random < (depth <= 0 ? 85u : depth == 1 ? 70u : depth == 2 ? 50u : 30u));
  pthread_mutex_unlock(&choices.lock);
  return result != 0;
}

// Any whole number with this many bits, which are below 0 for one without a sign. Small ones and those at the
// ends come more often. Their order as choices is 0, 1, -1, 2, -2, …
int64_t jez_test_whole(int32_t signed_bits) {
  int bits = signed_bits < 0 ? -signed_bits : signed_bits;
  uint64_t mask = bits == 64 ? UINT64_MAX : ((uint64_t)1 << bits) - 1;
  pthread_mutex_lock(&choices.lock);
  uint64_t kind = next_random() % 16, width = next_random() % (uint64_t)(bits + 1);
  // The largest choices are the numbers at both ends.
  uint64_t random = kind == 0 ? mask - next_random() % 2 : width == 0 ? 0 : next_random() >> (64 - width);
  uint64_t found = choose_one(bits == 64 ? 0 : mask + 1, random & mask);
  pthread_mutex_unlock(&choices.lock);
  if (signed_bits < 0) return (int64_t)found;
  // What would be one more than the largest number is the smallest one.
  if (found == mask) return -(int64_t)(mask >> 1) - 1;
  return found % 2 == 1 ? (int64_t)(found / 2) + 1 : -(int64_t)(found / 2);
}

// Any finite number, or only ones that a `Float` can hold too. Whole ones and those with two digits behind the point come more often.
double jez_test_decimal(bool is_long) {
  switch (choose(is_long ? 3 : 2)) {
    case 0: return (double)jez_test_whole(21);
    case 1: return (double)jez_test_whole(21) / 100;
  }
  uint64_t bits = choose(0);
  if ((bits >> 52 & 0x7FF) == 0x7FF) bits &= ~((uint64_t)1 << 62);
  double result;
  memcpy(&result, &bits, sizeof result);
  return result;
}

// Any character: first the small letters, then the others of ASCII that can be printed, and then all others.
int32_t jez_test_character(void) {
  enum { PRINTED = 95, ALL_OF_THEM = 0x110000 - 0x800 };
  pthread_mutex_lock(&choices.lock);
  uint64_t kind = next_random() % 10, random = next_random();
  int32_t found = (int32_t)choose_one(ALL_OF_THEM, random % (kind < 8 ? PRINTED : kind == 8 ? 0x800 : ALL_OF_THEM));
  pthread_mutex_unlock(&choices.lock);
  if (found < 26) return 'a' + found;
  if (found < PRINTED) {
    int32_t other = ' ' + found - 26;
    return other < 'a' ? other : other + 26;
  }
  int32_t rest = found - PRINTED;
  if (rest >= ' ') rest += PRINTED;
  return rest < 0xD800 ? rest : rest + 0x800;
}
