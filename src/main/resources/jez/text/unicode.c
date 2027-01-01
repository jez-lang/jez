// The rules of Unicode for 'jez.text': normal forms (annex 15), and what a reader sees as one character
// (annex 29). Only programs that use them get this file, and its tables in 'unicode.h'.

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

// As in 'runtime.c'.
typedef struct {
  int32_t references;
  int32_t number;
  int32_t length;
  int32_t characters;
  char bytes[];
} Text;

void jez_begin_text(void);
void jez_write_character(int32_t c);
Text *jez_end_text(void);
int32_t jez_character_from(const Text *text, int32_t position);
void out_of_memory(void);

// All characters from the first to the last one.
typedef struct {
  int32_t first, last, kind;
} Range;

typedef struct {
  int32_t character;
  uint16_t place, count;
} Made;

typedef struct {
  int32_t first, second, both;
} Pair;

#include "source/unicode.h"

#define COUNT(table) ((int32_t)(sizeof(table) / sizeof *(table)))

static int32_t kind_in(const Range *ranges, int32_t count, int32_t c) {
  int32_t low = 0, high = count;
  while (low < high) {
    int32_t middle = low + (high - low) / 2;
    if (c > ranges[middle].last) low = middle + 1;
    else high = middle;
  }
  return low < count && c >= ranges[low].first ? ranges[low].kind : 0;
}

static const Made *made_of(const Made *all, int32_t count, int32_t c) {
  int32_t low = 0, high = count;
  while (low < high) {
    int32_t middle = low + (high - low) / 2;
    if (c > all[middle].character) low = middle + 1;
    else high = middle;
  }
  return low < count && all[low].character == c ? &all[low] : NULL;
}

// Normal forms

enum { SYLLABLES = 0xAC00, LEADING = 0x1100, VOWELS = 0x1161, TRAILING = 0x11A7, LEADING_COUNT = 19, VOWEL_COUNT = 21, TRAILING_COUNT = 28 };
enum { COMPATIBLE = 1, COMPOSED = 2 };

typedef struct {
  int32_t character;
  int32_t class; // 0 for one that others can belong to
} Part;

typedef struct {
  Part *parts;
  int32_t count, room;
} Parts;

static void add_part(Parts *all, int32_t character, int32_t class) {
  if (all->count == all->room) {
    all->room = all->room < 32 ? 64 : all->room * 2;
    all->parts = realloc(all->parts, (size_t)all->room * sizeof *all->parts);
    if (all->parts == NULL) out_of_memory();
  }
  all->parts[all->count++] = (Part){character, class};
}

static void add_character(Parts *all, int32_t c, int32_t form) {
  if (c < 0xA0) add_part(all, c, 0);
  else if (c >= SYLLABLES && c < SYLLABLES + LEADING_COUNT * VOWEL_COUNT * TRAILING_COUNT) {
    int32_t number = c - SYLLABLES, trailing = number % TRAILING_COUNT;
    add_part(all, LEADING + number / (VOWEL_COUNT * TRAILING_COUNT), 0);
    add_part(all, VOWELS + number / TRAILING_COUNT % VOWEL_COUNT, 0);
    if (trailing > 0) add_part(all, TRAILING + trailing, 0);
  } else {
    const Made *made = form & COMPATIBLE ? made_of(compatible, COUNT(compatible), c) : NULL;
    if (made == NULL) made = made_of(canonical, COUNT(canonical), c);
    if (made == NULL) add_part(all, c, kind_in(classes, COUNT(classes), c));
    else
      for (int32_t i = 0; i < made->count; i++) {
        int32_t part = parts[made->place + i];
        add_part(all, part, kind_in(classes, COUNT(classes), part));
      }
  }
}

// Brings marks into the order of their classes. Those of the same class stay as they are. The time is
// in proportion to their number, also for a text that somebody made to take long.
static void sort_marks(Part *marks, int32_t count) {
  bool is_sorted = true;
  for (int32_t i = 1; i < count && is_sorted; i++) is_sorted = marks[i - 1].class <= marks[i].class;
  if (is_sorted) return;
  if (count <= 16) {
    for (int32_t i = 1; i < count; i++) {
      Part mark = marks[i];
      int32_t at = i;
      for (; at > 0 && marks[at - 1].class > mark.class; at--) marks[at] = marks[at - 1];
      marks[at] = mark;
    }
    return;
  }
  int32_t starts[257] = {0};
  Part *sorted = malloc((size_t)count * sizeof *sorted);
  if (sorted == NULL) out_of_memory();
  for (int32_t i = 0; i < count; i++) starts[marks[i].class + 1]++;
  for (int32_t i = 1; i < 257; i++) starts[i] += starts[i - 1];
  for (int32_t i = 0; i < count; i++) sorted[starts[marks[i].class]++] = marks[i];
  memcpy(marks, sorted, (size_t)count * sizeof *sorted);
  free(sorted);
}

// Both as one character, or 0.
static int32_t together(int32_t first, int32_t second) {
  if (first >= LEADING && first < LEADING + LEADING_COUNT && second >= VOWELS && second < VOWELS + VOWEL_COUNT)
    return SYLLABLES + ((first - LEADING) * VOWEL_COUNT + second - VOWELS) * TRAILING_COUNT;
  if (first >= SYLLABLES && first < SYLLABLES + LEADING_COUNT * VOWEL_COUNT * TRAILING_COUNT && (first - SYLLABLES) % TRAILING_COUNT == 0 && second > TRAILING && second < TRAILING + TRAILING_COUNT)
    return first + second - TRAILING;
  int32_t low = 0, high = COUNT(pairs);
  while (low < high) {
    int32_t middle = low + (high - low) / 2;
    if (first > pairs[middle].first || (first == pairs[middle].first && second > pairs[middle].second)) low = middle + 1;
    else high = middle;
  }
  return low < COUNT(pairs) && pairs[low].first == first && pairs[low].second == second ? pairs[low].both : 0;
}

static void compose(Parts *all) {
  int32_t count = 0, start = -1, last = 0;
  for (int32_t i = 0; i < all->count; i++) {
    Part part = all->parts[i];
    // A mark of the same class, or a character without one, in between keeps the two apart.
    bool is_next = start >= 0 && (start == count - 1 || (last != 0 && last < part.class));
    int32_t both = is_next ? together(all->parts[start].character, part.character) : 0;
    if (both != 0) all->parts[start].character = both;
    else {
      if (part.class == 0) start = count;
      last = part.class;
      all->parts[count++] = part;
    }
  }
  all->count = count;
}

// Whether it is clear without the tables that the text has this form already.
bool jez_unicode_is_plain(const Text *text, int32_t form) {
  if (text->characters == text->length) return true;
  if (form != COMPOSED) return false;
  // The bytes from 0xCC on start characters from U+0300 on.
  for (int32_t i = 0; i < text->length; i++)
    if ((unsigned char)text->bytes[i] >= 0xCC) return false;
  return true;
}

Text *jez_unicode_normalized(const Text *text, int32_t form) {
  Parts all = {NULL, 0, 0};
  for (int32_t i = 0; i < text->length; i++)
    if ((text->bytes[i] & 0xC0) != 0x80) add_character(&all, jez_character_from(text, i), form);
  for (int32_t i = 0; i < all.count; i++) {
    int32_t first = i;
    while (i < all.count && all.parts[i].class != 0) i++;
    if (i - first > 1) sort_marks(all.parts + first, i - first);
  }
  if (form & COMPOSED) compose(&all);
  jez_begin_text();
  for (int32_t i = 0; i < all.count; i++) jez_write_character(all.parts[i].character);
  free(all.parts);
  return jez_end_text();
}

// What a reader sees as one character

enum { OTHER, CR, LF, CONTROL, EXTEND, JOINER, FLAG, PREPEND, SPACING, L, V, T, LV, LVT, PICTURE };
enum { CONSONANT = 1, LINKER, BETWEEN };

static int32_t joining_of(int32_t c) {
  if (c >= ' ' && c < 127) return OTHER;
  if (c >= SYLLABLES && c < SYLLABLES + LEADING_COUNT * VOWEL_COUNT * TRAILING_COUNT) return (c - SYLLABLES) % TRAILING_COUNT == 0 ? LV : LVT;
  return kind_in(joining, COUNT(joining), c);
}

// Where the next one starts, for a position at which one starts.
int32_t jez_unicode_next(const Text *text, int32_t at) {
  if (at >= text->length) return text->length;
  int32_t before = joining_of(jez_character_from(text, at)), flags = before == FLAG;
  bool has_picture = before == PICTURE, has_consonant = before >> 4 == CONSONANT, has_linker = false;
  for (;;) {
    do at++;
    while (at < text->length && (text->bytes[at] & 0xC0) == 0x80);
    if (at >= text->length) return at;
    int32_t next = joining_of(jez_character_from(text, at));
    int32_t left = before & 15, right = next & 15, india = next >> 4;
    bool joins;
    if (left == CR) joins = right == LF;
    else if (left == LF || left == CONTROL || right == CR || right == LF || right == CONTROL) joins = false;
    else if (right == EXTEND || right == JOINER || right == SPACING || left == PREPEND) joins = true;
    else if (left == L) joins = right == L || right == V || right == LV || right == LVT;
    else if (left == LV || left == V) joins = right == V || right == T;
    else if (left == LVT || left == T) joins = right == T;
    else if (india == CONSONANT && has_consonant && has_linker) joins = true;
    else if (right == PICTURE) joins = left == JOINER && has_picture;
    else joins = left == FLAG && right == FLAG && flags % 2 == 1;
    if (!joins) return at;
    // The start that a rule needs is still there if only such characters came after it.
    if (right == PICTURE) has_picture = true;
    else if (left == JOINER || (right != EXTEND && right != JOINER)) has_picture = false;
    if (india == CONSONANT) has_consonant = true, has_linker = false;
    else if (india == LINKER) has_linker = true;
    else if (india != BETWEEN) has_consonant = false;
    flags = right == FLAG ? flags + 1 : 0;
    before = next;
  }
}
