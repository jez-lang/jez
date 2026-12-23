import java.util.HashMap;
import java.util.Arrays;

class Disjointsets {
  static class DisjointSet {
    final HashMap<Integer, Integer> positions = new HashMap<>();
    int[] parents = new int[0];
    int groupCount;

    int add(int value) {
      Integer index = positions.get(value);
      if (index != null) return index;
      int next = positions.size();
      if (next == parents.length) parents = Arrays.copyOf(parents, Math.max(4, next * 2));
      positions.put(value, next);
      parents[next] = -1;
      groupCount++;
      return next;
    }

    int root(int index) {
      while (parents[index] >= 0) {
        int parent = parents[index];
        int grandparent = parents[parent];
        if (grandparent >= 0) {
          parents[index] = grandparent;
          index = grandparent;
        } else index = parent;
      }
      return index;
    }

    boolean union(int a, int b) {
      int first = root(add(a));
      int second = root(add(b));
      if (first == second) return false;
      if (parents[first] > parents[second]) {
        int temp = first;
        first = second;
        second = temp;
      }
      parents[first] += parents[second];
      parents[second] = first;
      groupCount--;
      return true;
    }

    int groupSize(int value) {
      Integer index = positions.get(value);
      return index == null ? 1 : -parents[root(index)];
    }
  }

  static int seed = 0;

  static long round() {
    int width = 300;
    var cells = new DisjointSet();
    int x = seed++;
    for (int i = 0; i < width * width; i++) {
      cells.add(i);
      x = (x * 1309 + 13849) % 65536;
      if (i % width != 0 && x < 34000) cells.union(i, i - 1);
      x = (x * 1309 + 13849) % 65536;
      if (i >= width && x < 34000) cells.union(i, i - width);
    }
    long sum = cells.groupCount;
    for (int i = 0; i < width * width; i++) sum += cells.groupSize(i);
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Disjointsets::round); }
}
