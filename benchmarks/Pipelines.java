import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

class Pipelines {
  record Sale(int product, int amount, double price) {}

  static double round(List<Sale> sales, int number) {
    int numbers = IntStream.range(0, 1000000).map(x -> x * 7 + number).filter(x -> x % 3 != 0).map(x -> (x ^ 5) & 1023).sum();
    double income = 0;
    for (double value : (Iterable<Double>) sales.stream().filter(s -> s.amount > number % 5).map(s -> s.amount * s.price).filter(x -> x > 20.0)::iterator) income += value;
    int products = sales.stream().mapToInt(Sale::product).filter(x -> x % 2 == 0).map(x -> x + number).reduce(0, (a, b) -> (a * 31 + b) & 65535);
    long pairs = IntStream.range(0, 1000).boxed().flatMap(x -> Stream.of(x, x + 1)).mapToInt(x -> x * 2 + number).filter(x -> x % 3 == 0).count();
    return (double) numbers + income + products + pairs;
  }

  public static void main(String[] args) {
    List<Sale> sales = IntStream.range(0, 200000).mapToObj(i -> new Sale(i % 100, i % 11, (i % 50) * 0.5)).toList();
    int[] number = {0};
    Rounds.run(40, () -> round(sales, number[0]++));
  }
}
