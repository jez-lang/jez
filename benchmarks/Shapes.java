class Shapes {
  interface Shape {
    double area();
    void move(double by);
    default boolean isLarge() { return area() > 50; }
  }

  static final class Circle implements Shape {
    double x;
    final double r;
    Circle(double x, double r) { this.x = x; this.r = r; }
    public double area() { return 3 * r * r + x; }
    public void move(double by) { x += by; }
  }

  static final class Square implements Shape {
    double x;
    final double side;
    Square(double x, double side) { this.x = x; this.side = side; }
    public double area() { return side * side + x; }
    public void move(double by) { x -= by; }
  }

  static final class Rect implements Shape {
    double x, w;
    final double h;
    Rect(double x, double w, double h) { this.x = x; this.w = w; this.h = h; }
    public double area() { return w * h; }
    public void move(double by) { x += by; w += by; }
    public boolean isLarge() { return w > 10; }
  }

  static final class Dot implements Shape {
    int moves;
    Dot(int moves) { this.moves = moves; }
    public double area() { return moves; }
    public void move(double by) { moves++; }
  }

  sealed interface Chain<T> permits Link, End {}
  record Link<T>(T head, Chain<T> tail) implements Chain<T> {}
  record End<T>() implements Chain<T> {}

  static Shape shape(int i) {
    return switch (i * 7 % 4) {
      case 0 -> new Circle(0, i / 1000.0);
      case 1 -> new Square(0, i / 1000.0);
      case 2 -> new Rect(0, 1, i / 1000.0);
      default -> new Dot(0);
    };
  }

  static Chain<Shape> shapes(int n) {
    Chain<Shape> result = new End<>();
    for (int i = 0; i < n; i++) result = new Link<>(shape(i), result);
    return result;
  }

  // Java doesn't turn tail calls into loops, so these are loops.
  static void move(Chain<Shape> chain, double by) {
    while (chain instanceof Link<Shape>(Shape head, Chain<Shape> tail)) {
      head.move(by);
      chain = tail;
    }
  }

  static double total(Chain<Shape> chain) {
    double result = 0;
    while (chain instanceof Link<Shape>(Shape head, Chain<Shape> tail)) {
      result = head.isLarge() ? result + head.area() : result + 1;
      chain = tail;
    }
    return result;
  }

  static double round() {
    Chain<Shape> chain = shapes(10000);
    double result = 0;
    for (int i = 0; i < 200; i++) {
      move(chain, 0.5);
      result += total(chain);
    }
    return result;
  }

  public static void main(String[] args) { Rounds.run(40, Shapes::round); }
}
