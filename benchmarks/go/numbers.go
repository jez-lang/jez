// Adds numbers to a slice one by one, and takes them through several steps.
package main

import "slices"

func round(int32) int64 {
	var numbers []int32
	next := uint32(1)
	for range 300000 {
		next = next*1103515245 + 12345
		numbers = append(numbers, int32(next>>8)%1000003)
	}
	var even []int32
	for _, n := range numbers {
		if third := n / 3; third%2 == 0 {
			even = append(even, third)
		}
	}
	var sum int64
	for i, n := range even {
		sum += int64(n) * int64(even[len(even)-1-i])
	}
	for _, n := range even {
		if n > 1000 {
			sum++
		}
	}
	return sum + int64(slices.Max(even))
}

func main() { rounds(round) }
