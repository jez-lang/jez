package jez;

import com.intellij.lang.Language;

/** What is in `.jez` files. */
public final class JezLanguage extends Language {
  public static final JezLanguage INSTANCE = new JezLanguage();

  private JezLanguage() { super("jez"); }

  /** What is in `project.jp`, which is HOCON. */
  public static final class OfProjectFile extends Language {
    public static final OfProjectFile INSTANCE = new OfProjectFile();

    private OfProjectFile() { super("jez project"); }
  }
}
