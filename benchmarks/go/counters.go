// Counts numbers and strings, joins two counters, and finds the most common values.
package main

import (
	"cmp"
	"fmt"
	"maps"
	"slices"
)

type Common[T any] struct {
	value T
	count int32
}

func mostCommon[T comparable](counts map[T]int32) int32 {
	sorted := make([]Common[T], 0, len(counts))
	for value, count := range counts {
		sorted = append(sorted, Common[T]{value, count})
	}
	slices.SortFunc(sorted, func(a, b Common[T]) int { return cmp.Compare(b.count, a.count) })
	var sum int32
	for _, one := range sorted[:10] {
		sum += one.count
	}
	return sum
}

func total(counts map[int32]int32) int32 {
	var sum int32
	for _, count := range counts {
		sum += count
	}
	return sum
}

func round(seed int32) int32 {
	names := make([]string, 500)
	for i := range names {
		names[i] = fmt.Sprintf("name%d", i)
	}
	numbers := map[int32]int32{}
	words := map[string]int32{}
	x := seed
	for range 200000 {
		x = (x*1309 + 13849) % 65536
		numbers[x%5000]++
		words[names[x*(x%7)%500]]++
	}
	others := map[int32]int32{}
	for i := int32(1); i <= 4; i++ {
		others[i]++
	}
	for i := range int32(20000) {
		others[i]++
	}
	sum := maps.Clone(numbers)
	for value, count := range others {
		sum[value] += count
	}
	smaller := map[int32]int32{}
	for value, count := range numbers {
		if least := min(count, others[value]); least != 0 {
			smaller[value] = least
		}
	}
	return total(sum) + total(smaller) + mostCommon(numbers) + mostCommon(words)
}

func main() { rounds(round) }
