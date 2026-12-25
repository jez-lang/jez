// Finds out what the values in a tree from 'parser.c' mean together, and writes them as JSON.
//
// Values are only looked at when something needs them, so '${a.b}' works inside of 'a'. A value that refers to its own
// key gets what is below it: 'path = ${path} "/bin"' adds to the value before it.

typedef struct {
  HoconNode **values;
  int32_t count;
} HoconStack;

typedef enum { HOCON_NOTHING, HOCON_ONE, HOCON_MANY, HOCON_LAYERS } HoconShapeKind;

// What a value is, without a look at what is in it.
struct HoconShape {
  HoconShapeKind kind;
  const HoconNode *scalar;
  // Elements of a list, or objects that count from left to right. Either 'left' and 'right' have them, or one node.
  HoconShape *left, *right;
  HoconNode *node;
  HoconStack *stacks;  // the elements that come from an object with the keys 0, 1, ...
  int32_t stack_count;
};

typedef struct {
  const char *name;
  const char *value;
} HoconVariable;

typedef struct {
  int32_t json, at;
  const HoconSource *source;
} HoconMark;

typedef struct {
  HoconParser *parser;
  HoconNode *root;
  const Array *names, *values;  // variables that the program gives
  bool has_environment, is_only_text;
  YamlBuffer out;
  HoconMark *places;
  size_t place_count, place_room;
  int64_t made, limit;  // how much the references have made
  int32_t depth;
  int64_t stamp;
} HoconResolver;

_Noreturn static void hocon_wrong(HoconResolver *r, const HoconNode *node, const char *format, ...) {
  char text[256];
  va_list arguments;
  va_start(arguments, format);
  vsnprintf(text, sizeof text, format, arguments);
  va_end(arguments);
  r->parser->source = node->source;
  yaml_fail(r->parser->p, node->at, "%s", text);
}

static HoconShape hocon_nothing = {HOCON_NOTHING, NULL, NULL, NULL, NULL, NULL, 0};
// The same, but only for now, because it is needed for itself.
static HoconShape hocon_not_yet = {HOCON_NOTHING, NULL, NULL, NULL, NULL, NULL, 0};

static HoconShape *hocon_shape(HoconResolver *r, HoconShapeKind kind) {
  HoconShape *shape = yaml_memory(r->parser->p, sizeof *shape);
  *shape = (HoconShape){.kind = kind};
  return shape;
}

static HoconShape *hocon_shape_of(HoconResolver *r, HoconStack stack, int32_t index);

// What several values of a key give together.
static HoconShape *hocon_together(HoconResolver *r, HoconStack stack) {
  HoconShape *result = NULL;
  for (int32_t i = stack.count; i-- > 0;) {
    HoconShape *shape = hocon_shape_of(r, stack, i);
    if (shape->kind == HOCON_NOTHING) continue;
    if (shape->kind != HOCON_LAYERS) return result == NULL ? shape : result;
    if (result == NULL) result = shape;
    else {
      HoconShape *both = hocon_shape(r, HOCON_LAYERS);
      both->left = shape;
      both->right = result;
      result = both;
    }
  }
  return result == NULL ? &hocon_nothing : result;
}

// The parts of a shape in order. Long chains lead to the left. An object that is there twice only counts the last time,
// where it hides itself.
static const HoconShape **hocon_parts(HoconResolver *r, const HoconShape *shape, int32_t *count) {
  int32_t room = 8, size = 0, waiting = 0, waiting_room = 8, found = 0;
  YamlParser *p = r->parser->p;
  const HoconShape **open = yaml_memory(p, (size_t)waiting_room * sizeof *open), **parts = yaml_memory(p, (size_t)room * sizeof *parts);
  open[waiting++] = shape;
  int64_t stamp = ++r->stamp;
  // From right to left, and turned around at the end.
  while (waiting > 0) {
    const HoconShape *next = open[--waiting];
    if (next->left != NULL) {
      if (waiting + 2 > waiting_room) {
        const HoconShape **longer = yaml_memory(p, (size_t)(waiting_room *= 2) * sizeof *longer);
        memcpy(longer, open, (size_t)waiting * sizeof *longer);
        open = longer;
      }
      open[waiting++] = next->left;
      open[waiting++] = next->right;
      continue;
    }
    if (shape->kind == HOCON_LAYERS) {
      if (next->node->stamp == stamp) continue;
      next->node->stamp = stamp;
    }
    if (size == room) {
      const HoconShape **longer = yaml_memory(p, (size_t)(room *= 2) * sizeof *longer);
      memcpy(longer, parts, (size_t)size * sizeof *longer);
      parts = longer;
    }
    parts[size++] = next;
    found++;
  }
  for (int32_t i = 0; i < size / 2; i++) {
    const HoconShape *part = parts[i];
    parts[i] = parts[size - 1 - i];
    parts[size - 1 - i] = part;
  }
  *count = found;
  return parts;
}

static HoconStack hocon_stack(HoconResolver *r, const HoconShape **layers, int32_t count, const char *name, int32_t length) {
  HoconStack stack = {NULL, 0};
  if (count == 1) {
    HoconField *field = hocon_find(layers[0]->node, name, length);
    return field == NULL ? stack : (HoconStack){field->values, field->count};
  }
  int32_t size = 0;
  for (int32_t i = 0; i < count; i++) {
    HoconField *field = hocon_find(layers[i]->node, name, length);
    if (field != NULL) size += field->count;
  }
  if (size == 0) return stack;
  stack.values = yaml_memory(r->parser->p, (size_t)size * sizeof *stack.values);
  for (int32_t i = 0; i < count; i++) {
    HoconField *field = hocon_find(layers[i]->node, name, length);
    if (field == NULL) continue;
    memcpy(stack.values + stack.count, field->values, (size_t)field->count * sizeof *stack.values);
    stack.count += field->count;
  }
  return stack;
}

// A reference sees only what is below the value that it is in.
static HoconStack hocon_below(HoconStack stack, bool *is_cycle) {
  for (int32_t i = 0; i < stack.count; i++) {
    const HoconNode *value = stack.values[i];
    if (value->is_around || (value->is_open && (value->kind == HOCON_REFERENCE || value->kind == HOCON_JOINED))) {
      stack.count = i;
      *is_cycle = true;
    }
  }
  return stack;
}

// The value of a key that a reference is in, if it has several pieces. 'a = ${a} [${a}]' means what is below twice.
static HoconNode *hocon_around(HoconNode *node) {
  HoconNode *at = node;
  while (at->holder != NULL && at->holder->kind != HOCON_OBJECT) at = at->holder;
  return at->kind == HOCON_JOINED ? at : NULL;
}

static HoconShape *hocon_look_up(HoconResolver *r, HoconNode *root, const HoconPath *path, int32_t skipped, bool *is_cycle) {
  int32_t depth = 0;
  for (const HoconPath *at = path; at != NULL; at = at->parent) depth++;
  const HoconPath **names = yaml_memory(r->parser->p, (size_t)depth * sizeof *names);
  int32_t index = depth;
  for (const HoconPath *at = path; at != NULL; at = at->parent) names[--index] = at;
  HoconStack stack = {&root, 1};
  for (int32_t i = skipped; i < depth; i++) {
    HoconShape *shape = hocon_together(r, hocon_below(stack, is_cycle));
    if (shape->kind != HOCON_LAYERS) return &hocon_nothing;
    int32_t count;
    const HoconShape **layers = hocon_parts(r, shape, &count);
    stack = hocon_stack(r, layers, count, names[i]->name, names[i]->length);
  }
  return hocon_together(r, hocon_below(stack, is_cycle));
}

static void hocon_put_path(YamlBuffer *out, const HoconPath *path, int32_t skipped) {
  int32_t depth = 0;
  for (const HoconPath *at = path; at != NULL; at = at->parent) depth++;
  for (int32_t i = skipped; i < depth; i++) {
    const HoconPath *at = path;
    for (int32_t j = depth - 1; j > i; j--) at = at->parent;
    if (i > skipped) yaml_put_char(out, '.');
    yaml_put(out, at->name, (size_t)at->length);
  }
  yaml_put_char(out, 0);
}

static HoconShape *hocon_text_shape(HoconResolver *r, const HoconNode *at, const char *text, size_t length) {
  if (length > INT32_MAX) hocon_wrong(r, at, "a text is too long");
  HoconNode *node = yaml_memory(r->parser->p, sizeof *node);
  *node = (HoconNode){.kind = HOCON_SCALAR, .type = '"', .source = at->source, .at = at->at, .text = yaml_kept(r->parser->p, text, length), .length = (int32_t)length};
  HoconShape *shape = hocon_shape(r, HOCON_ONE);
  shape->scalar = node;
  return shape;
}

// Whether a reference would put something into itself.
static bool hocon_is_inside(HoconResolver *r, const HoconNode *node, const HoconShape *shape) {
  if (shape->kind != HOCON_LAYERS && shape->kind != HOCON_MANY) return false;
  int32_t count;
  const HoconShape **parts = hocon_parts(r, shape, &count);
  int64_t stamp = ++r->stamp;
  for (int32_t i = 0; i < count; i++)
    if (parts[i]->node != NULL) parts[i]->node->stamp = stamp;
  for (const HoconNode *at = node->holder; at != NULL; at = at->holder)
    if (at->stamp == stamp) return true;
  return false;
}

static HoconShape *hocon_refer(HoconResolver *r, HoconNode *node) {
  bool is_cycle = false;
  HoconShape *shape = &hocon_nothing;
  HoconNode *around = hocon_around(node);
  bool was_around = around != NULL && around->is_around;
  if (around != NULL) around->is_around = true;
  if (node->local != NULL) shape = hocon_look_up(r, node->local, node->path, 0, &is_cycle);
  if (shape->kind == HOCON_NOTHING) shape = hocon_look_up(r, r->root, node->path, 0, &is_cycle);
  if (shape->kind == HOCON_NOTHING && node->skipped > 0) shape = hocon_look_up(r, r->root, node->path, node->skipped, &is_cycle);
  if (around != NULL) around->is_around = was_around;
  if (shape->kind != HOCON_NOTHING && !hocon_is_inside(r, node, shape)) return shape;
  if (shape->kind != HOCON_NOTHING) is_cycle = true;
  YamlBuffer *name = &r->parser->p->buffer;
  name->size = 0;
  hocon_put_path(name, node->path, node->skipped);
  Text *const *names = (Text *const *)(r->names + 1), *const *values = (Text *const *)(r->values + 1);
  for (int32_t i = 0; i < r->names->length; i++)
    if ((size_t)names[i]->length + 1 == name->size && memcmp(names[i]->bytes, name->bytes, name->size - 1) == 0) return hocon_text_shape(r, node, values[i]->bytes, (size_t)values[i]->length);
  const char *value = r->has_environment ? getenv(name->bytes) : NULL;
  if (value != NULL) {
    if (!is_utf8((const unsigned char *)value, (int32_t)strlen(value))) hocon_wrong(r, node, "the variable '%.150s' is not a text in UTF-8", name->bytes);
    return hocon_text_shape(r, node, value, strlen(value));
  }
  if (!node->is_optional && !r->is_only_text) hocon_wrong(r, node, is_cycle ? "'%.150s' refers to itself" : "there is no value for '${%.150s}'", name->bytes);
  return is_cycle ? &hocon_not_yet : &hocon_nothing;
}

static void hocon_count(HoconResolver *r, const HoconNode *node, int64_t bytes) {
  if ((r->made += bytes) > r->limit) hocon_wrong(r, node, "the references of this text make more than %lld bytes", (long long)r->limit);
}

// The number of a key such as '12', or -1.
static int32_t hocon_index(const HoconField *field) {
  int32_t value = 0;
  if (field->length == 0 || field->length > 9) return -1;
  for (int32_t i = 0; i < field->length; i++) {
    if (!yaml_is_digit(field->name[i])) return -1;
    value = value * 10 + field->name[i] - '0';
  }
  return value;
}

typedef struct {
  const HoconField *field;
  int32_t index, order;
} HoconKey;

static int hocon_compare_keys(const void *a, const void *b) {
  const HoconKey *x = a, *y = b;
  return x->index != y->index ? (x->index < y->index ? -1 : 1) : x->order < y->order ? -1 : 1;
}

// All keys of several objects, each once. Keys that are all numbers are sorted.
static HoconKey *hocon_keys(HoconResolver *r, const HoconShape **layers, int32_t count, int32_t *size) {
  size_t room = 1;
  for (int32_t i = 0; i < count; i++) room += (size_t)layers[i]->node->count;
  HoconKey *keys = yaml_memory(r->parser->p, room * sizeof *keys);
  int32_t used = 0;
  bool has_names = false;
  for (int32_t i = 0; i < count; i++) {
    const HoconNode *object = layers[i]->node;
    for (int32_t j = 0; j < object->count; j++) {
      const HoconField *field = &object->fields[j];
      bool is_new = true;
      for (int32_t k = 0; k < i && is_new; k++) is_new = hocon_find(layers[k]->node, field->name, field->length) == NULL;
      if (!is_new) continue;
      keys[used] = (HoconKey){field, hocon_index(field), used};
      if (keys[used].index < 0) has_names = true;
      used++;
    }
  }
  if (!has_names && used > 1) qsort(keys, (size_t)used, sizeof *keys, hocon_compare_keys);
  *size = has_names ? -used : used;
  return keys;
}

// An object with the keys 0, 1, ... as a list, or NULL.
static HoconShape *hocon_as_list(HoconResolver *r, const HoconShape *shape) {
  int32_t count, size;
  const HoconShape **layers = hocon_parts(r, shape, &count);
  HoconKey *keys = hocon_keys(r, layers, count, &size);
  if (size <= 0) return NULL;
  HoconShape *list = hocon_shape(r, HOCON_MANY);
  list->stacks = yaml_memory(r->parser->p, (size_t)size * sizeof *list->stacks);
  list->stack_count = size;
  for (int32_t i = 0; i < size; i++) list->stacks[i] = hocon_stack(r, layers, count, keys[i].field->name, keys[i].field->length);
  return list;
}

static const char *hocon_name_of(const HoconShape *shape) {
  if (shape->kind == HOCON_LAYERS) return "an object";
  if (shape->kind == HOCON_MANY) return "a list";
  return shape->scalar->type == '0' ? "null" : shape->scalar->type == '1' ? "a number" : "a text";
}

static HoconShape *hocon_join(HoconResolver *r, HoconNode *node, HoconStack stack, int32_t index) {
  HoconShape **shapes = yaml_memory(r->parser->p, (size_t)node->count * sizeof *shapes), *result = NULL;
  int32_t used = 0, words = 0;
  bool has_parts = false, has_list = false;
  for (int32_t i = 0; i < node->count; i++) {
    HoconNode *piece = node->items[i];
    HoconShape *shape = piece->kind == HOCON_BELOW ? hocon_together(r, (HoconStack){stack.values, index}) : hocon_shape_of(r, (HoconStack){node->items, node->count}, i);
    if (shape->kind == HOCON_NOTHING) continue;
    shapes[used++] = shape;
    if (shape->kind == HOCON_MANY) has_list = true;
    if (shape->kind != HOCON_ONE) has_parts = true;
    else if (shape->scalar->type != ' ') words++;
  }
  if (used == 0) return &hocon_nothing;
  if (!has_parts) {
    if (used == 1 && words == 1) return shapes[0];
    YamlBuffer *buffer = &r->parser->p->buffer;
    buffer->size = 0;
    for (int32_t i = 0; i < used; i++) {
      hocon_count(r, node, shapes[i]->scalar->length);
      yaml_put(buffer, shapes[i]->scalar->text, (size_t)shapes[i]->scalar->length);
    }
    return hocon_text_shape(r, node, buffer->bytes == NULL ? "" : buffer->bytes, buffer->size);
  }
  for (int32_t i = 0; i < used; i++) {
    HoconShape *shape = shapes[i];
    if (shape->kind == HOCON_ONE && shape->scalar->type == ' ') continue;
    HoconShape *list = has_list && shape->kind == HOCON_LAYERS ? hocon_as_list(r, shape) : shape;
    if (list == NULL || shape->kind == HOCON_ONE) {
      const HoconShape *other = shapes[0];
      for (int32_t j = 0; other == shape || other->kind == HOCON_ONE; j++) other = shapes[j];
      hocon_wrong(r, node, "%s and %s can't stand next to each other", hocon_name_of(other), hocon_name_of(shape));
    }
    if (result == NULL) result = list;
    else {
      HoconShape *both = hocon_shape(r, list->kind);
      both->left = result;
      both->right = list;
      result = both;
    }
  }
  return result;
}

// What one of the values of a key is.
static HoconShape *hocon_shape_of(HoconResolver *r, HoconStack stack, int32_t index) {
  HoconNode *node = stack.values[index];
  if (node->shape != NULL) return node->shape;
  HoconShape *shape;
  if (node->kind == HOCON_REFERENCE || node->kind == HOCON_JOINED) {
    if (node->is_open) hocon_wrong(r, node, "this refers to itself");
    if (++r->depth > 1000) hocon_wrong(r, node, "more than 1000 references lead to each other");
    node->is_open = true;
    shape = node->kind == HOCON_REFERENCE ? hocon_refer(r, node) : hocon_join(r, node, stack, index);
    node->is_open = false;
    r->depth--;
  } else {
    shape = hocon_shape(r, node->kind == HOCON_SCALAR ? HOCON_ONE : node->kind == HOCON_LIST ? HOCON_MANY : HOCON_LAYERS);
    shape->node = node;
    shape->scalar = node;
  }
  if (shape != &hocon_not_yet) node->shape = shape;
  return shape;
}

// The result as JSON

static void hocon_mark(HoconResolver *r, const HoconNode *node) {
  if (r->place_count == r->place_room) {
    r->place_room = r->place_room * 2 + 64;
    HoconMark *made = realloc(r->places, r->place_room * sizeof *made);
    if (made == NULL) out_of_memory();
    r->places = made;
  }
  r->places[r->place_count++] = (HoconMark){(int32_t)r->out.size, node->at, node->source};
}

static void hocon_write_scalar(HoconResolver *r, const HoconNode *node) {
  YamlBuffer *out = &r->out;
  switch (node->type) {
    case 't': yaml_put_text(out, "true"); break;
    case 'f': yaml_put_text(out, "false"); break;
    case '0': yaml_put_text(out, "null"); break;
    case '1':
      // The zeros of '007' stay, because a text can be wanted here. The reader knows about them.
      if (hocon_type_of(node->text, node->length) == YAML_WHOLE && node->text[0] != '-') yaml_put(out, node->text, (size_t)node->length);
      else yaml_put_number(out, node->text, node->length, false);
      break;
    default: yaml_put_quoted(out, node->text, node->length);
  }
}

static void hocon_write(HoconResolver *r, const HoconShape *shape, const HoconNode *at);

// Returns whether there is a value.
static bool hocon_write_stack(HoconResolver *r, HoconStack stack, bool has_comma, const HoconField *key) {
  const HoconShape *shape = hocon_together(r, stack);
  if (shape->kind == HOCON_NOTHING) return false;
  // Several references can also lead back to a value that contains them. Without one of them there is an end.
  for (int32_t i = stack.count; i-- > 0 && shape->kind != HOCON_ONE;) {
    HoconNode *value = stack.values[i];
    if (!value->is_written) continue;
    if (value->kind != HOCON_REFERENCE || !value->is_optional) hocon_wrong(r, value, "a reference in this value leads back to it");
    stack.values = memcpy(yaml_memory(r->parser->p, (size_t)stack.count * sizeof *stack.values), stack.values, (size_t)stack.count * sizeof *stack.values);
    memmove(stack.values + i, stack.values + i + 1, (size_t)(--stack.count - i) * sizeof *stack.values);
    if (stack.count == 0) return false;
    shape = hocon_together(r, stack);
    if (shape->kind == HOCON_NOTHING) return false;
  }
  const HoconNode *at = stack.values[stack.count - 1];
  size_t start = r->out.size;
  if (has_comma) yaml_put_char(&r->out, ',');
  if (key != NULL) {
    hocon_mark(r, at);
    yaml_put_quoted(&r->out, key->name, key->length);
    yaml_put_char(&r->out, ':');
  }
  for (int32_t i = 0; i < stack.count; i++) stack.values[i]->is_written = stack.values[i]->kind == HOCON_REFERENCE || stack.values[i]->kind == HOCON_JOINED;
  hocon_write(r, shape, at);
  for (int32_t i = 0; i < stack.count; i++) stack.values[i]->is_written = false;
  if (at->kind == HOCON_REFERENCE || at->kind == HOCON_JOINED) hocon_count(r, at, (int64_t)(r->out.size - start));
  if (r->out.size > INT32_MAX - 64) hocon_wrong(r, at, "the values of this text are too large together");
  return true;
}

static void hocon_write(HoconResolver *r, const HoconShape *shape, const HoconNode *at) {
  hocon_mark(r, at);
  if (shape->kind == HOCON_ONE) {
    hocon_write_scalar(r, shape->scalar);
    return;
  }
  r->parser->source = at->source;
  yaml_enter(r->parser->p, at->at);
  int32_t count;
  const HoconShape **parts = hocon_parts(r, shape, &count);
  bool has_comma = false;
  if (shape->kind == HOCON_MANY) {
    yaml_put_char(&r->out, '[');
    for (int32_t i = 0; i < count; i++) {
      for (int32_t j = 0; j < parts[i]->stack_count; j++) has_comma = hocon_write_stack(r, parts[i]->stacks[j], has_comma, NULL) || has_comma;
      if (parts[i]->node == NULL) continue;
      for (int32_t j = 0; j < parts[i]->node->count; j++) has_comma = hocon_write_stack(r, (HoconStack){parts[i]->node->items + j, 1}, has_comma, NULL) || has_comma;
    }
    yaml_put_char(&r->out, ']');
  } else {
    int32_t size;
    HoconKey *keys = hocon_keys(r, parts, count, &size);
    if (size < 0) size = -size;
    yaml_put_char(&r->out, '{');
    for (int32_t i = 0; i < size; i++) has_comma = hocon_write_stack(r, hocon_stack(r, parts, count, keys[i].field->name, keys[i].field->length), has_comma, keys[i].field) || has_comma;
    yaml_put_char(&r->out, '}');
  }
  r->parser->p->depth--;
}
