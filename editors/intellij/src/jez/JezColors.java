package jez;

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import java.util.List;

/** The colors, whose usual values are in `resources/colors`. What has none there looks as in other languages. */
final class JezColors {
  static final TextAttributesKey
      LINE_COMMENT = key("LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT),
      BLOCK_COMMENT = key("BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT),
      STRING = key("STRING", DefaultLanguageHighlighterColors.STRING),
      ESCAPE = key("ESCAPE", DefaultLanguageHighlighterColors.VALID_STRING_ESCAPE),
      INSERTED = key("INSERTED", DefaultLanguageHighlighterColors.TEMPLATE_LANGUAGE_COLOR),
      NUMBER = key("NUMBER", DefaultLanguageHighlighterColors.NUMBER),
      KEYWORD = key("KEYWORD", DefaultLanguageHighlighterColors.KEYWORD),
      ANNOTATION = key("ANNOTATION", DefaultLanguageHighlighterColors.METADATA),
      OPERATOR = key("OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN),
      BRACES = key("BRACES", DefaultLanguageHighlighterColors.BRACES),
      BRACKETS = key("BRACKETS", DefaultLanguageHighlighterColors.BRACKETS),
      PARENTHESES = key("PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES),
      FUNCTION = key("FUNCTION", DefaultLanguageHighlighterColors.FUNCTION_DECLARATION),
      CALL = key("CALL", DefaultLanguageHighlighterColors.FUNCTION_CALL),
      TYPE = key("TYPE", DefaultLanguageHighlighterColors.CLASS_REFERENCE),
      TRAIT = key("TRAIT", DefaultLanguageHighlighterColors.INTERFACE_NAME),
      TYPE_PARAMETER = key("TYPE_PARAMETER", DefaultLanguageHighlighterColors.CLASS_REFERENCE),
      CASE = key("CASE", DefaultLanguageHighlighterColors.CONSTANT),
      PARAMETER = key("PARAMETER", DefaultLanguageHighlighterColors.PARAMETER),
      VARIABLE = key("VARIABLE", DefaultLanguageHighlighterColors.LOCAL_VARIABLE),
      CHANGEABLE = key("CHANGEABLE", DefaultLanguageHighlighterColors.REASSIGNED_LOCAL_VARIABLE),
      FIELD = key("FIELD", DefaultLanguageHighlighterColors.INSTANCE_FIELD),
      KEY = key("KEY", DefaultLanguageHighlighterColors.INSTANCE_FIELD);

  private JezColors() {}

  private static TextAttributesKey key(String name, TextAttributesKey like) { return TextAttributesKey.createTextAttributesKey("JEZ_" + name, like); }

  /** For what the language server knows about a name. */
  static TextAttributesKey of(String type, List<String> modifiers) {
    return switch (type) {
      case "type", "class", "enum" -> TYPE;
      case "interface" -> TRAIT;
      case "typeParameter" -> TYPE_PARAMETER;
      case "enumMember" -> CASE;
      case "parameter" -> PARAMETER;
      case "variable" -> modifiers.contains("mutable") ? CHANGEABLE : VARIABLE;
      case "property" -> FIELD;
      case "number" -> NUMBER;
      case "function", "method" -> modifiers.contains("declaration") ? FUNCTION : CALL;
      default -> null;
    };
  }
}
