import java.util.TreeMap;

class Rangemaps {
  record Rate(int end, int value) {}

  static int seed = 0;

  static void put(TreeMap<Integer, Rate> rates, int start, int end, int value) {
    var before = rates.lowerEntry(start);
    if (before != null && before.getValue().end() > start) {
      rates.put(before.getKey(), new Rate(start, before.getValue().value()));
      if (before.getValue().end() > end) rates.put(end, before.getValue());
    }
    for (var next = rates.ceilingEntry(start); next != null && next.getKey() < end; next = rates.ceilingEntry(start)) {
      rates.remove(next.getKey());
      if (next.getValue().end() > end) rates.put(end, next.getValue());
    }
    rates.put(start, new Rate(end, value));
  }

  static long round() {
    var rates = new TreeMap<Integer, Rate>();
    rates.put(0, new Rate(70000, 0));
    int x = seed++;
    long sum = 0;
    for (int i = 0; i < 60000; i++) {
      x = (x * 1309 + 13849) % 65536;
      put(rates, x, x + 1 + i % 20, i);
      sum += rates.floorEntry(x ^ 1024).getValue().value();
    }
    for (var entry : rates.entrySet()) {
      sum = (sum * 31 + (entry.getKey() ^ entry.getValue().end() ^ entry.getValue().value())) % 1000000007;
    }
    return sum + rates.size();
  }

  public static void main(String[] args) { Rounds.run(40, Rangemaps::round); }
}
