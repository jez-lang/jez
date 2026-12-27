package jez;

import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.options.colors.AttributesDescriptor;
import com.intellij.openapi.options.colors.ColorDescriptor;
import com.intellij.openapi.options.colors.ColorSettingsPage;
import java.util.Map;
import javax.swing.Icon;

/** Settings | Editor | Color Scheme | jez */
final class JezColorPage implements ColorSettingsPage {
  private static final AttributesDescriptor[] COLORS = {
    new AttributesDescriptor("Keyword", JezColors.KEYWORD),
    new AttributesDescriptor("Annotation", JezColors.ANNOTATION),
    new AttributesDescriptor("Number", JezColors.NUMBER),
    new AttributesDescriptor("String//Text", JezColors.STRING),
    new AttributesDescriptor("String//Escape", JezColors.ESCAPE),
    new AttributesDescriptor("String//Inserted value", JezColors.INSERTED),
    new AttributesDescriptor("Comment//Line", JezColors.LINE_COMMENT),
    new AttributesDescriptor("Comment//Block", JezColors.BLOCK_COMMENT),
    new AttributesDescriptor("Type//Class, record or enum", JezColors.TYPE),
    new AttributesDescriptor("Type//Trait", JezColors.TRAIT),
    new AttributesDescriptor("Type//Type parameter", JezColors.TYPE_PARAMETER),
    new AttributesDescriptor("Type//Case of an enum", JezColors.CASE),
    new AttributesDescriptor("Function//Definition", JezColors.FUNCTION),
    new AttributesDescriptor("Function//Call", JezColors.CALL),
    new AttributesDescriptor("Value//Parameter", JezColors.PARAMETER),
    new AttributesDescriptor("Value//Variable", JezColors.VARIABLE),
    new AttributesDescriptor("Value//Changeable variable", JezColors.CHANGEABLE),
    new AttributesDescriptor("Value//Field", JezColors.FIELD),
    new AttributesDescriptor("Key in project.jp", JezColors.KEY),
    new AttributesDescriptor("Symbols//Operator", JezColors.OPERATOR),
    new AttributesDescriptor("Symbols//Braces", JezColors.BRACES),
    new AttributesDescriptor("Symbols//Brackets", JezColors.BRACKETS),
    new AttributesDescriptor("Symbols//Parentheses", JezColors.PARENTHESES),
  };

  private static final Map<String, TextAttributesKey> TAGS = Map.of(
      "trait", JezColors.TRAIT, "tp", JezColors.TYPE_PARAMETER, "case", JezColors.CASE, "param", JezColors.PARAMETER,
      "var", JezColors.VARIABLE, "mt", JezColors.CHANGEABLE, "field", JezColors.FIELD);

  @Override public String getDisplayName() { return "jez"; }
  @Override public Icon getIcon() { return JezFileType.ICON; }
  @Override public SyntaxHighlighter getHighlighter() { return new JezHighlighter(false); }
  @Override public AttributesDescriptor[] getAttributeDescriptors() { return COLORS; }
  @Override public ColorDescriptor[] getColorDescriptors() { return ColorDescriptor.EMPTY_ARRAY; }
  @Override public Map<String, TextAttributesKey> getAdditionalHighlightingTagToDescriptorMap() { return TAGS; }

  @Override public String getDemoText() {
    return """
        import jez.time.*

        /* What a shop sells. */
        trait <trait>Priced</trait> { fn price: Decimal }
        record Tea(<field>name</field>: String, <field>price</field>: Decimal) extends <trait>Priced</trait>
        enum Size { case <case>Small</case>, <case>Large</case> }

        fn first[<tp>T</tp>](<param>all</param>: List[<tp>T</tp>]): <tp>T</tp>+ = if (<param>all</param>.isEmpty) None else Some(<param>all</param>[0])

        @test("teas have a price")
        fn sums(): Unit = {
          vl <var>teas</var> = List(Tea("Assam", 4.50), Tea("Sencha\\n", 6.25))
          mt <mt>total</mt> = 0.0
          for (<var>tea</var> : <var>teas</var>) <mt>total</mt> += <var>tea</var>.<field>price</field>  // of all
          print("${<var>teas</var>.size} teas for $total")
        }
        """;
  }
}
