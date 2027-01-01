// The rules of time zones for 'jez.time'. Only programs that use zones get this
// file and its data. It reads TZif files (RFC 9636) of the system, or those in
// 'zones.bin', which 'tools/zones.py' explains.
//
// A zone is a chain of spans of time with one offset each. All times are in
// seconds since 1970.

#include <limits.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#endif

// As in 'runtime.c'.
typedef struct {
  int32_t references;
  int32_t number;
  int32_t length;
  int32_t characters;
  char bytes[];
} Text;

Text *jez_text_cut(const Text *text, int32_t start, int32_t end);

#ifdef __APPLE__
__asm__(".const_data\n.globl _jez_zones\n_jez_zones:\n.incbin \"source/zones.bin\"\n.globl _jez_zones_end\n_jez_zones_end:\n.byte 0\n.text\n");
#elif defined _WIN32
__asm__(".section .rdata,\"dr\"\n.globl jez_zones\njez_zones:\n.incbin \"source/zones.bin\"\n.globl jez_zones_end\njez_zones_end:\n.byte 0\n.text\n");
#elif defined __wasm__
__asm__(".section .rodata.jez_zones,\"\",@\n.globl jez_zones\n.type jez_zones,@object\njez_zones:\n.incbin \"source/zones.bin\"\n"
        ".globl jez_zones_end\n.type jez_zones_end,@object\njez_zones_end:\n.byte 0\n.size jez_zones_end, 1\n.size jez_zones, jez_zones_end-jez_zones\n");
#else
__asm__(".section .rodata\n.globl jez_zones\njez_zones:\n.incbin \"source/zones.bin\"\n.globl jez_zones_end\njez_zones_end:\n.byte 0\n.text\n");
#endif
extern const char jez_zones[], jez_zones_end[];

typedef struct {
  int32_t offset;
  bool is_summer;
  char name[16];
} Kind;

// The day of a year on which a rule changes the offset: 'M' with a month, week and weekday, 'J' with a day from 1 that
// never counts 29 February, or '0' with a day from 0.
typedef struct {
  char form;
  int month, week, day;
  int64_t time;
} Day;

typedef struct {
  char *name;
  int32_t count;       // of the changes
  int64_t *changes;    // in order
  uint8_t *kinds;      // after each change
  int32_t kind_count;
  Kind kind[256];
  bool has_rule, has_summer;  // for what comes after the last change
  Kind standard, summer;
  Day begins, ends;
} Zone;

typedef struct {
  int64_t start, end;  // INT64_MIN and INT64_MAX if there is none
  const Kind *kind;
} Span;

// Only `jez_zone_find` changes these, with the lock. Others read `zones` without
// it, so the table is never moved or freed, only replaced by a larger copy.
static pthread_mutex_t zones_lock = PTHREAD_MUTEX_INITIALIZER;
static Zone **_Atomic zones;
static int32_t zone_count;

// What each thread has for itself.
#ifdef JEZ_THREADS
#define OWN static _Thread_local
#else
#define OWN static
#endif

static void *new_memory(size_t size) {
  void *memory = calloc(1, size == 0 ? 1 : size);
  if (memory == NULL) {
    fputs("out of memory\n", stderr);
    exit(1);
  }
  return memory;
}

// Rules

static int64_t days_from(int64_t year, int month, int day) {
  if (month <= 2) year--;
  int64_t era = (year >= 0 ? year : year - 399) / 400;
  int64_t of_era = year - era * 400;
  int64_t of_year = (153 * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1;
  return era * 146097 + of_era * 365 + of_era / 4 - of_era / 100 + of_year - 719468;
}

static int64_t change_in(int64_t year, const Day *day, int32_t offset_before) {
  int64_t first = days_from(year, 1, 1), days;
  bool is_leap = days_from(year + 1, 1, 1) - first == 366;
  if (day->form == 'J') days = first + day->day - 1 + (is_leap && day->day >= 60);
  else if (day->form == '0') days = first + day->day;
  else {
    int64_t start = days_from(year, day->month, 1);
    int64_t next = day->month == 12 ? days_from(year + 1, 1, 1) : days_from(year, day->month + 1, 1);
    int weekday = (int)(((start + 4) % 7 + 7) % 7);
    days = start + (day->day - weekday + 7) % 7 + (day->week - 1) * 7;
    while (days >= next) days -= 7;
  }
  return days * 86400 + day->time - offset_before;
}

static bool read_number(const char **text, int *result) {
  if (**text < '0' || **text > '9') return false;
  int value = 0;
  while (**text >= '0' && **text <= '9' && value < 100000) value = value * 10 + *(*text)++ - '0';
  *result = value;
  return true;
}

static bool read_time(const char **text, int64_t *result) {
  int sign = 1, parts[3] = {0, 0, 0};
  if (**text == '-' || **text == '+') sign = *(*text)++ == '-' ? -1 : 1;
  for (int i = 0; i < 3; i++) {
    if (!read_number(text, &parts[i])) return false;
    if (**text != ':') break;
    (*text)++;
  }
  *result = sign * (parts[0] * 3600ll + parts[1] * 60ll + parts[2]);
  return true;
}

static bool read_name(const char **text, char *result) {
  bool is_quoted = **text == '<';
  if (is_quoted) (*text)++;
  size_t length = 0;
  while (**text != 0 && (is_quoted ? **text != '>' : (**text >= 'A' && **text <= 'Z') || (**text >= 'a' && **text <= 'z'))) {
    if (length == 15) return false;
    result[length++] = *(*text)++;
  }
  result[length] = 0;
  if (is_quoted && *(*text)++ != '>') return false;
  return length > 0;
}

static bool read_day(const char **text, Day *day) {
  if (*(*text)++ != ',') return false;
  day->form = '0';
  if (**text == 'M' || **text == 'J') day->form = *(*text)++;
  if (day->form == 'M') {
    if (!read_number(text, &day->month) || *(*text)++ != '.' || !read_number(text, &day->week) || *(*text)++ != '.') return false;
    if (day->month < 1 || day->month > 12 || day->week < 1 || day->week > 5) return false;
  }
  if (!read_number(text, &day->day) || day->day > (day->form == 'M' ? 6 : 365)) return false;
  day->time = 7200;
  if (**text == '/') {
    (*text)++;
    return read_time(text, &day->time);
  }
  return true;
}

// Such as 'CET-1CEST,M3.5.0,M10.5.0/3'.
static bool read_rule(const char *text, Zone *zone) {
  if (*text == 0) return true;
  int64_t west;
  if (!read_name(&text, zone->standard.name) || !read_time(&text, &west)) return false;
  zone->standard.offset = (int32_t)-west;
  zone->has_rule = true;
  if (*text == 0) return true;
  if (!read_name(&text, zone->summer.name)) return false;
  zone->summer.offset = zone->standard.offset + 3600;
  zone->summer.is_summer = true;
  if (*text != ',') {
    if (!read_time(&text, &west)) return false;
    zone->summer.offset = (int32_t)-west;
  }
  zone->has_summer = true;
  return read_day(&text, &zone->begins) && read_day(&text, &zone->ends) && *text == 0;
}

// Files

static int64_t read_big(const unsigned char *bytes, int size) {
  uint64_t value = 0;
  for (int i = 0; i < size; i++) value = value << 8 | bytes[i];
  return size == 4 ? (int32_t)(uint32_t)value : (int64_t)value;
}

// Fills in the zone, or returns false if the bytes are not a file that this can read.
static bool read_zone(const unsigned char *bytes, size_t size, Zone *zone) {
  size_t at = 0;
  int64_t counts[6];
  for (int part = 0; part < 2; part++) {
    if (size - at < 44 || memcmp(bytes + at, "TZif", 4) != 0 || bytes[4] < '2') return false;
    for (int i = 0; i < 6; i++) {
      counts[i] = read_big(bytes + at + 20 + i * 4, 4);
      if (counts[i] < 0 || counts[i] > 1000000) return false;
    }
    at += 44;
    size_t width = part == 0 ? 4 : 8;
    size_t length = (size_t)counts[3] * (width + 1) + (size_t)counts[4] * 6 + (size_t)counts[5] + (size_t)counts[2] * (width + 4) +
                    (size_t)counts[1] + (size_t)counts[0];
    if (size - at < length) return false;
    if (part == 0) at += length;
  }
  int64_t count = counts[3], kind_count = counts[4], letters = counts[5];
  // A file with leap seconds counts time in another way.
  if (counts[2] != 0 || kind_count < 1 || kind_count > 256) return false;
  zone->count = (int32_t)count;
  zone->kind_count = (int32_t)kind_count;
  zone->changes = new_memory((size_t)count * sizeof(int64_t));
  zone->kinds = new_memory((size_t)count);
  for (int64_t i = 0; i < count; i++, at += 8) {
    zone->changes[i] = read_big(bytes + at, 8);
    if (i > 0 && zone->changes[i] <= zone->changes[i - 1]) return false;
  }
  for (int64_t i = 0; i < count; i++) {
    zone->kinds[i] = bytes[at++];
    if (zone->kinds[i] >= kind_count) return false;
  }
  const unsigned char *names = bytes + at + kind_count * 6;
  for (int64_t i = 0; i < kind_count; i++, at += 6) {
    Kind *kind = &zone->kind[i];
    kind->offset = (int32_t)read_big(bytes + at, 4);
    kind->is_summer = bytes[at + 4] != 0;
    for (int64_t from = bytes[at + 5], j = 0; j < 15 && from + j < letters && names[from + j] != 0; j++) kind->name[j] = (char)names[from + j];
    if (kind->offset <= -93600 || kind->offset >= 93600) return false;
  }
  at += (size_t)(letters + counts[1] + counts[0]);
  char rule[128];
  size_t length = 0;
  if (at < size && bytes[at++] == '\n')
    while (at < size && bytes[at] != '\n' && length < sizeof rule - 1) rule[length++] = (char)bytes[at++];
  rule[length] = 0;
  return read_rule(rule, zone);
}

static bool read_system_zone(const char *name, Zone *zone) {
  const char *chosen = getenv("TZDIR");
  const char *folders[] = {"/usr/share/zoneinfo", "/usr/lib/zoneinfo", "/usr/share/lib/zoneinfo", "/etc/zoneinfo"};
  int count = 4;
  if (chosen != NULL && *chosen != 0) {
    folders[0] = chosen;
    count = 1;
  }
  bool is_read = false;
  for (int i = 0; i < count && !is_read; i++) {
    char path[1024];
    if (snprintf(path, sizeof path, "%s/%s", folders[i], name) >= (int)sizeof path) continue;
    FILE *file = fopen(path, "rb");
    if (file == NULL) continue;
    static unsigned char bytes[1 << 17];
    size_t size = fread(bytes, 1, sizeof bytes, file);
    fclose(file);
    is_read = read_zone(bytes, size, zone);
    if (!is_read) {
      free(zone->changes);
      free(zone->kinds);
      memset(zone, 0, sizeof *zone);
    }
  }
  return is_read;
}

// Finds a zone of 'zones.bin'. Sets 'is_misspelled' if only the case of the letters is different.
static const char *find_built_in(const char *name, bool *is_misspelled) {
  size_t length = strlen(name);
  const char *found = NULL, *line = jez_zones;
  *is_misspelled = false;
  int64_t place = 0;
  while (*line != '\n') {
    const char *space = strchr(line, ' ');
    if ((size_t)(space - line) == length && strncasecmp(line, name, length) == 0) {
      if (memcmp(line, name, length) == 0) {
        found = line;
        place = atoll(space + 1);
      } else *is_misspelled = true;
    }
    line = strchr(space, '\n') + 1;
  }
  if (found == NULL) return NULL;
  *is_misspelled = false;
  return line + 1 + place;
}

// Only with the lock.
static int32_t find_zone(const char *name) {
  for (int32_t i = 0; i < zone_count; i++)
    if (strcmp(zones[i]->name, name) == 0) return i;

  // Some systems don't tell large letters from small ones, but every system has to know the same names.
  bool is_misspelled;
  const char *built_in = find_built_in(name, &is_misspelled);
  if (is_misspelled || strncmp(name, "posix/", 6) == 0 || strncmp(name, "right/", 6) == 0 || strcmp(name, "localtime") == 0 ||
      strcmp(name, "posixrules") == 0 || strcmp(name, "Factory") == 0)
    return -1;
  Zone *zone = new_memory(sizeof(Zone));
  if (!read_system_zone(name, zone) &&
      (built_in == NULL || !read_zone((const unsigned char *)built_in, (size_t)(jez_zones_end - built_in), zone))) {
    free(zone->changes);
    free(zone->kinds);
    free(zone);
    return -1;
  }
  zone->name = new_memory(strlen(name) + 1);
  strcpy(zone->name, name);
  if ((zone_count & (zone_count + 1)) == 0) {
    Zone **larger = new_memory((size_t)(zone_count + 1) * 2 * sizeof(Zone *));
    if (zone_count > 0) memcpy(larger, zones, (size_t)zone_count * sizeof(Zone *));
    zones = larger;
  }
  zones[zone_count] = zone;
  return zone_count++;
}

// Returns the number of a zone, or -1 if there is none with this name.
int32_t jez_zone_find(const Text *text) {
  char name[128];
  if (text->length == 0 || text->length >= (int32_t)sizeof name) return -1;
  for (int32_t i = 0; i < text->length; i++) {
    char c = text->bytes[i];
    bool is_letter = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '+' || c == '-';
    // This also keeps the name inside the folder of the zones.
    if (!is_letter && (c != '/' || i == 0)) return -1;
    name[i] = c;
  }
  name[text->length] = 0;
  pthread_mutex_lock(&zones_lock);
  int32_t number = find_zone(name);
  pthread_mutex_unlock(&zones_lock);
  return number;
}

static Text *text_of(const char *bytes) {
  size_t length = strlen(bytes);
  Text *whole = new_memory(sizeof(Text) + length + 1);
  whole->length = (int32_t)length;
  memcpy(whole->bytes, bytes, length);
  Text *text = jez_text_cut(whole, 0, whole->length);
  free(whole);
  return text;
}

#ifdef _WIN32
// Windows has names of its own, such as 'W. Europe Standard Time'. A library that comes with it knows the usual ones.
static const char *windows_zone(char *name, int32_t size) {
  typedef int32_t (*Find)(const wchar_t *id, int32_t length, const char *region, wchar_t *result, int32_t capacity, int *status);
  DYNAMIC_TIME_ZONE_INFORMATION zone;
  if (GetDynamicTimeZoneInformation(&zone) == TIME_ZONE_ID_INVALID) return "";
  HMODULE library = LoadLibraryExW(L"icu.dll", NULL, LOAD_LIBRARY_SEARCH_SYSTEM32);
  Find find = library == NULL ? NULL : (Find)(void *)GetProcAddress(library, "ucal_getTimeZoneIDForWindowsID");
  wchar_t found[128];
  int status = 0;
  int32_t length = find == NULL ? 0 : find(zone.TimeZoneKeyName, -1, NULL, found, 128, &status);
  if (status > 0 || length <= 0 || length >= 128 || length >= size) return "";
  for (int32_t i = 0; i < length; i++) name[i] = (char)found[i];
  name[length] = 0;
  return name;
}
#endif

// The name of the zone that the system is set to, or an empty text.
Text *jez_zone_system(void) {
  char path[1024];
  const char *name = getenv("TZ");
  if (name != NULL && *name != 0) {
    if (*name == ':') name++;
    const char *folder = strstr(name, "zoneinfo/");
    return text_of(folder == NULL ? name : folder + 9);
  }
#ifdef _WIN32
  return text_of(windows_zone(path, sizeof path));
#else
  char *real = realpath("/etc/localtime", NULL);
  if (real != NULL) {
    const char *folder = strstr(real, "zoneinfo/");
    snprintf(path, sizeof path, "%s", folder == NULL ? "" : folder + 9);
    free(real);
    // Some systems link to a copy in a folder of its own.
    const char *start = strncmp(path, "posix/", 6) == 0 ? path + 6 : path;
    if (*start != 0) return text_of(start);
  }
  FILE *file = fopen("/etc/timezone", "r");
  if (file != NULL) {
    char *line = fgets(path, sizeof path, file);
    fclose(file);
    if (line != NULL) {
      path[strcspn(path, " \t\r\n")] = 0;
      return text_of(path);
    }
  }
  return text_of("");
#endif
}

// Spans

static Span span_by_rule(const Zone *zone, int64_t time, int64_t last) {
  if (!zone->has_summer) return (Span){last, INT64_MAX, &zone->standard};
  // 31556952 seconds are a year on average.
  int64_t year = 1970 + time / 31556952 - (time < 0);
  Span span = {last, INT64_MAX, NULL};
  int64_t start = INT64_MIN;
  for (int64_t y = year - 2; y <= year + 2; y++) {
    int64_t begins = change_in(y, &zone->begins, zone->standard.offset);
    int64_t ends = change_in(y, &zone->ends, zone->summer.offset);
    if (begins <= time && begins >= start) start = begins, span.kind = &zone->summer;
    if (ends <= time && ends >= start) start = ends, span.kind = &zone->standard;
    if (begins > time && begins < span.end) span.end = begins;
    if (ends > time && ends < span.end) span.end = ends;
  }
  if (start > last) span.start = start;
  return span;
}

static Span span_at(int32_t number, int64_t time) {
  const Zone *zone = zones[number];
  OWN int32_t known = -1;
  OWN Span latest;
  if (known == number && time >= latest.start && time < latest.end) return latest;
  int32_t low = 0, high = zone->count;
  while (low < high) {
    int32_t middle = low + (high - low) / 2;
    if (zone->changes[middle] <= time) low = middle + 1;
    else high = middle;
  }
  Span span;
  if (low == zone->count && zone->has_rule) span = span_by_rule(zone, time, zone->count == 0 ? INT64_MIN : zone->changes[zone->count - 1]);
  else {
    span.start = low == 0 ? INT64_MIN : zone->changes[low - 1];
    span.end = low == zone->count ? INT64_MAX : zone->changes[low];
    span.kind = &zone->kind[low == 0 ? 0 : zone->kinds[low - 1]];
  }
  known = number;
  latest = span;
  return span;
}

int64_t jez_zone_start(int32_t number, int64_t time) { return span_at(number, time).start; }
int64_t jez_zone_end(int32_t number, int64_t time) { return span_at(number, time).end; }
int32_t jez_zone_offset(int32_t number, int64_t time) { return span_at(number, time).kind->offset; }
bool jez_zone_is_summer(int32_t number, int64_t time) { return span_at(number, time).kind->is_summer; }
Text *jez_zone_letters(int32_t number, int64_t time) { return text_of(span_at(number, time).kind->name); }
