// Writes YAML from the JSON that this program makes itself, and changes a text in place.

typedef struct {
  const char *at;    // in the JSON
  YamlBuffer *out;
  YamlBuffer text;   // the text or key that was read last
  int32_t step, list_step;  // how far a map and a list stand to the right of the key before them
} YamlWriter;

static void yaml_put_spaces(YamlBuffer *out, int32_t count) {
  for (; count > 0; count--) yaml_put_char(out, ' ');
}

static void yaml_put_line(YamlWriter *w, int32_t column) {
  yaml_put_char(w->out, '\n');
  yaml_put_spaces(w->out, column);
}

// Reads a text in quotes. A half of a pair can't be there.
static void yaml_read_text(YamlWriter *w) {
  w->text.size = 0;
  const char *at = w->at + 1;
  while (*at != '"') {
    const char *from = at;
    while (*at != '"' && *at != '\\') at++;
    yaml_put(&w->text, from, (size_t)(at - from));
    if (*at == '"') break;
    char c = at[1];
    at += 2;
    if (c == 'u') {
      uint32_t code = 0;
      for (int i = 0; i < 4; i++) code = code * 16 + (uint32_t)yaml_hex(*at++);
      yaml_put_code(&w->text, code);
    } else yaml_put_char(&w->text, c == 'b' ? '\b' : c == 'f' ? '\f' : c == 'n' ? '\n' : c == 'r' ? '\r' : c == 't' ? '\t' : c);
  }
  w->at = at + 1;
}

// Whether all characters can stand in a text without an escape. Line breaks count if they are allowed.
static bool yaml_is_printable(const YamlBuffer *text, bool has_lines) {
  const unsigned char *b = (const unsigned char *)text->bytes;
  for (size_t i = 0; i < text->size; i++) {
    unsigned char c = b[i];
    if (c < ' ' ? !(has_lines && (c == '\n' || c == '\t')) : c == 0x7F) return false;
    if (c == 0xC2 && b[i + 1] < 0xA0) return false;
    if (c == 0xE2 && b[i + 1] == 0x80 && (b[i + 2] == 0xA8 || b[i + 2] == 0xA9)) return false;
    if (c == 0xEF && ((b[i + 1] == 0xBF && b[i + 2] >= 0xBE) || (b[i + 1] == 0xBB && b[i + 2] == 0xBF))) return false;
  }
  return true;
}

// Whether a text can stand without quotes, also for programs that still read YAML 1.1.
static bool yaml_can_be_plain(const YamlBuffer *text, bool is_flow) {
  const char *b = text->bytes;
  size_t size = text->size;
  if (size == 0 || size > INT32_MAX || !yaml_is_printable(text, false)) return false;
  char c = b[0], next = size > 1 ? b[1] : ' ';
  if (c == ' ' || b[size - 1] == ' ' || b[size - 1] == ':' || strchr(",[]{}#&*!|>'\"%@`=:", c) != NULL) return false;
  if ((c == '-' || c == '?') && (next == ' ' || (is_flow && yaml_is_bracket(next)))) return false;
  if (size >= 3 && (memcmp(b, "---", 3) == 0 || memcmp(b, "...", 3) == 0)) return false;
  bool is_number = true, has_sign = false;
  for (size_t i = 0; i < size; i++) {
    if ((b[i] == ':' && b[i + 1] == ' ') || (b[i] == '#' && b[i - 1] == ' ')) return false;
    if (is_flow && (yaml_is_bracket(b[i]) || b[i] == ':')) return false;
    if (b[i] == '_' || b[i] == ':' || b[i] == ',') has_sign = true;
    else if (!yaml_is_digit(b[i]) && b[i] != '.' && b[i] != '+' && b[i] != '-') is_number = false;
  }
  int32_t length = (int32_t)size;
  if ((is_number && has_sign) || (c == '0' && ((next | 32) == 'b' || (next | 32) == 'x'))) return false;
  if (length <= 3 && yaml_is_one_of(b, length, "y Y yes Yes YES n N no No NO on On ON off Off OFF <<")) return false;
  return yaml_type_of(b, length) == YAML_TEXT;
}

static void yaml_put_escaped(YamlWriter *w) {
  YamlBuffer *text = &w->text;
  if (yaml_is_printable(text, true)) {
    yaml_put_quoted(w->out, text->bytes == NULL ? "" : text->bytes, (int32_t)text->size);
    return;
  }
  yaml_put_char(w->out, '"');
  for (size_t i = 0; i < text->size;) {
    unsigned char c = (unsigned char)text->bytes[i];
    size_t length = c < 0x80 ? 1 : c < 0xE0 ? 2 : c < 0xF0 ? 3 : 4;
    YamlBuffer one = {text->bytes + i, length, length};
    if (c < ' ' || c == '"' || c == '\\') yaml_put_escape(w->out, c);
    else if (yaml_is_printable(&one, false)) yaml_put(w->out, one.bytes, length);
    else {
      uint32_t code = length == 1 ? c : length == 2 ? c & 0x1F : c & 0x0F;
      for (size_t j = 1; j < length; j++) code = code << 6 | ((unsigned char)one.bytes[j] & 0x3F);
      char escape[8];
      yaml_put(w->out, escape, (size_t)snprintf(escape, sizeof escape, "\\u%04x", code));
    }
    i += length;
  }
  yaml_put_char(w->out, '"');
}

static void yaml_write_key(YamlWriter *w, bool is_flow) {
  yaml_read_text(w);
  if (yaml_can_be_plain(&w->text, is_flow)) yaml_put(w->out, w->text.bytes, w->text.size);
  else yaml_put_escaped(w);
  yaml_put_char(w->out, ':');
  w->at++;
}

// A text, a number or an empty list or map. Lines of a text stand at 'column', or in one line if that is -1.
static void yaml_write_single(YamlWriter *w, int32_t column, bool is_flow) {
  char c = *w->at;
  if (c == '{' || c == '[') {
    yaml_put(w->out, w->at, 2);
    w->at += 2;
  } else if (c == '"') {
    yaml_read_text(w);
    const YamlBuffer *text = &w->text;
    if (yaml_can_be_plain(text, is_flow)) yaml_put(w->out, text->bytes, text->size);
    else if (column >= 0 && text->size > 0 && memchr(text->bytes, '\n', text->size) != NULL && !yaml_is_space(text->bytes[0]) && yaml_is_printable(text, true)) {
      size_t size = text->size;
      yaml_put_char(w->out, '|');
      if (text->bytes[size - 1] != '\n') yaml_put_char(w->out, '-');
      else if (text->bytes[--size - 1] == '\n') yaml_put_char(w->out, '+');
      for (size_t from = 0; from <= size;) {
        const char *line = text->bytes + from, *end = memchr(line, '\n', size - from);
        size_t length = end == NULL ? size - from : (size_t)(end - line);
        yaml_put_line(w, length == 0 ? 0 : column);
        yaml_put(w->out, line, length);
        from += length + 1;
      }
    } else yaml_put_escaped(w);
  } else {
    const char *from = w->at;
    while (strchr(",]}", *w->at) == NULL) w->at++;  // also stops at the 0 at the end
    if (*from == 'N') yaml_put_text(w->out, ".nan");
    else if (*from == 'I') yaml_put_text(w->out, ".inf");
    else if (*from == '-' && from[1] == 'I') yaml_put_text(w->out, "-.inf");
    else {
      // Programs that read YAML 1.1 need the '.0' and the '+' in '1.0E+30'.
      const char *power = from;
      while (power < w->at && (*power | 32) != 'e') power++;
      if (*from == 't' || *from == 'f') power = w->at;
      if (power < w->at) {
        yaml_put(w->out, from, (size_t)(power - from));
        if (memchr(from, '.', (size_t)(power - from)) == NULL) yaml_put_text(w->out, ".0");
        yaml_put_char(w->out, *power);
        if (yaml_is_digit(power[1])) yaml_put_char(w->out, '+');
        from = power + 1;
      }
      yaml_put(w->out, from, (size_t)(w->at - from));
    }
  }
}

static bool yaml_has_parts(const char *json) { return (*json == '{' && json[1] != '}') || (*json == '[' && json[1] != ']'); }

// A map or a list that starts here, at 'column'.
static void yaml_write_parts(YamlWriter *w, int32_t column) {
  bool is_map = *w->at == '{';
  do {
    w->at++;
    if (w->at[-1] == ',') yaml_put_line(w, column);
    if (is_map) yaml_write_key(w, false);
    else yaml_put_char(w->out, '-');
    if (yaml_has_parts(w->at)) {
      int32_t inside = column + (is_map ? *w->at == '{' ? w->step : w->list_step : 2);
      if (is_map) yaml_put_line(w, inside);
      else yaml_put_char(w->out, ' ');
      yaml_write_parts(w, inside);
    } else {
      yaml_put_char(w->out, ' ');
      yaml_write_single(w, column + 2, false);
    }
  } while (*w->at == ',');
  w->at++;
}

// In one line, with brackets.
static void yaml_write_flow(YamlWriter *w) {
  if (!yaml_has_parts(w->at)) {
    yaml_write_single(w, -1, true);
    return;
  }
  char opening = *w->at;
  yaml_put_char(w->out, opening);
  do {
    w->at++;
    if (w->at[-1] == ',') yaml_put_text(w->out, ", ");
    if (opening == '{') {
      yaml_write_key(w, true);
      yaml_put_char(w->out, ' ');
    }
    yaml_write_flow(w);
  } while (*w->at == ',');
  yaml_put_char(w->out, *w->at++);
}

static void yaml_write(YamlWriter *w) {
  if (yaml_has_parts(w->at)) yaml_write_parts(w, 0);
  else yaml_write_single(w, 2, false);
}

// Changing a text

typedef struct {
  YamlParser *parser;
  YamlWriter writer;
  YamlBuffer made;
  YamlNode *node, *key, *parent, *above;  // what the path leads to, what it is in, and what that is in
  bool is_flow;                           // whether 'parent' is in brackets
  int32_t from, to;                       // what 'made' stands in place of
} YamlEdit;

static int32_t yaml_line_end(const YamlParser *p, int32_t at) {
  while (at < p->end && !yaml_is_break(p->text[at])) at++;
  return at;
}

static int32_t yaml_line_start(const YamlParser *p, int32_t at) {
  while (at > 0 && !yaml_is_break(p->text[at - 1])) at--;
  return at;
}

// Whether a text with several lines can end here. Not if there is a comment, or if the empty lines behind it have
// spaces, which would belong to the text.
static bool yaml_can_have_lines(const YamlParser *p, int32_t at) {
  while (at < p->end && yaml_is_blank(p->text[at])) at++;
  if (at < p->end && !yaml_is_break(p->text[at])) return false;
  while (at < p->end) {
    int32_t line = at;
    while (at < p->end && yaml_is_blank(p->text[at])) at++;
    if (at > line && (at >= p->end || yaml_is_break(p->text[at]))) return false;
    if (at >= p->end || !yaml_is_break(p->text[at])) return true;
    at++;
  }
  return true;
}

static bool yaml_starts_line(const YamlParser *p, int32_t at) {
  int32_t from = yaml_line_start(p, at);
  while (from < at && yaml_is_blank(p->text[from])) from++;
  return from == at;
}

// How far maps and lists stand to the right in this text.
static void yaml_find_steps(const YamlNode *node, YamlWriter *w) {
  if (node->kind != YAML_MAP && node->kind != YAML_LIST) return;
  if (node->style == 0)
    for (const YamlNode *item = node->first; item != NULL; item = item->next) {
      bool is_value = node->kind == YAML_MAP && (item = item->next) != NULL;
      if (is_value && item->style == 0 && item->first != NULL) {
        int32_t *step = item->kind == YAML_MAP ? &w->step : &w->list_step;
        if (*step < 0) *step = item->column - node->column;
      }
      if (w->step < 0 || w->list_step < 0) yaml_find_steps(item, w);
    }
}

// Puts 'json' in place of what the path leads to.
static void yaml_edit_set(YamlEdit *e, const char *json) {
  YamlParser *p = e->parser;
  YamlWriter *w = &e->writer;
  YamlNode *node = e->node, *parent = e->parent;
  w->at = json;
  bool has_parts = yaml_has_parts(json);
  // An anchor stays, because other places need it.
  const char *anchor = node->anchor;
  if (e->is_flow) {
    e->from = node->after > 0 ? node->after : e->key != NULL ? e->key->end : node->start;
    e->to = node->end > e->from ? node->end : e->from;
    if (node->after == 0 && e->key != NULL) yaml_put_char(&e->made, ':');
    if (e->key != NULL) yaml_put_char(&e->made, ' ');
    if (anchor != NULL) {
      yaml_put(&e->made, anchor - 1, (size_t)node->anchor_length + 1);
      yaml_put_char(&e->made, ' ');
    }
    yaml_write_flow(w);
    return;
  }
  int32_t line_end;
  const char *rest = "";  // a comment in the line of the key
  int32_t rest_length = 0;
  if (parent == NULL) {
    e->from = node->start;
    e->to = yaml_line_end(p, node->end);
    for (int32_t at = node->end; at < e->to; at++)
      if (p->text[at] == '#') e->to = node->end;
    bool has_comment = e->to < yaml_line_end(p, e->to);
    if (has_comment && has_parts) {
      // It goes before the list or the map, whose last line can be one of a text.
      int32_t at = e->to;
      e->to = yaml_line_end(p, at);
      while (yaml_is_blank(p->text[at])) at++;
      yaml_put(&e->made, p->text + at, (size_t)(e->to - at));
      yaml_put_char(&e->made, '\n');
    }
    if (node->start == node->end && !yaml_starts_line(p, node->start)) yaml_put_char(&e->made, node->start > 0 && yaml_is_blank(p->text[node->start - 1]) ? '\n' : ' ');
    if (anchor != NULL) {
      yaml_put(&e->made, anchor - 1, (size_t)node->anchor_length + 1);
      yaml_put_char(&e->made, has_parts ? '\n' : ' ');
    } else if (has_parts && !yaml_starts_line(p, node->start)) yaml_put_char(&e->made, '\n');
    else if (has_parts) e->from = yaml_line_start(p, node->start);
    if (has_parts) yaml_write_parts(w, 0);
    else yaml_write_single(w, yaml_can_have_lines(p, e->to) ? 2 : -1, false);
    return;
  }
  e->from = node->after;
  if (e->from == 0) yaml_fail(p, 0, "it is a key without a ':'");
  e->to = node->end > e->from ? node->end : e->from;
  line_end = yaml_line_end(p, e->from);
  if (node->content > line_end) {
    rest = p->text + e->from;
    rest_length = line_end - e->from;
  } else if (has_parts && e->to <= yaml_line_end(p, e->from)) {
    rest = p->text + e->to;
    rest_length = line_end - e->to;
    e->to = line_end;
  } else if (has_parts) {
    // A text with several lines, or something in brackets.
    line_end = yaml_line_end(p, e->to);
    rest = p->text + e->to;
    rest_length = line_end - e->to;
    e->to = line_end;
  }
  while (rest_length > 0 && yaml_is_blank(rest[0])) rest++, rest_length--;
  while (rest_length > 0 && yaml_is_blank(rest[rest_length - 1])) rest_length--;
  // Only a comment is kept. An anchor in this line is written again below.
  const char *comment = rest_length > 0 ? memchr(rest, '#', (size_t)rest_length) : NULL;
  if (comment != NULL) rest_length -= (int32_t)(comment - rest);
  else rest_length = 0;
  if (anchor != NULL) {
    yaml_put_char(&e->made, ' ');
    yaml_put(&e->made, anchor - 1, (size_t)node->anchor_length + 1);
  }
  if (!has_parts) {
    yaml_put_char(&e->made, ' ');
    yaml_write_single(w, rest_length > 0 || !yaml_can_have_lines(p, e->to) ? -1 : parent->column + 2, false);
  }
  if (!has_parts && rest_length == 0) {
    // Spaces at the end of the line would belong to a text with several.
    int32_t at = e->to;
    while (at < p->end && yaml_is_blank(p->text[at])) at++;
    if (at >= p->end || yaml_is_break(p->text[at])) e->to = at;
  }
  if (rest_length > 0) {
    yaml_put_char(&e->made, ' ');
    yaml_put(&e->made, comment, (size_t)rest_length);
  }
  if (has_parts) {
    int32_t column = parent->column + (parent->kind == YAML_LIST ? 2 : *json == '{' ? w->step : w->list_step);
    if (parent->kind == YAML_LIST && anchor == NULL && rest_length == 0) yaml_put_char(&e->made, ' ');
    else yaml_put_line(w, column);
    yaml_write_parts(w, column);
  }
}

// The JSON of a list or a map with one element.
static void yaml_edit_only(YamlEdit *e, const YamlBuffer *name, const char *json) {
  YamlBuffer one = {0};
  if (name != NULL) {
    yaml_put_char(&one, '{');
    yaml_put_quoted(&one, name->bytes == NULL ? "" : name->bytes, (int32_t)name->size);
    yaml_put_char(&one, ':');
  } else yaml_put_char(&one, '[');
  yaml_put_text(&one, json);
  yaml_put_char(&one, name != NULL ? '}' : ']');
  yaml_put_char(&one, 0);
  yaml_edit_set(e, one.bytes);
  free(one.bytes);
}

// Writes one entry of a map or a list that starts at 'column'.
static void yaml_edit_entry(YamlEdit *e, const YamlBuffer *name, const char *json, int32_t column, bool is_flow) {
  YamlBuffer one = {0};
  yaml_put_char(&one, name != NULL ? '{' : '[');
  if (name != NULL) {
    yaml_put_quoted(&one, name->bytes == NULL ? "" : name->bytes, (int32_t)name->size);
    yaml_put_char(&one, ':');
  }
  yaml_put_text(&one, json);
  yaml_put_char(&one, name != NULL ? '}' : ']');
  yaml_put_char(&one, 0);
  YamlWriter *w = &e->writer;
  w->at = one.bytes;
  if (!is_flow) yaml_write_parts(w, column);
  else {
    w->at++;
    if (name != NULL) {
      yaml_write_key(w, true);
      yaml_put_char(w->out, ' ');
    }
    yaml_write_flow(w);
  }
  free(one.bytes);
}

static int32_t yaml_entry_end(const YamlNode *key, const YamlNode *value) {
  int32_t end = key->end;
  if (value != NULL && value->end > end) end = value->end;
  if (value != NULL && value->after > end) end = value->after;
  return end;
}

// Adds an entry behind the last one of 'e->node'.
static void yaml_edit_add(YamlEdit *e, const YamlBuffer *name, const char *json) {
  YamlParser *p = e->parser;
  YamlNode *node = e->node;
  if (node->count == 0) {
    yaml_edit_only(e, name, json);
    return;
  }
  int32_t end = node->first->end;
  for (YamlNode *item = node->first; item != NULL; item = item->next) end = yaml_entry_end(item, NULL) > end ? item->end : end;
  if (node->last->after > end) end = node->last->after;
  if (node->style == '{') {
    e->from = e->to = end;
    if (node->is_pair) {
      e->from = node->start;
      yaml_put_char(&e->made, '{');
      yaml_put(&e->made, p->text + e->from, (size_t)(end - e->from));
    }
    yaml_put_text(&e->made, ", ");
    yaml_edit_entry(e, name, json, 0, true);
    if (node->is_pair) yaml_put_char(&e->made, '}');
  } else {
    e->from = e->to = yaml_line_end(p, end);
    yaml_put_line(&e->writer, node->column);
    yaml_edit_entry(e, name, json, node->column, false);
  }
}

static void yaml_edit_insert(YamlEdit *e, int32_t index, const char *json) {
  YamlNode *list = e->node, *item = list->first;
  for (int32_t i = 0; i < index && item != NULL; i++) item = item->next;
  if (item == NULL) {
    yaml_edit_add(e, NULL, json);
    return;
  }
  e->from = item->mark;
  if (list->style == 0 && index > 0) {
    // Comments right above the element belong to it.
    while (true) {
      int32_t line = yaml_line_start(e->parser, e->from), above = line == 0 ? 0 : line - 1;
      if (above > 0 && e->parser->text[above] == '\n' && e->parser->text[above - 1] == '\r') above--;
      above = yaml_line_start(e->parser, above);
      if (line == 0 || line - above <= list->column || e->parser->text[above + list->column] != '#' || !yaml_starts_line(e->parser, above + list->column)) break;
      e->from = above + list->column;
    }
  }
  e->to = e->from;
  yaml_edit_entry(e, NULL, json, list->column, list->style == '{');
  if (list->style == '{') yaml_put_text(&e->made, ", ");
  else yaml_put_line(&e->writer, list->column);
}

static void yaml_edit_remove(YamlEdit *e) {
  YamlParser *p = e->parser;
  YamlNode *parent = e->parent, *value = e->node, *entry = e->key != NULL ? e->key : value, *next = value->next;
  int32_t end = yaml_entry_end(entry, value);
  e->from = entry->mark;
  if (parent->style == '{') {
    if (next != NULL) e->to = next->mark;
    else {
      e->to = end;
      YamlNode *before = NULL;
      for (YamlNode *item = parent->first; item != entry; item = item->next) before = item;
      if (before != NULL) e->from = yaml_entry_end(before, before);
    }
  } else if (yaml_starts_line(p, e->from)) {
    e->from = yaml_line_start(p, e->from);
    e->to = yaml_line_end(p, end);
    if (e->to < p->end) e->to += p->text[e->to] == '\r' && yaml_byte(p, e->to + 1) == '\n' ? 2 : 1;
    else if (e->from > 0) e->from -= e->from > 1 && p->text[e->from - 1] == '\n' && p->text[e->from - 2] == '\r' ? 2 : 1;
  } else e->to = next != NULL ? next->mark : end;
}
