// Sorts numbers, and people by one or two of their fields.
package main

import (
	"cmp"
	"fmt"
	"slices"
)

type Person struct {
	name string
	age  int32
}

func round(numbers []int32, people []Person) int32 {
	sorted := slices.Clone(numbers)
	slices.Sort(sorted)
	byAge := slices.Clone(people)
	slices.SortStableFunc(byAge, func(a, b Person) int { return cmp.Compare(a.age, b.age) })
	byName := slices.Clone(people)
	slices.SortFunc(byName, func(a, b Person) int { return cmp.Compare(a.name, b.name) })
	oldest := slices.Clone(people)
	slices.SortFunc(oldest, func(a, b Person) int {
		return cmp.Or(cmp.Compare(b.age, a.age), cmp.Compare(b.name, a.name))
	})
	return sorted[1000] + int32(len(byAge[10].name)) + byName[20].age + oldest[0].age
}

func main() {
	numbers := make([]int32, 100000)
	for i := range numbers {
		numbers[i] = int32(i * 7919 % 1000003)
	}
	people := make([]Person, 20000)
	for i := range people {
		people[i] = Person{fmt.Sprintf("Person %d", i*7919%100003), int32(i * 31 % 97)}
	}
	rounds(func(int32) int32 { return round(numbers, people) })
}
