import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

class Tables {
  static int increased(Integer count) { return count == null ? 1 : count + 1; }

  static int round(List<String> words) {
    var counts = new HashMap<Integer, Integer>();
    int next = 1;
    for (int i = 0; i < 300000; i++) {
      next = (next * 1103515 + 12345) % 1000003;
      int key = next % 50000;
      counts.put(key, increased(counts.get(key)));
    }
    for (int i = 0; i < 50000; i += 3) counts.remove(i);
    int result = counts.size();
    for (int i = 0; i < 50000; i++) if (counts.containsKey(i)) result += counts.get(i);

    var wordCounts = new HashMap<String, Integer>();
    for (int i = 0; i < 10; i++) for (String word : words) wordCounts.put(word, increased(wordCounts.get(word)));
    var seen = new HashSet<String>();
    for (var entry : wordCounts.entrySet()) if (entry.getValue() > 10) seen.add(entry.getKey());
    return result + wordCounts.size() + seen.size();
  }

  public static void main(String[] args) {
    var words = new ArrayList<String>();
    for (int i = 0; i < 20000; i++) words.add("word " + i * 7919 % 15013);
    Rounds.run(40, () -> round(words));
  }
}
