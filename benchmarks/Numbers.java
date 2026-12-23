import java.util.ArrayList;
import java.util.Collections;

class Numbers {
  record Pair(int first, int second) {}

  static long round() {
    var numbers = new ArrayList<Integer>();
    int next = 1;
    for (int i = 0; i < 300000; i++) {
      next = next * 1103515245 + 12345;
      numbers.add((next >>> 8) % 1000003);
    }
    // Loops are faster here than Java's streams.
    var thirds = new ArrayList<Integer>(numbers.size());
    for (int n : numbers) thirds.add(n / 3);
    var even = new ArrayList<Integer>();
    for (int n : thirds) if (n % 2 == 0) even.add(n);
    var reversed = new ArrayList<>(even);
    Collections.reverse(reversed);
    var pairs = new ArrayList<Pair>(even.size());
    for (int i = 0; i < even.size(); i++) pairs.add(new Pair(even.get(i), reversed.get(i)));
    var products = new ArrayList<Long>(pairs.size());
    for (var pair : pairs) products.add((long) pair.first() * pair.second());
    long sum = 0;
    for (long n : products) sum += n;
    int count = 0;
    for (int n : even) if (n > 1000) count++;
    return sum + Collections.max(even) + count;
  }

  public static void main(String[] args) { Rounds.run(40, Numbers::round); }
}
