import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * Makes src/main/resources/jez/text/unicode.h from what Java knows about Unicode. In the main folder, for a new version of it:
 *
 * java --add-opens java.base/jdk.internal.util.regex=ALL-UNNAMED --add-exports java.base/jdk.internal.icu.lang=ALL-UNNAMED tools/Unicode.java 16.0
 *
 * Java 25 has Unicode 16.0, and the number only goes into the file.
 */
final class Unicode {
  private static final StringBuilder out = new StringBuilder();

  public static void main(String[] args) throws Exception {
    out.append("// Made by tools/Unicode.java. What jez.text needs to know about the characters of Unicode ").append(args[0]).append(".\n");
    classes();
    decompositions();
    compositions();
    shapes();
    Files.writeString(Path.of("src/main/resources/jez/text/unicode.h"), out);
  }

  private static boolean isCharacter(int c) { return c < 0xD800 || c > 0xDFFF; }

  /** Syllables of Hangul follow a rule, so they are in no table. */
  private static boolean isSyllable(int c) { return c >= 0xAC00 && c <= 0xD7A3; }

  private static String text(int c) { return Character.toString(c); }

  private static int classOf(int c) { return jdk.internal.icu.lang.UCharacter.getCombiningClass(c); }

  /** Marks with different classes, such as one above and one below a letter, have an order. */
  private static void classes() {
    ranges("Characters that belong to the one before them, with their combining class.", "classes", c -> isCharacter(c) ? classOf(c) : 0);
  }

  /** What characters are made of, all the way down. The second table only has what differs from the first one. */
  private static void decompositions() {
    var pool = new ArrayList<Integer>();
    var canonical = new ArrayList<String>();
    var compatible = new ArrayList<String>();
    for (int c = 0; c <= 0x10FFFF; c++) {
      if (!isCharacter(c) || isSyllable(c)) continue;
      var first = Normalizer.normalize(text(c), Normalizer.Form.NFD);
      var second = Normalizer.normalize(text(c), Normalizer.Form.NFKD);
      if (!first.equals(text(c))) canonical.add(row(c, first, pool));
      if (!second.equals(first)) compatible.add(row(c, second, pool));
    }
    table("What characters are made of: the place in `parts`, and how many.", "Made", "canonical", canonical);
    table("The same for characters that are only another form of something.", "Made", "compatible", compatible);
    table("The characters that these tables refer to.", "int32_t", "parts", pool.stream().map(String::valueOf).toList());
  }

  private static String row(int c, String made, ArrayList<Integer> pool) {
    var points = made.codePoints().boxed().toList();
    int place = java.util.Collections.indexOfSubList(pool, points);
    if (place < 0) {
      place = pool.size();
      pool.addAll(points);
    }
    return "{" + c + ", " + place + ", " + points.size() + "}";
  }

  /** The pairs that are one character when put together. Some characters never come out of this, such as those that Unicode only has for older texts. */
  private static void compositions() {
    var pairs = new ArrayList<int[]>();
    for (int c = 0; c <= 0x10FFFF; c++) {
      if (!isCharacter(c) || isSyllable(c)) continue;
      var made = Normalizer.normalize(text(c), Normalizer.Form.NFD).codePoints().toArray();
      if (made.length < 2 || !Normalizer.normalize(text(c), Normalizer.Form.NFC).equals(text(c))) continue;
      var before = Normalizer.normalize(new String(made, 0, made.length - 1), Normalizer.Form.NFC);
      if (before.codePointCount(0, before.length()) != 1) throw new IllegalStateException("no pair for " + Integer.toHexString(c));
      pairs.add(new int[] {before.codePointAt(0), made[made.length - 1], c});
    }
    pairs.sort(java.util.Comparator.<int[]>comparingInt(pair -> pair[0]).thenComparingInt(pair -> pair[1]));
    table("Pairs that are one character when put together.", "Pair", "pairs", pairs.stream().map(pair -> "{" + pair[0] + ", " + pair[1] + ", " + pair[2] + "}").toList());
  }

  /** Where a reader sees a new character, as Unicode says in its annex 29. The names are in unicode.c, in the same order. */
  private static void shapes() throws Exception {
    var type = method("Grapheme", "getType");
    var names = new ArrayList<Integer>();
    for (var name : List.of("OTHER", "CR", "LF", "CONTROL", "EXTEND", "ZWJ", "RI", "PREPEND", "SPACINGMARK", "L", "V", "T", "LV", "LVT", "EXTENDED_PICTOGRAPHIC")) {
      var field = Class.forName("jdk.internal.util.regex.Grapheme").getDeclaredField(name);
      field.setAccessible(true);
      names.add(field.getInt(null));
    }
    var consonant = method("IndicConjunctBreak", "isConsonant");
    var linker = method("IndicConjunctBreak", "isLinker");
    var extend = method("IndicConjunctBreak", "isExtend");
    ranges("How characters join, and from 16 on what they are in the scripts of India: 1 a consonant, 2 what links two, 3 what can stand between them.", "joining", c -> {
      if (!isCharacter(c) || isSyllable(c)) return 0;
      try {
        int kind = names.indexOf((Integer) type.invoke(null, c));
        if (kind < 0) throw new IllegalStateException("no kind for " + Integer.toHexString(c));
        int india = (boolean) consonant.invoke(null, c) ? 1 : (boolean) linker.invoke(null, c) ? 2 : (boolean) extend.invoke(null, c) ? 3 : 0;
        return kind + 16 * india;
      } catch (ReflectiveOperationException e) {
        throw new IllegalStateException(e);
      }
    });
  }

  private static Method method(String type, String name) throws Exception {
    var found = Class.forName("jdk.internal.util.regex." + type).getDeclaredMethod(name, int.class);
    found.setAccessible(true);
    return found;
  }

  private static void ranges(String about, String name, IntUnaryOperator kindOf) {
    var rows = new ArrayList<String>();
    for (int c = 0; c <= 0x10FFFF; ) {
      int kind = kindOf.applyAsInt(c), first = c;
      while (c <= 0x10FFFF && kindOf.applyAsInt(c) == kind) c++;
      if (kind != 0) rows.add("{" + first + ", " + (c - 1) + ", " + kind + "}");
    }
    table(about, "Range", name, rows);
  }

  private static void table(String about, String type, String name, List<String> rows) {
    out.append("\n// ").append(about).append("\nstatic const ").append(type).append(' ').append(name).append("[] = {\n");
    var line = new StringBuilder(" ");
    for (var row : rows) {
      if (line.length() + row.length() + 2 > 120) {
        out.append(line).append('\n');
        line = new StringBuilder(" ");
      }
      line.append(' ').append(row).append(',');
    }
    out.append(line).append("\n};\n");
  }
}
