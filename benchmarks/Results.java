class Results {
  sealed interface Problem {}
  record UnknownSymbol(int position) implements Problem {}
  record DividedByZero(int position) implements Problem {}
  record Unfinished() implements Problem {}

  // A result with a number needs no wrapper class of its own here, which is faster than two classes behind an interface.
  record Result(int value, Problem error) {}

  static Result ok(int value) { return new Result(value, null); }
  static Result err(Problem error) { return new Result(0, error); }

  static final class Reader {
    final int[] codes;
    int position = 0;

    Reader(int[] codes) { this.codes = codes; }

    Result next() {
      if (position >= codes.length) return err(new Unfinished());
      position++;
      return ok(codes[position - 1]);
    }

    Result digit() {
      var code = next();
      if (code.error != null) return code;
      return code.value < 10 ? code : err(new UnknownSymbol(position));
    }

    Result product() {
      var first = digit();
      if (first.error != null) return first;
      int result = first.value;
      while (position < codes.length && codes[position] < 12) {
        var operator = next();
        if (operator.error != null) return operator;
        var other = digit();
        if (other.error != null) return other;
        if (operator.value == 10) result = result * other.value % 1000;
        else {
          var divided = divide(result, other.value);
          if (divided.error != null) return divided;
          result = divided.value;
        }
      }
      return ok(result);
    }

    Result divide(int a, int b) { return b == 0 ? err(new DividedByZero(position)) : ok(a / b); }

    Result sum() {
      var first = product();
      if (first.error != null) return first;
      int result = first.value;
      while (position < codes.length) {
        var operator = next();
        if (operator.error != null) return operator;
        var other = product();
        if (other.error != null) return other;
        if (operator.value == 12) result += other.value;
        else result -= other.value;
      }
      return ok(result);
    }
  }

  static long round() {
    int next = 1;
    long total = 0;
    for (int n = 0; n < 20000; n++) {
      var codes = new int[31];
      for (int i = 0; i < 31; i++) {
        next = next * 1103515245 + 12345;
        int number = next >>> 8;
        codes[i] = i % 2 == 0 ? number % 50 % 10 : 10 + number % 4;
      }
      if ((next >>> 8 & 7) == 0) codes[30] = 12;
      var result = new Reader(codes).sum();
      if (result.error == null) total += result.value;
      else
        switch (result.error) {
          case UnknownSymbol(int at) -> total += at * 1000;
          case DividedByZero(int at) -> total -= at;
          case Unfinished() -> total += 7;
        }
    }
    return total;
  }

  public static void main(String[] args) { Rounds.run(40, Results::round); }
}
