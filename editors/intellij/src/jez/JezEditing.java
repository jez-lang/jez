package jez;

import com.intellij.codeInsight.editorActions.SimpleTokenSetQuoteHandler;
import com.intellij.lang.ASTNode;
import com.intellij.lang.BracePair;
import com.intellij.lang.Commenter;
import com.intellij.lang.Language;
import com.intellij.lang.PairedBraceMatcher;
import com.intellij.lang.folding.FoldingBuilderEx;
import com.intellij.lang.folding.FoldingDescriptor;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import com.intellij.psi.codeStyle.FileTypeIndentOptionsProvider;
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtilCore;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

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

    private static String lineOf(Document document, int line) {
      return document.getCharsSequence().subSequence(document.getLineStartOffset(line), document.getLineEndOffset(line)).toString();
    }
  }

  static class IndentSize implements FileTypeIndentOptionsProvider {
    @Override public CommonCodeStyleSettings.IndentOptions createIndentOptions() {
      var options = new CommonCodeStyleSettings.IndentOptions();
      options.INDENT_SIZE = options.CONTINUATION_INDENT_SIZE = options.TAB_SIZE = INDENT;
      return options;
    }

    @Override public FileType getFileType() { return JezFileType.INSTANCE; }
    @Override public String getPreviewText() { return "fn main(): Unit = {\n  print(\"Hello\")\n}\n"; }
    @Override public void prepareForReformat(PsiFile file) {}

    static final class OfProjectFile extends IndentSize {
      @Override public FileType getFileType() { return ProjectFileType.INSTANCE; }
      @Override public String getPreviewText() { return "name = shop\nfolders {\n  source = src\n}\n"; }
    }
  }

  /** Brackets and comments that take more than one line, and the imports. */
  static final class Folding extends FoldingBuilderEx implements DumbAware {
    @Override public FoldingDescriptor[] buildFoldRegions(PsiElement root, Document document, boolean isQuick) {
      var result = new ArrayList<FoldingDescriptor>();
      var open = new ArrayDeque<PsiElement>();
      PsiElement firstImport = null, lastImport = null;
      for (var leaf = PsiTreeUtil.getDeepestFirst(root); leaf != null; leaf = PsiTreeUtil.nextLeaf(leaf)) {
        var type = PsiUtilCore.getElementType(leaf);
        if (type == JezLexer.OPEN_BRACE || type == JezLexer.OPEN_BRACKET || type == JezLexer.OPEN_PARENTHESIS) open.push(leaf);
        else if (type == JezLexer.CLOSE_BRACE || type == JezLexer.CLOSE_BRACKET || type == JezLexer.CLOSE_PARENTHESIS) {
          if (!open.isEmpty()) {
            var first = open.pop();
            add(result, document, first, leaf, first.getText() + "..." + leaf.getText());
          }
        } else if (type == JezLexer.BLOCK_COMMENT) add(result, document, leaf, leaf, "/*...*/");
        else if (type == JezLexer.KEYWORD && open.isEmpty() && leaf.textMatches("import")) {
          if (firstImport == null) firstImport = leaf;
          lastImport = leaf;
        }
      }
      if (firstImport != null && firstImport != lastImport) {
        int start = firstImport.getTextRange().getEndOffset() + 1, end = document.getLineEndOffset(document.getLineNumber(lastImport.getTextRange().getStartOffset()));
        if (start < end) result.add(new FoldingDescriptor(firstImport.getNode(), new TextRange(start, end), null, "..."));
      }
      return result.toArray(FoldingDescriptor.EMPTY_ARRAY);
    }

    private static void add(List<FoldingDescriptor> result, Document document, PsiElement first, PsiElement last, String text) {
      var range = new TextRange(first.getTextRange().getStartOffset(), last.getTextRange().getEndOffset());
      if (document.getLineNumber(range.getStartOffset()) < document.getLineNumber(range.getEndOffset())) result.add(new FoldingDescriptor(first.getNode(), range, null, text));
    }

    @Override public String getPlaceholderText(ASTNode node) { return "..."; }
    @Override public boolean isCollapsedByDefault(ASTNode node) { return false; }
  }
}
