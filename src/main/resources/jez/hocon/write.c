// Writes HOCON from the JSON that this program makes itself, and changes a text in place. The reader of that JSON is
// in 'write.c' for YAML.

static void hocon_write_key(YamlWriter *w) {
  yaml_read_text(w);
  w->at++;
  const YamlBuffer *text = &w->text;
  bool is_plain = text->size > 0 && !(text->size == 7 && memcmp(text->bytes, "include", 7) == 0);
  for (size_t i = 0; i < text->size && is_plain; i++) {
    char c = text->bytes[i];
    is_plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || yaml_is_digit(c) || c == '_' || c == '-';
  }
  if (is_plain) yaml_put(w->out, text->bytes, text->size);
  else yaml_put_quoted(w->out, text->bytes == NULL ? "" : text->bytes, (int32_t)text->size);
}

static bool hocon_has_lines(const YamlBuffer *text) {
  const char *end = text->size == 0 ? NULL : memchr(text->bytes, '\n', text->size);
  if (end == NULL || end == text->bytes + text->size - 1 || !yaml_is_printable(text, true)) return false;
  for (size_t i = 0; i + 2 < text->size; i++)
    if (text->bytes[i] == '"' && text->bytes[i + 1] == '"' && text->bytes[i + 2] == '"') return false;
  return true;
}

static void hocon_write_single(YamlWriter *w, bool is_flow) {
  char c = *w->at;
  if (c == '{' || c == '[') {
    yaml_put(w->out, w->at, 2);
    w->at += 2;
  } else if (c == '"') {
    yaml_read_text(w);
    if (!is_flow && hocon_has_lines(&w->text)) {
      yaml_put_text(w->out, "\"\"\"");
      yaml_put(w->out, w->text.bytes, w->text.size);
      yaml_put_text(w->out, "\"\"\"");
    } else yaml_put_quoted(w->out, w->text.bytes == NULL ? "" : w->text.bytes, (int32_t)w->text.size);
  } else {
    const char *from = w->at;
    while (strchr(",]}", *w->at) == NULL) w->at++;
    yaml_put(w->out, from, (size_t)(w->at - from));
  }
}

// Whether this is a short list of single values.
static bool hocon_is_short(const char *json) {
  if (*json != '[') return false;
  const char *at = json + 1;
  for (; *at != ']'; at++) {
    if (*at == '[' || *at == '{' || at - json > 70) return false;
    if (*at == '"')
      for (at++; *at != '"'; at++)
        if (*at == '\\') at++;
  }
  return at - json <= 70;
}

static void hocon_write_value(YamlWriter *w, int32_t column, bool is_flow, char separator);

static void hocon_put_separator(YamlBuffer *out, char separator, const char *json) {
  // An object with something in it doesn't need any.
  if (separator == ':') yaml_put_text(out, ": ");
  else yaml_put_text(out, *json == '{' && json[1] != '}' ? " " : " = ");
}

// The members of an object or a list, at 'column', without the brackets.
static void hocon_write_members(YamlWriter *w, int32_t column, bool is_flow, char separator) {
  bool is_object = *w->at == '{';
  do {
    w->at++;
    if (w->at[-1] == ',') {
      if (is_flow) yaml_put_text(w->out, ", ");
      else yaml_put_line(w, column);
    }
    if (is_object) {
      hocon_write_key(w);
      hocon_put_separator(w->out, separator, w->at);
    }
    hocon_write_value(w, column, is_flow, separator);
  } while (*w->at == ',');
  w->at++;
}

static void hocon_write_value(YamlWriter *w, int32_t column, bool is_flow, char separator) {
  char opening = *w->at;
  if (!yaml_has_parts(w->at)) {
    hocon_write_single(w, is_flow);
    return;
  }
  bool is_short = is_flow || hocon_is_short(w->at);
  yaml_put_char(w->out, opening);
  if (!is_short) yaml_put_line(w, column + 2);
  hocon_write_members(w, column + 2, is_short, separator);
  if (!is_short) yaml_put_line(w, column);
  yaml_put_char(w->out, opening == '{' ? '}' : ']');
}

// Changing a text

typedef struct HoconEdit {
  struct HoconEdit *next;
  int32_t from, to;
  const char *text;
  size_t length;
} HoconEdit;

typedef struct HoconTarget {
  struct HoconTarget *next;
  HoconNode *in;      // the object or the list
  HoconPlace *place;  // or NULL for an element of a list
  HoconNode *value;
  int32_t step;       // the first name of the path that 'in' has
  bool is_longer;     // it sets something inside of what the path means
  bool is_hidden;     // a later value takes its place
} HoconTarget;

typedef struct {
  YamlParser *p;
  Text *const *names;
  const int32_t *positions;
  int32_t count;
  HoconTarget *targets, *last;
  HoconNode *nearest;  // the last object with the longest part of the path
  int32_t nearest_step;
  HoconEdit *edits;
  YamlWriter writer;
  YamlBuffer made;
  char separator;
} HoconChange;

static void hocon_add_target(HoconChange *c, HoconTarget target) {
  HoconTarget *made = yaml_memory(c->p, sizeof *made);
  *made = target;
  if (c->last == NULL) c->targets = made;
  else c->last->next = made;
  c->last = made;
}

static int32_t hocon_names(const HoconPath *path) {
  int32_t count = 0;
  for (; path != NULL; path = path->parent) count++;
  return count;
}

// Finds all places that set what the path means.
static void hocon_seek(HoconChange *c, HoconNode *node, int32_t step) {
  if (node->kind == HOCON_JOINED) {
    for (int32_t i = 0; i < node->count; i++) hocon_seek(c, node->items[i], step);
    return;
  }
  if (node->kind == HOCON_LIST && c->positions[step] >= 0 && c->positions[step] < node->count) {
    HoconNode *item = node->items[c->positions[step]];
    if (step + 1 == c->count) hocon_add_target(c, (HoconTarget){.in = node, .value = item, .step = step});
    else hocon_seek(c, item, step + 1);
  }
  if (node->kind != HOCON_OBJECT || c->positions[step] >= 0) return;
  if (step >= c->nearest_step) {
    c->nearest = node;
    c->nearest_step = step;
  }
  for (HoconPlace *place = node->first_place; place != NULL; place = place->next) {
    int32_t size = hocon_names(place->path), i = size;
    bool is_same = true;
    for (const HoconPath *at = place->path; at != NULL && is_same; at = at->parent) {
      int32_t index = step + --i;
      if (index < c->count) is_same = c->positions[index] < 0 && c->names[index]->length == at->length && memcmp(c->names[index]->bytes, at->name, (size_t)at->length) == 0;
    }
    if (!is_same) continue;
    if (step + size >= c->count) hocon_add_target(c, (HoconTarget){.in = node, .place = place, .value = place->value, .step = step, .is_longer = step + size > c->count});
    else if (place->value->kind == HOCON_SCALAR || place->value->kind == HOCON_LIST) {
      // This hides all objects before it. A path can still lead into the list.
      for (HoconTarget *target = c->targets; target != NULL; target = target->next) target->is_hidden = true;
      c->nearest = node;
      c->nearest_step = step;
      hocon_seek(c, place->value, step + size);
    } else hocon_seek(c, place->value, step + size);
  }
}

// Replaces a part of the text with what is in 'made'. The edits are sorted, the last part first.
static void hocon_edit(HoconChange *c, int32_t from, int32_t to) {
  HoconEdit *edit = yaml_memory(c->p, sizeof *edit), **at = &c->edits;
  *edit = (HoconEdit){.from = from, .to = to, .text = yaml_kept(c->p, c->made.bytes == NULL ? "" : c->made.bytes, c->made.size), .length = c->made.size};
  c->made.size = 0;
  while (*at != NULL && (*at)->from > from) at = &(*at)->next;
  edit->next = *at;
  *at = edit;
}

static bool hocon_is_flow(const YamlParser *p, const HoconNode *node) { return node->has_braces && memchr(p->text + node->at, '\n', (size_t)(node->end - node->at)) == NULL; }

static void hocon_cut(HoconChange *c, int32_t from, int32_t to) {
  const YamlParser *p = c->p;
  int32_t after = to;
  while (after < p->end && yaml_is_blank(p->text[after])) after++;
  bool has_comma = yaml_byte(p, after) == ',';
  if (has_comma)
    for (after++; after < p->end && yaml_is_blank(p->text[after]);) after++;
  char next = yaml_byte(p, after);
  if (yaml_starts_line(p, from) && (after >= p->end || yaml_is_break(next) || next == '#' || (next == '/' && yaml_byte(p, after + 1) == '/'))) {
    from = yaml_line_start(p, from);
    to = yaml_line_end(p, after);
    if (yaml_byte(p, to) == '\r') to++;
    if (to < p->end) to++;
  } else if (has_comma) to = after;
  else {
    int32_t before = from;
    while (before > 0 && yaml_is_blank(p->text[before - 1])) before--;
    if (before > 0 && p->text[before - 1] == ',') from = before - 1;
  }
  hocon_edit(c, from, to);
}

static void hocon_put_rest(HoconChange *c, int32_t step) {
  for (int32_t i = step; i < c->count; i++) {
    if (c->positions[i] >= 0) yaml_fail(c->p, 0, "there is no such element");
    if (i > step) yaml_put_char(&c->made, '.');
    // The key goes through the writer, which knows when it needs quotes.
    YamlBuffer json = {0};
    yaml_put_quoted(&json, c->names[i]->bytes, c->names[i]->length);
    yaml_put_text(&json, ":");
    yaml_put_char(&json, 0);
    c->writer.at = json.bytes;
    hocon_write_key(&c->writer);
    free(json.bytes);
  }
}

// Writes 'a.b = value' at the end of the object that is nearest to the place.
static void hocon_insert(HoconChange *c, const char *json) {
  const YamlParser *p = c->p;
  HoconNode *object = c->nearest;
  if (object == NULL) yaml_fail(c->p, 0, "there is no object");
  bool is_flow = hocon_is_flow(p, object), is_empty = object->column < 0;
  int32_t at = object->has_braces ? object->end - 1 : p->end, column = object->column;
  bool is_fresh = !object->has_braces || yaml_starts_line(p, at);
  if (is_flow || !is_fresh) {
    while (at > 0 && yaml_is_blank(p->text[at - 1])) at--;
    if (!is_empty) yaml_put_text(&c->made, p->text[at - 1] == ',' ? " " : ", ");
    else yaml_put_char(&c->made, ' ');
  } else {
    if (column < 0) column = object->has_braces ? at - yaml_line_start(p, at) + 2 : 0;
    if (object->has_braces) at = yaml_line_start(p, at);
    else if (at > 0 && p->text[at - 1] != '\n') yaml_put_char(&c->made, '\n');
    yaml_put_spaces(&c->made, column);
  }
  hocon_put_rest(c, c->nearest_step);
  hocon_put_separator(&c->made, c->separator, json);
  c->writer.at = json;
  hocon_write_value(&c->writer, column < 0 ? 0 : column, is_flow, c->separator);
  if (is_flow && is_empty) yaml_put_char(&c->made, ' ');
  if (!is_flow && is_fresh) yaml_put_char(&c->made, '\n');
  hocon_edit(c, at, at);
}

static void hocon_replace(HoconChange *c, const HoconTarget *target, const char *json) {
  const YamlParser *p = c->p;
  const HoconPlace *place = target->place;
  bool is_flow = hocon_is_flow(p, target->in);
  int32_t line = yaml_line_start(p, place != NULL ? place->mark : target->value->at), column = 0;
  while (p->text[line + column] == ' ') column++;
  int32_t from = target->value->at;
  if (target->is_longer) {
    from = place->mark;
    hocon_put_rest(c, target->step);
    hocon_put_separator(&c->made, c->separator, json);
  } else if (place != NULL) {
    char sign = p->text[place->separator];
    if (sign == '+') {
      YamlBuffer made = c->made;
      c->made = (YamlBuffer){0};
      yaml_put_char(&c->made, '=');
      hocon_edit(c, place->separator, place->separator + 2);
      free(c->made.bytes);
      c->made = made;
    } else if (sign == '{' && *json != '{') {
      if (!yaml_is_space(p->text[from - 1])) yaml_put_char(&c->made, ' ');
      yaml_put_text(&c->made, c->separator == ':' ? ": " : "= ");
    }
  }
  c->writer.at = json;
  hocon_write_value(&c->writer, column, is_flow, c->separator);
  hocon_edit(c, from, target->value->end);
}
