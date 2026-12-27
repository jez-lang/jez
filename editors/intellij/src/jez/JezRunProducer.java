package jez;

import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.actions.LazyRunConfigurationProducer;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.Ref;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import java.nio.file.Path;

/** Chooses what to run for a place in a file, or for a file or folder in the project's tree. */
final class JezRunProducer extends LazyRunConfigurationProducer<JezRun> implements DumbAware {
  private record Choice(String command, String target, Path folder) {}

  @Override public ConfigurationFactory getConfigurationFactory() { return JezRunType.get(); }

  private static Choice choose(ConfigurationContext context) {
    var place = context.getPsiLocation();
    if (place == null) return null;
    if (place instanceof PsiDirectory directory) {
      var folder = directory.getVirtualFile();
      return folder.isInLocalFileSystem() && folder.findChild(Jez.PROJECT_FILE) != null ? ofProject(folder.toNioPath()) : null;
    }
    var source = place.getContainingFile();
    var file = source == null ? null : source.getOriginalFile().getVirtualFile();
    if (file == null || !file.isInLocalFileSystem()) return null;
    var path = file.toNioPath();
    if (Jez.isProjectFile(file)) return ofProject(path.getParent());
    if (!Jez.isSource(file)) return null;
    var project = Jez.projectOf(path);
    var folder = project != null ? project : path.getParent();
    var name = folder.relativize(path).toString().replace('\\', '/');
    // Without a project, only a whole file has tests.
    var test = place == source ? null : JezCode.testAround(place);
    if (test != null) return new Choice(JezRun.TEST, project != null ? test : name, folder);
    if (JezCode.hasMain(source)) return new Choice(JezRun.RUN, name, folder);
    return JezCode.hasTests(source) ? new Choice(JezRun.TEST, name, folder) : null;
  }

  private static Choice ofProject(Path folder) { return new Choice(Jez.hasMain(folder) ? JezRun.RUN : JezRun.TEST, "", folder); }

  @Override protected boolean setupConfigurationFromContext(JezRun run, ConfigurationContext context, Ref<PsiElement> source) {
    var choice = choose(context);
    if (choice == null) return false;
    var options = run.options();
    options.setCommand(choice.command);
    options.setTarget(choice.target);
    options.setFolder(choice.folder.toString());
    run.setGeneratedName();
    return true;
  }

  @Override public boolean isConfigurationFromContext(JezRun run, ConfigurationContext context) {
    var choice = choose(context);
    var options = run.options();
    return choice != null && options.getCommand().equals(choice.command) && options.getTarget().equals(choice.target) && run.folder().equals(choice.folder);
  }
}
