package jez;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.TokenSet;
import java.util.Set;

/** Splits a file for the colors and the editor. The language server knows what the names mean. */
final class JezLexer extends LexerBase {
  static final class Kind extends IElementType {
    Kind(String name) { super(name, JezLanguage.INSTANCE); }
  }

  static final Kind LINE_COMMENT = new Kind("LINE_COMMENT"), BLOCK_COMMENT = new Kind("BLOCK_COMMENT");
  static final Kind STRING = new Kind("STRING"), CHARACTER = new Kind("CHARACTER"), ESCAPE = new Kind("ESCAPE");
  /** `$name` or `${...}` in a string. */
  static final Kind INSERTED = new Kind("INSERTED");
  static final Kind NUMBER = new Kind("NUMBER"), KEYWORD = new Kind("KEYWORD"), ANNOTATION = new Kind("ANNOTATION");
  static final Kind TYPE = new Kind("TYPE"), CALL = new Kind("CALL"), FUNCTION = new Kind("FUNCTION"), NAME = new Kind("NAME"), KEY = new Kind("KEY");
  static final Kind OPERATOR = new Kind("OPERATOR"), SEPARATOR = new Kind("SEPARATOR");
  static final Kind OPEN_BRACE = new Kind("{"), CLOSE_BRACE = new Kind("}");
  static final Kind OPEN_BRACKET = new Kind("["), CLOSE_BRACKET = new Kind("]");
  static final Kind OPEN_PARENTHESIS = new Kind("("), CLOSE_PARENTHESIS = new Kind(")");

  static final TokenSet COMMENTS = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT);
  static final TokenSet STRINGS = TokenSet.create(STRING, CHARACTER, ESCAPE);

  private static final Set<String> KEYWORDS = Set.of(
      "vl", "mt", "fn", "type", "record", "class", "trait", "enum", "object", "extension", "extends",
      "if", "else", "match", "case", "for", "yield", "while", "repeat", "import",
      "private", "override", "infix", "weak", "this", "super", "true", "false");

  // The states between two tokens.
  private static final int CODE = 0, IN_TEXT = 1, IN_LONG_TEXT = 2;

  private final boolean isProjectFile;
  private CharSequence text = "";
  private int start, end, limit, state, nextState;
  private IElementType type;

  /** `project.jp` has comments with `#`, and keys instead of keywords. */
  JezLexer(boolean isProjectFile) { this.isProjectFile = isProjectFile; }

  @Override public void start(CharSequence buffer, int from, int to, int initialState) {
    text = buffer;
    end = from;
    limit = to;
    state = nextState = initialState;
    advance();
  }

  @Override public int getState() { return state; }
  @Override public IElementType getTokenType() { return type; }
  @Override public int getTokenStart() { return start; }
  @Override public int getTokenEnd() { return end; }
  @Override public CharSequence getBufferSequence() { return text; }
  @Override public int getBufferEnd() { return limit; }

  @Override public void advance() {
    start = end;
    state = nextState;
    type = start >= limit ? null : state == CODE ? code() : string();
  }

  private char at(int offset) { return offset >= 0 && offset < limit ? text.charAt(offset) : '\0'; }

  private boolean startsWith(String what, int offset) {
    for (int i = 0; i < what.length(); i++) if (at(offset + i) != what.charAt(i)) return false;
    return true;
  }

  private static boolean isNameStart(char c) { return c == '_' || Character.isLetter(c); }
  private static boolean isNamePart(char c) { return c == '_' || Character.isLetterOrDigit(c); }

  private int nameEnd(int from) {
    while (from < limit && isNamePart(text.charAt(from))) from++;
    return from;
  }

  private IElementType code() {
    char c = at(start);
    end = start + 1;
    if (Character.isWhitespace(c)) {
      while (end < limit && Character.isWhitespace(text.charAt(end))) end++;
      return TokenType.WHITE_SPACE;
    }
    if (startsWith("//", start) || (isProjectFile && c == '#')) {
      while (end < limit && text.charAt(end) != '\n') end++;
      return LINE_COMMENT;
    }
    if (!isProjectFile && startsWith("/*", start)) {
      end = commentEnd(start);
      return BLOCK_COMMENT;
    }
    if (c == '"') {
      boolean isLong = startsWith("\"\"\"", start);
      if (isLong) end = start + 3;
      nextState = isLong ? IN_LONG_TEXT : IN_TEXT;
      return STRING;
    }
    if (c == '\'' && !isProjectFile) {
      while (end < limit && text.charAt(end) != '\n') {
        char next = text.charAt(end++);
        if (next == '\\' && at(end) != '\n' && end < limit) end++;
        else if (next == '\'' && end > start + 2) break;
      }
      return CHARACTER;
    }
    if (isProjectFile && startsWith("${", start)) {
      while (end < limit && at(end - 1) != '}' && text.charAt(end) != '\n') end++;
      return INSERTED;
    }
    if (c >= '0' && c <= '9') return number();
    if (c == '`') {
      while (end < limit && text.charAt(end) != '\n') if (text.charAt(end++) == '`') break;
      return NAME;
    }
    if (c == '@' && isNameStart(at(end))) {
      end = nameEnd(end);
      return ANNOTATION;
    }
    if (isNameStart(c)) return name();
    return switch (c) {
      case '{' -> OPEN_BRACE;
      case '}' -> CLOSE_BRACE;
      case '[' -> OPEN_BRACKET;
      case ']' -> CLOSE_BRACKET;
      case '(' -> OPEN_PARENTHESIS;
      case ')' -> CLOSE_PARENTHESIS;
      case ',', '.', ':', ';' -> SEPARATOR;
      default -> "=<>!+-*/%&|^~?@".indexOf(c) >= 0 ? OPERATOR : TokenType.BAD_CHARACTER;
    };
  }

  /** Comments can contain others. */
  private int commentEnd(int at) {
    int depth = 0;
    while (at < limit) {
      if (startsWith("/*", at)) { depth++; at += 2; }
      else if (startsWith("*/", at)) { depth--; at += 2; if (depth == 0) return at; }
      else at++;
    }
    return limit;
  }

  /** The units that can have a space in front of them. */
  private static final java.util.Set<String> UNITS = java.util.Set.of(
    "nanosecond", "nanoseconds", "microsecond", "microseconds", "millisecond", "milliseconds", "second", "seconds",
    "minute", "minutes", "hour", "hours", "day", "days", "week", "weeks", "month", "months", "year", "years",
    "meter", "meters", "kilometer", "kilometers", "centimeter", "centimeters", "millimeter", "millimeters",
    "gram", "grams", "kilogram", "kilograms", "liter", "liters", "byte", "bytes", "degree", "degrees", "radian", "radians");

  private IElementType number() {
    if (at(start) == '0' && (at(end) == 'x' || at(end) == 'X')) {
      end = nameEnd(end);
      return NUMBER;
    }
    digits();
    // A version has more than one dot, and `1.max(2)` calls a method.
    while (at(end) == '.' && Character.isDigit(at(end + 1))) { end++; digits(); if (!isProjectFile) break; }
    if (at(end) == 'e' || at(end) == 'E') {
      int digit = at(end + 1) == '+' || at(end + 1) == '-' ? end + 2 : end + 1;
      if (Character.isDigit(at(digit))) { end = digit; digits(); }
    }
    int digitsEnd = end;
    end = nameEnd(end); // `L`, or a unit as in `10s`
    // `20km/h`
    boolean hasUnit = end > digitsEnd && at(digitsEnd) != 'L' && at(digitsEnd) != 'f';
    while (hasUnit && !isProjectFile && (at(end) == '/' || at(end) == '*') && isNameStart(at(end + 1))) end = nameEnd(end + 1);
    if (end == digitsEnd && !isProjectFile) {
      // `1 day`
      int word = end;
      while (at(word) == ' ' || at(word) == '\t') word++;
      int wordEnd = nameEnd(word);
      if (word > end && UNITS.contains(text.subSequence(word, wordEnd).toString())) end = wordEnd;
    }
    return NUMBER;
  }

  private void digits() { while (Character.isDigit(at(end)) || at(end) == '_') end++; }

  private IElementType name() {
    end = nameEnd(end);
    if (isProjectFile) {
      while (at(end) == '-' && isNamePart(at(end + 1))) end = nameEnd(end + 1);
      int next = end;
      while (at(next) == ' ') next++;
      return at(next) == '=' || at(next) == ':' || at(next) == '{' ? KEY : NAME;
    }
    String word = text.subSequence(start, end).toString();
    if (KEYWORDS.contains(word) && at(start - 1) != '.') return KEYWORD;
    if (word.equals("unit") && startsUnit()) return KEYWORD;
    if ((word.equals("in") || word.equals("between") || word.equals("and")) && Character.isWhitespace(at(start - 1)) && Character.isWhitespace(at(end))) return KEYWORD;
    if (followsFn()) return FUNCTION;
    if (Character.isUpperCase(word.charAt(0))) return TYPE;
    return at(end) == '(' ? CALL : NAME;
  }

  /** Whether a definition such as `unit mile = 1609.344m` starts here. */
  private boolean startsUnit() {
    int name = end;
    while (at(name) == ' ') name++;
    if (name == end || !isNameStart(at(name))) return false;
    int next = nameEnd(name);
    while (at(next) == ' ') next++;
    return at(next) == '=' && at(next + 1) != '=';
  }

  /** Whether this is the name of a new function. */
  private boolean followsFn() {
    int before = start - 1;
    while (at(before) == ' ') before--;
    return before < start - 1 && at(before) == 'n' && at(before - 1) == 'f' && !isNamePart(at(before - 2)) && at(before - 2) != '.';
  }

  private IElementType string() {
    boolean isLong = state == IN_LONG_TEXT;
    char c = at(start);
    end = start + 1;
    if (!isLong && c == '\n') {
      // Nobody has closed it.
      nextState = CODE;
      return code();
    }
    if (isLong ? startsWith("\"\"\"", start) && at(start + 3) != '"' : c == '"') {
      if (isLong) end = start + 3;
      nextState = CODE;
      return STRING;
    }
    if (c == '\\' && (isLong ? at(end) == '$' : at(end) != '\n' && end < limit)) {
      boolean isCode = at(end) == 'u';
      end++;
      if (isCode) for (int i = 0; i < 4 && Character.digit(at(end), 16) >= 0; i++) end++;
      return ESCAPE;
    }
    if (isInserted(start)) {
      end = at(end) == '{' ? insertedEnd(end + 1) : nameEnd(end);
      return INSERTED;
    }
    while (end < limit && !isSpecial(end, isLong)) end++;
    return STRING;
  }

  private boolean isInserted(int offset) {
    return !isProjectFile && at(offset) == '$' && (at(offset + 1) == '{' || isNameStart(at(offset + 1)));
  }

  private boolean isSpecial(int offset, boolean isLong) {
    char c = at(offset);
    if (isInserted(offset)) return true;
    return isLong ? startsWith("\"\"\"", offset) || (c == '\\' && at(offset + 1) == '$') : c == '"' || c == '\\' || c == '\n';
  }

  /** Where the code in `${...}` ends. While somebody still writes it, that is the end of the line. */
  private int insertedEnd(int from) {
    int found = closingBrace(from);
    if (found >= 0) return found;
    int at = from;
    while (at < limit && text.charAt(at) != '\n') at++;
    return at;
  }

  /** The offset after the brace that closes the code, which can have strings and braces too, or -1. */
  private int closingBrace(int at) {
    int depth = 1;
    while (at < limit) {
      char c = text.charAt(at++);
      if (c == '{') depth++;
      else if (c == '}') { if (--depth == 0) return at; }
      else if (c == '\'') {
        if (at(at) == '\\' && at(at + 2) == '\'') at += 3;
        else if (at(at + 1) == '\'') at += 2;
      } else if (c == '"') {
        while (at < limit && text.charAt(at) != '"' && text.charAt(at) != '\n') {
          if (at(at) == '\\') at += 2;
          else if (isInserted(at) && at(at + 1) == '{') {
            at = closingBrace(at + 2);
            if (at < 0) return -1;
          } else at++;
        }
        if (at(at) == '"') at++;
      }
    }
    return -1;
  }
}
