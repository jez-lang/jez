import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

class Queues {
  record Task(String name, int due) {}

  static int round(List<String> names) {
    var numbers = new PriorityQueue<Integer>();
    int next = 1;
    for (int i = 0; i < 100000; i++) {
      next = next * 1103515245 + 12345;
      numbers.add(next >>> 8);
    }
    int result = 0;
    while (!numbers.isEmpty()) result = result * 31 + numbers.remove();

    var tasks = new PriorityQueue<Task>(Comparator.comparingInt(Task::due));
    for (String name : names) {
      next = next * 1103515245 + 12345;
      tasks.add(new Task(name, next >>> 20));
    }
    for (int i = 0; i < 100000; i++) {
      var task = tasks.remove();
      next = next * 1103515245 + 12345;
      tasks.add(new Task(task.name(), task.due() + (next >>> 20)));
      result = result * 31 + task.due();
    }
    return result;
  }

  public static void main(String[] args) {
    var names = new ArrayList<String>();
    for (int i = 0; i < 1000; i++) names.add("Task " + i);
    Rounds.run(40, () -> round(names));
  }
}
