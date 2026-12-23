class Balanced {
  enum Color { RED, BLACK }
  sealed interface Tree permits Leaf, Node {}
  enum Leaf implements Tree { LEAF }
  record Node(Color color, Tree left, int key, Tree right) implements Tree {}

  static Tree node(Tree left, int key, Tree right) { return new Node(Color.BLACK, left, key, right); }

  static Tree split(Tree a, int x, Tree b, int y, Tree c, int z, Tree d) {
    return new Node(Color.RED, node(a, x, b), y, node(c, z, d));
  }

  static boolean isRed(Tree tree) { return tree instanceof Node n && n.color == Color.RED; }

  // Checks written out, because they run faster than nested record patterns in Java 21.
  static Tree balance(Tree left, int key, Tree right) {
    if (left instanceof Node l && l.color == Color.RED) {
      if (isRed(l.left)) {
        Node ll = (Node) l.left;
        return split(ll.left, ll.key, ll.right, l.key, l.right, key, right);
      }
      if (isRed(l.right)) {
        Node lr = (Node) l.right;
        return split(l.left, l.key, lr.left, lr.key, lr.right, key, right);
      }
    }
    if (right instanceof Node r && r.color == Color.RED) {
      if (isRed(r.left)) {
        Node rl = (Node) r.left;
        return split(left, key, rl.left, rl.key, rl.right, r.key, r.right);
      }
      if (isRed(r.right)) {
        Node rr = (Node) r.right;
        return split(left, key, r.left, r.key, rr.left, rr.key, rr.right);
      }
    }
    return node(left, key, right);
  }

  static Tree insertBelow(Tree tree, int key) {
    if (!(tree instanceof Node n)) return new Node(Color.RED, Leaf.LEAF, key, Leaf.LEAF);
    if (key < n.key) {
      Tree left = insertBelow(n.left, key);
      return n.color == Color.BLACK ? balance(left, n.key, n.right) : new Node(n.color, left, n.key, n.right);
    }
    if (key > n.key) {
      Tree right = insertBelow(n.right, key);
      return n.color == Color.BLACK ? balance(n.left, n.key, right) : new Node(n.color, n.left, n.key, right);
    }
    return tree;
  }

  static Tree insert(Tree tree, int key) {
    return insertBelow(tree, key) instanceof Node n ? node(n.left, n.key, n.right) : Leaf.LEAF;
  }

  static int height(Tree tree) {
    return tree instanceof Node n ? Math.max(height(n.left), height(n.right)) + 1 : 0;
  }

  static long round() {
    Tree tree = Leaf.LEAF;
    long key = 1;
    for (int i = 0; i < 50000; i++) {
      key = key * 1103515245 % 2147483647;
      tree = insert(tree, (int) key);
    }
    return height(tree);
  }

  public static void main(String[] args) { Rounds.run(40, Balanced::round); }
}
