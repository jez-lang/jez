import java.util.TreeMap;

class Sorted {
  static int seed = 0;

  static int round() {
    String[] names = new String[2000];
    for (int i = 0; i < names.length; i++) names[i] = "name" + i * 7919 % 2003;
    var numbers = new TreeMap<Integer, Integer>();
    var words = new TreeMap<String, Integer>();
    int x = seed++;
    for (int i = 0; i < 50000; i++) {
      x = (x * 1309 + 13849) % 65536;
      numbers.put(x, i);
      words.merge(names[x % 2000], 1, Integer::sum);
    }
    int sum = 0;
    for (int i = 0; i < 50000; i++) {
      x = (x * 1309 + 13849) % 65536;
      var found = numbers.ceilingEntry(x);
      if (found != null) sum += found.getKey() ^ found.getValue();
      if (i % 2 == 0) numbers.remove(x);
    }
    for (var entry : numbers.entrySet()) sum = sum * 31 + (entry.getKey() ^ entry.getValue());
    for (var entry : words.entrySet()) sum = sum * 31 + entry.getKey().length() + entry.getValue();
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Sorted::round); }
}
