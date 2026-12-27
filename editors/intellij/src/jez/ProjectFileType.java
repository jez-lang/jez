package jez;

import com.intellij.openapi.fileTypes.LanguageFileType;
import javax.swing.Icon;

public final class ProjectFileType extends LanguageFileType {
  public static final ProjectFileType INSTANCE = new ProjectFileType();

  private ProjectFileType() { super(JezLanguage.OfProjectFile.INSTANCE); }

  @Override public String getName() { return "jez project"; }
  @Override public String getDescription() { return "jez project"; }
  @Override public String getDefaultExtension() { return "jp"; }
  @Override public Icon getIcon() { return JezFileType.ICON; }
}
