import java.util.Comparator;
import java.util.List;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

class Datasets {
  record Sale(int id, String shop, int item, double price, int count, int day) {}
  record Shop(String name, int area) {}
  record Both(Sale sale, Shop shop) {}

  static class Item {
    int sold = 0;
    double highest = Double.NEGATIVE_INFINITY;

    void add(Sale sale) {
      sold += sale.count;
      highest = Math.max(highest, sale.price);
    }

    Item add(Item other) {
      sold += other.sold;
      highest = Math.max(highest, other.highest);
      return this;
    }
  }

  static Sale sale(int i) {
    return new Sale(i, "shop " + i % 101, i * 31 % 1009, (double) (i * 7 % 1000) / 10, i % 9, i * 13 % 365);
  }

  static int round(List<Sale> sales, List<Shop> shops) {
    int chosen = (int) sales.stream().filter(s -> s.day >= 10 && s.day <= 200).filter(s -> s.price > 50).count();
    var items = sales.stream().collect(Collectors.groupingBy(Sale::item, Collector.of(Item::new, Item::add, Item::add)));
    int often = (int) items.values().stream().filter(item -> item.sold > 700).count();
    var totals = sales.stream().collect(Collectors.groupingBy(Sale::shop, Collector.of(
        () -> new double[1], (double[] total, Sale s) -> total[0] += s.price, (a, b) -> new double[] {a[0] + b[0]})));
    var best = totals.entrySet().stream().max(Comparator.comparingDouble(entry -> entry.getValue()[0])).get().getKey();
    int first = sales.stream().sorted(Comparator.comparingDouble(Sale::price).reversed().thenComparingInt(Sale::id)).limit(10).mapToInt(Sale::id).sum();
    var byName = shops.stream().collect(Collectors.toMap(Shop::name, shop -> shop));
    int large = sales.stream().map(s -> new Both(s, byName.get(s.shop))).filter(both -> both.shop.area > 50).toList().size();
    return chosen + often + best.length() + first + large;
  }

  public static void main(String[] args) {
    var sales = IntStream.range(0, 200000).mapToObj(Datasets::sale).toList();
    var shops = IntStream.range(0, 101).mapToObj(i -> new Shop("shop " + i, i)).toList();
    Rounds.run(40, () -> round(sales, shops));
  }
}
