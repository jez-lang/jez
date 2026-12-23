import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

class Functions {
  // Java doesn't turn tail calls into loops, so these methods are loops.
  sealed interface Chain<T> permits Link, End {
    default Chain<T> reversed() {
      Chain<T> result = new End<>();
      Chain<T> rest = this;
      while (rest instanceof Link<T>(T head, Chain<T> tail)) {
        result = new Link<>(head, result);
        rest = tail;
      }
      return result;
    }

    default <U> Chain<U> mapped(Function<T, U> f) {
      Chain<U> result = new End<>();
      Chain<T> rest = this;
      while (rest instanceof Link<T>(T head, Chain<T> tail)) {
        result = new Link<>(f.apply(head), result);
        rest = tail;
      }
      return result.reversed();
    }

    default Chain<T> filtered(Predicate<T> keep) {
      Chain<T> result = new End<>();
      Chain<T> rest = this;
      while (rest instanceof Link<T>(T head, Chain<T> tail)) {
        if (keep.test(head)) result = new Link<>(head, result);
        rest = tail;
      }
      return result.reversed();
    }

    default <U> U fold(U start, BiFunction<U, T, U> f) {
      U result = start;
      Chain<T> rest = this;
      while (rest instanceof Link<T>(T head, Chain<T> tail)) {
        result = f.apply(result, head);
        rest = tail;
      }
      return result;
    }

    default void each(Consumer<T> f) {
      Chain<T> rest = this;
      while (rest instanceof Link<T>(T head, Chain<T> tail)) {
        f.accept(head);
        rest = tail;
      }
    }
  }

  record Link<T>(T head, Chain<T> tail) implements Chain<T> {}
  record End<T>() implements Chain<T> {}

  static Chain<Integer> numbers(int n) {
    Chain<Integer> result = new End<>();
    for (int i = 0; i < n; i++) result = new Link<>(i, result);
    return result;
  }

  static long round() {
    Chain<Integer> chain = numbers(10000);
    long[] total = {0}; // a Java lambda can't change a local variable
    for (int i = 0; i < 50; i++) {
      int n = i;
      Chain<Integer> changed = chain.mapped(x -> x * 3 + n).filtered(x -> x % 2 == 0);
      total[0] += changed.fold(0L, (sum, x) -> sum + x);
      chain.each(x -> total[0] += x ^ n);
    }
    return total[0];
  }

  public static void main(String[] args) { Rounds.run(40, Functions::round); }
}
