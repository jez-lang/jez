package jez;

import com.intellij.codeInsight.editorActions.SimpleTokenSetQuoteHandler;
import com.intellij.lang.BracePair;
import com.intellij.lang.Commenter;
import com.intellij.lang.Language;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import com.intellij.psi.codeStyle.FileTypeIndentOptionsProvider;
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider;
import com.intellij.psi.tree.IElementType;

/** What the editor does while somebody types. The style is that of `jez format`. */
final class JezEditing {
  private static final int INDENT = 2;

  private JezEditing() {}

  static final class Comments implements Commenter {
    @Override public String getLineCommentPrefix() { return "//"; }
    @Override public String getBlockCommentPrefix() { return "/*"; }
    @Override public String getBlockCommentSuffix() { return "*/"; }
    @Override public String getCommentedBlockCommentPrefix() { return null; }
    @Override public String getCommentedBlockCommentSuffix() { return null; }
  }

  static final class Braces implements PairedBraceMatcher {
    private static final BracePair[] PAIRS = {
      new BracePair(JezLexer.OPEN_BRACE, JezLexer.CLOSE_BRACE, true),
      new BracePair(JezLexer.OPEN_BRACKET, JezLexer.CLOSE_BRACKET, false),
      new BracePair(JezLexer.OPEN_PARENTHESIS, JezLexer.CLOSE_PARENTHESIS, false),
    };

    @Override public BracePair[] getPairs() { return PAIRS; }
    @Override public boolean isPairedBracesAllowedBeforeType(IElementType left, IElementType next) { return true; }
    @Override public int getCodeConstructStart(PsiFile file, int openingBraceOffset) { return openingBraceOffset; }
  }

  static final class Quotes extends SimpleTokenSetQuoteHandler {
    Quotes() { super(JezLexer.STRING, JezLexer.CHARACTER); }
  }

  /** A line starts below the one before it, and two spaces further after an opening bracket. */
  static final class LineIndent implements LineIndentProvider {
    @Override public boolean isSuitableFor(Language language) {
      return language == JezLanguage.INSTANCE || language == JezLanguage.OfProjectFile.INSTANCE;
    }

    @Override public String getLineIndent(Project project, Editor editor, Language language, int offset) {
      if (!isSuitableFor(language)) return null;
      var document = editor.getDocument();
      var text = document.getCharsSequence();
      int line = document.getLineNumber(Math.min(offset, text.length()));
      int before = line - 1;
      while (before >= 0 && lineOf(document, before).isBlank()) before--;
      if (before < 0) return "";
      var previous = lineOf(document, before);
      int width = previous.length() - previous.stripLeading().length();
      var code = previous.replaceFirst("\\s//.*$", "").stripTrailing();
      if (code.endsWith("{") || code.endsWith("(") || code.endsWith("[") || code.endsWith("=>") && code.contains("{")) width += INDENT;
      var own = lineOf(document, line).stripLeading();
      if (own.startsWith("}") || own.startsWith(")") || own.startsWith("]")) width -= INDENT;
      return " ".repeat(Math.max(width, 0));
    }

    private static String lineOf(com.intellij.openapi.editor.Document document, int line) {
      return document.getCharsSequence().subSequence(document.getLineStartOffset(line), document.getLineEndOffset(line)).toString();
    }
  }

  static final class IndentSize implements FileTypeIndentOptionsProvider {
    @Override public CommonCodeStyleSettings.IndentOptions createIndentOptions() {
      var options = new CommonCodeStyleSettings.IndentOptions();
      options.INDENT_SIZE = options.CONTINUATION_INDENT_SIZE = options.TAB_SIZE = INDENT;
      return options;
    }

    @Override public FileType getFileType() { return JezFileType.INSTANCE; }
    @Override public String getPreviewText() { return "fn main(): Unit = {\n  print(\"Hello\")\n}\n"; }
    @Override public void prepareForReformat(PsiFile file) {}
  }
}
