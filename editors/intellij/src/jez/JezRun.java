package jez;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.configuration.EnvironmentVariablesComponent;
import com.intellij.execution.configuration.EnvironmentVariablesData;
import com.intellij.execution.configurations.CommandLineState;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.LocatableConfigurationBase;
import com.intellij.execution.configurations.LocatableRunConfigurationOptions;
import com.intellij.execution.configurations.RunProfileState;
import com.intellij.execution.configurations.RuntimeConfigurationError;
import com.intellij.execution.configurations.RuntimeConfigurationException;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.process.KillableColoredProcessHandler;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.process.ProcessTerminatedListener;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.components.StoredProperty;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.RawCommandLineEditor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.execution.ParametersListUtil;
import com.intellij.util.ui.FormBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;

/** `jez run`, `jez test`, `jez build` or `jez check` with its arguments. */
final class JezRun extends LocatableConfigurationBase<JezRun.Options> {
  static final String RUN = "run", TEST = "test", BUILD = "build", CHECK = "check";

  /** What `.idea` keeps. */
  public static final class Options extends LocatableRunConfigurationOptions {
    private final StoredProperty<String> command = string(RUN).provideDelegate(this, "command");
    private final StoredProperty<String> target = string("").provideDelegate(this, "target");
    private final StoredProperty<String> arguments = string("").provideDelegate(this, "arguments");
    private final StoredProperty<String> folder = string("").provideDelegate(this, "folder");
    private final StoredProperty<Boolean> release = property(false).provideDelegate(this, "release");
    private final StoredProperty<Map<String, String>> variables = this.<String, String>map().provideDelegate(this, "variables");
    private final StoredProperty<Boolean> inherits = property(true).provideDelegate(this, "inherits");

    public String getCommand() { return command.getValue(this); }
    public void setCommand(String value) { command.setValue(this, value); }
    public String getTarget() { return orEmpty(target.getValue(this)); }
    public void setTarget(String value) { target.setValue(this, value); }
    public String getArguments() { return orEmpty(arguments.getValue(this)); }
    public void setArguments(String value) { arguments.setValue(this, value); }
    public String getFolder() { return orEmpty(folder.getValue(this)); }
    public void setFolder(String value) { folder.setValue(this, value); }
    public boolean getRelease() { return release.getValue(this); }
    public void setRelease(boolean value) { release.setValue(this, value); }
    public Map<String, String> getVariables() { return variables.getValue(this); }
    public void setVariables(Map<String, String> value) { variables.setValue(this, value); }
    public boolean getInherits() { return inherits.getValue(this); }
    public void setInherits(boolean value) { inherits.setValue(this, value); }

    private static String orEmpty(String value) { return value == null ? "" : value; }
  }

  JezRun(Project project, ConfigurationFactory factory) { super(project, factory, "jez"); }

  @Override protected Options getOptions() { return (Options) super.getOptions(); }

  Options options() { return getOptions(); }

  Path folder() {
    var chosen = getOptions().getFolder();
    var base = getProject().getBasePath();
    return Path.of(chosen.isEmpty() && base != null ? base : chosen);
  }

  /** What follows `jez`. */
  List<String> arguments() {
    var options = getOptions();
    var isRun = options.getCommand().equals(RUN);
    var result = new ArrayList<>(List.of(options.getCommand()));
    if (options.getRelease() && (isRun || options.getCommand().equals(BUILD))) result.add("--release");
    if (!options.getTarget().isEmpty()) result.add(options.getTarget());
    var own = ParametersListUtil.parse(options.getArguments());
    if (isRun && !own.isEmpty()) {
      // After a file, everything is for the program.
      if (options.getTarget().isEmpty()) result.add("--");
      result.addAll(own);
    }
    return result;
  }

  @Override public String suggestedName() {
    var options = getOptions();
    var target = options.getTarget();
    var folder = folder().getFileName();
    var what = !target.isEmpty() ? target.substring(target.lastIndexOf('/') + 1) : folder == null ? "jez" : folder.toString();
    return options.getCommand().equals(RUN) ? what : options.getCommand() + " " + what;
  }

  @Override public void checkConfiguration() throws RuntimeConfigurationException {
    if (!Files.isDirectory(folder())) throw new RuntimeConfigurationError("The folder doesn't exist");
    var target = getOptions().getTarget();
    if (target.isEmpty()) {
      if (Jez.projectOf(folder()) == null) throw new RuntimeConfigurationError("There is no project.jp in this folder, so jez needs a file");
    } else if (target.endsWith(".jez") && !Files.isRegularFile(folder().resolve(target))) throw new RuntimeConfigurationError("The file doesn't exist");
  }

  @Override public RunProfileState getState(Executor executor, ExecutionEnvironment environment) {
    // There, `JezDebug` starts something else.
    if (executor.getId().equals(DefaultDebugExecutor.EXECUTOR_ID)) return (one, runner) -> null;
    var state = new CommandLineState(environment) {
      @Override protected ProcessHandler startProcess() throws ExecutionException {
        var options = getOptions();
        var line = EnvironmentVariablesData.create(options.getVariables(), options.getInherits());
        var command = Jez.command(folder(), arguments());
        line.configureCommandLine(command, true);
        var handler = new KillableColoredProcessHandler(command);
        ProcessTerminatedListener.attach(handler);
        return handler;
      }
    };
    state.addConsoleFilters(new JezPlaces(getProject(), folder()));
    return state;
  }

  @Override public SettingsEditor<JezRun> getConfigurationEditor() { return new Form(getProject()); }

  private static final class Form extends SettingsEditor<JezRun> {
    private final ComboBox<String> command = new ComboBox<>(new String[] {RUN, TEST, BUILD, CHECK});
    private final JBTextField target = new JBTextField();
    private final RawCommandLineEditor arguments = new RawCommandLineEditor();
    private final TextFieldWithBrowseButton folder = new TextFieldWithBrowseButton();
    private final JBCheckBox release = new JBCheckBox("Release: slower to compile, and a faster program");
    private final EnvironmentVariablesComponent variables;

    Form(Project project) {
      variables = new EnvironmentVariablesComponent(project);
      target.getEmptyText().setText("The whole project");
      folder.addBrowseFolderListener(project, FileChooserDescriptorFactory.singleDir());
      variables.setLabelLocation(java.awt.BorderLayout.WEST);
      command.addActionListener(event -> update());
    }

    private void update() {
      var chosen = command.getItem();
      arguments.setEnabled(RUN.equals(chosen));
      release.setEnabled(RUN.equals(chosen) || BUILD.equals(chosen));
    }

    @Override protected JComponent createEditor() {
      return FormBuilder.createFormBuilder()
          .addLabeledComponent("Command:", command)
          .addLabeledComponent("File, or name of a test:", target)
          .addLabeledComponent("Program arguments:", arguments)
          .addLabeledComponent("Folder:", folder)
          .addComponent(variables)
          .addComponent(release)
          .getPanel();
    }

    @Override protected void resetEditorFrom(JezRun run) {
      var options = run.getOptions();
      command.setItem(options.getCommand());
      target.setText(options.getTarget());
      arguments.setText(options.getArguments());
      folder.setText(options.getFolder());
      release.setSelected(options.getRelease());
      variables.setEnvs(options.getVariables());
      variables.setPassParentEnvs(options.getInherits());
      update();
    }

    @Override protected void applyEditorTo(JezRun run) {
      var options = run.getOptions();
      options.setCommand(command.getItem());
      options.setTarget(target.getText().trim());
      options.setArguments(arguments.getText());
      options.setFolder(folder.getText().trim());
      options.setRelease(release.isSelected());
      options.setVariables(new java.util.LinkedHashMap<>(variables.getEnvs()));
      options.setInherits(variables.isPassParentEnvs());
    }
  }
}
