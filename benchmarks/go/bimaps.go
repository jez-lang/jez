// Changes a map and looks up keys and values in both directions.
package main

func round(seed int32) int32 {
	forward := map[int32]int32{}
	backward := map[int32]int32{}
	x := seed
	for i := range int32(100000) {
		x = (x*1309 + 13849) % 65536
		key := x % 10000
		value := key*2 + i/10000%2
		if _, ok := backward[value]; !ok {
			if old, ok := forward[key]; ok {
				delete(backward, old)
			}
			forward[key] = value
			backward[value] = key
		}
		if i%5 == 0 {
			gone := (key + 1) % 10000
			if old, ok := forward[gone]; ok {
				delete(forward, gone)
				delete(backward, old)
			}
		}
	}
	sum := int32(len(forward))
	for key := range int32(10000) {
		if value, ok := forward[key]; ok {
			sum += value + backward[value]
		}
	}
	return sum
}

func main() { rounds(round) }
