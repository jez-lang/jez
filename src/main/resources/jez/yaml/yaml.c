// What the package 'jez.yaml' calls.

typedef struct {
  int32_t document_count;
  size_t *starts;  // where the JSON of each document starts, and one more for the end
  size_t *place_starts;
  YamlBuffer json;
  YamlPlace *places;
} YamlResult;

// Fills the line and the column of a position, both from 1.
static void yaml_position(const Text *text, int32_t at, int64_t *state) {
  int64_t line = 1;
  int32_t start = 0;
  for (int32_t i = 0; i < at; i++) {
    char c = text->bytes[i];
    if (c == '\n' || (c == '\r' && !(i + 1 < text->length && text->bytes[i + 1] == '\n'))) {
      line++;
      start = i + 1;
    }
  }
  if (start == 0 && at >= 3 && memcmp(text->bytes, "\xEF\xBB\xBF", 3) == 0) start = 3;
  state[1] = line;
  state[2] = count_characters(text->bytes + start, (size_t)(at - start)) + 1;
}

// Reads all documents. Returns what is wrong, or an empty text. `state` gets the result, which `jez_yaml_close` frees,
// the line and the column of a mistake, and how many documents there are.
Text *jez_yaml_open(const Text *text, int32_t depth, int64_t alias_limit, bool is_strict, Array *numbers) {
  int64_t *state = (int64_t *)(numbers + 1);
  YamlParser parser;
  yaml_start(&parser, text->bytes, text->length, depth < 0 ? 0 : depth);
  YamlConversion conversion = {.parser = &parser, .alias_at = -1, .alias_limit = alias_limit < 0 ? 0 : (size_t)alias_limit, .is_strict = is_strict};
  YamlResult *volatile result = NULL;
  Text *made;
  state[0] = 0;
  if (setjmp(parser.stop) != 0) {
    yaml_position(text, parser.problem_at, state);
    made = text_of(parser.problem, (int64_t)strlen(parser.problem));
    free(conversion.out.bytes);
    free(conversion.places);
    if (result != NULL) {
      free(result->starts);
      free(result->place_starts);
      free(result);
    }
  } else {
    yaml_parse(&parser);
    YamlResult *found = calloc(1, sizeof *found);
    if (found == NULL) out_of_memory();
    result = found;
    found->starts = calloc((size_t)parser.count + 1, sizeof *found->starts);
    found->place_starts = calloc((size_t)parser.count + 1, sizeof *found->place_starts);
    if (found->starts == NULL || found->place_starts == NULL) out_of_memory();
    int32_t i = 0;
    for (YamlDocument *document = parser.documents; document != NULL; document = document->next) {
      parser.depth = 0;
      conversion.alias_bytes = 0;
      yaml_convert(&conversion, document->root);
      found->starts[++i] = conversion.out.size;
      found->place_starts[i] = conversion.place_count;
    }
    found->document_count = parser.count;
    found->json = conversion.out;
    found->places = conversion.places;
    state[0] = (int64_t)(intptr_t)found;
    state[3] = parser.count;
    made = text_of("", 0);
  }
  yaml_free(&parser);
  return made;
}

static YamlResult *yaml_result(const Array *numbers) { return (YamlResult *)(intptr_t)((const int64_t *)(numbers + 1))[0]; }

Text *jez_yaml_json(const Array *numbers, int32_t document) {
  const YamlResult *result = yaml_result(numbers);
  size_t start = result->starts[document];
  return text_of(result->json.bytes + start, (int64_t)(result->starts[document + 1] - start));
}

// Finds the line and the column for a place in the JSON of a document.
void jez_yaml_place(const Text *text, Array *numbers, int32_t document, int32_t at) {
  const YamlResult *result = yaml_result(numbers);
  size_t low = result->place_starts[document], high = result->place_starts[document + 1];
  size_t wanted = result->starts[document] + (size_t)at;
  while (high - low > 1) {
    size_t middle = (low + high) / 2;
    if ((size_t)result->places[middle].json <= wanted) low = middle;
    else high = middle;
  }
  yaml_position(text, result->places[low].yaml, (int64_t *)(numbers + 1));
}

void jez_yaml_close(Array *numbers) {
  YamlResult *result = yaml_result(numbers);
  if (result == NULL) return;
  free(result->starts);
  free(result->place_starts);
  free(result->json.bytes);
  free(result->places);
  free(result);
  ((int64_t *)(numbers + 1))[0] = 0;
}

// Keeps the text until here, whose bytes the reader uses.
void jez_yaml_keep(const Text *text) { (void)text; }

static void yaml_put_out(const YamlBuffer *buffer) { put(buffer->bytes == NULL ? "" : buffer->bytes, buffer->size); }

Text *jez_yaml_from_json(const Text *json) {
  // The writer needs a 0 at the end.
  char *copy = copy_of(json);
  YamlBuffer out = {0};
  YamlWriter writer = {.at = copy, .out = &out, .step = 2, .list_step = 2};
  yaml_write(&writer);
  yaml_put_char(&out, '\n');
  Text *made = text_of(out.bytes, (int64_t)out.size);
  free(out.bytes);
  free(writer.text.bytes);
  free(copy);
  return made;
}

enum { YAML_SET, YAML_REMOVE, YAML_INSERT };

// Changes one place, and returns the new text. `names` has the keys on the way, and `indexes` the positions in lists, or
// -1 for a key. Everything apart from the last step has to be there. If that can't be done, `state` gets a 1, and the
// result says why.
Text *jez_yaml_edit(const Text *text, const Array *names, const Array *indexes, int32_t work, const Text *json, Array *numbers) {
  int64_t *state = (int64_t *)(numbers + 1);
  Text *const *keys = (Text *const *)(names + 1);
  const int32_t *positions = (const int32_t *)(indexes + 1);
  char *value = copy_of(json);
  YamlParser parser;
  yaml_start(&parser, text->bytes, text->length, 10000);
  YamlEdit edit = {.parser = &parser, .writer = {.step = -1, .list_step = -1}};
  edit.writer.out = &edit.made;
  Text *made;
  state[0] = 0;
  if (setjmp(parser.stop) != 0) {
    state[0] = 1;
    made = text_of(parser.problem, (int64_t)strlen(parser.problem));
  } else {
    yaml_parse(&parser);
    if (parser.count > 1) yaml_fail(&parser, 0, "the text has several documents");
    if (parser.count == 0) {
      edit.node = yaml_node(&parser, YAML_SCALAR, ':', parser.end);
      if (parser.end > 0 && !yaml_is_break(text->bytes[parser.end - 1])) yaml_put_char(&edit.made, '\n');
    } else edit.node = parser.documents->root;
    yaml_find_steps(edit.node, &edit.writer);
    if (edit.writer.step <= 0) edit.writer.step = 2;
    if (edit.writer.list_step < 0) edit.writer.list_step = 2;
    bool is_missing = false;
    YamlBuffer name = {0};
    for (int32_t i = 0; i < names->length; i++) {
      YamlNode *node = edit.node;
      if (node->kind == YAML_ALIAS) yaml_fail(&parser, 0, "an alias stands here for another place");
      bool is_last = i == names->length - 1;
      if (work == YAML_INSERT && is_last) break;
      edit.is_flow = edit.is_flow || node->style == '{';
      if (positions[i] < 0) {
        if (node->kind != YAML_MAP) yaml_fail(&parser, 0, "there is no map");
        YamlNode *key = node->first;
        while (key != NULL) {
          const YamlNode *found = yaml_target(key);
          if (!yaml_is_merge(key) && found->kind == YAML_SCALAR && found->length == keys[i]->length && memcmp(found->value, keys[i]->bytes, (size_t)found->length) == 0) break;
          key = key->next->next;
        }
        if (key == NULL) {
          if (!is_last || work != YAML_SET) yaml_fail(&parser, 0, "this comes from another place with '<<'");
          is_missing = true;
          name = (YamlBuffer){(char *)keys[i]->bytes, (size_t)keys[i]->length, (size_t)keys[i]->length};
          // 'is_flow' is about what is around the map, which matters if it is empty.
          edit.is_flow = edit.parent != NULL && edit.parent->style == '{';
          break;
        }
        edit.parent = node;
        edit.key = key;
        edit.node = key->next;
      } else {
        if (node->kind != YAML_LIST) yaml_fail(&parser, 0, "there is no list");
        YamlNode *item = node->first;
        for (int32_t j = 0; j < positions[i] && item != NULL; j++) item = item->next;
        if (item == NULL) yaml_fail(&parser, 0, "there is no such element");
        edit.parent = node;
        edit.key = NULL;
        edit.node = item;
      }
    }
    if (work == YAML_INSERT) yaml_edit_insert(&edit, positions[names->length - 1], value);
    else if (work == YAML_REMOVE && edit.parent->count > (edit.key != NULL ? 2 : 1)) yaml_edit_remove(&edit);
    else if (work == YAML_REMOVE) {
      // Nothing is left of the map or the list, which has to say so with brackets.
      yaml_fail(&parser, 0, "last");
    } else if (is_missing) yaml_edit_add(&edit, &name, value);
    else yaml_edit_set(&edit, value);
    // The new lines end like the others.
    const char *first = memchr(text->bytes, '\n', (size_t)text->length);
    if (first != NULL && first > text->bytes && first[-1] == '\r') {
      YamlBuffer longer = {0};
      for (size_t i = 0; i < edit.made.size; i++) {
        if (edit.made.bytes[i] == '\n') yaml_put_char(&longer, '\r');
        yaml_put_char(&longer, edit.made.bytes[i]);
      }
      free(edit.made.bytes);
      edit.made = longer;
    }
    jez_begin_text();
    put(text->bytes, (size_t)edit.from);
    yaml_put_out(&edit.made);
    put(text->bytes + edit.to, (size_t)(text->length - edit.to));
    made = jez_end_text();
  }
  yaml_free(&parser);
  free(edit.made.bytes);
  free(edit.writer.text.bytes);
  free(value);
  return made;
}
