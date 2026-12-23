import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;

class Keyedqueues {
  record Entry(int node, int distance) {}

  static int seed = 0;

  static int round() {
    int size = 20000;
    int x = ++seed;
    int[] targets = new int[size * 6];
    int[] costs = new int[size * 6];
    for (int i = 0; i < size; i++) {
      for (int edge = 0; edge < 6; edge++) {
        int index = i * 6 + edge;
        x = x * 1103515245 + 12345;
        targets[index] = edge == 0 ? (i + 1) % size : (x >>> 8) % size;
        x = x * 1103515245 + 12345;
        costs[index] = 1 + (x >>> 8) % 100;
      }
    }
    int[] distances = new int[size];
    Arrays.fill(distances, Integer.MAX_VALUE);
    var queue = new PriorityQueue<Entry>(Comparator.comparingInt(Entry::distance));
    distances[0] = 0;
    queue.add(new Entry(0, 0));
    while (!queue.isEmpty()) {
      var entry = queue.remove();
      int node = entry.node();
      int distance = entry.distance();
      if (distance != distances[node]) continue;
      for (int index = node * 6; index < node * 6 + 6; index++) {
        int next = targets[index];
        int total = distance + costs[index];
        if (total < distances[next]) {
          distances[next] = total;
          queue.add(new Entry(next, total));
        }
      }
    }
    int sum = 0;
    for (int distance : distances) sum += distance;
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Keyedqueues::round); }
}
