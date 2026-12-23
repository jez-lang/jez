import java.util.TreeMap;

class Rangesets {
  static int seed = 0;

  static void remove(TreeMap<Integer, Integer> spans, int start, int end) {
    var before = spans.lowerEntry(start);
    if (before != null && before.getValue() > start) {
      spans.put(before.getKey(), start);
      if (before.getValue() > end) spans.put(end, before.getValue());
    }
    for (var next = spans.ceilingEntry(start); next != null && next.getKey() < end; next = spans.ceilingEntry(start)) {
      spans.remove(next.getKey());
      if (next.getValue() > end) spans.put(end, next.getValue());
    }
  }

  static void add(TreeMap<Integer, Integer> spans, int start, int end) {
    var before = spans.lowerEntry(start);
    if (before != null && before.getValue() >= start) {
      start = before.getKey();
      end = Math.max(end, before.getValue());
    }
    for (var next = spans.ceilingEntry(start); next != null && next.getKey() <= end; next = spans.ceilingEntry(start)) {
      end = Math.max(end, next.getValue());
      spans.remove(next.getKey());
    }
    spans.put(start, end);
  }

  static long round() {
    var booked = new TreeMap<Integer, Integer>();
    int x = seed++;
    long sum = 0;
    for (int i = 0; i < 60000; i++) {
      x = (x * 1309 + 13849) % 65536;
      int end = x + 1 + i % 5;
      if (i % 3 == 0) remove(booked, x, end); else add(booked, x, end);
      var found = booked.floorEntry(x ^ 1024);
      if (found != null && found.getValue() > (x ^ 1024)) sum += i;
    }
    for (var span : booked.entrySet()) sum = (sum * 31 + span.getKey() + span.getValue()) % 1000000007;
    return sum + booked.size();
  }

  public static void main(String[] args) { Rounds.run(40, Rangesets::round); }
}
