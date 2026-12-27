package jez;

import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.execution.configurations.SimpleConfigurationType;
import com.intellij.openapi.components.BaseState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NotNullLazyValue;

public final class JezRunType extends SimpleConfigurationType {
  public JezRunType() { super("jez", "jez", "Runs, tests, builds or checks a jez program", NotNullLazyValue.createValue(() -> JezFileType.ICON)); }

  static JezRunType get() { return com.intellij.execution.configurations.ConfigurationTypeUtil.findConfigurationType(JezRunType.class); }

  @Override public RunConfiguration createTemplateConfiguration(Project project) { return new JezRun(project, this); }
  @Override public Class<? extends BaseState> getOptionsClass() { return JezRun.Options.class; }
}
