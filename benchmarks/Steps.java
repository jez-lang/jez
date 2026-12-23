class Steps {
  static int steps(long start) {
    long n = start;
    int count = 0;
    while (n != 1) {
      n = n % 2 == 0 ? n / 2 : 3 * n + 1;
      count++;
    }
    return count;
  }

  static long round() {
    long total = 0;
    for (long i = 1; i < 100000; i++) total += steps(i);
    return total;
  }

  public static void main(String[] args) { Rounds.run(40, Steps::round); }
}
