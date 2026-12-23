import java.util.LinkedHashMap;
import java.util.Map;

class Lrucaches {
  static int seed = 0;

  static long round() {
    var cache = new LinkedHashMap<Integer, Integer>(16, 0.75f, true) {
      @Override protected boolean removeEldestEntry(Map.Entry<Integer, Integer> eldest) {
        return size() > 1024;
      }
    };
    int x = seed++;
    long sum = 0;
    for (int i = 0; i < 180000; i++) {
      x = (x * 1309 + 13849) % 65536;
      int key = x / 32;
      if (i % 7 == 0) cache.remove(key);
      else if (i % 3 == 0) cache.put(key, i);
      else {
        int value = i;
        sum += cache.computeIfAbsent(key, k -> value);
      }
    }
    for (var entry : cache.entrySet()) sum = (sum + entry.getKey()) * 31 % 1000000007 + entry.getValue();
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Lrucaches::round); }
}
