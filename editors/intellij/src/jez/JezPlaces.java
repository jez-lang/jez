package jez;

import com.intellij.execution.filters.Filter;
import com.intellij.execution.filters.OpenFileHyperlinkInfo;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Path;

/** Makes links of the places in errors. */
final class JezPlaces implements Filter {
  private final Project project;
  private final Path folder;

  JezPlaces(Project project, Path folder) {
    this.project = project;
    this.folder = folder;
  }

  @Override public Result applyFilter(String line, int entireLength) {
    var place = Jez.PLACE.matcher(line);
    if (!place.find()) return null;
    var file = LocalFileSystem.getInstance().findFileByNioFile(Jez.fileOf(place, folder));
    if (file == null) return null;
    int start = entireLength - line.length();
    var link = new OpenFileHyperlinkInfo(project, file, Integer.parseInt(place.group(2)) - 1, Integer.parseInt(place.group(3)) - 1);
    return new Result(start + place.start(1), start + place.end(3), link);
  }
}
