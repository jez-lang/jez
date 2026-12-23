class Planets {
  record Vec(double x, double y, double z) {
    Vec plus(Vec other) { return new Vec(x + other.x, y + other.y, z + other.z); }
    Vec minus(Vec other) { return new Vec(x - other.x, y - other.y, z - other.z); }
    Vec times(double by) { return new Vec(x * by, y * by, z * by); }
    double dot(Vec other) { return x * other.x + y * other.y + z * other.z; }
  }
  record Body(Vec place, Vec speed, double mass) {}

  static Body pulled(Body body, Body by, double step) {
    Vec way = by.place.minus(body.place);
    double distance = way.dot(way) + 0.01;
    Vec speed = body.speed.plus(way.times(by.mass * step / (distance * distance)));
    return new Body(body.place.plus(speed.times(step)), speed, body.mass);
  }

  static double round() {
    Body a = new Body(new Vec(0, 0, 0), new Vec(0, 0.1, 0), 5);
    Body b = new Body(new Vec(1, 0.5, 0.2), new Vec(0, -1, 0.3), 1);
    for (int i = 0; i < 2000000; i++) {
      Body next = pulled(a, b, 0.001);
      b = pulled(b, a, 0.001);
      a = next;
    }
    return a.place.dot(b.place);
  }

  public static void main(String[] args) { Rounds.run(40, Planets::round); }
}
