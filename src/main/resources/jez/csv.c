// Reads CSV files for `Dataset.readCsv`, as RFC 4180 describes them. Only one
// file is read at a time, and 'library.jez' goes through it row by row.

#include <errno.h>

typedef struct {
  const char *start;
  int32_t length;
  bool is_quoted;
} CsvField;

static struct {
  char *bytes;
  const char *at, *end;
  char *delimiter;
  int32_t delimiter_length;
  char *null_value;
  int32_t null_length;
  int64_t line;      // where the current row starts
  int64_t next_line;
  CsvField *fields;
  int32_t count, capacity;
  int32_t failed;    // the first field of the row that didn't fit its type, or -1
} csv;

static char *copy_of(const Text *text) {
  char *copy = malloc((size_t)text->length + 1);
  if (copy == NULL) out_of_memory();
  memcpy(copy, text->bytes, (size_t)text->length);
  copy[text->length] = 0;
  return copy;
}

// Returns an empty text, or why the file can't be read.
Text *jez_csv_open(const Text *path, const Text *delimiter, const Text *null_value) {
  char *name = copy_of(path);
  // A 0 inside the name would cut it short and could open another file.
  FILE *file = strlen(name) == (size_t)path->length ? fopen(name, "rb") : (errno = ENOENT, NULL);
  int error = file == NULL ? errno : 0;
  free(name);
  size_t size = 0, capacity = 1 << 16;
  char *bytes = NULL;
  if (error == 0) {
    bytes = malloc(capacity);
    if (bytes == NULL) out_of_memory();
    size_t count;
    while ((count = fread(bytes + size, 1, capacity - size, file)) > 0) {
      size += count;
      if (size == capacity) {
        capacity *= 2;
        bytes = realloc(bytes, capacity);
        if (bytes == NULL) out_of_memory();
      }
    }
    if (ferror(file)) error = errno;
    fclose(file);
  }
  if (error != 0) {
    free(bytes);
    const char *reason = strerror(error);
    return text_of(reason, (int64_t)strlen(reason));
  }
  csv.bytes = bytes;
  csv.at = bytes;
  csv.end = bytes + size;
  if (size >= 3 && memcmp(bytes, "\xEF\xBB\xBF", 3) == 0) csv.at += 3;
  csv.delimiter = copy_of(delimiter);
  csv.delimiter_length = delimiter->length;
  csv.null_value = copy_of(null_value);
  csv.null_length = null_value->length;
  csv.next_line = 1;
  return text_of("", 0);
}

void jez_csv_close(void) {
  free(csv.bytes);
  free(csv.delimiter);
  free(csv.null_value);
  free(csv.fields);
  memset(&csv, 0, sizeof csv);
}

static bool at_delimiter(const char *at) {
  return csv.end - at >= csv.delimiter_length && *at == *csv.delimiter &&
         memcmp(at, csv.delimiter, (size_t)csv.delimiter_length) == 0;
}

static bool at_line_end(const char *at) { return *at == '\n' || (*at == '\r' && (at + 1 == csv.end || at[1] == '\n')); }

static void add_field(const char *start, const char *end, bool is_quoted) {
  if (csv.count == csv.capacity) {
    csv.capacity = csv.capacity * 2 + 16;
    csv.fields = realloc(csv.fields, (size_t)csv.capacity * sizeof(CsvField));
    if (csv.fields == NULL) out_of_memory();
  }
  int64_t length = end - start;
  if (length > INT32_MAX) jez_stop("a string can't have more than 2147483647 bytes", 46);
  csv.fields[csv.count++] = (CsvField){start, (int32_t)length, is_quoted};
}

// Goes to the next row that isn't an empty line. Returns the number of its
// fields, -1 at the end of the file, or -2 if a quote isn't closed or has text behind it.
int32_t jez_csv_next(void) {
  while (csv.at < csv.end && at_line_end(csv.at)) {
    csv.at += *csv.at == '\r' && csv.at + 1 < csv.end ? 2 : 1;
    csv.next_line++;
  }
  csv.line = csv.next_line;
  csv.count = 0;
  csv.failed = -1;
  if (csv.at >= csv.end) return -1;
  const char *at = csv.at;
  bool is_broken = false;
  while (true) {
    if (at < csv.end && *at == '"') {
      // The text moves to the front over the second one of two quotes.
      const char *start = ++at;
      char *to = (char *)at;
      bool is_closed = false;
      while (at < csv.end && !is_closed) {
        if (*at != '"') {
          if (*at == '\n') csv.next_line++;
          *to++ = *at++;
        } else if (at + 1 < csv.end && at[1] == '"') {
          *to++ = '"';
          at += 2;
        } else {
          is_closed = true;
          at++;
        }
      }
      is_broken |= !is_closed;
      add_field(start, to, true);
      while (at < csv.end && !at_line_end(at) && !at_delimiter(at)) {
        is_broken = true;
        at++;
      }
    } else {
      const char *start = at;
      while (at < csv.end && *at != '\n' && !at_delimiter(at) && !at_line_end(at)) at++;
      add_field(start, at, false);
    }
    if (at < csv.end && at_delimiter(at)) {
      at += csv.delimiter_length;
      continue;
    }
    break;
  }
  if (at < csv.end) {
    at += *at == '\r' && at + 1 < csv.end ? 2 : 1;
    csv.next_line++;
  }
  csv.at = at;
  return is_broken ? -2 : csv.count;
}

int32_t jez_csv_line(void) { return (int32_t)csv.line; }

// The first field that didn't fit the type it was read as, or -1.
int32_t jez_csv_failed(void) { return csv.failed; }

static void fail_at(int32_t field) {
  if (csv.failed < 0) csv.failed = field;
}

bool jez_csv_is_null(int32_t field) {
  CsvField found = csv.fields[field];
  return !found.is_quoted && found.length == csv.null_length && memcmp(found.start, csv.null_value, (size_t)found.length) == 0;
}

static bool is_utf8(const unsigned char *b, int32_t length) {
  int32_t i = 0;
  while (i < length) {
    if (b[i] < 0x80) {
      i++;
      continue;
    }
    int32_t more = b[i] >= 0xC2 && b[i] < 0xE0 ? 1 : (b[i] & 0xF0) == 0xE0 ? 2 : b[i] >= 0xF0 && b[i] < 0xF5 ? 3 : 0;
    if (more == 0 || length - i <= more) return false;
    for (int32_t j = 1; j <= more; j++)
      if ((b[i + j] & 0xC0) != 0x80) return false;
    // No longer forms of small numbers, no halves of pairs, and nothing above 10FFFF.
    if ((b[i] == 0xE0 && b[i + 1] < 0xA0) || (b[i] == 0xED && b[i + 1] > 0x9F) || (b[i] == 0xF0 && b[i + 1] < 0x90) ||
        (b[i] == 0xF4 && b[i + 1] > 0x8F))
      return false;
    i += more + 1;
  }
  return true;
}

Text *jez_csv_text(int32_t field) {
  CsvField found = csv.fields[field];
  if (is_utf8((const unsigned char *)found.start, found.length)) return text_of(found.start, found.length);
  fail_at(field);
  return text_of("", 0);
}

int64_t jez_csv_whole(int32_t field, int32_t bits) {
  CsvField found = csv.fields[field];
  int64_t result = 0;
  if (jez_csv_is_null(field) || !read_whole(found.start, found.length, bits, &result)) fail_at(field);
  return result;
}

double jez_csv_decimal(int32_t field) {
  CsvField found = csv.fields[field];
  if (!jez_csv_is_null(field) && is_decimal(found.start, found.length)) return to_decimal(found.start, found.length);
  fail_at(field);
  return 0;
}

bool jez_csv_boolean(int32_t field) {
  CsvField found = csv.fields[field];
  if (!jez_csv_is_null(field)) {
    if (found.length == 4 && memcmp(found.start, "true", 4) == 0) return true;
    if (found.length == 5 && memcmp(found.start, "false", 5) == 0) return false;
  }
  fail_at(field);
  return false;
}

int32_t jez_csv_character(int32_t field) {
  CsvField found = csv.fields[field];
  int32_t result = 0;
  if (!jez_csv_is_null(field) && is_utf8((const unsigned char *)found.start, found.length) &&
      count_characters(found.start, (size_t)found.length) == 1) {
    Text *text = text_of(found.start, found.length);
    result = jez_character_from(text, 0);
    jez_release_sized(text, text_size(text->length));
  } else {
    fail_at(field);
  }
  return result;
}
