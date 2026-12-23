import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

class Sorting {
  record Person(String name, int age) {}

  static <T> List<T> sorted(List<T> values, Comparator<T> comparator) {
    var result = new ArrayList<>(values);
    result.sort(comparator);
    return result;
  }

  static int round(List<Integer> numbers, List<Person> people) {
    var sorted = sorted(numbers, Comparator.naturalOrder());
    var byAge = sorted(people, Comparator.comparingInt(Person::age));
    var byName = sorted(people, Comparator.comparing(Person::name));
    var oldest = sorted(people, Collections.reverseOrder(Comparator.comparingInt(Person::age).thenComparing(Person::name)));
    return sorted.get(1000) + byAge.get(10).name().length() + byName.get(20).age() + oldest.get(0).age();
  }

  public static void main(String[] args) {
    var numbers = new ArrayList<Integer>();
    for (int i = 0; i < 100000; i++) numbers.add(i * 7919 % 1000003);
    var people = new ArrayList<Person>();
    for (int i = 0; i < 20000; i++) people.add(new Person("Person " + i * 7919 % 100003, i * 31 % 97));
    Rounds.run(40, () -> round(numbers, people));
  }
}
