package jez;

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
      Map.entry(JezLexer.LINE_COMMENT, JezColors.LINE_COMMENT),
      Map.entry(JezLexer.BLOCK_COMMENT, JezColors.BLOCK_COMMENT),
      Map.entry(JezLexer.STRING, JezColors.STRING),
      Map.entry(JezLexer.CHARACTER, JezColors.STRING),
      Map.entry(JezLexer.ESCAPE, JezColors.ESCAPE),
      Map.entry(JezLexer.INSERTED, JezColors.INSERTED),
      Map.entry(JezLexer.NUMBER, JezColors.NUMBER),
      Map.entry(JezLexer.KEYWORD, JezColors.KEYWORD),
      Map.entry(JezLexer.ANNOTATION, JezColors.ANNOTATION),
      Map.entry(JezLexer.TYPE, JezColors.TYPE),
      Map.entry(JezLexer.FUNCTION, JezColors.FUNCTION),
      Map.entry(JezLexer.CALL, JezColors.CALL),
      Map.entry(JezLexer.KEY, JezColors.KEY),
      Map.entry(JezLexer.OPERATOR, JezColors.OPERATOR),
      Map.entry(JezLexer.OPEN_BRACE, JezColors.BRACES), Map.entry(JezLexer.CLOSE_BRACE, JezColors.BRACES),
      Map.entry(JezLexer.OPEN_BRACKET, JezColors.BRACKETS), Map.entry(JezLexer.CLOSE_BRACKET, JezColors.BRACKETS),
      Map.entry(JezLexer.OPEN_PARENTHESIS, JezColors.PARENTHESES), Map.entry(JezLexer.CLOSE_PARENTHESIS, JezColors.PARENTHESES),
      Map.entry(TokenType.BAD_CHARACTER, HighlighterColors.BAD_CHARACTER));

  private final boolean isProjectFile;

  JezHighlighter(boolean isProjectFile) { this.isProjectFile = isProjectFile; }

  @Override public Lexer getHighlightingLexer() { return new JezLexer(isProjectFile); }
  @Override public TextAttributesKey[] getTokenHighlights(IElementType type) { return pack(COLORS.get(type)); }

  static final class Factory extends SyntaxHighlighterFactory {
    @Override public SyntaxHighlighter getSyntaxHighlighter(Project project, VirtualFile file) {
      return new JezHighlighter(file != null && Jez.isProjectFile(file));
    }
  }
}
