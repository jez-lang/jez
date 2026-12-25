// Reads and writes CSV as RFC 4180 describes it, for `Dataset`. 'library.jez'
// reads a file in groups of many rows, and cuts these into slices. So several
// threads can go through one group, each with a reader for its slice.

typedef struct {
  const char *start;
  int32_t length;
  bool is_quoted;
  bool is_doubled;  // it has two quotes that stand for one
} CsvField;

// Lies in an Array[Byte]. The texts and the bytes that it points to have to live as long.
typedef struct {
  const char *start, *at, *end;
  const char *delimiter, *null_value;
  int32_t delimiter_length, null_length;
  int64_t line;      // where the current row starts
  int64_t next_line;
  int32_t count, capacity;
  int32_t failed;    // the first field of the row that didn't fit its type, or -1
  bool is_open;      // the row ended inside of quotes
  CsvField fields[];
} CsvReader;

static inline CsvReader *csv_reader(Array *reader) { return (CsvReader *)(reader + 1); }

int32_t jez_csv_size(int32_t fields) {
  int64_t size = (int64_t)sizeof(CsvReader) + (int64_t)fields * (int64_t)sizeof(CsvField);
  if (size > INT32_MAX) jez_stop("a row has too many values", 25);
  return (int32_t)size;
}

static void csv_open(CsvReader *r, const char *start, const char *end, const Text *delimiter) {
  *r = (CsvReader){.start = start, .at = start, .end = end, .delimiter = delimiter->bytes, .delimiter_length = delimiter->length, .line = 1, .next_line = 1, .failed = -1};
}

// Rows can have more fields than there is room for. Those only count.
void jez_csv_open(Array *reader, const Array *bytes, int32_t start, int32_t end, const Text *delimiter, const Text *null_value, int32_t capacity) {
  const char *all = (const char *)(bytes + 1);
  CsvReader *r = csv_reader(reader);
  csv_open(r, all + start, all + end, delimiter);
  r->null_value = null_value->bytes;
  r->null_length = null_value->length;
  r->capacity = capacity;
}

// A call of this keeps what a reader points to until here.
void jez_csv_keep(const Array *bytes, const Text *delimiter, const Text *null_value) {
  (void)bytes;
  (void)delimiter;
  (void)null_value;
}

static inline bool at_delimiter(const CsvReader *r, const char *at) {
  return *at == *r->delimiter && (r->delimiter_length == 1 ||
         (r->end - at >= r->delimiter_length && memcmp(at, r->delimiter, (size_t)r->delimiter_length) == 0));
}

static inline bool at_line_end(const CsvReader *r, const char *at) { return *at == '\n' || (*at == '\r' && (at + 1 == r->end || at[1] == '\n')); }

static inline void add_field(CsvReader *r, const char *start, const char *end, bool is_quoted, bool is_doubled) {
  if (r->count < r->capacity) r->fields[r->count] = (CsvField){start, (int32_t)(end - start), is_quoted, is_doubled};
  r->count++;
}

// Goes to the next row that isn't an empty line. Returns the number of its
// fields, -1 at the end, or -2 if a quote isn't closed or has text behind it.
static int32_t csv_next(CsvReader *r) {
  const char *at = r->at, *end = r->end;
  while (at < end && at_line_end(r, at)) {
    at += *at == '\r' && at + 1 < end ? 2 : 1;
    r->next_line++;
  }
  r->at = at;
  r->line = r->next_line;
  r->count = 0;
  r->failed = -1;
  r->is_open = false;
  if (at >= end) return -1;
  const char first = *r->delimiter;
  bool is_broken = false;
  while (true) {
    if (at < end && *at == '"') {
      const char *start = ++at;
      bool is_doubled = false;
      while (true) {
        while (at < end && *at != '"') r->next_line += *at++ == '\n';
        if (at + 1 >= end || at[1] != '"') break;
        is_doubled = true;
        at += 2;
      }
      add_field(r, start, at, true, is_doubled);
      if (at < end) at++;
      else r->is_open = is_broken = true;
      while (at < end && !at_line_end(r, at) && !at_delimiter(r, at)) {
        is_broken = true;
        at++;
      }
    } else {
      const char *start = at;
      while (true) {
        while (at < end && *at != first && *at != '\n' && *at != '\r') at++;
        if (at == end || at_delimiter(r, at) || at_line_end(r, at)) break;
        at++;
      }
      add_field(r, start, at, false, false);
    }
    if (at < end && at_delimiter(r, at)) {
      at += r->delimiter_length;
      continue;
    }
    break;
  }
  if (at < end) {
    at += *at == '\r' && at + 1 < end ? 2 : 1;
    r->next_line++;
  }
  r->at = at;
  return is_broken ? -2 : r->count;
}

int32_t jez_csv_next(Array *reader) { return csv_next(csv_reader(reader)); }
int64_t jez_csv_line(Array *reader) { return csv_reader(reader)->line; }
int64_t jez_csv_next_line(Array *reader) { return csv_reader(reader)->next_line; }
int32_t jez_csv_position(Array *reader, const Array *bytes) { return (int32_t)(csv_reader(reader)->at - (const char *)(bytes + 1)); }

// Cutting a group into slices

// The first bytes of a file can tell its encoding.
int32_t jez_csv_start(const Array *bytes) { return bytes->length >= 3 && memcmp(bytes + 1, "\xEF\xBB\xBF", 3) == 0 ? 3 : 0; }

// Finds where a row ends, at `least` or later. `start` is where a row starts, and
// `*quote` the next quote from there on if that is known. Returns NULL if no row ends.
static const char *csv_row_end(const char *start, const char *least, const char *end, char delimiter, const char **quote) {
  const char *at = start;
  while (true) {
    if (*quote < at) {
      const char *found = memchr(at, '"', (size_t)(end - at));
      *quote = found != NULL ? found : end;
    }
    const char *next = *quote;
    if (next > least) {
      const char *from = at > least ? at : least;
      const char *line = memchr(from, '\n', (size_t)(next - from));
      if (line != NULL) return line + 1;
    }
    if (next == end) return NULL;
    at = next + 1;
    // Quotes in the middle of a field mean nothing.
    if (next != start && next[-1] != '\n' && next[-1] != delimiter) continue;
    while (true) {
      const char *closing = memchr(at, '"', (size_t)(end - at));
      if (closing == NULL) return NULL;
      at = closing + 1;
      if (at == end || *at != '"') break;
      at++;
    }
  }
}

// The same for all delimiters. Longer ones can overlap with themselves, so there the reader has to go row by row.
static const char *csv_cut(CsvReader *r, const char *start, const char *least, const char **quote) {
  if (r->delimiter_length == 1) return csv_row_end(start, least, r->end, *r->delimiter, quote);
  r->at = start;
  do {
    if (csv_next(r) == -1 || r->is_open || r->at[-1] != '\n') return NULL;
  } while (r->at <= least);
  return r->at;
}

// Which of 64 bytes are the same as one.
static inline uint64_t csv_mask(const char *bytes, char wanted) {
#if defined(__ARM_NEON)
  const uint8x16_t same = vdupq_n_u8((uint8_t)wanted), bits = {1, 2, 4, 8, 16, 32, 64, 128, 1, 2, 4, 8, 16, 32, 64, 128};
  uint8x16x4_t all = vld1q_u8_x4((const uint8_t *)bytes);
  uint8x16_t low = vpaddq_u8(vandq_u8(vceqq_u8(all.val[0], same), bits), vandq_u8(vceqq_u8(all.val[1], same), bits));
  uint8x16_t high = vpaddq_u8(vandq_u8(vceqq_u8(all.val[2], same), bits), vandq_u8(vceqq_u8(all.val[3], same), bits));
  low = vpaddq_u8(low, high);
  return vgetq_lane_u64(vreinterpretq_u64_u8(vpaddq_u8(low, low)), 0);
#elif defined(__SSE2__)
  uint64_t result = 0;
  for (int i = 0; i < 4; i++) {
    __m128i part = _mm_loadu_si128((const __m128i_u *)(bytes + i * 16));
    result |= (uint64_t)(uint32_t)_mm_movemask_epi8(_mm_cmpeq_epi8(part, _mm_set1_epi8(wanted))) << i * 16;
  }
  return result;
#else
  uint64_t result = 0;
  for (int i = 0; i < 64; i++) result |= (uint64_t)(bytes[i] == wanted) << i;
  return result;
#endif
}

// Cuts by looking at 64 bytes at a time. Every second quote closes, also if two
// stand for one, because then the next one opens again at once. This only fails if
// a quote opens in the middle of a field, and then the result is -1.
static int32_t csv_split_fast(const char *all, const char *start, const char *end, bool is_last, char delimiter, int32_t size, int32_t *found) {
  int32_t count = 0;
  uint64_t inside = 0, before = 1;  // whether a quote is open, and whether a field can start here
  const char *last = start, *line = start, *least = start + size;
  for (const char *at = start; at < end; at += 64) {
    char rest[64];
    const char *bytes = at;
    if (end - at < 64) {
      memset(rest, 0, sizeof rest);
      memcpy(rest, at, (size_t)(end - at));
      bytes = rest;
    }
    uint64_t quotes = csv_mask(bytes, '"'), lines = csv_mask(bytes, '\n'), delimiters = csv_mask(bytes, delimiter);
    uint64_t quoted = quotes;
    for (int i = 1; i < 64; i *= 2) quoted ^= quoted << i;
    quoted ^= inside;
    uint64_t starts = quotes | lines | delimiters;
    if ((quotes & quoted & ~(starts << 1 | before)) != 0) return -1;
    inside = (uint64_t)((int64_t)quoted >> 63);
    before = starts >> 63;
    lines &= ~quoted;
    if (lines == 0) continue;
    line = at + 64 - __builtin_clzll(lines);
    while (line > least) {
      uint64_t late = least > at ? lines >> (least - at) << (least - at) : lines;
      last = at + __builtin_ctzll(late) + 1;
      found[count++] = (int32_t)(last - all);
      least = last + size;
    }
  }
  if (is_last ? last < end : line > last) found[count++] = (int32_t)((is_last ? end : line) - all);
  return count;
}

// Fills `ends` with the positions where slices end, which is always between two
// rows. With `is_last`, the last slice has all that is left. Returns how many there are.
int32_t jez_csv_split(const Array *bytes, int32_t from, bool is_last, const Text *delimiter, int32_t size, Array *ends) {
  const char *all = (const char *)(bytes + 1), *end = all + bytes->length, *last = all + from, *next;
  int32_t *found = (int32_t *)(ends + 1);
  if (delimiter->length == 1) {
    int32_t count = csv_split_fast(all, last, end, is_last, *delimiter->bytes, size, found);
    if (count >= 0) return count;
  }
  int32_t count = 0;
  const char *quote = all - 1;
  CsvReader reader;
  csv_open(&reader, last, end, delimiter);
  while (end - last > size && (next = csv_cut(&reader, last, last + size, &quote)) != NULL) {
    found[count++] = (int32_t)(next - all);
    last = next;
  }
  if (is_last) {
    if (last < end) found[count++] = bytes->length;
    return count;
  }
  // This starts again from there, so the last quote that was found can be too far away.
  const char *rest = last;
  quote = all - 1;
  while (rest < end && (next = csv_cut(&reader, rest, rest, &quote)) != NULL) rest = next;
  if (rest > last) found[count++] = (int32_t)(rest - all);
  return count;
}

// Values of the current row

// The first field that didn't fit the type it was read as, or -1.
int32_t jez_csv_field_failed(Array *reader) { return csv_reader(reader)->failed; }

static void fail_at(CsvReader *r, int32_t field) {
  if (r->failed < 0) r->failed = field;
}

void jez_csv_field_fail(Array *reader, int32_t field) { fail_at(csv_reader(reader), field); }

static bool is_null_field(const CsvReader *r, int32_t field) {
  const CsvField *found = &r->fields[field];
  return !found->is_quoted && found->length == r->null_length && memcmp(found->start, r->null_value, (size_t)found->length) == 0;
}

bool jez_csv_field_is_null(Array *reader, int32_t field) { return is_null_field(csv_reader(reader), field); }

Text *jez_csv_field_text(Array *reader, int32_t field) {
  CsvReader *r = csv_reader(reader);
  CsvField found = r->fields[field];
  if (!is_utf8((const unsigned char *)found.start, found.length)) {
    fail_at(r, field);
    return text_of("", 0);
  }
  if (!found.is_doubled) return text_of(found.start, found.length);
  char *bytes = malloc((size_t)found.length);
  if (bytes == NULL) out_of_memory();
  int32_t length = 0;
  for (int32_t i = 0; i < found.length; i++) {
    bytes[length++] = found.start[i];
    if (found.start[i] == '"') i++;
  }
  Text *text = text_of(bytes, length);
  free(bytes);
  return text;
}

int64_t jez_csv_field_whole(Array *reader, int32_t field, int32_t bits) {
  CsvReader *r = csv_reader(reader);
  CsvField found = r->fields[field];
  int64_t result = 0;
  if (is_null_field(r, field) || !read_whole(found.start, found.length, bits, &result)) fail_at(r, field);
  return result;
}

double jez_csv_field_decimal(Array *reader, int32_t field) {
  CsvReader *r = csv_reader(reader);
  CsvField found = r->fields[field];
  if (!is_null_field(r, field) && is_decimal(found.start, found.length)) return to_decimal(found.start, found.length);
  fail_at(r, field);
  return 0;
}

// Rounded once. By way of a `double`, some numbers end up one step away.
float jez_csv_field_single(Array *reader, int32_t field) {
  CsvReader *r = csv_reader(reader);
  CsvField found = r->fields[field];
  if (!is_null_field(r, field) && is_decimal(found.start, found.length)) return text_to_single(found.start, found.length);
  fail_at(r, field);
  return 0;
}

bool jez_csv_field_boolean(Array *reader, int32_t field) {
  CsvReader *r = csv_reader(reader);
  CsvField found = r->fields[field];
  if (!is_null_field(r, field)) {
    if (found.length == 4 && memcmp(found.start, "true", 4) == 0) return true;
    if (found.length == 5 && memcmp(found.start, "false", 5) == 0) return false;
  }
  fail_at(r, field);
  return false;
}

int32_t jez_csv_field_character(Array *reader, int32_t field) {
  CsvReader *r = csv_reader(reader);
  int32_t result = 0;
  if (is_null_field(r, field)) {
    fail_at(r, field);
    return result;
  }
  Text *text = jez_csv_field_text(reader, field);
  if (text->characters == 1) result = jez_character_from(text, 0);
  else fail_at(r, field);
  jez_release_sized(text, text_size(text->length));
  return result;
}

// Writing. A `CsvWriter` lies in an Array[Byte] too, and the text is put together like all others.

typedef struct {
  const char *delimiter, *null_value;
  int32_t delimiter_length, null_length;
  int32_t count;    // of the fields in this row
  bool is_risky;    // numbers can have the delimiter in them
  size_t row;       // where this row starts
} CsvWriter;

static inline CsvWriter *csv_writer(Array *writer) { return (CsvWriter *)(writer + 1); }

int32_t jez_csv_writer_size(void) { return sizeof(CsvWriter); }

void jez_csv_put_start(Array *writer, const Text *delimiter, const Text *null_value) {
  CsvWriter *w = csv_writer(writer);
  *w = (CsvWriter){.delimiter = delimiter->bytes, .null_value = null_value->bytes, .delimiter_length = delimiter->length, .null_length = null_value->length};
  for (int32_t i = 0; i < delimiter->length; i++) {
    char c = delimiter->bytes[i];
    if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-' || c == '+' || c == '.') w->is_risky = true;
  }
  jez_begin_text();
  w->row = own->captured_length;
}

Text *jez_csv_put_done(void) { return jez_end_text(); }

static size_t start_field(CsvWriter *w) {
  if (w->count++ > 0) put(w->delimiter, (size_t)w->delimiter_length);
  return own->captured_length;
}

// The text for a missing value means nothing else, unless it is in quotes or the field is a `String`.
static bool needs_quotes(const CsvWriter *w, const char *bytes, size_t length, bool can_miss) {
  if (can_miss && length == (size_t)w->null_length && memcmp(bytes, w->null_value, length) == 0) return true;
  const char first = *w->delimiter;
  for (size_t i = 0; i < length; i++) {
    char c = bytes[i];
    if (c == '"' || c == '\n' || c == '\r') return true;
    // A part of the delimiter at the end could become a whole one with what comes next.
    if (c == first) {
      size_t left = length - i, size = (size_t)w->delimiter_length;
      if (memcmp(bytes + i, w->delimiter, left < size ? left : size) == 0) return true;
    }
  }
  return false;
}

static void put_quoted(const char *bytes, size_t length) {
  put("\"", 1);
  const char *end = bytes + length;
  while (bytes < end) {
    const char *quote = memchr(bytes, '"', (size_t)(end - bytes));
    const char *next = quote != NULL ? quote + 1 : end;
    put(bytes, (size_t)(next - bytes));
    if (quote != NULL) put("\"", 1);
    bytes = next;
  }
  put("\"", 1);
}

void jez_csv_put_text(Array *writer, const Text *text, bool can_miss) {
  CsvWriter *w = csv_writer(writer);
  start_field(w);
  if (needs_quotes(w, text->bytes, (size_t)text->length, can_miss)) put_quoted(text->bytes, (size_t)text->length);
  else put(text->bytes, (size_t)text->length);
}

// Numbers are short, and only need quotes with strange delimiters and texts for missing values.
static void end_field(const CsvWriter *w, size_t start) {
  if (!w->is_risky && w->null_length == 0) return;
  Own *mine = own;
  char bytes[64];
  size_t length = mine->captured_length - start;
  if (length > sizeof bytes || !needs_quotes(w, mine->captured + start, length, true)) return;
  memcpy(bytes, mine->captured + start, length);
  mine->captured_length = start;
  put_quoted(bytes, length);
}

void jez_csv_put_whole(Array *writer, int64_t value) {
  size_t start = start_field(csv_writer(writer));
  jez_write_int64(value);
  end_field(csv_writer(writer), start);
}

void jez_csv_put_decimal(Array *writer, double value) {
  size_t start = start_field(csv_writer(writer));
  jez_write_float64(value);
  end_field(csv_writer(writer), start);
}

void jez_csv_put_single(Array *writer, float value) {
  size_t start = start_field(csv_writer(writer));
  jez_write_float32(value);
  end_field(csv_writer(writer), start);
}

void jez_csv_put_boolean(Array *writer, bool value) {
  size_t start = start_field(csv_writer(writer));
  put(value ? "true" : "false", value ? 4 : 5);
  end_field(csv_writer(writer), start);
}

void jez_csv_put_null(Array *writer) {
  CsvWriter *w = csv_writer(writer);
  start_field(w);
  put(w->null_value, (size_t)w->null_length);
}

void jez_csv_put_row(Array *writer) {
  CsvWriter *w = csv_writer(writer);
  // An empty line would be skipped when reading.
  if (own->captured_length == w->row) put("\"\"", 2);
  put("\n", 1);
  w->count = 0;
  w->row = own->captured_length;
}
