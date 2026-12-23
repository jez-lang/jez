class Words {
  static String word(int n) {
    StringBuilder result = new StringBuilder();
    int rest = n;
    while (rest > 0) {
      result.append("abcdefghij".charAt(rest % 10));
      rest /= 10;
    }
    return result.toString();
  }

  static int vowels(String text) {
    int count = 0;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == 'a' || c == 'e' || c == 'i') count++;
    }
    return count;
  }

  static int round() {
    String[] words = new String[20000];
    for (int i = 0; i < words.length; i++) words[i] = word(i * 7919 % 100003);
    // Java needs a StringBuilder here, because `+=` would copy the text each time.
    StringBuilder builder = new StringBuilder();
    String smallest = words[0];
    int same = 0;
    for (String w : words) {
      builder.append(w).append(", ");
      if (w.compareTo(smallest) < 0) smallest = w;
      if (w.equals("ab" + "cd")) same++;
    }
    String text = builder.toString();
    return vowels(text) + text.length() + smallest.length() + same;
  }

  public static void main(String[] args) { Rounds.run(40, Words::round); }
}
