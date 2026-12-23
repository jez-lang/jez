import java.util.LinkedHashMap;

class Orderedmaps {
  static int seed = 0;

  static int round() {
    var numbers = new LinkedHashMap<Integer, Integer>();
    int x = seed++;
    for (int i = 0; i < 150000; i++) {
      x = (x * 1309 + 13849) % 65536;
      int key = x % 10000;
      numbers.put(key, i);
      if (i % 5 == 0) numbers.remove((key + 1) % 10000);
      if (i % 10 == 0) numbers.remove(numbers.keySet().iterator().next());
    }
    int sum = numbers.size();
    for (var entry : numbers.entrySet()) sum = (sum * 31 + entry.getKey() + entry.getValue()) % 1000003;
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Orderedmaps::round); }
}
