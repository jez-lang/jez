// The values of 'jez repl'. Each entry is a program of its own. At its end, it writes the values of its globals into a
// file, and the next one starts with them. Objects keep their identity, also those that refer to each other in a circle.
//
// 'KeptData.scala' describes the data of a program in a table. The numbers of types and cases are different in each
// program, and so is whether data lives on the heap. So the file has names, and the one who reads it decides.

enum { KEEP_TEXT = 16, KEEP_LINK = 17, KEEP_LAYOUTS = 1000, KEEP_ARRAYS = 1000000 };
enum { KEEP_REFUSED = 1, KEEP_GUARDED = 2 };
enum { KEEP_LOADED = 1, KEEP_CODE = 2 };

// How the file writes a reference, or data that could be one.
enum { KEEP_BLANK, KEEP_OBJECT, KEEP_INLINE, KEEP_PLAIN };

typedef struct {
  int32_t boxed, flags, first_number, size, choice, numbers[4], case_count, cases[];
} KeepLayout;

typedef struct {
  int32_t size, link, field_count;
  struct {
    int32_t type, offset;
  } fields[];
} KeepCase;

typedef struct {
  int32_t element, number, size;
} KeepArray;

typedef struct {
  char *bytes;
  size_t length, room;
} KeepBuffer;

// What the program has. A 'line' is the number of a name.
static struct {
  const int32_t *table;
  char *const *globals;
  const char *const *blanks;
  const char **names;
  int32_t *first_lines;  // the line of the first case of each layout
  int32_t array_line, text_line, link_line, global_line;
  const char *folder;
} keep;

static void *keep_room(void *memory, size_t size) {
  void *result = realloc(memory, size == 0 ? 1 : size);
  if (result == NULL) out_of_memory();
  return result;
}

static const KeepLayout *keep_layout(int32_t layout) { return (const KeepLayout *)(keep.table + keep.table[5 + layout]); }
static const KeepCase *keep_case(const KeepLayout *layout, int32_t index) { return (const KeepCase *)(keep.table + layout->cases[index]); }
static const KeepArray *keep_array(int32_t array) { return (const KeepArray *)(keep.table + keep.table[2]) + array; }
static int32_t keep_global_count(void) { return keep.table[keep.table[3]]; }
static const int32_t *keep_global(int32_t global) { return keep.table + keep.table[3] + 1 + 2 * global; }

static FILE *keep_open(const char *name, const char *mode) {
  size_t length = strlen(keep.folder) + strlen(name) + 2;
  char *path = keep_room(NULL, length);
  snprintf(path, length, "%s/%s", keep.folder, name);
  FILE *file = fopen(path, mode);
  free(path);
  return file;
}

static _Noreturn void keep_fail(void) { jez_stop("the values of 'jez repl' can't be written or read", 49); }

// The case of data in place.
static int32_t keep_case_at(const KeepLayout *layout, const char *place) {
  const int32_t *numbers = layout->numbers;
  if (layout->choice == 0) return 0;
  if (layout->choice == 1) {
    uint32_t index = 0;
    memcpy(&index, place + numbers[0], (size_t)numbers[1]);
    return (int32_t)index;
  }
  int32_t full = numbers[0];
  uint64_t number = 0;
  memcpy(&number, place + numbers[1], numbers[2] == 0 ? 8 : (size_t)numbers[2]);
  if (numbers[2] == 0) {
    if ((number & 1) == 0) return full;
    number >>= 1;
  }
  uint64_t other = number - (uint64_t)numbers[3];
  if (other >= (uint64_t)layout->case_count - 1) return full;
  return (int32_t)other >= full ? (int32_t)other + 1 : (int32_t)other;
}

static void keep_set_case(const KeepLayout *layout, char *place, int32_t index) {
  const int32_t *numbers = layout->numbers;
  if (layout->choice == 1) memcpy(place + numbers[0], &index, (size_t)numbers[1]);
  if (layout->choice != 2 || index == numbers[0]) return;
  uint64_t number = (uint64_t)(numbers[3] + (index < numbers[0] ? index : index - 1));
  if (numbers[2] == 0) number = number * 2 + 1;
  memcpy(place + numbers[1], &number, numbers[2] == 0 ? 8 : (size_t)numbers[2]);
}

// The numbers that stand for the addresses of objects, in hashes and in texts. An object gets its number when something
// asks for the first time, and keeps it. If its memory goes to another object, both have the same one, which does no harm.

typedef struct {
  const void *data;
  int64_t number;
} KeepIdentity;

static struct {
  KeepIdentity *slots;
  size_t count, slot_count;
  int64_t last;
  pthread_mutex_t lock;
} identities = {.lock = PTHREAD_MUTEX_INITIALIZER};

static KeepIdentity *keep_identity_slot(const void *data) {
  size_t at = (size_t)(((uint64_t)(uintptr_t)data >> 4) * 0x9e3779b97f4a7c15u >> 32) & (identities.slot_count - 1);
  while (identities.slots[at].data != NULL && identities.slots[at].data != data) at = (at + 1) & (identities.slot_count - 1);
  return &identities.slots[at];
}

static void keep_set_identity(const void *data, int64_t number) {
  if (identities.count * 2 >= identities.slot_count) {
    KeepIdentity *before = identities.slots;
    size_t count = identities.slot_count;
    identities.slot_count = count == 0 ? 256 : count * 2;
    identities.slots = calloc(identities.slot_count, sizeof(KeepIdentity));
    if (identities.slots == NULL) out_of_memory();
    for (size_t i = 0; i < count; i++)
      if (before[i].data != NULL) *keep_identity_slot(before[i].data) = before[i];
    free(before);
  }
  *keep_identity_slot(data) = (KeepIdentity){data, number};
  identities.count++;
}

int64_t jez_keep_identity(const void *data) {
  pthread_mutex_lock(&identities.lock);
  int64_t number = identities.count == 0 ? 0 : keep_identity_slot(data)->number;
  // Like addresses, they are multiples of 16.
  if (number == 0) keep_set_identity(data, number = identities.last += 16);
  pthread_mutex_unlock(&identities.lock);
  return number;
}

// Writing

typedef struct {
  char *data;
  uint32_t shape;
  uint64_t start, length;
} KeepObject;

static struct {
  KeepBuffer bytes;
  KeepObject *objects;  // from 1 on
  uint32_t count, room;
  uint32_t *slots;  // a table that finds the number of an object by its address
  uint32_t slot_count;
  uint32_t *shapes;  // the number of each line in the file, from 1 on
  int32_t *lines;    // and the other way around
  uint32_t shape_count;
  uint64_t *starts;    // where the value of each global is
  int32_t *by_number;  // the layout for each number that an object can have
  int32_t refused;     // a layout whose data can't be kept, or -1
} keeping;

static void keep_add(const void *bytes, size_t length) {
  KeepBuffer *buffer = &keeping.bytes;
  if (buffer->length + length > buffer->room) {
    buffer->room = (buffer->length + length) * 2 + 1024;
    buffer->bytes = keep_room(buffer->bytes, buffer->room);
  }
  if (length > 0) memcpy(buffer->bytes + buffer->length, bytes, length);
  buffer->length += length;
}

static void keep_add_byte(uint8_t byte) { keep_add(&byte, 1); }
static void keep_add_number(uint32_t number) { keep_add(&number, 4); }

static uint32_t keep_shape(int32_t line) {
  if (keeping.shapes[line] == 0) {
    keeping.lines[++keeping.shape_count] = line;
    keeping.shapes[line] = keeping.shape_count;
  }
  return keeping.shapes[line];
}

static uint32_t *keep_slot(const char *data) {
  uint32_t at = (uint32_t)(((uint64_t)(uintptr_t)data >> 4) * 0x9e3779b97f4a7c15u >> 32) & (keeping.slot_count - 1);
  while (keeping.slots[at] != 0 && keeping.objects[keeping.slots[at]].data != data) at = (at + 1) & (keeping.slot_count - 1);
  return &keeping.slots[at];
}

static uint32_t keep_number_of(char *data) {
  uint32_t *slot = keep_slot(data);
  if (*slot != 0) return *slot;
  if (keeping.count + 2 > keeping.room) {
    keeping.room *= 2;
    keeping.objects = keep_room(keeping.objects, keeping.room * sizeof(KeepObject));
  }
  uint32_t number = ++keeping.count;
  *slot = number;
  keeping.objects[number] = (KeepObject){.data = data};
  if (number * 2 > keeping.slot_count) {
    keeping.slot_count *= 2;
    free(keeping.slots);
    keeping.slots = calloc(keeping.slot_count, sizeof(uint32_t));
    if (keeping.slots == NULL) out_of_memory();
    for (uint32_t i = 1; i <= number; i++) *keep_slot(keeping.objects[i].data) = i;
  }
  return number;
}

static void keep_add_value(int32_t type, const char *place);

static void keep_add_fields(const KeepCase *found, const char *data) {
  for (int32_t i = 0; i < found->field_count; i++) keep_add_value(found->fields[i].type, data + found->fields[i].offset);
}

static void keep_add_value(int32_t type, const char *place) {
  if (type < KEEP_TEXT) {
    keep_add(place, (size_t)type);
    return;
  }
  int32_t index = type - KEEP_LAYOUTS;
  const KeepLayout *layout = type >= KEEP_LAYOUTS && type < KEEP_ARRAYS ? keep_layout(index) : NULL;
  if (layout != NULL && !layout->boxed) {
    int32_t found = keep_case_at(layout, place);
    const KeepCase *one = keep_case(layout, found);
    keep_add_byte(one->field_count == 0 ? KEEP_PLAIN : KEEP_INLINE);
    keep_add_number(keep_shape(keep.first_lines[index] + found));
    if (one->field_count == 0) return;
    size_t start = keeping.bytes.length;
    keep_add_number(0);
    keep_add_fields(one, place);
    uint32_t length = (uint32_t)(keeping.bytes.length - start - 4);
    memcpy(keeping.bytes.bytes + start, &length, 4);
    return;
  }
  uintptr_t address;
  memcpy(&address, place, sizeof address);
  if (address != 0 && (address & 1) == 0) {
    keep_add_byte(KEEP_OBJECT);
    keep_add_number(keep_number_of((char *)address));
  } else if (layout != NULL && address >> 1 < (uintptr_t)layout->case_count && keep_case(layout, (int32_t)(address >> 1))->field_count == 0) {
    keep_add_byte(KEEP_PLAIN);
    keep_add_number(keep_shape(keep.first_lines[index] + (int32_t)(address >> 1)));
  } else keep_add_byte(KEEP_BLANK);
}

static void keep_add_object(uint32_t number) {
  char *data = keeping.objects[number].data;
  uint64_t start = keeping.bytes.length;
  int32_t kind, line;
  memcpy(&kind, data + 4, 4);
  const Array *array = (const Array *)data;
  int32_t link_number = keep.table[4], first_array = link_number - keep.table[1];
  if (kind == 0) {
    const Text *text = (const Text *)data;
    line = keep.text_line;
    keep_add(&text->length, 4);
    keep_add(&text->characters, 4);
    keep_add(text->bytes, (size_t)text->length);
  } else if (kind == link_number) line = keep.link_line;  // has to wait until all objects are known
  else if (kind >= first_array) {
    const KeepArray *found = keep_array(kind - first_array);
    line = keep.array_line + kind - first_array;
    keep_add(&array->length, 4);
    keep_add(&array->capacity, 4);
    const char *elements = (const char *)(array + 1);
    if (found->element < KEEP_TEXT) keep_add(elements, (size_t)array->length * (size_t)found->size);
    else
      for (int64_t i = 0; i < array->length; i++) keep_add_value(found->element, elements + i * found->size);
  } else {
    int32_t index = keeping.by_number[kind];
    const KeepLayout *layout = keep_layout(index);
    if (layout->flags & KEEP_REFUSED) keeping.refused = index;
    line = keep.first_lines[index] + kind - layout->first_number;
    keep_add_fields(keep_case(layout, kind - layout->first_number), data);
  }
  KeepObject *object = &keeping.objects[number];  // can have moved
  object->shape = keep_shape(line);
  object->start = start;
  object->length = keeping.bytes.length - start;
}

// Goes over everything behind these globals, or behind all but the ones with a mark.
static void keep_collect(int32_t only, const bool *is_left_out) {
  int32_t line_count = keep.global_line + keep_global_count();
  keeping.bytes.length = 0;
  keeping.count = 0;
  keeping.refused = -1;
  keeping.shape_count = 0;
  memset(keeping.shapes, 0, (size_t)line_count * sizeof(uint32_t));
  memset(keeping.slots, 0, keeping.slot_count * sizeof(uint32_t));
  for (int32_t i = 0; i < keep_global_count(); i++) {
    if ((only >= 0 && i != only) || (only < 0 && is_left_out[i])) continue;
    keeping.starts[i] = keeping.bytes.length;
    keep_add_value(keep_global(i)[0], keep.globals[i]);
  }
  for (uint32_t next = 1; next <= keeping.count; next++) keep_add_object(next);
  for (uint32_t i = 1; i <= keeping.count; i++) {
    KeepObject *object = &keeping.objects[i];
    if (keeping.lines[object->shape] != keep.link_line) continue;
    uintptr_t target;
    memcpy(&target, object->data + 8, sizeof target);
    object->start = keeping.bytes.length;
    object->length = 4;
    // What nothing else refers to is gone.
    keep_add_number(target == 0 ? 0 : *keep_slot((char *)target));
  }
}

static void keep_write(FILE *file, const void *bytes, size_t length) {
  if (length > 0 && fwrite(bytes, 1, length, file) != length) keep_fail();
}

static void keep_write_number(FILE *file, uint64_t number) { keep_write(file, &number, 8); }

static void keep_write_name(FILE *file, const char *name) {
  keep_write(file, name, strlen(name));
  keep_write(file, "\n", 1);
}

void jez_keep_save(int32_t status) {
  if (keep.folder == NULL || status != 0) return;
  int32_t layouts = keep.table[0], globals = keep_global_count();
  size_t line_count = (size_t)(keep.global_line + globals);
  keeping.room = 1024;
  keeping.objects = keep_room(NULL, keeping.room * sizeof(KeepObject));
  keeping.slot_count = 4096;
  keeping.slots = keep_room(NULL, keeping.slot_count * sizeof(uint32_t));
  keeping.shapes = keep_room(NULL, line_count * sizeof(uint32_t));
  keeping.lines = keep_room(NULL, (line_count + 1) * sizeof(int32_t));
  keeping.starts = keep_room(NULL, (size_t)globals * sizeof(uint64_t));
  keeping.by_number = keep_room(NULL, (size_t)keep.table[4] * sizeof(int32_t));
  for (int32_t i = 0; i < layouts; i++)
    for (int32_t j = 0; keep_layout(i)->boxed && j < keep_layout(i)->case_count; j++) keeping.by_number[keep_layout(i)->first_number + j] = i;
  bool *is_left_out = keep_room(NULL, (size_t)globals);
  int32_t count = 0;
  for (int32_t i = 0; i < globals; i++) is_left_out[i] = keep_global(i)[1] == KEEP_CODE;
  keep_collect(-1, is_left_out);
  FILE *notes = keep_open("notes", "wb");
  if (notes == NULL) keep_fail();
  if (keeping.refused >= 0) {
    for (int32_t i = 0; i < globals; i++) {
      if (is_left_out[i]) continue;
      keep_collect(i, NULL);
      if (keeping.refused < 0) continue;
      is_left_out[i] = true;
      const char *name = keep.names[keep.global_line + i], *type = keep.names[keep.first_lines[keeping.refused]];
      fprintf(notes, "refused\t%.*s\t%.*s\n", (int)strcspn(name, "\t"), name, (int)strcspn(type, "\t"), type);
    }
    keep_collect(-1, is_left_out);
  }
  if (fclose(notes) != 0) keep_fail();

  FILE *file = keep_open("next", "wb");
  if (file == NULL) keep_fail();
  for (int32_t i = 0; i < globals; i++) count += !is_left_out[i];
  keep_write_number(file, hash_seed);
  keep_write_number(file, keeping.shape_count);
  keep_write_number(file, (uint64_t)count);
  keep_write_number(file, keeping.count);
  keep_write_number(file, (uint64_t)identities.last);
  for (uint32_t i = 1; i <= keeping.shape_count; i++) keep_write_name(file, keep.names[keeping.lines[i]]);
  for (int32_t i = 0; i < globals; i++)
    if (!is_left_out[i]) keep_write_name(file, keep.names[keep.global_line + i]);
  for (int32_t i = 0; i < globals; i++)
    if (!is_left_out[i]) keep_write_number(file, keeping.starts[i]);
  for (uint32_t i = 1; i <= keeping.count; i++) {
    keep_write_number(file, keeping.objects[i].shape);
    keep_write_number(file, keeping.objects[i].start);
    keep_write_number(file, identities.count == 0 ? 0 : (uint64_t)keep_identity_slot(keeping.objects[i].data)->number);
  }
  keep_write(file, keeping.bytes.bytes, keeping.bytes.length);
  if (fclose(file) != 0) keep_fail();
  free(is_left_out);
  // The program ends now, so nobody needs the memory in 'keeping'.
}

// Reading

typedef struct {
  char *data;
  int32_t line;
  const char *from;
} KeepWork;

static struct {
  const char *bytes;      // where the data of the objects starts
  const char *directory;  // a shape, a start and an identity for each object
  int32_t *lines;         // of each shape, or -1 if the program has none like that
  char **made;
  uint32_t shape_count, count;
  KeepWork *waiting;
  size_t waiting_count, waiting_room;
  Array **locks;
  size_t lock_count;
  bool is_missing;  // whether something has a type that the program doesn't have any more
} loading;

static uint64_t keep_long(const char *from) {
  uint64_t number;
  memcpy(&number, from, 8);
  return number;
}

static uint32_t keep_next(const char **from) {
  uint32_t number;
  memcpy(&number, *from, 4);
  *from += 4;
  return number;
}

static void keep_wait(char *data, int32_t line, const char *from) {
  if (loading.waiting_count == loading.waiting_room) {
    loading.waiting_room = loading.waiting_room * 2 + 256;
    loading.waiting = keep_room(loading.waiting, loading.waiting_room * sizeof(KeepWork));
  }
  loading.waiting[loading.waiting_count++] = (KeepWork){data, line, from};
}

static int32_t keep_layout_of(int32_t line) {
  int32_t low = 0, high = keep.table[0] - 1;
  while (low < high) {
    int32_t middle = (low + high + 1) / 2;
    if (keep.first_lines[middle] <= line) low = middle;
    else high = middle - 1;
  }
  // Layouts without any case start at the same line as the next one.
  return low;
}

static char *keep_make(int32_t line, const char *from) {
  char *data;
  if (line == keep.text_line) {
    int32_t length = (int32_t)keep_next(&from), characters = (int32_t)keep_next(&from);
    Text *text = new_text(length, characters);
    memcpy(text->bytes, from, (size_t)length);
    data = (char *)text;
  } else if (line == keep.link_line) {
    data = new_sized(16);
    memcpy(data + 4, &keep.table[4], 4);
    memset(data + 8, 0, 8);
  } else if (line >= keep.array_line) {
    const KeepArray *found = keep_array(line - keep.array_line);
    int32_t length = (int32_t)keep_next(&from), capacity = (int32_t)keep_next(&from);
    data = jez_new_array(capacity, found->size, found->number, length);
  } else {
    int32_t index = keep_layout_of(line);
    const KeepLayout *layout = keep_layout(index);
    const KeepCase *found = keep_case(layout, line - keep.first_lines[index]);
    int32_t size = (found->size + 15) / 16 * 16, number = layout->first_number + line - keep.first_lines[index];
    data = new_sized(size);
    memset(data, 0, (size_t)size);
    memcpy(data + 4, &number, 4);
  }
  memset(data, 0, 4);
  return data;
}

static void keep_count(char *data) { ++*(int32_t *)data; }

static void keep_read_value(int32_t type, char *place, const char **from);

static void keep_read_case(int32_t index, int32_t line, char *data, const char **from) {
  const KeepCase *found = keep_case(keep_layout(index), line - keep.first_lines[index]);
  for (int32_t i = 0; i < found->field_count; i++) keep_read_value(found->fields[i].type, data + found->fields[i].offset, from);
}

enum { KEEP_ENTRY = 24 };  // the bytes for each object in the directory

static int32_t keep_object_line(uint32_t number) { return loading.lines[keep_long(loading.directory + KEEP_ENTRY * (size_t)(number - 1))]; }
static const char *keep_object_start(uint32_t number) { return loading.bytes + keep_long(loading.directory + KEEP_ENTRY * (size_t)(number - 1) + 8); }

static char *keep_object(uint32_t number) {
  if (loading.made[number] == NULL) {
    int32_t line = keep_object_line(number);
    if (line < 0) {
      loading.is_missing = true;
      return NULL;
    }
    loading.made[number] = keep_make(line, keep_object_start(number));
    keep_wait(loading.made[number], line, keep_object_start(number));
  }
  return loading.made[number];
}

static void keep_read_value(int32_t type, char *place, const char **from) {
  if (type < KEEP_TEXT) {
    memcpy(place, *from, (size_t)type);
    *from += type;
    return;
  }
  int32_t index = type - KEEP_LAYOUTS;
  const KeepLayout *layout = type >= KEEP_LAYOUTS && type < KEEP_ARRAYS ? keep_layout(index) : NULL;
  bool is_in_place = layout != NULL && !layout->boxed;
  // So that the places without a value don't look like references.
  uintptr_t address = 1;
  if (is_in_place) memcpy(place, keep.blanks[index], (size_t)layout->size);
  uint8_t kind = (uint8_t) * (*from)++;
  if (kind == KEEP_OBJECT) {
    uint32_t number = keep_next(from);
    if (is_in_place) {
      int32_t line = keep_object_line(number);
      const char *start = keep_object_start(number);
      if (line < 0) loading.is_missing = true;
      else {
        keep_set_case(layout, place, line - keep.first_lines[index]);
        keep_read_case(index, line, place, &start);
      }
      return;
    }
    char *data = keep_object(number);
    if (data != NULL) {
      keep_count(data);
      address = (uintptr_t)data;
    }
  } else if (kind != KEEP_BLANK) {
    int32_t line = loading.lines[keep_next(from)];
    const char *end = *from;
    if (kind == KEEP_INLINE) {
      uint32_t length = keep_next(from);
      end = *from + length;
    }
    if (line < 0) loading.is_missing = true;
    else if (is_in_place) {
      keep_set_case(layout, place, line - keep.first_lines[index]);
      keep_read_case(index, line, place, from);
    } else if (kind == KEEP_PLAIN) address = (uintptr_t)(line - keep.first_lines[index]) * 2 + 1;
    else {
      char *data = keep_make(line, *from);
      keep_count(data);
      keep_wait(data, line, *from);
      address = (uintptr_t)data;
    }
    *from = end;
  }
  if (!is_in_place) memcpy(place, &address, sizeof address);
}

static void keep_fill(KeepWork work) {
  if (work.line == keep.text_line) return;
  if (work.line == keep.link_line) {
    uint32_t number = keep_next(&work.from);
    // The object itself has to come from somewhere else, and can still do so. So this waits for the end.
    if (number != 0) *(uint64_t *)(work.data + 8) = (uint64_t)number * 2 + 1;
  } else if (work.line >= keep.array_line) {
    const KeepArray *found = keep_array(work.line - keep.array_line);
    int64_t length = keep_next(&work.from);
    work.from += 4;
    char *elements = work.data + sizeof(Array);
    if (found->element < KEEP_TEXT) memcpy(elements, work.from, (size_t)(length * found->size));
    else
      for (int64_t i = 0; i < length; i++) keep_read_value(found->element, elements + i * found->size, &work.from);
  } else {
    int32_t index = keep_layout_of(work.line);
    keep_read_case(index, work.line, work.data, &work.from);
    if (keep_layout(index)->flags & KEEP_GUARDED) {
      const KeepCase *found = keep_case(keep_layout(index), 0);
      loading.locks = keep_room(loading.locks, (loading.lock_count + 1) * sizeof(Array *));
      memcpy(&loading.locks[loading.lock_count++], work.data + found->fields[0].offset, sizeof(Array *));
    }
  }
}

// Gives weak references their objects, which refer to the link too.
static void keep_join_links(void) {
  for (uint32_t i = 1; i <= loading.count; i++) {
    char *link = loading.made[i];
    if (link == NULL || keep_object_line(i) != keep.link_line) continue;
    uint64_t number = keep_long(link + 8) >> 1;
    char *target = number == 0 ? NULL : loading.made[number];
    memcpy(link + 8, &target, sizeof target);
    if (target == NULL) continue;
    int32_t line = keep_object_line((uint32_t)number), index = keep_layout_of(line);
    const KeepCase *found = keep_case(keep_layout(index), line - keep.first_lines[index]);
    memcpy(target + found->link, &link, sizeof link);
    keep_count(link);
  }
}

static void keep_read_global(int32_t global, const char *from) {
  keep_read_value(keep_global(global)[0], keep.globals[global], &from);
  while (loading.waiting_count > 0) keep_fill(loading.waiting[--loading.waiting_count]);
}

// Says which globals don't fit this program, and ends it before it has done anything.
static _Noreturn void keep_give_up(const int32_t *places, const char *starts) {
  FILE *notes = keep_open("notes", "wb");
  if (notes == NULL) keep_fail();
  for (int32_t i = 0; i < keep_global_count(); i++) {
    if (keep_global(i)[1] != KEEP_LOADED) continue;
    // What an earlier one has found already has to count for this one too.
    memset(loading.made, 0, ((size_t)loading.count + 1) * sizeof(char *));
    loading.is_missing = places[i] < 0;
    if (!loading.is_missing) keep_read_global(i, loading.bytes + keep_long(starts + 8 * places[i]));
    const char *name = keep.names[keep.global_line + i];
    if (loading.is_missing) fprintf(notes, "lost\t%.*s\n", (int)strcspn(name, "\t"), name);
  }
  if (fclose(notes) != 0) keep_fail();
  _exit(0);
}

static char *keep_line_end(char *from) {
  char *end = strchr(from, '\n');
  *end = 0;
  return end + 1;
}

void jez_keep_load(const int32_t *table, char *const *globals, const char *const *blanks, const char *names, void (*share)(void *)) {
  keep.folder = getenv("JEZ_REPL");
  if (keep.folder == NULL) return;
  keep.folder = strdup(keep.folder);
  identity_of = jez_keep_identity;
#ifdef _WIN32
  _putenv("JEZ_REPL=");
#else
  unsetenv("JEZ_REPL");
#endif
  keep.table = table;
  keep.globals = globals;
  keep.blanks = blanks;
  keep.first_lines = keep_room(NULL, ((size_t)table[0] + 1) * sizeof(int32_t));
  int32_t line = 0, global_count = keep_global_count();
  for (int32_t i = 0; i < table[0]; i++) {
    keep.first_lines[i] = line;
    line += keep_layout(i)->case_count;
  }
  keep.array_line = line;
  keep.text_line = line + table[1];
  keep.link_line = keep.text_line + 1;
  keep.global_line = keep.link_line + 1;
  int32_t line_count = keep.global_line + global_count;
  keep.names = keep_room(NULL, (size_t)line_count * sizeof(char *));
  char *all = strdup(names);
  for (int32_t i = 0; i < line_count; i++) {
    keep.names[i] = all;
    all = keep_line_end(all);
  }

  FILE *file = keep_open("values", "rb");
  if (file == NULL) return;
  size_t length = 0, room = 1 << 16, count;
  char *bytes = keep_room(NULL, room + 1);
  while ((count = fread(bytes + length, 1, room - length, file)) > 0) {
    length += count;
    if (length == room) bytes = keep_room(bytes, (room *= 2) + 1);
  }
  fclose(file);
  bytes[length] = 0;
  if (length < 40) keep_fail();
  hash_seed = keep_long(bytes);
  loading.shape_count = (uint32_t)keep_long(bytes + 8);
  uint32_t saved_count = (uint32_t)keep_long(bytes + 16);
  loading.count = (uint32_t)keep_long(bytes + 24);
  identities.last = (int64_t)keep_long(bytes + 32);
  loading.lines = keep_room(NULL, ((size_t)loading.shape_count + 1) * sizeof(int32_t));
  loading.made = calloc((size_t)loading.count + 1, sizeof(char *));
  if (loading.made == NULL) out_of_memory();
  char *at = bytes + 40;
  for (uint32_t i = 1; i <= loading.shape_count; i++) {
    char *name = at;
    at = keep_line_end(at);
    loading.lines[i] = -1;
    for (int32_t j = 0; j < keep.global_line && loading.lines[i] < 0; j++)
      if (strcmp(name, keep.names[j]) == 0) loading.lines[i] = j;
  }
  // Which of the saved globals each one is here, or -1.
  int32_t *places = keep_room(NULL, (size_t)global_count * sizeof(int32_t));
  for (int32_t i = 0; i < global_count; i++) places[i] = -1;
  for (uint32_t i = 0; i < saved_count; i++) {
    char *name = at;
    at = keep_line_end(at);
    for (int32_t j = 0; j < global_count; j++)
      if (strcmp(name, keep.names[keep.global_line + j]) == 0) places[j] = (int32_t)i;
  }
  const char *starts = at;
  loading.directory = starts + 8 * (size_t)saved_count;
  loading.bytes = loading.directory + KEEP_ENTRY * (size_t)loading.count;
  bool is_complete = true;
  for (int32_t i = 0; i < global_count; i++) {
    if (keep_global(i)[1] != KEEP_LOADED) continue;
    if (places[i] < 0) is_complete = false;
    else keep_read_global(i, loading.bytes + keep_long(starts + 8 * places[i]));
  }
  if (!is_complete || loading.is_missing) keep_give_up(places, starts);
  keep_join_links();
  for (uint32_t i = 1; i <= loading.count; i++) {
    int64_t identity = (int64_t)keep_long(loading.directory + KEEP_ENTRY * (i - 1) + 16);
    if (loading.made[i] != NULL && identity != 0) keep_set_identity(loading.made[i], identity);
  }
  for (size_t i = 0; i < loading.lock_count; i++) {
    memset(loading.locks[i] + 1, 0, sizeof(Lock));
    jez_lock_make(loading.locks[i]);
    if (share != NULL) share(loading.locks[i]);
  }
  free(loading.made);
  free(loading.lines);
  free(loading.waiting);
  free(loading.locks);
  free(places);
  free(bytes);
}
