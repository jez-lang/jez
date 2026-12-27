package jez;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileTypes.ExtensionFileNameMatcher;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;
import kotlin.coroutines.Continuation;

/** What happens when a project opens. */
final class JezStart implements ProjectActivity {
  /** The file that a new project shows. */
  static final Key<Path> FIRST_FILE = Key.create("jez.first.file");

  private static final AtomicBoolean HAS_ASKED = new AtomicBoolean();

  @Override public Object execute(Project project, Continuation<? super Unit> continuation) {
    var first = project.getUserData(FIRST_FILE);
    if (first != null) {
      project.putUserData(FIRST_FILE, null);
      ApplicationManager.getApplication().invokeLater(() -> {
        var file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(first);
        if (file != null) new OpenFileDescriptor(project, file).navigate(true);
      }, project.getDisposed());
    }
    // IntelliJ prefers a file type that somebody has made by hand, and then nothing of the plugin works in `.jez` files.
    var other = other();
    if (other != null && HAS_ASKED.compareAndSet(false, true))
      new Notification("jez", "jez files belong to another file type", "The file type '" + other.getName() + "' from your settings hides the colors, the indentation and the run buttons of the jez plugin.", NotificationType.WARNING)
          .addAction(NotificationAction.createSimpleExpiring("Use the plugin", JezStart::takeOver))
          .notify(project);
    return Unit.INSTANCE;
  }

  /** The type that has `.jez` files instead of the plugin's, or null. */
  static FileType other() {
    var type = FileTypeManager.getInstance().getFileTypeByFileName("main.jez");
    return type == JezFileType.INSTANCE ? null : type;
  }

  static void takeOver() {
    var other = other();
    if (other == null) return;
    var files = new ExtensionFileNameMatcher("jez");
    WriteAction.run(() -> {
      FileTypeManager.getInstance().removeAssociation(other, files);
      FileTypeManager.getInstance().associate(JezFileType.INSTANCE, files);
    });
  }
}
