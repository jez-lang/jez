package jez;

import com.intellij.execution.lineMarker.ExecutorAction;
import com.intellij.execution.lineMarker.RunLineMarkerContributor;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.DumbAware;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiUtilCore;

/** The arrows next to `fn main`, `@test` and the name in `project.jp`. */
final class JezRunMarkers extends RunLineMarkerContributor implements DumbAware {
  @Override public Info getInfo(PsiElement leaf) {
    var isTest = JezCode.testAt(leaf) != null;
    if (!isTest && !JezCode.isMain(leaf) && !isName(leaf)) return null;
    return new Info(isTest ? AllIcons.RunConfigurations.TestState.Run : AllIcons.Actions.Execute, ExecutorAction.getActions(), null);
  }

  private static boolean isName(PsiElement leaf) {
    if (PsiUtilCore.getElementType(leaf) != JezLexer.KEY || !leaf.textMatches("name")) return false;
    var file = leaf.getContainingFile().getOriginalFile().getVirtualFile();
    var before = leaf.getContainingFile().getText().substring(0, leaf.getTextRange().getStartOffset());
    return file != null && Jez.isProjectFile(file) && !before.contains("{") && file.isInLocalFileSystem() && Jez.hasMain(file.toNioPath().getParent());
  }
}
