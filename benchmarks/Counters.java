import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

class Counters {
  static <T> int mostCommon(Map<T, Integer> counts) {
    return counts.entrySet().stream().sorted(Map.Entry.comparingByValue(Comparator.reverseOrder())).limit(10).mapToInt(Map.Entry::getValue).sum();
  }

  static int total(Map<Integer, Integer> counts) {
    int result = 0;
    for (int count : counts.values()) result += count;
    return result;
  }

  static int seed = 0;

  static int round() {
    String[] names = new String[500];
    for (int i = 0; i < names.length; i++) names[i] = "name" + i;
    var numbers = new HashMap<Integer, Integer>();
    var words = new HashMap<String, Integer>();
    int x = seed++;
    for (int i = 0; i < 200000; i++) {
      x = (x * 1309 + 13849) % 65536;
      numbers.merge(x % 5000, 1, Integer::sum);
      words.merge(names[x * (x % 7) % 500], 1, Integer::sum);
    }
    var others = new HashMap<Integer, Integer>();
    for (int i = 1; i <= 4; i++) others.merge(i, 1, Integer::sum);
    for (int i = 0; i < 20000; i++) others.merge(i, 1, Integer::sum);
    var sum = new HashMap<>(numbers);
    others.forEach((value, count) -> sum.merge(value, count, Integer::sum));
    var smaller = new HashMap<Integer, Integer>();
    numbers.forEach((value, count) -> {
      int least = Math.min(count, others.getOrDefault(value, 0));
      if (least != 0) smaller.put(value, least);
    });
    return total(sum) + total(smaller) + mostCommon(numbers) + mostCommon(words);
  }

  public static void main(String[] args) { Rounds.run(40, Counters::round); }
}
