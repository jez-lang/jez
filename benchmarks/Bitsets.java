import java.util.BitSet;

class Bitsets {
  static int seed = 0;

  static BitSet primes(int limit) {
    var result = new BitSet();
    result.set(2, limit);
    for (int i = 2; i < 500; i++) if (result.get(i)) for (int j = i * i; j < limit; j += i) result.clear(j);
    return result;
  }

  static long round() {
    var all = primes(250000);
    var numbers = new BitSet();
    int start = seed++;
    int x = start;
    long sum = 0;
    for (int i = 0; i < 50000; i++) {
      x = (x * 1309 + 13849) % 65536;
      if (i % 3 == 0) numbers.clear(x ^ 77); else numbers.set(x);
      if (i % 100 == 0) {
        var common = (BitSet) numbers.clone();
        common.and(all);
        var others = (BitSet) numbers.clone();
        others.andNot(all);
        sum += common.cardinality() + others.cardinality();
      }
    }
    for (int number = all.nextSetBit(0); number >= 0; number = all.nextSetBit(number + 1)) sum += number ^ start;
    return sum + all.cardinality();
  }

  public static void main(String[] args) { Rounds.run(40, Bitsets::round); }
}
