// Finds what depends on more than the next characters: which line breaks end a
// statement, comments inside of comments, and texts in strings.

#include "tree_sitter/parser.h"

enum { LINE_END, BLOCK_COMMENT, TEXT, LONG_TEXT, LONG_END, SPREAD, EXCLUDED, MISTAKE };

void *tree_sitter_jez_external_scanner_create(void) { return NULL; }
void tree_sitter_jez_external_scanner_destroy(void *state) { (void)state; }
unsigned tree_sitter_jez_external_scanner_serialize(void *state, char *buffer) {
  (void)state;
  (void)buffer;
  return 0;
}
void tree_sitter_jez_external_scanner_deserialize(void *state, const char *buffer, unsigned length) {
  (void)state;
  (void)buffer;
  (void)length;
}

static void next(TSLexer *lexer) { lexer->advance(lexer, false); }
static void skip(TSLexer *lexer) { lexer->advance(lexer, true); }

static bool is_blank(int32_t c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f' || c == '\v'; }

static bool is_in_name(int32_t c) { return c == '_' || (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c > 0x7F; }

static bool found(TSLexer *lexer, int symbol) {
  lexer->result_symbol = (TSSymbol)symbol;
  return true;
}

// Up to the next quote, line end, `\` or `$`.
static bool scan_text(TSLexer *lexer) {
  bool has_text = false;
  while (!lexer->eof(lexer) && lexer->lookahead != '"' && lexer->lookahead != '\\' && lexer->lookahead != '$' && lexer->lookahead != '\n') {
    next(lexer);
    has_text = true;
  }
  return has_text && found(lexer, TEXT);
}

// Up to three quotes, `$` or `\$`. If the string ends here, this finds its end.
static bool scan_long_text(TSLexer *lexer) {
  bool has_text = false;
  for (;;) {
    lexer->mark_end(lexer);
    if (lexer->eof(lexer) || lexer->lookahead == '$') break;
    if (lexer->lookahead == '"') {
      int count = 0;
      for (; lexer->lookahead == '"'; count++) next(lexer);
      if (count >= 3) {
        if (has_text) break;
        lexer->mark_end(lexer);
        return found(lexer, LONG_END);
      }
    } else if (lexer->lookahead == '\\') {
      next(lexer);
      if (lexer->lookahead == '$') break;
    } else next(lexer);
    has_text = true;
  }
  return has_text && found(lexer, LONG_TEXT);
}

// The first `/` is already read.
static bool scan_block_comment(TSLexer *lexer) {
  if (lexer->lookahead != '*') return false;
  next(lexer);
  for (int depth = 1; depth > 0;) {
    if (lexer->eof(lexer)) return false;
    int32_t c = lexer->lookahead;
    next(lexer);
    if (c == '*' && lexer->lookahead == '/') {
      depth--;
      next(lexer);
    } else if (c == '/' && lexer->lookahead == '*') {
      depth++;
      next(lexer);
    }
  }
  lexer->mark_end(lexer);
  return found(lexer, BLOCK_COMMENT);
}

// Behind a line break: whether the next line is a new statement. One that starts
// with a `.` or `else` belongs to the statement before it.
static bool starts_statement(TSLexer *lexer) {
  for (;;) {
    while (is_blank(lexer->lookahead)) next(lexer);
    if (lexer->lookahead != '/') break;
    next(lexer);
    if (lexer->lookahead != '/') return true;
    while (!lexer->eof(lexer) && lexer->lookahead != '\n') next(lexer);
  }
  if (lexer->lookahead == '.') return false;
  for (const char *c = "else"; *c != 0; c++) {
    if (lexer->lookahead != *c) return true;
    next(lexer);
  }
  return is_in_name(lexer->lookahead);
}

bool tree_sitter_jez_external_scanner_scan(void *state, TSLexer *lexer, const bool *valid) {
  (void)state;
  bool is_mistake = valid[MISTAKE];
  if (!is_mistake && valid[TEXT]) return scan_text(lexer);
  if (!is_mistake && valid[LONG_TEXT]) return scan_long_text(lexer);

  if (!is_mistake && valid[EXCLUDED] && lexer->lookahead == '-') {
    // It directly follows the bound, and nothing that it could subtract directly follows it.
    next(lexer);
    int32_t c = lexer->lookahead;
    bool subtracts = is_in_name(c) || c == '(' || c == '-' || c == '!' || c == '~' || c == '"' || c == '\'' || c == '{' || c == '=' || c == '>';
    return !subtracts && found(lexer, EXCLUDED);
  }

  lexer->mark_end(lexer);
  bool has_line_break = false;
  while (is_blank(lexer->lookahead)) {
    if (lexer->lookahead == '\n') has_line_break = true;
    skip(lexer);
  }
  if (!is_mistake && valid[LINE_END]) {
    if (has_line_break) {
      if (starts_statement(lexer)) return found(lexer, LINE_END);
      return false;
    }
    if (lexer->eof(lexer)) return false;
  }
  if (lexer->lookahead == '*' && !is_mistake && valid[SPREAD]) {
    next(lexer);
    lexer->mark_end(lexer);
    while (is_blank(lexer->lookahead)) next(lexer);
    return (lexer->lookahead == ',' || lexer->lookahead == ')') && found(lexer, SPREAD);
  }
  if (lexer->lookahead == '/') {
    next(lexer);
    if (lexer->lookahead == '/' && !is_mistake && valid[LINE_END]) {
      // A comment at the end of the line, so the line break comes after it.
      while (!lexer->eof(lexer) && lexer->lookahead != '\n') next(lexer);
      return !lexer->eof(lexer) && starts_statement(lexer) && found(lexer, LINE_END);
    }
    return scan_block_comment(lexer);
  }
  return false;
}
