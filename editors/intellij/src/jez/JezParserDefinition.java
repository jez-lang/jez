package jez;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.lang.ASTNode;
import com.intellij.lang.Language;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;

/** A file is just the list of its tokens, because the language server knows the rest. */
public class JezParserDefinition implements ParserDefinition {
  private static final IFileElementType FILE = new IFileElementType(JezLanguage.INSTANCE);

  @Override public Lexer createLexer(Project project) { return new JezLexer(false); }
  @Override public IFileElementType getFileNodeType() { return FILE; }
  @Override public TokenSet getCommentTokens() { return JezLexer.COMMENTS; }
  @Override public TokenSet getStringLiteralElements() { return JezLexer.STRINGS; }
  @Override public PsiElement createElement(ASTNode node) { return new ASTWrapperPsiElement(node); }
  @Override public PsiFile createFile(FileViewProvider provider) { return new JezFile(provider, JezLanguage.INSTANCE, JezFileType.INSTANCE); }

  @Override public PsiParser createParser(Project project) {
    return (root, builder) -> {
      var all = builder.mark();
      while (!builder.eof()) builder.advanceLexer();
      all.done(root);
      return builder.getTreeBuilt();
    };
  }

  public static final class OfProjectFile extends JezParserDefinition {
    private static final IFileElementType FILE = new IFileElementType(JezLanguage.OfProjectFile.INSTANCE);

    @Override public Lexer createLexer(Project project) { return new JezLexer(true); }
    @Override public IFileElementType getFileNodeType() { return FILE; }
    @Override public PsiFile createFile(FileViewProvider provider) { return new JezFile(provider, JezLanguage.OfProjectFile.INSTANCE, ProjectFileType.INSTANCE); }
  }

  static final class JezFile extends PsiFileBase {
    private final FileType type;

    JezFile(FileViewProvider provider, Language language, FileType type) {
      super(provider, language);
      this.type = type;
    }

    @Override public FileType getFileType() { return type; }
  }
}
