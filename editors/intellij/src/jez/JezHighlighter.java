package jez;

import static com.intellij.openapi.editor.DefaultLanguageHighlighterColors.*;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.HighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import java.util.Map;

final class JezHighlighter extends SyntaxHighlighterBase {
  private static final Map<IElementType, TextAttributesKey> COLORS = Map.ofEntries(
      color(JezLexer.LINE_COMMENT, "LINE_COMMENT", LINE_COMMENT),
      color(JezLexer.BLOCK_COMMENT, "BLOCK_COMMENT", BLOCK_COMMENT),
      color(JezLexer.STRING, "STRING", STRING),
      color(JezLexer.CHARACTER, "CHARACTER", STRING),
      color(JezLexer.ESCAPE, "ESCAPE", VALID_STRING_ESCAPE),
      color(JezLexer.INSERTED, "INSERTED", IDENTIFIER),
      color(JezLexer.NUMBER, "NUMBER", NUMBER),
      color(JezLexer.KEYWORD, "KEYWORD", KEYWORD),
      color(JezLexer.ANNOTATION, "ANNOTATION", METADATA),
      color(JezLexer.TYPE, "TYPE", CLASS_REFERENCE),
      color(JezLexer.CALL, "CALL", FUNCTION_CALL),
      color(JezLexer.KEY, "KEY", INSTANCE_FIELD),
      color(JezLexer.OPERATOR, "OPERATOR", OPERATION_SIGN),
      color(JezLexer.OPEN_BRACE, "BRACES", BRACES), color(JezLexer.CLOSE_BRACE, "BRACES", BRACES),
      color(JezLexer.OPEN_BRACKET, "BRACKETS", BRACKETS), color(JezLexer.CLOSE_BRACKET, "BRACKETS", BRACKETS),
      color(JezLexer.OPEN_PARENTHESIS, "PARENTHESES", PARENTHESES), color(JezLexer.CLOSE_PARENTHESIS, "PARENTHESES", PARENTHESES),
      Map.entry(TokenType.BAD_CHARACTER, HighlighterColors.BAD_CHARACTER));

  private static Map.Entry<IElementType, TextAttributesKey> color(IElementType type, String name, TextAttributesKey like) {
    return Map.entry(type, TextAttributesKey.createTextAttributesKey("JEZ_" + name, like));
  }

  private final boolean isProjectFile;

  private JezHighlighter(boolean isProjectFile) { this.isProjectFile = isProjectFile; }

  @Override public Lexer getHighlightingLexer() { return new JezLexer(isProjectFile); }
  @Override public TextAttributesKey[] getTokenHighlights(IElementType type) { return pack(COLORS.get(type)); }

  static final class Factory extends SyntaxHighlighterFactory {
    @Override public SyntaxHighlighter getSyntaxHighlighter(Project project, VirtualFile file) {
      return new JezHighlighter(file != null && Jez.isProjectFile(file));
    }
  }
}
