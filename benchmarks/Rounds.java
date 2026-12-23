import java.util.function.Supplier;

class Rounds {
  /** Prints each round's result, and the average time of the second half, once the JVM is warmed up. */
  static void run(int rounds, Supplier<Object> round) {
    long start = 0;
    for (int i = 0; i < rounds; i++) {
      if (i == rounds / 2) start = System.nanoTime();
      System.out.println(round.get());
    }
    System.err.println((System.nanoTime() - start) / 1e6 / (rounds - rounds / 2));
  }
}
