// What 'jez-c.h' offers to the C code of others.

struct JezText { Text text; };
struct JezVector { Array array; };

// The bytes travel in a text, which doesn't have to be UTF-8 then, and has the size of an element in 'characters'. 'jez.native' makes a vector out of them.
struct JezNewVector { Text text; };

// An object of the class '_Handle', whose only field is the address of a 'JezNewHandle', or 0.
struct JezHandle { int32_t references, number; int64_t at; };

struct JezNewHandle {
  Handle handle;
  void *value;
  void (*end)(void *value);
};

const char *jez_c_text_start(const JezText *text) { return text->text.bytes; }
int64_t jez_c_text_size(const JezText *text) { return text->text.length; }
char *jez_c_text_to_c(const JezText *text) { return copy_of(&text->text); }

JezText *jez_c_new_text(const char *bytes, int64_t size) {
  if (size < 0) jez_c_fail("the size of a new text in C is negative");
  return (JezText *)readable_text(bytes, (size_t)size);
}

const void *jez_c_vector_start(const JezVector *vector) { return &vector->array + 1; }
int64_t jez_c_vector_size(const JezVector *vector) { return vector->array.length; }

JezNewVector *jez_c_new_vector(int64_t size, size_t element_size) {
  if (size < 0) jez_c_fail("the size of a new vector in C is negative");
  if (element_size == 0 || element_size > 8) jez_c_fail("an element of a new vector in C has at most 8 bytes");
  int64_t bytes;
  if (__builtin_mul_overflow(size, (int64_t)element_size, &bytes) || bytes > INT32_MAX) jez_c_fail("a new vector in C can't have more than 2147483647 bytes");
  return (JezNewVector *)new_text(bytes, (int64_t)element_size);
}

void *jez_c_new_vector_start(JezNewVector *vector) { return vector->text.bytes; }

int32_t jez_native_size(const Text *data) { return data->length; }
int32_t jez_native_width(const Text *data) { return data->characters; }
static void copy_elements(const Text *data, Array *to) {
  if (data->length > 0) memcpy(to + 1, data->bytes, (size_t)data->length);
}
void jez_native_copy_bytes(const Text *data, Array *to) { copy_elements(data, to); }
void jez_native_copy_ints(const Text *data, Array *to) { copy_elements(data, to); }
void jez_native_copy_longs(const Text *data, Array *to) { copy_elements(data, to); }
void jez_native_copy_floats(const Text *data, Array *to) { copy_elements(data, to); }
void jez_native_copy_doubles(const Text *data, Array *to) { copy_elements(data, to); }

static void end_handle(void *self) {
  JezNewHandle *handle = self;
  if (handle->end != NULL && handle->value != NULL) handle->end(handle->value);
  free(handle);
}

JezNewHandle *jez_c_new_handle(void *value, void (*end)(void *value)) {
  JezNewHandle *handle = malloc(sizeof(JezNewHandle));
  if (handle == NULL) out_of_memory();
  *handle = (JezNewHandle){.handle = {.end = end_handle}, .value = value, .end = end};
  return handle;
}

void *jez_c_handle_value(const JezHandle *handle) { return handle->at == 0 ? NULL : ((const JezNewHandle *)(intptr_t)handle->at)->value; }

_Noreturn void jez_c_fail(const char *message) { jez_stop(message, (int64_t)strlen(message)); }
