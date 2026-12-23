class Sieve {
  static int primes(int n) {
    boolean[] isComposite = new boolean[n + 1];
    int count = 0;
    for (int i = 2; i <= n; i++) {
      if (!isComposite[i]) {
        count++;
        for (int j = i + i; j <= n; j += i) isComposite[j] = true;
      }
    }
    return count;
  }

  static void sort(int[] xs, int from, int to) {
    int middle = xs[(from + to) / 2];
    int i = from;
    int j = to;
    while (i <= j) {
      while (xs[i] < middle) i++;
      while (xs[j] > middle) j--;
      if (i <= j) {
        int old = xs[i];
        xs[i] = xs[j];
        xs[j] = old;
        i++;
        j--;
      }
    }
    if (from < j) sort(xs, from, j);
    if (i < to) sort(xs, i, to);
  }

  static long round() {
    long seed = 42;
    int[] numbers = new int[200000];
    for (int i = 0; i < numbers.length; i++) {
      seed = (seed * 1103515245 + 12345) % 2147483648L;
      numbers[i] = (int) seed;
    }
    sort(numbers, 0, numbers.length - 1);
    long sum = primes(1000000);
    for (int i = 0; i < numbers.length; i += 1000) sum += numbers[i];
    return sum;
  }

  public static void main(String[] args) { Rounds.run(40, Sieve::round); }
}
