package jez;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.ExecutionResult;
import com.intellij.execution.configuration.EnvironmentVariablesData;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.platform.dap.DapBreakpointsDescription;
import com.intellij.platform.dap.DapLaunchArgumentsProvider;
import com.intellij.platform.dap.DapStartRequest;
import com.intellij.platform.dap.DebugAdapterDescriptor;
import com.intellij.platform.dap.DebugAdapterId;
import com.intellij.platform.dap.DebugAdapterSupportProvider;
import com.intellij.platform.dap.LaunchRequestArguments;
import com.intellij.platform.dap.connection.CommandLineDebugAdapterHandle;
import com.intellij.platform.dap.connection.DebugAdapterHandle;
import com.intellij.platform.dap.xdebugger.DapLineBreakpointTypeBase;
import com.intellij.util.execution.ParametersListUtil;
import com.intellij.xdebugger.breakpoints.XBreakpoint;
import com.intellij.xdebugger.breakpoints.XBreakpointProperties;
import com.intellij.xdebugger.breakpoints.XBreakpointType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kotlin.coroutines.Continuation;

/** Debugs programs and single tests with `jez debug --adapter`, which speaks the Debug Adapter Protocol. */
final class JezDebug {
  private JezDebug() {}

  static final class Id extends DebugAdapterId {
    static final Id INSTANCE = new Id();
    private Id() { super("jez", "jez"); }
  }

  /** Whether a debugger can start this. For several tests at once, it would have to start many programs. */
  static boolean canDebug(JezRun run) {
    var options = run.options();
    var target = options.getTarget();
    return !options.getRelease() && (options.getCommand().equals(JezRun.RUN) || options.getCommand().equals(JezRun.TEST) && !target.isEmpty() && !target.endsWith(".jez"));
  }

  public static final class Adapter implements DebugAdapterSupportProvider<Id> {
    @Override public Id getAdapterId() { return Id.INSTANCE; }
    @Override public DebugAdapterDescriptor<Id> createDebugAdapterDescriptor(Project project) { return new Descriptor(); }
  }

  private static final class Descriptor extends DebugAdapterDescriptor<Id> {
    @Override public Id getId() { return Id.INSTANCE; }
    @Override public DapBreakpointsDescription getBreakpointsDescription() { return new DapBreakpointsDescription(Lines.class, Exceptions.class, null); }

    @Override public Object launchDebugAdapter(ExecutionEnvironment environment, ExecutionResult result, String session, Continuation<? super DebugAdapterHandle> next) throws ExecutionException {
      var run = (JezRun) environment.getRunProfile();
      var options = run.options();
      var command = Jez.command(run.folder(), List.of("debug", "--adapter"));
      EnvironmentVariablesData.create(options.getVariables(), options.getInherits()).configureCommandLine(command, true);
      return new CommandLineDebugAdapterHandle(command);
    }
  }

  public static final class Arguments implements DapLaunchArgumentsProvider {
    @Override public boolean isApplicable(String executor, RunProfile profile) {
      return executor.equals(DefaultDebugExecutor.EXECUTOR_ID) && profile instanceof JezRun run && canDebug(run);
    }

    @Override public LaunchRequestArguments getLaunchArguments(Project project, RunProfile profile) {
      var run = (JezRun) profile;
      var options = run.options();
      Map<String, Object> arguments = new LinkedHashMap<>();
      var isTest = options.getCommand().equals(JezRun.TEST);
      if (isTest) arguments.put("test", options.getTarget());
      else if (!options.getTarget().isEmpty()) arguments.put("program", run.folder().resolve(options.getTarget()).toString());
      if (!isTest) arguments.put("args", ParametersListUtil.parse(options.getArguments()));
      arguments.put("cwd", run.folder().toString());
      return new LaunchRequestArguments(Id.INSTANCE, DapStartRequest.Launch, arguments);
    }
  }

  /** The platform wants a type for these, too, but jez has no exceptions. Nobody can add one. */
  public static final class Exceptions extends XBreakpointType<XBreakpoint<XBreakpointProperties<?>>, XBreakpointProperties<?>> {
    public Exceptions() { super("jez-exception", "jez Exceptions"); }

    @Override public String getDisplayText(XBreakpoint<XBreakpointProperties<?>> breakpoint) { return getTitle(); }
  }

  /** The red points next to the lines. */
  public static final class Lines extends DapLineBreakpointTypeBase {
    public Lines() { super("jez-line", "jez Line Breakpoints", null); }

    @Override public boolean canPutAt(VirtualFile file, int line, Project project) { return Jez.isSource(file); }
  }
}
