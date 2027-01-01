// Changes an ordered map and goes through the entries in insertion order.
package main

func round(seed int32) int32 {
	numbers := newLinkedMap[int32, int32]()
	x := seed
	for i := range int32(150000) {
		x = (x*1309 + 13849) % 65536
		key := x % 10000
		numbers.put(key, i)
		if i%5 == 0 {
			numbers.remove((key + 1) % 10000)
		}
		if i%10 == 0 {
			numbers.remove(numbers.first.key)
		}
	}
	sum := int32(len(numbers.entries))
	for key, value := range numbers.all {
		sum = (sum*31 + key + value) % 1000003
	}
	return sum
}

func main() { rounds(round) }
