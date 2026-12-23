import java.util.HashMap;

/** Java has no such collection, so this has the same kind of tree, whose nodes never change. */
class Intervals {
  static final class Node {
    final int key, start, end, latest;
    final long number, rank;
    final Node left, right;

    Node(int key, int start, int end, long number, long rank, Node left, Node right) {
      this.key = key;
      this.start = start;
      this.end = end;
      this.number = number;
      this.rank = rank;
      this.left = left;
      this.right = right;
      int latest = end;
      if (left != null) latest = Math.max(latest, left.latest);
      if (right != null) latest = Math.max(latest, right.latest);
      this.latest = latest;
    }

    Node with(Node left, Node right) { return new Node(key, start, end, number, rank, left, right); }
    boolean isBefore(int start, long number) { return this.start < start || this.start == start && this.number < number; }
  }

  record Halves(Node before, Node after) {}
  record Place(int start, long number) {}

  static int seed = 0;
  static long sum;

  static long rank(long number) {
    long first = (number + 1) * -7046029254386353131L;
    long second = (first ^ (first >>> 30)) * -4658895280553007687L;
    return second ^ (second >>> 31);
  }

  static Node insert(Node tree, Node node) {
    if (tree == null) return node;
    if (tree.rank < node.rank) {
      var halves = split(tree, node.start, node.number);
      return node.with(halves.before(), halves.after());
    }
    if (tree.isBefore(node.start, node.number)) return tree.with(tree.left, insert(tree.right, node));
    return tree.with(insert(tree.left, node), tree.right);
  }

  static Halves split(Node tree, int start, long number) {
    if (tree == null) return new Halves(null, null);
    if (tree.isBefore(start, number)) {
      var halves = split(tree.right, start, number);
      return new Halves(tree.with(tree.left, halves.before()), halves.after());
    }
    var halves = split(tree.left, start, number);
    return new Halves(halves.before(), tree.with(halves.after(), tree.right));
  }

  static Node remove(Node tree, int start, long number) {
    if (tree.number == number) return join(tree.left, tree.right);
    if (tree.isBefore(start, number)) return tree.with(tree.left, remove(tree.right, start, number));
    return tree.with(remove(tree.left, start, number), tree.right);
  }

  static Node join(Node a, Node b) {
    if (a == null) return b;
    if (b == null) return a;
    return a.rank > b.rank ? a.with(a.left, join(a.right, b)) : b.with(join(a, b.left), b.right);
  }

  static void collect(Node tree, int x) {
    if (tree == null || tree.latest <= x) return;
    collect(tree.left, x);
    if (tree.start <= x) {
      if (tree.end > x) sum += tree.key ^ tree.end;
      collect(tree.right, x);
    }
  }

  static long round() {
    var places = new HashMap<Integer, Place>();
    Node tree = null;
    int x = seed++;
    sum = 0;
    for (int i = 0; i < 20000; i++) {
      x = (x * 1309 + 13849) % 65536;
      var old = places.put(x % 5000, new Place(x, i));
      if (old != null) tree = remove(tree, old.start(), old.number());
      tree = insert(tree, new Node(x % 5000, x, x + 1 + i % 50, i, rank(i), null, null));
      if (i % 4 == 0) {
        var gone = places.remove(i % 5000);
        if (gone != null) tree = remove(tree, gone.start(), gone.number());
      }
      collect(tree, x ^ 1024);
    }
    return sum + places.size();
  }

  public static void main(String[] args) { Rounds.run(40, Intervals::round); }
}
