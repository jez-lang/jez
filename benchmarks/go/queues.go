// Takes numbers and tasks out of priority queues, also while more are added.
package main

import "fmt"

type Task struct {
	name string
	due  int32
}

func round(names []string) int32 {
	numbers := queue[int32]{before: func(a, b int32) bool { return a < b }}
	next := uint32(1)
	for range 100000 {
		next = next*1103515245 + 12345
		numbers.add(int32(next >> 8))
	}
	var result int32
	for numbers.Len() > 0 {
		result = result*31 + numbers.removeHead()
	}

	tasks := queue[Task]{before: func(a, b Task) bool { return a.due < b.due }}
	for _, name := range names {
		next = next*1103515245 + 12345
		tasks.add(Task{name, int32(next >> 20)})
	}
	for range 100000 {
		task := tasks.removeHead()
		next = next*1103515245 + 12345
		tasks.add(Task{task.name, task.due + int32(next>>20)})
		result = result*31 + task.due
	}
	return result
}

func main() {
	names := make([]string, 1000)
	for i := range names {
		names[i] = fmt.Sprintf("Task %d", i)
	}
	rounds(func(int32) int32 { return round(names) })
}
