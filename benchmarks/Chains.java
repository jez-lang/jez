class Chains {
  sealed interface Chain<T> permits Link, End {}
  record Link<T>(T head, Chain<T> tail) implements Chain<T> {}
  record End<T>() implements Chain<T> {}

  static final End<Integer> END = new End<>();

  static Chain<Integer> numbers(int n) {
    Chain<Integer> result = END;
    for (int i = 0; i < n; i++) result = new Link<>(i, result);
    return result;
  }

  // Java doesn't turn tail calls into loops, so these are loops.
  static Chain<Integer> tripled(Chain<Integer> from, Chain<Integer> result) {
    while (from instanceof Link<Integer>(Integer head, Chain<Integer> tail)) {
      result = new Link<>(head * 3, result);
      from = tail;
    }
    return result;
  }

  static <T> Chain<T> reversed(Chain<T> from, Chain<T> result) {
    while (from instanceof Link<T>(T head, Chain<T> tail)) {
      result = new Link<>(head, result);
      from = tail;
    }
    return result;
  }

  static long sum(Chain<Integer> chain) {
    long result = 0;
    while (chain instanceof Link<Integer>(Integer head, Chain<Integer> tail)) {
      result += head;
      chain = tail;
    }
    return result;
  }

  static long round() {
    long total = 0;
    for (int i = 0; i < 100; i++) {
      Chain<Integer> chain = numbers(10000);
      Chain<Integer> changed = reversed(tripled(chain, END), END);
      total += sum(chain) + sum(changed);
    }
    return total;
  }

  public static void main(String[] args) { Rounds.run(40, Chains::round); }
}
