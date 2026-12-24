// The arguments of the program, and lines from the standard input.

static int32_t argument_count = 0;
static char **argument_values = NULL;

void jez_start(int32_t count, char **values) {
  argument_count = count;
  argument_values = values;
}

// Puts U+FFFD in place of each byte that isn't part of a character in UTF-8.
static Text *readable_text(const char *bytes, size_t length) {
  if (length > INT32_MAX / 3) jez_stop("a text from outside the program is too long", 43);
  const unsigned char *b = (const unsigned char *)bytes;
  if (is_utf8(b, (int32_t)length)) return text_of(bytes, (int64_t)length);
  char *result = malloc(length * 3);
  if (result == NULL) out_of_memory();
  size_t size = 0;
  for (size_t i = 0; i < length;) {
    int32_t width = b[i] < 0x80 ? 1 : b[i] < 0xE0 ? 2 : b[i] < 0xF0 ? 3 : 4;
    if (length - i >= (size_t)width && is_utf8(b + i, width)) {
      memcpy(result + size, b + i, (size_t)width);
      size += (size_t)width;
      i += (size_t)width;
    } else {
      memcpy(result + size, "\xEF\xBF\xBD", 3);
      size += 3;
      i++;
    }
  }
  Text *text = text_of(result, (int64_t)size);
  free(result);
  return text;
}

// The first value is the name of the program.
int32_t jez_argument_count(void) { return argument_count > 0 ? argument_count - 1 : 0; }

Text *jez_argument(int32_t index) { return readable_text(argument_values[index + 1], strlen(argument_values[index + 1])); }

typedef struct {
  char *bytes;
  size_t capacity;
  ssize_t length;
} Line;

static void do_read_line(void *data) {
  Line *line = data;
  line->length = getline(&line->bytes, &line->capacity, stdin);
}

// Returns whether there was a line. The end of the line is not part of it. The
// line stays in `line_bytes` until `jez_input_text` takes it.
bool jez_input_read(const Text *question) {
  fwrite(question->bytes, 1, (size_t)question->length, stdout);
  fflush(stdout);
  Own *mine = own;
  // Another `Future` of this thread can read a line in the meantime.
  Line line = {mine->line_bytes, mine->line_capacity, 0};
  mine->line_bytes = NULL;
  mine->line_capacity = 0;
  block(do_read_line, &line);
  free(mine->line_bytes);
  if (line.length < 0) {
    free(line.bytes);
    mine->line_bytes = NULL;
    mine->line_capacity = 0;
    return false;
  }
  size_t length = (size_t)line.length;
  if (length > 0 && line.bytes[length - 1] == '\n') length--;
  if (length > 0 && line.bytes[length - 1] == '\r') length--;
  mine->line_bytes = line.bytes;
  mine->line_capacity = line.capacity;
  mine->line_length = length;
  return true;
}

Text *jez_input_text(void) { return readable_text(own->line_bytes, own->line_length); }

void jez_print_error(const Text *message) {
  fflush(stdout);
  fwrite(message->bytes, 1, (size_t)message->length, stderr);
  fputc('\n', stderr);
}
