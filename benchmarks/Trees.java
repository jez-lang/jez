class Trees {
  sealed interface Tree permits Leaf, Node {
    default int count() {
      return switch (this) {
        case Leaf l -> 0;
        case Node(Tree left, Tree right) -> left.count() + right.count() + 1;
      };
    }
  }
  enum Leaf implements Tree { LEAF }
  record Node(Tree left, Tree right) implements Tree {}

  static Tree build(int depth) {
    return depth == 0 ? Leaf.LEAF : new Node(build(depth - 1), build(depth - 1));
  }

  static long round() {
    long total = 0;
    for (int i = 0; i < 64; i++) total += build(14).count();
    return total;
  }

  public static void main(String[] args) {
    Tree keep = build(18);
    Rounds.run(40, Trees::round);
    System.out.println(keep.count());
  }
}
