package jez;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import javax.swing.JComponent;
import javax.swing.JPanel;

/** Where the `jez` command is. This belongs to the computer, so that a project can't name another one. */
@State(name = "jez", storages = @Storage("jez.xml"))
public final class JezSettings implements PersistentStateComponent<JezSettings.Values> {
  public static final class Values {
    public String path = "";
  }

  private Values values = new Values();

  @Override public Values getState() { return values; }
  @Override public void loadState(Values loaded) { values = loaded; }

  static String path() { return ApplicationManager.getApplication().getService(JezSettings.class).values.path; }

  static void setPath(String path) {
    ApplicationManager.getApplication().getService(JezSettings.class).values.path = path;
    JezServer.restartAll();
  }

  public static final class Page implements Configurable {
    private TextFieldWithBrowseButton path;

    @Override public String getDisplayName() { return "jez"; }

    @Override public JComponent createComponent() {
      var field = new JBTextField();
      field.getEmptyText().setText("The one on the PATH, or ~/.local/bin/jez");
      path = new TextFieldWithBrowseButton(field);
      path.addBrowseFolderListener(null, FileChooserDescriptorFactory.singleFile().withTitle("The jez Command"));
      reset();
      return FormBuilder.createFormBuilder().addLabeledComponent("Path of jez:", path).addComponentFillVertically(new JPanel(), 0).getPanel();
    }

    @Override public boolean isModified() { return !path.getText().trim().equals(path()); }
    @Override public void apply() { setPath(path.getText().trim()); }
    @Override public void reset() { path.setText(path()); }
    @Override public void disposeUIResources() { path = null; }
  }
}
