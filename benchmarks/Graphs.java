import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.PriorityQueue;

/** Java has no graphs, so this has one with the same parts: numbered vertices, and lists of neighbors. */
class Graphs {
  static final class Ints {
    int[] items = new int[2];
    int size;

    void add(int x) {
      if (size == items.length) items = Arrays.copyOf(items, size * 2);
      items[size++] = x;
    }
  }

  static final class Graph {
    final HashMap<Integer, Integer> places = new HashMap<>();
    final ArrayList<Integer> vertices = new ArrayList<>();
    final HashSet<Long> edges = new HashSet<>();
    final ArrayList<Ints> next = new ArrayList<>();
    final ArrayList<Ints> previous = new ArrayList<>();

    int place(int vertex) {
      Integer place = places.get(vertex);
      if (place != null) return place;
      places.put(vertex, vertices.size());
      vertices.add(vertex);
      next.add(new Ints());
      previous.add(new Ints());
      return vertices.size() - 1;
    }

    void add(int from, int to) {
      int a = place(from);
      int b = place(to);
      if (edges.add((long) a << 32 | b)) {
        next.get(a).add(b);
        previous.get(b).add(a);
      }
    }

    int layers() {
      int size = vertices.size();
      int[] missing = new int[size];
      int[] layers = new int[size];
      var ready = new Ints();
      for (int i = 0; i < size; i++) {
        missing[i] = previous.get(i).size;
        if (missing[i] == 0) ready.add(i);
      }
      int count = 0;
      for (int i = 0; i < ready.size; i++) {
        int vertex = ready.items[i];
        int layer = layers[vertex] + 1;
        count = Math.max(count, layer);
        var row = next.get(vertex);
        for (int j = 0; j < row.size; j++) {
          int neighbor = row.items[j];
          layers[neighbor] = Math.max(layers[neighbor], layer);
          if (--missing[neighbor] == 0) ready.add(neighbor);
        }
      }
      return count;
    }

    record Entry(int place, int cost) {}

    int cheapest(int from, int to) {
      int start = places.get(from);
      int end = places.get(to);
      int[] costs = new int[vertices.size()];
      Arrays.fill(costs, Integer.MAX_VALUE);
      var queue = new PriorityQueue<Entry>(Comparator.comparingInt(Entry::cost));
      costs[start] = 0;
      queue.add(new Entry(start, 0));
      while (!queue.isEmpty()) {
        var entry = queue.remove();
        if (entry.place() == end) return entry.cost();
        if (entry.cost() != costs[entry.place()]) continue;
        int a = vertices.get(entry.place());
        var row = next.get(entry.place());
        for (int j = 0; j < row.size; j++) {
          int neighbor = row.items[j];
          int total = entry.cost() + 1 + (a ^ vertices.get(neighbor)) % 100;
          if (total < costs[neighbor]) {
            costs[neighbor] = total;
            queue.add(new Entry(neighbor, total));
          }
        }
      }
      return 0;
    }

    Ints breadthFirst(int from) {
      var seen = new boolean[vertices.size()];
      var order = new Ints();
      order.add(places.get(from));
      seen[places.get(from)] = true;
      for (int i = 0; i < order.size; i++) {
        var row = next.get(order.items[i]);
        for (int j = 0; j < row.size; j++) if (!seen[row.items[j]]) {
          seen[row.items[j]] = true;
          order.add(row.items[j]);
        }
      }
      return order;
    }

    /** The number of strongly connected components. */
    int strongGroups() {
      int size = vertices.size();
      int[] numbers = new int[size];
      int[] lowest = new int[size];
      int[] nextOnes = new int[size];
      var isDone = new boolean[size];
      var open = new Ints();
      var path = new Ints();
      int number = 0;
      int count = 0;
      for (int start = 0; start < size; start++) {
        if (numbers[start] != 0) continue;
        path.add(start);
        while (path.size > 0) {
          int vertex = path.items[path.size - 1];
          if (numbers[vertex] == 0) {
            numbers[vertex] = lowest[vertex] = ++number;
            open.add(vertex);
          }
          var row = next.get(vertex);
          if (nextOnes[vertex] < row.size) {
            int neighbor = row.items[nextOnes[vertex]++];
            if (numbers[neighbor] == 0) path.add(neighbor);
            else if (!isDone[neighbor]) lowest[vertex] = Math.min(lowest[vertex], numbers[neighbor]);
          } else {
            path.size--;
            if (lowest[vertex] == numbers[vertex]) {
              int member;
              do {
                member = open.items[--open.size];
                isDone[member] = true;
              } while (member != vertex);
              count++;
            }
            if (path.size > 0) {
              int parent = path.items[path.size - 1];
              lowest[parent] = Math.min(lowest[parent], lowest[vertex]);
            }
          }
        }
      }
      return count;
    }
  }

  static int seed = 0;

  static long round() {
    int size = 20000;
    int x = seed++;
    var graph = new Graph();
    for (int i = 1; i < size; i++) graph.add(i - 1, i);
    for (int i = 0; i < 60000; i++) {
      x = (x * 1309 + 13849) % 65536;
      int from = x % (size - 300);
      graph.add(from, from + 1 + i % 299);
    }
    int layers = graph.layers();
    int cost = graph.cheapest(0, size - 1);
    long sum = 0;
    var order = graph.breadthFirst(0);
    for (int i = 0; i < order.size; i++) sum += graph.vertices.get(order.items[i]) ^ i;
    return sum + layers * 31L + cost + graph.strongGroups();
  }

  public static void main(String[] args) { Rounds.run(40, Graphs::round); }
}
