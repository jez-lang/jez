package jez;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PathEnvironmentVariableUtil;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The `jez` command, and the projects that it knows. */
final class Jez {
  static final String PROJECT_FILE = "project.jp";

  static final String INSTALL_PAGE = "https://jez-lang.github.io/jez/start/first-program/";

  /** An error is `src/main.jez:3:9: what is wrong`. */
  static final Pattern PLACE = Pattern.compile("^\\s*(\\S.*?\\.(?:jez|jp)):(\\d+):(\\d+)(?:: (.*))?");

  private static final Pattern MAIN = Pattern.compile("(?m)^\\s*main\\s*[=:]");

  /** The archive for all systems has a script for Windows, and the installer a program. */
  private static final List<String> NAMES = SystemInfo.isWindows ? List.of("jez.exe", "jez.cmd") : List.of("jez");

  private Jez() {}

  static boolean isProjectFile(VirtualFile file) { return file.getName().equals(PROJECT_FILE); }
  static boolean isSource(VirtualFile file) { return "jez".equals(file.getExtension()); }

  static GeneralCommandLine command(Path folder, List<String> arguments) throws ExecutionException {
    return new GeneralCommandLine(find()).withParameters(arguments).withWorkingDirectory(folder).withCharset(StandardCharsets.UTF_8);
  }

  static String find() throws ExecutionException {
    var chosen = JezSettings.path();
    if (!chosen.isEmpty()) {
      if (Files.isExecutable(Path.of(chosen))) return chosen;
      throw new ExecutionException("There is no jez command at '" + chosen + "'. Change its path in Settings | Languages & Frameworks | jez.");
    }
    for (var name : NAMES) {
      var found = PathEnvironmentVariableUtil.findFirst(name);
      if (found != null) return found.toString();
      // `sbt install` and `install.sh` put it here, which isn't on the path of every shell.
      var installed = Path.of(System.getProperty("user.home"), ".local", "bin", name);
      if (Files.isExecutable(installed)) return installed.toString();
    }
    throw new ExecutionException("The jez command isn't on the PATH. Install it, or write its path into Settings | Languages & Frameworks | jez.");
  }

  /** The closest folder with a `project.jp`, or null. */
  static Path projectOf(Path file) {
    for (var folder = Files.isDirectory(file) ? file : file.getParent(); folder != null; folder = folder.getParent())
      if (Files.isRegularFile(folder.resolve(PROJECT_FILE))) return folder;
    return null;
  }

  /** Whether the project is a program. Others are only for programs to use. */
  static boolean hasMain(Path project) {
    if (Files.isRegularFile(project.resolve("src/main.jez"))) return true;
    try {
      return MAIN.matcher(Files.readString(project.resolve(PROJECT_FILE))).find();
    } catch (IOException e) {
      return false;
    }
  }

  /** The file that `PLACE` has found, which can be relative to the folder of the command. */
  static Path fileOf(Matcher place, Path folder) { return folder.resolve(place.group(1)).normalize(); }
}
