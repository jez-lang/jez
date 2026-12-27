package jez;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtilCore;
import java.util.regex.Pattern;

/** Finds the functions that `jez` can start. */
final class JezCode {
  private static final Pattern MAIN = Pattern.compile("(?m)^fn main\\s*\\("), TEST = Pattern.compile("(?m)^@test\\b");

  private JezCode() {}

  static boolean hasMain(PsiFile file) { return MAIN.matcher(file.getText()).find(); }
  static boolean hasTests(PsiFile file) { return TEST.matcher(file.getText()).find(); }

  private static boolean isAtLineStart(PsiElement leaf) {
    int offset = leaf.getTextRange().getStartOffset();
    return offset == 0 || leaf.getContainingFile().getViewProvider().getContents().charAt(offset - 1) == '\n';
  }

  /** Whether this is the `fn` of `fn main`. */
  static boolean isMain(PsiElement leaf) {
    return PsiUtilCore.getElementType(leaf) == JezLexer.KEYWORD && leaf.textMatches("fn") && isAtLineStart(leaf) && "main".equals(nameAfter(leaf));
  }

  /** The name of the function if this is its `@test`, or null. */
  static String testAt(PsiElement leaf) {
    if (PsiUtilCore.getElementType(leaf) != JezLexer.ANNOTATION || !leaf.textMatches("@test") || !isAtLineStart(leaf)) return null;
    for (var next = PsiTreeUtil.nextCodeLeaf(leaf); next != null; next = PsiTreeUtil.nextCodeLeaf(next))
      if (PsiUtilCore.getElementType(next) == JezLexer.KEYWORD && next.textMatches("fn")) return nameAfter(next);
    return null;
  }

  private static String nameAfter(PsiElement leaf) {
    var next = PsiTreeUtil.nextCodeLeaf(leaf);
    return next == null ? null : next.getText();
  }

  /** The name of the test around this place, or null. */
  static String testAround(PsiElement place) {
    for (var leaf = PsiTreeUtil.getDeepestFirst(place); leaf != null; leaf = PsiTreeUtil.prevLeaf(leaf)) {
      var found = testAt(leaf);
      if (found != null) return found;
      // Only the `fn` of the test itself is between the place and its annotation.
      if (PsiUtilCore.getElementType(leaf) == JezLexer.KEYWORD && isAtLineStart(leaf)) {
        var before = PsiTreeUtil.prevCodeLeaf(leaf);
        while (before != null && !isAtLineStart(before)) before = PsiTreeUtil.prevCodeLeaf(before);
        return before == null ? null : testAt(before);
      }
    }
    return null;
  }
}
