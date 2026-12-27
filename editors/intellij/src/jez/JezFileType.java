package jez;

import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.util.IconLoader;
import javax.swing.Icon;

public final class JezFileType extends LanguageFileType {
  public static final Icon ICON = IconLoader.getIcon("/icons/jez.svg", JezFileType.class);
  public static final JezFileType INSTANCE = new JezFileType();

  private JezFileType() { super(JezLanguage.INSTANCE); }

  @Override public String getName() { return "jez"; }
  @Override public String getDescription() { return "jez"; }
  @Override public String getDefaultExtension() { return "jez"; }
  @Override public Icon getIcon() { return ICON; }
}
