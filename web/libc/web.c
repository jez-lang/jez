
// For the code that 'JavaScript.scala' makes. This follows the other files of the runtime.

void *jez_web_new(int32_t size) { return new_sized(size); }
void jez_web_release(void *data, int32_t size) { jez_release_sized(data, size); }

void *jez_web_array(int32_t capacity, int32_t size, int32_t number, int32_t length) { return jez_new_array(capacity, size, number, length); }
void *jez_web_grow(Array *array, int32_t size) { return jez_grow_array(array, size); }

// One bit for each of 16 bytes that is like this one.
int64_t jez_web_matching(const unsigned char *bytes, int32_t byte) {
  uint32_t result = 0;
  for (int i = 0; i < 16; i++) result |= (uint32_t)(bytes[i] == (byte & 255)) << i;
  return result;
}

float jez_web_single(int64_t value) { return (float)value; }
float jez_web_unsigned_single(int64_t value) { return (float)(uint64_t)value; }
double jez_web_unsigned_double(int64_t value) { return (double)(uint64_t)value; }
int32_t jez_web_half(double value) {
  // Rounding twice is only right if the last bit tells that something was cut off.
  float single = (float)value;
  if ((double)single != value && value - value == 0 && single - single == 0) {
    uint32_t bits = bits_of_single(single);
    if (fabs((double)single) > fabs(value)) bits--;
    single = single_of_bits(bits | 1);
  }
  return single_to_half(single);
}
double jez_web_of_half(int32_t bits) { return half_to_single((uint16_t)bits); }

// A `Future` that waits leaves the text that it puts together, because another one can begin one in the meantime.

typedef struct {
  char *captured;
  size_t start, length, capacity;
} Unfinished;

Unfinished *jez_web_leave(void) {
  Own *mine = own;
  if (!mine->is_capturing) return NULL;
  Unfinished *left = malloc(sizeof *left);
  if (left == NULL) out_of_memory();
  *left = (Unfinished){mine->captured, mine->captured_start, mine->captured_length, mine->captured_capacity};
  mine->is_capturing = false;
  mine->captured = NULL;
  mine->captured_start = mine->captured_length = mine->captured_capacity = 0;
  return left;
}

void jez_web_return(Unfinished *left) {
  Own *mine = own;
  free(mine->captured);
  mine->is_capturing = true;
  mine->captured = left->captured;
  mine->captured_start = left->start;
  mine->captured_length = left->length;
  mine->captured_capacity = left->capacity;
  free(left);
}

// It can have ended in the middle of a text.
void jez_web_forget(void) {
  own->is_capturing = false;
  own->captured_start = own->captured_length = 0;
}
