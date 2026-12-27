package jez;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationType;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.platform.lsp.api.LspClient;
import com.intellij.platform.lsp.api.LspClientManager;
import com.intellij.platform.lsp.api.LspIntegrationProvider;
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor;
import com.intellij.platform.lsp.api.customization.LspCustomization;
import com.intellij.platform.lsp.api.customization.LspFormattingCustomizer;
import com.intellij.platform.lsp.api.customization.LspFormattingSupport;
import com.intellij.platform.lsp.api.customization.LspRenameCustomizer;
import com.intellij.platform.lsp.api.customization.LspRenameSupport;
import com.intellij.platform.lsp.api.customization.LspSemanticTokensCustomizer;
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport;
import com.intellij.platform.lsp.api.lsWidget.LspClientWidgetItem;
import com.intellij.psi.PsiFile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import kotlin.Unit;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;

/** Starts `jez lsp`, which is a part of the compiler. */
final class JezServer extends ProjectWideLspClientDescriptor {
  private JezServer(Project project) { super(project, "jez"); }

  private static boolean isKnown(VirtualFile file) { return Jez.isSource(file) || Jez.isProjectFile(file); }

  @Override public boolean isSupportedFile(VirtualFile file) { return isKnown(file); }
  @Override public String getLanguageId(VirtualFile file) { return "jez"; }

  @Override public GeneralCommandLine createCommandLine() throws ExecutionException {
    var folder = getProject().getBasePath();
    return Jez.command(Path.of(folder != null ? folder : System.getProperty("user.home")), List.of("lsp"));
  }

  // IntelliJ only asks the server for these if it doesn't know the language itself.
  private final LspCustomization customization = new LspCustomization() {
    @Override public LspSemanticTokensCustomizer getSemanticTokensCustomizer() {
      return new LspSemanticTokensSupport() {
        @Override public boolean shouldAskServerForSemanticTokens(PsiFile file) { return true; }
        @Override public TextAttributesKey getTextAttributesKey(String type, List<String> modifiers) { return JezColors.of(type, modifiers); }
      };
    }

    @Override public LspRenameCustomizer getRenameCustomizer() {
      return new LspRenameSupport() {
        @Override public boolean shouldRunRename(PsiFile file) { return true; }
      };
    }

    @Override public LspFormattingCustomizer getFormattingCustomizer() {
      return new LspFormattingSupport() {
        @Override public boolean shouldFormatThisFileExclusivelyByServer(VirtualFile file, boolean canFormatItself, boolean serverWantsTo) {
          return Jez.isSource(file);
        }
      };
    }
  };

  @Override public LspCustomization getLspCustomization() { return customization; }

  static void restartAll() {
    for (var project : ProjectManager.getInstance().getOpenProjects())
      LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(Support.class);
  }

  static final class Support implements LspIntegrationProvider {
    @Override public void fileOpened(Project project, VirtualFile file, LspClientStarter starter) {
      if (!isKnown(file)) return;
      try {
        Jez.find();
        starter.ensureClientStarted(new JezServer(project));
      } catch (ExecutionException e) {
        tellMissing(project, e.getMessage());
      }
    }

    private static final Key<Boolean> HAS_TOLD = Key.create("jez.missing");

    private static void tellMissing(Project project, String message) {
      if (project.getUserData(HAS_TOLD) != null) return;
      project.putUserData(HAS_TOLD, true);
      new Notification("jez", "The plugin needs the jez command", message, NotificationType.WARNING)
          .addAction(NotificationAction.createSimple("How to install it", () -> BrowserUtil.browse(Jez.INSTALL_PAGE)))
          .addAction(NotificationAction.createSimple("Settings", () -> ShowSettingsUtil.getInstance().showSettingsDialog(project, JezSettings.Page.class)))
          .notify(project);
    }

    @Override public LspClientWidgetItem createWidgetItem(LspClient client, VirtualFile current) {
      return new LspClientWidgetItem(client, current, JezFileType.ICON, JezSettings.Page.class);
    }
  }

  /** Tells the server about files that change outside of the editor, for example when Git changes the branch. */
  static final class ChangedFiles implements BulkFileListener {
    private final Project project;

    ChangedFiles(Project project) { this.project = project; }

    @Override public void after(List<? extends VFileEvent> events) {
      var changes = new ArrayList<FileEvent>();
      for (var event : events) {
        var path = event.getPath();
        if (!path.endsWith(".jez") && !path.endsWith("/" + Jez.PROJECT_FILE) && !path.endsWith("/project.lock")) continue;
        var type = event instanceof VFileCreateEvent ? FileChangeType.Created : event instanceof VFileDeleteEvent ? FileChangeType.Deleted : FileChangeType.Changed;
        changes.add(new FileEvent(Path.of(path).toUri().toString(), type));
      }
      if (changes.isEmpty()) return;
      for (var client : LspClientManager.getInstance(project).getClients(Support.class))
        client.sendNotification(one -> {
          one.getWorkspaceService().didChangeWatchedFiles(new DidChangeWatchedFilesParams(changes));
          return Unit.INSTANCE;
        });
    }
  }
}
