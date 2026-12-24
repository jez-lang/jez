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
    // Most texts have long parts of plain characters, whose highest bit is 0.
    uint64_t next[2];
    while (length - i >= (int32_t)sizeof next && (memcpy(next, b + i, sizeof next), ((next[0] | next[1]) & 0x8080808080808080) == 0)) i += (int32_t)sizeof next;
    if (i == length) break;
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

static Text *reason_of(int error) {
  char reason[256];
  if (strerror_r(error, reason, sizeof reason) != 0) snprintf(reason, sizeof reason, "error %d", error);
  return text_of(reason, (int64_t)strlen(reason));
}

typedef struct {
  const Text *path;
  char *bytes;
  size_t size;
  int error;
} Reading;

static void do_read(void *data) {
  Reading *reading = data;
  reading->error = read_file(reading->path, &reading->bytes, &reading->size);
}

typedef struct {
  const Text *path;
  const char *bytes;
  size_t size;
  bool adds;
  int error;
} Writing;

static void do_write(void *data) {
  Writing *writing = data;
  FILE *file = open_file(writing->path, writing->adds ? "ab" : "wb");
  if (file == NULL) {
    writing->error = errno;
    return;
  }
  writing->error = fwrite(writing->bytes, 1, writing->size, file) < writing->size ? errno : 0;
  // The last part is only written now, so this can fail too.
  if (fclose(file) != 0 && writing->error == 0) writing->error = errno;
}

// These two return an empty text, or what went wrong.

Text *jez_file_write_bytes(const Text *path, const Array *bytes, bool adds) {
  Writing writing = {path, (const char *)(bytes + 1), (size_t)bytes->length, adds, 0};
  block(do_write, &writing);
  return writing.error == 0 ? text_of("", 0) : reason_of(writing.error);
}

// What has been read stays in `read_bytes` until `jez_file_text` or `jez_file_bytes` takes it.
Text *jez_file_read(const Text *path, bool is_text) {
  Reading reading = {.path = path};
  block(do_read, &reading);
  if (reading.error != 0) return reason_of(reading.error);
  Own *mine = own;
  mine->read_bytes = reading.bytes;
  mine->read_size = reading.size;
  const char *problem = mine->read_size > INT32_MAX ? "it has more than 2147483647 bytes"
                        : is_text && !is_utf8((const unsigned char *)mine->read_bytes, (int32_t)mine->read_size) ? "it is not text in UTF-8" : "";
  if (*problem != 0) free(mine->read_bytes);
  return text_of(problem, (int64_t)strlen(problem));
}

Text *jez_file_write(const Text *path, const Text *text, bool adds) {
  Writing writing = {path, text->bytes, (size_t)text->length, adds, 0};
  block(do_write, &writing);
  return writing.error == 0 ? text_of("", 0) : reason_of(writing.error);
}

int32_t jez_file_size(void) { return (int32_t)own->read_size; }

void jez_file_bytes(Array *to) {
  Own *mine = own;
  memcpy(to + 1, mine->read_bytes, mine->read_size);
  free(mine->read_bytes);
  mine->read_bytes = NULL;
}

Text *jez_file_text(void) {
  Own *mine = own;
  Text *text = text_of(mine->read_bytes, (int64_t)mine->read_size);
  free(mine->read_bytes);
  mine->read_bytes = NULL;
  return text;
}
