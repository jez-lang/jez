// What the package 'jez.hocon' calls.

typedef struct {
  YamlBuffer json;
  HoconMark *places;
  size_t place_count;
  YamlBlock *memory;  // the texts that the places are in
} HoconResult;

static Text *hocon_reason(const HoconSource *source, const char *problem) {
  jez_begin_text();
  put_text(problem);
  if (source != NULL && source->name != NULL) {
    put_text(" in '");
    put_text(source->name);
    put_text("'");
  }
  return jez_end_text();
}

static void hocon_position(const HoconSource *source, int32_t at, int64_t *state) {
  // The position is counted in a 'Text'.
  int64_t line = 1;
  int32_t start = 0;
  for (int32_t i = 0; i < at; i++)
    if (source->text[i] == '\n') {
      line++;
      start = i + 1;
    }
  if (start == 0 && at >= 3 && memcmp(source->text, "\xEF\xBB\xBF", 3) == 0) start = 3;
  state[1] = line;
  state[2] = count_characters(source->text + start, (size_t)(at - start)) + 1;
}

enum { HOCON_FILES = 1, HOCON_ENVIRONMENT = 2, HOCON_IS_FILE = 4, HOCON_ONLY_TEXT = 8 };

// Reads a text, or the file 'name'. Returns what is wrong, or an empty text. `state` gets the result, which
// `jez_hocon_close` frees, and the line and the column of a mistake.
Text *jez_hocon_open(const Text *text, const Text *name, int32_t flags, int32_t depth, int64_t bytes, int64_t made_bytes, const Array *names, const Array *values, Array *numbers) {
  int64_t *state = (int64_t *)(numbers + 1);
  YamlParser parser;
  yaml_start(&parser, "", 0, depth < 0 ? 0 : depth);
  // These change after 'setjmp', so they are not on the stack.
  HoconParser *h = yaml_memory(&parser, sizeof *h);
  HoconResolver *r = yaml_memory(&parser, sizeof *r);
  HoconSource *source = yaml_memory(&parser, sizeof *source);
  *source = (HoconSource){(flags & HOCON_FILES) != 0 ? yaml_kept(&parser, name->bytes, (size_t)name->length) : NULL, yaml_kept(&parser, text->bytes, (size_t)text->length), text->length};
  *h = (HoconParser){.p = &parser, .source = source, .has_files = (flags & HOCON_FILES) != 0, .is_only_text = (flags & HOCON_ONLY_TEXT) != 0, .limit = bytes, .read = text->length};
  *r = (HoconResolver){.parser = h, .names = names, .values = values, .has_environment = (flags & HOCON_ENVIRONMENT) != 0, .is_only_text = h->is_only_text, .limit = made_bytes};
  Text *made;
  state[0] = state[1] = state[2] = 0;
  if (setjmp(parser.stop) != 0) {
    if (parser.problem_at >= 0) hocon_position(h->source, parser.problem_at, state);
    made = hocon_reason(parser.problem_at >= 0 ? h->source : NULL, parser.problem);
    free(r->out.bytes);
    free(r->places);
  } else {
    if (h->read > bytes) yaml_fail(&parser, 0, "the text has %d bytes, and %lld are allowed", text->length, (long long)bytes);
    if ((flags & HOCON_IS_FILE) != 0) {
      const char *path = source->name;
      source = hocon_open(h, path, -1);
      if (source == NULL) yaml_fail(&parser, -1, "there is no file '%.200s'", path);
      h->source = source;
    }
    r->root = hocon_file(h, source);
    HoconStack stack = {&r->root, 1};
    hocon_write(r, hocon_together(r, stack), r->root);
    HoconResult *result = calloc(1, sizeof *result);
    if (result == NULL) out_of_memory();
    *result = (HoconResult){.json = r->out, .places = r->places, .place_count = r->place_count, .memory = parser.memory};
    parser.memory = NULL;
    state[0] = (int64_t)(intptr_t)result;
    made = text_of("", 0);
  }
  yaml_free(&parser);
  return made;
}

static HoconResult *hocon_result(const Array *numbers) { return (HoconResult *)(intptr_t)((const int64_t *)(numbers + 1))[0]; }

Text *jez_hocon_json(const Array *numbers) {
  const HoconResult *result = hocon_result(numbers);
  return text_of(result->json.bytes, (int64_t)result->json.size);
}

// Finds the line and the column for a place in the JSON, and adds the file to the reason.
Text *jez_hocon_place(const Text *reason, Array *numbers, int32_t at) {
  const HoconResult *result = hocon_result(numbers);
  size_t low = 0, high = result->place_count;
  while (high - low > 1) {
    size_t middle = (low + high) / 2;
    if (result->places[middle].json <= at) low = middle;
    else high = middle;
  }
  hocon_position(result->places[low].source, result->places[low].at, (int64_t *)(numbers + 1));
  char *text = copy_of(reason);
  Text *made = hocon_reason(result->places[low].source, text);
  free(text);
  return made;
}

void jez_hocon_close(Array *numbers) {
  HoconResult *result = hocon_result(numbers);
  if (result == NULL) return;
  YamlParser parser = {.memory = result->memory};
  yaml_free(&parser);
  free(result->json.bytes);
  free(result->places);
  free(result);
  ((int64_t *)(numbers + 1))[0] = 0;
}

Text *jez_hocon_from_json(const Text *json) {
  char *copy = copy_of(json);
  YamlBuffer out = {0};
  YamlWriter writer = {.at = copy, .out = &out};
  if (*copy == '{' && copy[1] != '}') hocon_write_members(&writer, 0, false, '=');
  else hocon_write_value(&writer, 0, false, '=');
  yaml_put_char(&out, '\n');
  Text *made = text_of(out.bytes, (int64_t)out.size);
  free(out.bytes);
  free(writer.text.bytes);
  free(copy);
  return made;
}

enum { HOCON_SET, HOCON_REMOVE, HOCON_HAS };

// Changes one place, and returns the new text. `names` has the keys on the way, and `indexes` the positions in lists,
// or -1 for a key. `state` gets a 1 if that can't be done, and the result says why. With HOCON_HAS, it gets a 1 if
// something in the text sets this place.
Text *jez_hocon_edit(const Text *text, const Array *names, const Array *indexes, int32_t work, const Text *json, Array *numbers) {
  int64_t *state = (int64_t *)(numbers + 1);
  char *value = copy_of(json);
  YamlParser parser;
  yaml_start(&parser, "", 0, 10000);
  HoconParser *h = yaml_memory(&parser, sizeof *h);
  HoconChange *c = yaml_memory(&parser, sizeof *c);
  HoconSource *source = yaml_memory(&parser, sizeof *source);
  *source = (HoconSource){NULL, text->bytes, text->length};
  *h = (HoconParser){.p = &parser, .source = source, .is_only_text = true, .limit = INT64_MAX};
  *c = (HoconChange){.p = &parser, .names = (Text *const *)(names + 1), .positions = (const int32_t *)(indexes + 1), .count = names->length, .separator = '='};
  c->writer.out = &c->made;
  Text *made;
  state[0] = 0;
  if (setjmp(parser.stop) != 0) {
    state[0] = 1;
    made = text_of(parser.problem, (int64_t)strlen(parser.problem));
  } else {
    HoconNode *root = hocon_file(h, source);
    parser.text = text->bytes;
    parser.end = text->length;
    if (root->kind == HOCON_OBJECT && root->first_place != NULL && text->bytes[root->first_place->separator] == ':') c->separator = ':';
    hocon_seek(c, root, 0);
    if (work == HOCON_HAS) state[0] = c->targets != NULL;
    else {
      // The last place that sets exactly this gets the value, or else one that sets a part of it.
      const HoconTarget *chosen = NULL;
      if (work == HOCON_SET)
        for (const HoconTarget *target = c->targets; target != NULL; target = target->next)
          if (!target->is_hidden && (chosen == NULL || !target->is_longer || chosen->is_longer)) chosen = target;
      for (const HoconTarget *target = c->targets; target != NULL; target = target->next)
        if (target != chosen) hocon_cut(c, target->place != NULL ? target->place->mark : target->value->at, target->place != NULL ? target->place->end : target->value->end);
      if (chosen != NULL) hocon_replace(c, chosen, value);
      else if (work == HOCON_SET) hocon_insert(c, value);
    }
    YamlBuffer out = {0};
    // Text behind an edit is not moved by those before it.
    HoconEdit *first = NULL;
    while (c->edits != NULL) {
      HoconEdit *next = c->edits->next;
      c->edits->next = first;
      first = c->edits;
      c->edits = next;
    }
    int32_t at = 0;
    for (const HoconEdit *edit = first; edit != NULL; edit = edit->next) {
      if (edit->from > at) yaml_put(&out, text->bytes + at, (size_t)(edit->from - at));
      if (edit->to > at) at = edit->to;
      for (size_t i = 0; i < edit->length; i++) {
        // The new lines end like the others.
        const char *line = edit->text[i] == '\n' ? memchr(text->bytes, '\n', (size_t)text->length) : NULL;
        if (line != NULL && line > text->bytes && line[-1] == '\r') yaml_put_char(&out, '\r');
        yaml_put_char(&out, edit->text[i]);
      }
    }
    yaml_put(&out, text->bytes + at, (size_t)(text->length - at));
    made = text_of(out.bytes == NULL ? "" : out.bytes, (int64_t)out.size);
    free(out.bytes);
  }
  free(c->made.bytes);
  free(c->writer.text.bytes);
  yaml_free(&parser);
  free(value);
  return made;
}
