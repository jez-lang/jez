import java.util.TreeMap;

/** Java has no such collection, so this does the same with a 'TreeMap'. */
class Prefixes {
  static int seed = 0;

  static long round() {
    var words = new TreeMap<String, Integer>();
    var rules = new TreeMap<String, Integer>();
    int x = seed++;
    for (int i = 0; i < 20000; i++) {
      x = (x * 1309 + 13849) % 65536;
      words.put("w" + x, i);
      if (i % 10 == 0) {
        rules.put("/" + x % 40 + "/" + x % 7, i);
        rules.put("/" + x % 40, i);
      }
    }
    long sum = 0;
    for (int i = 0; i < 10000; i++) {
      x = (x * 1309 + 13849) % 65536;
      String prefix = "w" + x % 5000;
      for (var entry : words.subMap(prefix, prefix + Character.MAX_VALUE).entrySet()) sum += entry.getValue() ^ entry.getKey().length();
      String rest = "/" + x % 50 + "/" + x % 9 + "/page" + i;
      while (true) {
        var found = rules.floorEntry(rest);
        if (found == null) {
          sum += 1;
          break;
        }
        String key = found.getKey();
        if (rest.startsWith(key)) {
          sum += found.getValue() + key.length();
          break;
        }
        int count = 0;
        while (count < rest.length() && count < key.length() && rest.charAt(count) == key.charAt(count)) count++;
        rest = rest.substring(0, count);
      }
    }
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Prefixes::round); }
}
