package jez;

import com.intellij.ide.util.projectWizard.WizardContext;
import com.intellij.ide.wizard.AbstractNewProjectWizardStep;
import com.intellij.ide.wizard.NewProjectWizardBaseData;
import com.intellij.ide.wizard.NewProjectWizardStep;
import com.intellij.ide.wizard.language.LanguageGeneratorNewProjectWizard;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.startup.StartupManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import javax.swing.Icon;

/** jez in File | New | Project. It makes the same files as `jez new`, which only takes a folder that is empty. */
final class JezNewProject implements LanguageGeneratorNewProjectWizard {
  @Override public String getName() { return "jez"; }
  @Override public Icon getIcon() { return JezFileType.ICON; }
  @Override public int getOrdinal() { return 500; }
  @Override public boolean isEnabled(WizardContext context) { return context.isCreatingNewProject(); }
  @Override public NewProjectWizardStep createStep(NewProjectWizardStep parent) { return new Step(parent); }

  /** A name that `project.jp` allows. */
  static String nameFor(String name) {
    // Letters with accents become those without.
    var plain = Normalizer.normalize(name.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    var result = plain.replaceAll("[^a-z0-9_-]+", "-").replaceAll("^[^a-z]+|-+$", "");
    return result.isEmpty() ? "program" : result;
  }

  private static final class Step extends AbstractNewProjectWizardStep {
    Step(NewProjectWizardStep parent) { super(parent); }

    @Override public void setupProject(Project project) {
      var data = NewProjectWizardBaseData.getBaseData(this);
      if (data == null) return;
      var folder = Path.of(data.getContentEntryPath());
      try {
        write(folder.resolve(Jez.PROJECT_FILE), "name = " + nameFor(data.getName()) + "\nversion = 0.1.0\nmain = src/main.jez\n");
        write(folder.resolve("src/main.jez"), "fn greeting(name: String): String = \"Hello, $name!\"\n\nfn main(): Unit = print(greeting(\"jez\"))\n");
        write(folder.resolve(".gitignore"), "build/\n");
      } catch (IOException e) {
        Messages.showErrorDialog(project, "The files of the project can't be written: " + e.getMessage(), "jez");
        return;
      }
      var root = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder);
      if (root == null) return;
      // Build Project needs a module. The program that jez builds isn't worth searching.
      var module = WriteAction.compute(() -> ModuleManager.getInstance(project).newModule(folder.resolve(".idea").resolve(data.getName() + ".iml"), "EMPTY_MODULE"));
      ModuleRootModificationUtil.updateModel(module, model -> model.addContentEntry(root).addExcludeFolder(VfsUtilCore.pathToUrl(folder.resolve("build").toString())));
      StartupManager.getInstance(project).runAfterOpened(() -> ApplicationManager.getApplication().invokeLater(() -> {
        var main = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder.resolve("src/main.jez"));
        if (main != null) new OpenFileDescriptor(project, main).navigate(true);
      }, project.getDisposed()));
    }

    private static void write(Path file, String text) throws IOException {
      if (Files.exists(file)) return;
      Files.createDirectories(file.getParent());
      Files.writeString(file, text);
    }
  }
}
