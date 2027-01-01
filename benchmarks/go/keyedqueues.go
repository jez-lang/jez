// Finds the shortest paths from one vertex to all others in a graph.
package main

import "math"

type Entry struct{ node, distance int32 }

func round(seed int32) int32 {
	const size = 20000
	x := uint32(seed) + 1
	targets := make([]int32, size*6)
	costs := make([]int32, size*6)
	for i := range int32(size) {
		for edge := range int32(6) {
			index := i*6 + edge
			x = x*1103515245 + 12345
			if edge == 0 {
				targets[index] = (i + 1) % size
			} else {
				targets[index] = int32(x>>8) % size
			}
			x = x*1103515245 + 12345
			costs[index] = 1 + int32(x>>8)%100
		}
	}
	distances := make([]int32, size)
	for i := range distances {
		distances[i] = math.MaxInt32
	}
	waiting := queue[Entry]{before: func(a, b Entry) bool { return a.distance < b.distance }}
	distances[0] = 0
	waiting.add(Entry{0, 0})
	for waiting.Len() > 0 {
		entry := waiting.removeHead()
		if entry.distance != distances[entry.node] {
			continue
		}
		for index := entry.node * 6; index < entry.node*6+6; index++ {
			next := targets[index]
			total := entry.distance + costs[index]
			if total < distances[next] {
				distances[next] = total
				waiting.add(Entry{next, total})
			}
		}
	}
	var sum int32
	for _, distance := range distances {
		sum += distance
	}
	return sum
}

func main() { rounds(round) }
