import java.util.HashMap;

class Bimaps {
  static int seed = 0;

  static int round() {
    var forward = new HashMap<Integer, Integer>();
    var backward = new HashMap<Integer, Integer>();
    int x = seed++;
    for (int i = 0; i < 100000; i++) {
      x = (x * 1309 + 13849) % 65536;
      int key = x % 10000;
      int value = key * 2 + i / 10000 % 2;
      Integer owner = backward.get(value);
      if (owner == null) {
        Integer old = forward.put(key, value);
        if (old != null) backward.remove(old);
        backward.put(value, key);
      }
      if (i % 5 == 0) {
        Integer old = forward.remove((key + 1) % 10000);
        if (old != null) backward.remove(old);
      }
    }
    int sum = forward.size();
    for (int key = 0; key < 10000; key++) {
      if (forward.containsKey(key)) {
        int value = forward.get(key);
        sum += value + backward.get(value);
      }
    }
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Bimaps::round); }
}
