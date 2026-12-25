// YAML as JSON and back. NaN and the infinite numbers, which JSON doesn't have, are written
// as 'NaN', 'Infinity' and '-Infinity', which the reader in json.c accepts for this.

// What a plain scalar means in the core schema of YAML 1.2.
typedef enum { YAML_TEXT, YAML_NULL, YAML_BOOLEAN, YAML_WHOLE, YAML_OTHER_BASE, YAML_DECIMAL, YAML_INFINITE, YAML_NAN } YamlType;

static bool yaml_is_one_of(const char *text, int32_t length, const char *words) {
  for (const char *at = words; *at != 0;) {
    size_t size = strcspn(at, " ");
    if (size == (size_t)length && memcmp(at, text, size) == 0) return true;
    at += size + (at[size] == ' ');
  }
  return false;
}

static inline bool yaml_is_digit(char c) { return c >= '0' && c <= '9'; }

static YamlType yaml_type_of(const char *text, int32_t length) {
  if (length == 0) return YAML_NULL;
  char c = text[0];
  if (!yaml_is_digit(c) && strchr("~nNtTfF.+-", c) == NULL) return YAML_TEXT;
  if (yaml_is_one_of(text, length, "~ null Null NULL")) return YAML_NULL;
  if (yaml_is_one_of(text, length, "true True TRUE false False FALSE")) return YAML_BOOLEAN;
  if (yaml_is_one_of(text, length, ".nan .NaN .NAN")) return YAML_NAN;
  if (length > 2 && c == '0' && (text[1] == 'x' || text[1] == 'o')) {
    for (int32_t i = 2; i < length; i++)
      if (text[1] == 'x' ? yaml_hex(text[i]) < 0 : text[i] < '0' || text[i] > '7') return YAML_TEXT;
    return YAML_OTHER_BASE;
  }
  int32_t at = c == '+' || c == '-';
  if (yaml_is_one_of(text + at, length - at, ".inf .Inf .INF")) return YAML_INFINITE;
  int32_t digits = 0;
  bool is_whole = true;
  while (at < length && yaml_is_digit(text[at])) at++, digits++;
  if (at < length && text[at] == '.') {
    is_whole = false;
    at++;
    while (at < length && yaml_is_digit(text[at])) at++, digits++;
  }
  if (digits == 0) return YAML_TEXT;
  if (at < length && (text[at] == 'e' || text[at] == 'E')) {
    is_whole = false;
    at++;
    if (at < length && (text[at] == '+' || text[at] == '-')) at++;
    int32_t from = at;
    while (at < length && yaml_is_digit(text[at])) at++;
    if (at == from) return YAML_TEXT;
  }
  return at < length ? YAML_TEXT : is_whole ? YAML_WHOLE : YAML_DECIMAL;
}

static void yaml_put_text(YamlBuffer *out, const char *text) { yaml_put(out, text, strlen(text)); }

static void yaml_put_escape(YamlBuffer *out, unsigned char c) {
  static const char hex[] = "0123456789abcdef";
  static const char special[] = "\"\\\b\f\n\r\t";
  const char *found = c == 0 ? NULL : strchr(special, c);
  char escape[6] = {'\\', 'u', '0', '0', hex[c >> 4], hex[c & 15]};
  if (found != NULL) escape[1] = "\"\\bfnrt"[found - special];
  yaml_put(out, escape, found != NULL ? 2 : 6);
}

static void yaml_put_quoted(YamlBuffer *out, const char *text, int32_t length) {
  yaml_put_char(out, '"');
  int32_t from = 0;
  for (int32_t i = 0; i < length; i++) {
    unsigned char c = (unsigned char)text[i];
    if (c >= ' ' && c != '"' && c != '\\') continue;
    yaml_put(out, text + from, (size_t)(i - from));
    from = i + 1;
    yaml_put_escape(out, c);
  }
  yaml_put(out, text + from, (size_t)(length - from));
  yaml_put_char(out, '"');
}

// '0x1F' and '0o17', of any size.
static void yaml_put_other_base(YamlBuffer *out, const char *text, int32_t length) {
  uint32_t base = text[1] == 'x' ? 16 : 8;
  size_t count = 1, room = (size_t)length / 7 + 2;
  uint32_t *parts = calloc(room, sizeof *parts);  // each has 9 digits, the lowest first
  if (parts == NULL) out_of_memory();
  for (int32_t i = 2; i < length; i++) {
    uint64_t carry = (uint64_t)yaml_hex(text[i]);
    for (size_t j = 0; j < count; j++) {
      carry += (uint64_t)parts[j] * base;
      parts[j] = (uint32_t)(carry % 1000000000);
      carry /= 1000000000;
    }
    if (carry > 0) parts[count++] = (uint32_t)carry;
  }
  char digits[16];
  for (size_t j = count; j-- > 0;) yaml_put(out, digits, (size_t)snprintf(digits, sizeof digits, j == count - 1 ? "%u" : "%09u", parts[j]));
  free(parts);
}

static void yaml_put_number(YamlBuffer *out, const char *text, int32_t length, bool is_decimal) {
  if (*text == '+' || *text == '-') {
    if (*text == '-') yaml_put_char(out, '-');
    text++;
    length--;
  }
  while (length > 1 && text[0] == '0' && yaml_is_digit(text[1])) text++, length--;
  if (text[0] == '.') yaml_put_char(out, '0');
  int32_t point = 0;
  while (point < length && text[point] != '.') point++;
  bool has_exponent = memchr(text, 'e', (size_t)length) != NULL || memchr(text, 'E', (size_t)length) != NULL;
  if (point < length) {
    yaml_put(out, text, (size_t)point + 1);
    if (point + 1 == length || !yaml_is_digit(text[point + 1])) yaml_put_char(out, '0');
    yaml_put(out, text + point + 1, (size_t)(length - point - 1));
  } else {
    yaml_put(out, text, (size_t)length);
    if (is_decimal && !has_exponent) yaml_put_text(out, ".0");
  }
}

// The tree as JSON

typedef struct {
  int32_t json, yaml;
} YamlPlace;

typedef struct {
  YamlParser *parser;
  YamlBuffer out;
  YamlPlace *places;  // where the values of the JSON are in the YAML
  size_t place_count, place_room;
  int32_t alias_at;   // the alias that is being written, or -1
  size_t alias_bytes, alias_limit;
  bool is_strict;
} YamlConversion;

static void yaml_place(YamlConversion *c, int32_t yaml) {
  if (c->place_count == c->place_room) {
    c->place_room = c->place_room * 2 + 64;
    YamlPlace *made = realloc(c->places, c->place_room * sizeof *made);
    if (made == NULL) out_of_memory();
    c->places = made;
  }
  c->places[c->place_count++] = (YamlPlace){(int32_t)c->out.size, c->alias_at >= 0 ? c->alias_at : yaml};
  if (c->out.size > INT32_MAX - 64) yaml_fail(c->parser, yaml, "the values of this text are too large together");
}

static void yaml_check_aliases(YamlConversion *c, size_t start) {
  if (c->alias_at >= 0 && c->alias_bytes + c->out.size - start > c->alias_limit)
    yaml_fail(c->parser, c->alias_at, "the aliases of this text stand for more than %zu bytes", c->alias_limit);
}

// The part of a tag behind 'tag:yaml.org,2002:', or NULL.
static const char *yaml_core_tag(const YamlNode *node) {
  return node->tag != NULL && strncmp(node->tag, "tag:yaml.org,2002:", 18) == 0 ? node->tag + 18 : NULL;
}

static bool yaml_is_tag(const char *core, const char *name) { return core != NULL && strcmp(core, name) == 0; }

static void yaml_wrong_tag(YamlConversion *c, const YamlNode *node, const char *expected) {
  yaml_fail(c->parser, node->start, "the tag '!!%.50s' needs %s", yaml_core_tag(node), expected);
}

static void yaml_convert_scalar(YamlConversion *c, const YamlNode *node) {
  YamlBuffer *out = &c->out;
  const char *text = node->value, *core = yaml_core_tag(node);
  int32_t length = node->length;
  bool is_text = node->tag != NULL && strcmp(node->tag, "!") == 0;
  if (core != NULL) {
    is_text = strcmp(core, "int") != 0 && strcmp(core, "float") != 0 && strcmp(core, "bool") != 0 && strcmp(core, "null") != 0;
    if (strcmp(core, "map") == 0 || strcmp(core, "set") == 0 || strcmp(core, "omap") == 0 || strcmp(core, "seq") == 0) {
      if (length > 0 || node->style != ':') yaml_wrong_tag(c, node, strcmp(core, "seq") == 0 ? "a list" : "a map");
      yaml_put_text(out, strcmp(core, "seq") == 0 || strcmp(core, "omap") == 0 ? "[]" : "{}");
      return;
    }
    if (strcmp(core, "binary") == 0) {
      // The lines of Base64 are joined.
      yaml_put_char(out, '"');
      for (int32_t i = 0; i < length; i++) {
        if (strchr("\"\\", text[i]) != NULL) yaml_wrong_tag(c, node, "a text in Base64");
        if (!yaml_is_space(text[i])) yaml_put_char(out, text[i]);
      }
      yaml_put_char(out, '"');
      return;
    }
  }
  if (is_text || (node->style != ':' && core == NULL)) {
    yaml_put_quoted(out, text, length);
    return;
  }
  YamlType type = yaml_type_of(text, length);
  if (yaml_is_tag(core, "int") && type != YAML_WHOLE && type != YAML_OTHER_BASE) yaml_wrong_tag(c, node, "a whole number");
  if (yaml_is_tag(core, "float") && type < YAML_WHOLE) yaml_wrong_tag(c, node, "a number");
  if (yaml_is_tag(core, "bool") && type != YAML_BOOLEAN) yaml_wrong_tag(c, node, "'true' or 'false'");
  if (yaml_is_tag(core, "null") && type != YAML_NULL) yaml_wrong_tag(c, node, "'null'");
  switch (type) {
    case YAML_TEXT: yaml_put_quoted(out, text, length); break;
    case YAML_NULL: yaml_put_text(out, "null"); break;
    case YAML_BOOLEAN: yaml_put_text(out, (text[0] | 32) == 't' ? "true" : "false"); break;
    case YAML_WHOLE: yaml_put_number(out, text, length, yaml_is_tag(core, "float")); break;
    case YAML_OTHER_BASE: yaml_put_other_base(out, text, length); break;
    case YAML_DECIMAL: yaml_put_number(out, text, length, true); break;
    case YAML_INFINITE: yaml_put_text(out, text[0] == '-' ? "-Infinity" : "Infinity"); break;
    case YAML_NAN: yaml_put_text(out, "NaN"); break;
  }
}

static const YamlNode *yaml_target(const YamlNode *node) { return node->kind == YAML_ALIAS ? node->target : node; }

static bool yaml_is_merge(const YamlNode *key) { return key->kind == YAML_SCALAR && key->style == ':' && key->tag == NULL && key->length == 2 && memcmp(key->value, "<<", 2) == 0; }

static bool yaml_same_text(const YamlNode *a, const YamlNode *b) { return a->length == b->length && memcmp(a->value, b->value, (size_t)a->length) == 0; }

// The keys of a map that has a '<<', in a table with open places.
typedef struct {
  const YamlNode **keys;
  uint32_t size, used;
} YamlKeys;

static uint32_t yaml_hash(const YamlNode *key) {
  uint64_t hash = 14695981039346656037u;
  for (int32_t i = 0; i < key->length; i++) hash = (hash ^ (unsigned char)key->value[i]) * 1099511628211u;
  return (uint32_t)(hash ^ hash >> 32);
}

// Returns whether the key is new.
static bool yaml_add_key(YamlParser *p, YamlKeys *keys, const YamlNode *key) {
  if (keys->used * 2 >= keys->size) {
    // This memory is also given back after a mistake.
    YamlKeys larger = {.size = keys->size * 2 + 32};
    larger.keys = yaml_memory(p, larger.size * sizeof *larger.keys);
    memset(larger.keys, 0, larger.size * sizeof *larger.keys);
    for (uint32_t i = 0; i < keys->size; i++)
      if (keys->keys[i] != NULL) yaml_add_key(p, &larger, keys->keys[i]);
    *keys = larger;
  }
  uint32_t at = yaml_hash(key) % keys->size;
  while (keys->keys[at] != NULL) {
    if (yaml_same_text(keys->keys[at], key)) return false;
    at = (at + 1) % keys->size;
  }
  keys->keys[at] = key;
  keys->used++;
  return true;
}

static void yaml_convert(YamlConversion *c, YamlNode *node);

static const YamlNode *yaml_key(YamlConversion *c, const YamlNode *key) {
  const YamlNode *found = yaml_target(key);
  if (found->kind != YAML_SCALAR) yaml_fail(c->parser, c->alias_at >= 0 ? c->alias_at : key->start, "a list or a map can't be a key");
  return found;
}

static void yaml_convert_entry(YamlConversion *c, const YamlNode *key, YamlNode *value) {
  if (c->out.bytes[c->out.size - 1] != '{') yaml_put_char(&c->out, ',');
  yaml_place(c, key->start);
  const YamlNode *name = yaml_key(c, key);
  yaml_put_quoted(&c->out, name->value, name->length);
  yaml_put_char(&c->out, ':');
  yaml_convert(c, value);
}

static void yaml_open(YamlConversion *c, YamlNode *node) {
  if (node->is_open) yaml_fail(c->parser, c->alias_at >= 0 ? c->alias_at : node->start, "this alias stands for something that contains it");
  node->is_open = true;
  yaml_enter(c->parser, node->start);
}

static void yaml_close(YamlConversion *c, YamlNode *node) {
  node->is_open = false;
  c->parser->depth--;
}

// The entries of the maps behind a '<<' that are not there yet.
static void yaml_convert_merged(YamlConversion *c, YamlKeys *keys, YamlNode *value) {
  YamlNode *source = (YamlNode *)yaml_target(value);
  int32_t before = c->alias_at;
  size_t start = c->out.size;
  if (value->kind == YAML_ALIAS && before < 0) c->alias_at = value->start;
  if (source->kind == YAML_SCALAR) yaml_fail(c->parser, c->alias_at >= 0 ? c->alias_at : value->start, "'<<' needs a map, or a list of maps");
  yaml_open(c, source);
  if (source->kind == YAML_LIST) {
    for (YamlNode *item = source->first; item != NULL; item = item->next) {
      if (yaml_target(item)->kind != YAML_MAP) yaml_fail(c->parser, c->alias_at >= 0 ? c->alias_at : item->start, "'<<' needs a map, or a list of maps");
      yaml_convert_merged(c, keys, item);
    }
  } else {
    // Its own keys count more than those that it merges itself.
    for (YamlNode *key = source->first; key != NULL; key = key->next->next)
      if (!yaml_is_merge(key) && yaml_add_key(c->parser, keys, yaml_key(c, key))) yaml_convert_entry(c, key, key->next);
    for (YamlNode *key = source->first; key != NULL; key = key->next->next)
      if (yaml_is_merge(key)) yaml_convert_merged(c, keys, key->next);
  }
  yaml_close(c, source);
  if (before < 0 && c->alias_at >= 0) {
    yaml_check_aliases(c, start);
    c->alias_bytes += c->out.size - start;
  }
  c->alias_at = before;
}

static void yaml_convert(YamlConversion *c, YamlNode *node) {
  if (node->kind == YAML_ALIAS) {
    int32_t before = c->alias_at;
    size_t start = c->out.size;
    if (before < 0) c->alias_at = node->start;
    yaml_convert(c, node->target);
    if (before < 0) {
      yaml_check_aliases(c, start);
      c->alias_bytes += c->out.size - start;
    }
    c->alias_at = before;
    return;
  }
  yaml_place(c, node->content);
  if (c->is_strict && node->tag != NULL && yaml_core_tag(node) == NULL && strcmp(node->tag, "!") != 0) yaml_fail(c->parser, node->start, "the tag '%.100s' has no meaning here", node->tag);
  if (node->kind == YAML_SCALAR) {
    yaml_convert_scalar(c, node);
    return;
  }
  const char *core = yaml_core_tag(node);
  if (core != NULL && (node->kind == YAML_LIST ? strcmp(core, "seq") != 0 && strcmp(core, "omap") != 0 && strcmp(core, "pairs") != 0 : strcmp(core, "map") != 0 && strcmp(core, "set") != 0))
    yaml_wrong_tag(c, node, strcmp(core, "seq") == 0 || strcmp(core, "omap") == 0 ? "a list" : strcmp(core, "map") == 0 || strcmp(core, "set") == 0 ? "a map" : "a single value");
  size_t outermost = c->out.size;
  yaml_open(c, node);
  if (node->kind == YAML_LIST) {
    yaml_put_char(&c->out, '[');
    for (YamlNode *item = node->first; item != NULL; item = item->next) {
      if (item != node->first) yaml_put_char(&c->out, ',');
      yaml_convert(c, item);
      yaml_check_aliases(c, outermost);
    }
    yaml_put_char(&c->out, ']');
  } else {
    yaml_put_char(&c->out, '{');
    YamlNode *merge = node->first;
    while (merge != NULL && !yaml_is_merge(merge)) merge = merge->next->next;
    YamlKeys keys = {0};
    if (merge != NULL)
      for (YamlNode *key = node->first; key != NULL; key = key->next->next)
        if (!yaml_is_merge(key)) yaml_add_key(c->parser, &keys, yaml_key(c, key));
    for (YamlNode *key = node->first; key != NULL; key = key->next->next) {
      if (yaml_is_merge(key)) yaml_convert_merged(c, &keys, key->next);
      else yaml_convert_entry(c, key, key->next);
      yaml_check_aliases(c, outermost);
    }
    yaml_put_char(&c->out, '}');
  }
  yaml_close(c, node);
}
