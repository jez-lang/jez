// Adds to sorted maps, finds and removes keys, and goes through them in order.
package main

import "fmt"

func round(seed int32) int32 {
	names := make([]string, 2000)
	for i := range names {
		names[i] = fmt.Sprintf("name%d", i*7919%2003)
	}
	var numbers sortedMap[int32, int32]
	var words sortedMap[string, int32]
	x := seed
	for i := range int32(50000) {
		x = (x*1309 + 13849) % 65536
		numbers.put(x, i)
		name := names[x%2000]
		if found := words.get(name); found != nil {
			found.value++
		} else {
			words.put(name, 1)
		}
	}
	var sum int32
	for i := range 50000 {
		x = (x*1309 + 13849) % 65536
		if found := numbers.ceiling(x); found != nil {
			sum += found.key ^ found.value
		}
		if i%2 == 0 {
			numbers.remove(x)
		}
	}
	for key, value := range numbers.all {
		sum = sum*31 + (key ^ value)
	}
	for name, count := range words.all {
		sum = sum*31 + int32(len(name)) + count
	}
	return sum
}

func main() { rounds(round) }
