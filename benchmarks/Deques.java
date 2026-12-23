import java.util.ArrayDeque;

class Deques {
  static int seed = 0;

  static long round() {
    int start = seed++;
    var nodes = new ArrayDeque<Integer>();
    nodes.add(1);
    long sum = 0;
    while (!nodes.isEmpty()) {
      int node = nodes.removeFirst();
      sum += node + start;
      if (node < 262144) {
        nodes.add(node * 2);
        nodes.add(node * 2 + 1);
      }
    }

    var recent = new ArrayDeque<Integer>();
    for (int i = 0; i < 400000; i++) {
      int value = (i + start) % 4096;
      if (i % 3 == 0) {
        if (recent.size() == 1024) recent.removeLast();
        recent.addFirst(value);
      } else {
        if (recent.size() == 1024) recent.removeFirst();
        recent.add(value);
      }
      if (i % 8 == 0) sum += recent.getFirst() + recent.getLast();
    }
    while (!recent.isEmpty()) {
      sum += recent.removeFirst();
      sum -= recent.removeLast();
    }
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Deques::round); }
}
