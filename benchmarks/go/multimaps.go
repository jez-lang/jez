// Groups numbers and strings one by one, in many small groups and a few large ones, and takes some out again.
package main

import "fmt"

func round(int32) int32 {
	names := make([]string, 100)
	for i := range names {
		names[i] = fmt.Sprintf("name%d", i)
	}
	small := map[int32][]int32{}
	large := map[int32][]string{}
	x := int32(1)
	for i := range int32(100000) {
		x = (x*1309 + 13849) % 65536
		small[x%20000] = append(small[x%20000], i)
		large[x%8] = append(large[x%8], names[x%100])
	}
	for key := range int32(5000) {
		delete(small, key*2)
	}
	var sum int32
	for _, values := range small {
		sum += int32(len(values))
	}
	for key, values := range small {
		for _, value := range values {
			sum += (key ^ value) % 100
		}
	}
	for key := range int32(8) {
		for _, name := range large[key] {
			sum += int32(len(name))
		}
	}
	return sum
}

func main() { rounds(round) }
