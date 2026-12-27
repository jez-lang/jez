package jez;

import com.intellij.build.BuildDescriptor;
import com.intellij.build.BuildViewManager;
import com.intellij.build.DefaultBuildDescriptor;
import com.intellij.build.FilePosition;
import com.intellij.build.events.MessageEvent;
import com.intellij.build.progress.BuildProgress;
import com.intellij.build.progress.BuildProgressDescriptor;
import com.intellij.execution.ExecutionException;
import com.intellij.execution.process.CapturingProcessHandler;
import com.intellij.execution.process.ProcessOutputType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.task.ModuleBuildTask;
import com.intellij.task.ProjectTask;
import com.intellij.task.ProjectTaskContext;
import com.intellij.task.ProjectTaskRunner;
import com.intellij.task.TaskRunnerResults;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.concurrency.AsyncPromise;
import org.jetbrains.concurrency.Promise;

/** Build | Build Project for the modules whose folder has a `project.jp`. */
final class JezBuildRunner extends ProjectTaskRunner {
  @Override public boolean canRun(Project project, ProjectTask task, ProjectTaskContext context) { return task instanceof ModuleBuildTask one && !foldersOf(one.getModule()).isEmpty(); }

  private static Set<Path> foldersOf(Module module) {
    var result = new LinkedHashSet<Path>();
    if (module.isDisposed()) return result;
    for (var root : ModuleRootManager.getInstance(module).getContentRoots())
      if (root.isInLocalFileSystem() && root.findChild(Jez.PROJECT_FILE) != null) result.add(root.toNioPath());
    return result;
  }

  @Override public Promise<Result> run(Project project, ProjectTaskContext context, ProjectTask... tasks) {
    var folders = new LinkedHashSet<Path>();
    for (var task : tasks) if (task instanceof ModuleBuildTask one) folders.addAll(foldersOf(one.getModule()));
    var promise = new AsyncPromise<Result>();
    ApplicationManager.getApplication().invokeAndWait(() -> FileDocumentManager.getInstance().saveAllDocuments());
    new Task.Backgroundable(project, "Building with jez", true) {
      private Result result = TaskRunnerResults.SUCCESS;

      @Override public void run(ProgressIndicator indicator) {
        for (var folder : folders) {
          var one = build(project, folder, indicator);
          if (one != TaskRunnerResults.SUCCESS) result = one;
          if (one == TaskRunnerResults.ABORTED) return;
        }
      }

      @Override public void onFinished() { promise.setResult(result); }
      @Override public void onThrowable(Throwable error) {
        result = TaskRunnerResults.FAILURE;
        super.onThrowable(error);
      }
    }.queue();
    return promise;
  }

  private static Result build(Project project, Path folder, ProgressIndicator indicator) {
    // Without a program, there is nothing to write, but there can be errors.
    var command = Jez.hasMain(folder) ? JezRun.BUILD : JezRun.CHECK;
    var title = "jez " + command + " " + folder.getFileName();
    var about = new DefaultBuildDescriptor(new Object(), title, folder.toString(), System.currentTimeMillis());
    about.setActivateToolWindowWhenFailed(true);
    var progress = BuildViewManager.createBuildProgress(project);
    progress.start(new BuildProgressDescriptor() {
      @Override public String getTitle() { return title; }
      @Override public BuildDescriptor getBuildDescriptor() { return about; }
    });
    try {
      var output = new CapturingProcessHandler(Jez.command(folder, List.of(command))).runProcessWithProgressIndicator(indicator);
      if (output.isCancelled()) {
        progress.cancel();
        return TaskRunnerResults.ABORTED;
      }
      progress.output(output.getStdout(), ProcessOutputType.STDOUT);
      report(progress, folder, output.getStderr());
      if (output.getExitCode() != 0) {
        progress.fail();
        return TaskRunnerResults.FAILURE;
      }
      LocalFileSystem.getInstance().refreshNioFiles(List.of(folder.resolve("build")), true, true, null);
      progress.finish();
      return TaskRunnerResults.SUCCESS;
    } catch (ExecutionException e) {
      progress.output(e.getMessage() + "\n", ProcessOutputType.STDERR);
      progress.fail(System.currentTimeMillis(), e.getMessage());
      return TaskRunnerResults.FAILURE;
    }
  }

  /** Each error starts with its place, and then shows the code. */
  private static void report(BuildProgress<BuildProgressDescriptor> progress, Path folder, String errors) {
    progress.output(errors, ProcessOutputType.STDERR);
    for (var error : errors.split("\n\n")) {
      var place = Jez.PLACE.matcher(error);
      if (!place.find() || place.group(4) == null) continue;
      var kind = place.group(4).startsWith("warning") ? MessageEvent.Kind.WARNING : MessageEvent.Kind.ERROR;
      var position = new FilePosition(Jez.fileOf(place, folder), Integer.parseInt(place.group(2)) - 1, Integer.parseInt(place.group(3)) - 1);
      progress.fileMessage(place.group(4), error, kind, position);
    }
  }
}
