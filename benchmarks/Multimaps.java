import java.util.ArrayList;
import java.util.HashMap;

class Multimaps {
  static int round() {
    var small = new HashMap<Integer, ArrayList<Integer>>();
    var large = new HashMap<Integer, ArrayList<String>>();
    String[] names = new String[100];
    for (int i = 0; i < names.length; i++) names[i] = "name" + i;
    int x = 1;
    for (int i = 0; i < 100000; i++) {
      x = (x * 1309 + 13849) % 65536;
      small.computeIfAbsent(x % 20000, key -> new ArrayList<>()).add(i);
      large.computeIfAbsent(x % 8, key -> new ArrayList<>()).add(names[x % 100]);
    }
    for (int key = 0; key < 5000; key++) small.remove(key * 2);
    int sum = 0;
    for (var values : small.values()) sum += values.size();
    for (var entry : small.entrySet()) for (int value : entry.getValue()) sum += (entry.getKey() ^ value) % 100;
    for (int key = 0; key < 8; key++) for (String name : large.getOrDefault(key, new ArrayList<>())) sum += name.length();
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Multimaps::round); }
}
