// Reads and writes files.

#include <errno.h>

static char *copy_of(const Text *text) {
  char *copy = malloc((size_t)text->length + 1);
  if (copy == NULL) out_of_memory();
  memcpy(copy, text->bytes, (size_t)text->length);
  copy[text->length] = 0;
  return copy;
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

// Returns NULL and sets `errno` if that fails.
static FILE *open_file(const Text *path, const char *mode) {
  char *name = copy_of(path);
  // A 0 inside the name would cut it short and could open another file.
  FILE *file = strlen(name) == (size_t)path->length ? fopen(name, mode) : (errno = ENOENT, NULL);
  int error = errno;
  free(name);
  errno = error;
  return file;
}

// Reads a whole file, whose bytes the caller has to free. Returns 0, or the error.
static int read_file(const Text *path, char **result, size_t *result_size) {
  FILE *file = open_file(path, "rb");
  if (file == NULL) return errno;
  size_t size = 0, capacity = 1 << 16;
  char *bytes = malloc(capacity);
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
  int error = ferror(file) ? errno : 0;
  fclose(file);
  if (error != 0) {
    free(bytes);
    return error;
  }
  *result = bytes;
  *result_size = size;
  return 0;
}

// What `jez_file_read` has read, until `jez_file_text` takes it.
static char *read_bytes = NULL;
static size_t read_size = 0;

static Text *reason_of(int error) {
  const char *reason = strerror(error);
  return text_of(reason, (int64_t)strlen(reason));
}

// These two return an empty text, or what went wrong.

Text *jez_file_read(const Text *path) {
  int error = read_file(path, &read_bytes, &read_size);
  if (error != 0) return reason_of(error);
  const char *problem = read_size > INT32_MAX                                                ? "it has more than 2147483647 bytes"
                        : !is_utf8((const unsigned char *)read_bytes, (int32_t)read_size) ? "it is not text in UTF-8"
                                                                                             : "";
  if (*problem != 0) free(read_bytes);
  return text_of(problem, (int64_t)strlen(problem));
}

Text *jez_file_write(const Text *path, const Text *text, bool adds) {
  FILE *file = open_file(path, adds ? "ab" : "wb");
  if (file == NULL) return reason_of(errno);
  int error = fwrite(text->bytes, 1, (size_t)text->length, file) < (size_t)text->length ? errno : 0;
  // The last part is only written now, so this can fail too.
  if (fclose(file) != 0 && error == 0) error = errno;
  return error == 0 ? text_of("", 0) : reason_of(error);
}

Text *jez_file_text(void) {
  Text *text = text_of(read_bytes, (int64_t)read_size);
  free(read_bytes);
  read_bytes = NULL;
  return text;
}
