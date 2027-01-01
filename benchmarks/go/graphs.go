// Builds a graph with 20,000 vertices, searches it, puts it in layers, and finds a cheap path.
// The standard library has no graphs, so this has numbered vertices, and lists of neighbors.
package main

import "math"

type Edge struct{ from, to int32 }

type Graph struct {
	places         map[int32]int32
	vertices       []int32
	edges          map[Edge]struct{}
	next, previous [][]int32
}

func (g *Graph) place(vertex int32) int32 {
	if place, ok := g.places[vertex]; ok {
		return place
	}
	place := int32(len(g.vertices))
	g.places[vertex] = place
	g.vertices = append(g.vertices, vertex)
	g.next = append(g.next, nil)
	g.previous = append(g.previous, nil)
	return place
}

func (g *Graph) add(from, to int32) {
	edge := Edge{g.place(from), g.place(to)}
	if _, ok := g.edges[edge]; !ok {
		g.edges[edge] = struct{}{}
		g.next[edge.from] = append(g.next[edge.from], edge.to)
		g.previous[edge.to] = append(g.previous[edge.to], edge.from)
	}
}

func (g *Graph) layers() int32 {
	missing := make([]int, len(g.vertices))
	layers := make([]int32, len(g.vertices))
	var ready []int32
	for i := range missing {
		missing[i] = len(g.previous[i])
		if missing[i] == 0 {
			ready = append(ready, int32(i))
		}
	}
	var count int32
	for i := 0; i < len(ready); i++ {
		layer := layers[ready[i]] + 1
		count = max(count, layer)
		for _, neighbor := range g.next[ready[i]] {
			layers[neighbor] = max(layers[neighbor], layer)
			missing[neighbor]--
			if missing[neighbor] == 0 {
				ready = append(ready, neighbor)
			}
		}
	}
	return count
}

type Entry struct{ place, cost int32 }

func (g *Graph) cheapest(from, to int32, cost func(a, b int32) int32) int32 {
	start, end := g.places[from], g.places[to]
	costs := make([]int32, len(g.vertices))
	for i := range costs {
		costs[i] = math.MaxInt32
	}
	waiting := queue[Entry]{before: func(a, b Entry) bool { return a.cost < b.cost }}
	costs[start] = 0
	waiting.add(Entry{start, 0})
	for waiting.Len() > 0 {
		entry := waiting.removeHead()
		if entry.place == end {
			return entry.cost
		}
		if entry.cost != costs[entry.place] {
			continue
		}
		here := g.vertices[entry.place]
		for _, neighbor := range g.next[entry.place] {
			total := entry.cost + cost(here, g.vertices[neighbor])
			if total < costs[neighbor] {
				costs[neighbor] = total
				waiting.add(Entry{neighbor, total})
			}
		}
	}
	return 0
}

func (g *Graph) breadthFirst(from int32) []int32 {
	seen := make([]bool, len(g.vertices))
	order := []int32{g.places[from]}
	seen[order[0]] = true
	for i := 0; i < len(order); i++ {
		for _, neighbor := range g.next[order[i]] {
			if !seen[neighbor] {
				seen[neighbor] = true
				order = append(order, neighbor)
			}
		}
	}
	return order
}

// strongGroups is the number of strongly connected components.
func (g *Graph) strongGroups() int {
	size := len(g.vertices)
	numbers := make([]int32, size)
	lowest := make([]int32, size)
	nextOnes := make([]int, size)
	isDone := make([]bool, size)
	var open, path []int32
	var number int32
	count := 0
	for start := range int32(size) {
		if numbers[start] != 0 {
			continue
		}
		path = append(path, start)
		for len(path) > 0 {
			vertex := path[len(path)-1]
			if numbers[vertex] == 0 {
				number++
				numbers[vertex], lowest[vertex] = number, number
				open = append(open, vertex)
			}
			if row := g.next[vertex]; nextOnes[vertex] < len(row) {
				neighbor := row[nextOnes[vertex]]
				nextOnes[vertex]++
				if numbers[neighbor] == 0 {
					path = append(path, neighbor)
				} else if !isDone[neighbor] {
					lowest[vertex] = min(lowest[vertex], numbers[neighbor])
				}
				continue
			}
			path = path[:len(path)-1]
			if lowest[vertex] == numbers[vertex] {
				for {
					member := open[len(open)-1]
					open = open[:len(open)-1]
					isDone[member] = true
					if member == vertex {
						break
					}
				}
				count++
			}
			if len(path) > 0 {
				parent := path[len(path)-1]
				lowest[parent] = min(lowest[parent], lowest[vertex])
			}
		}
	}
	return count
}

func round(seed int32) int64 {
	const size = 20000
	x := seed
	graph := Graph{places: map[int32]int32{}, edges: map[Edge]struct{}{}}
	for i := int32(1); i < size; i++ {
		graph.add(i-1, i)
	}
	for i := range int32(60000) {
		x = (x*1309 + 13849) % 65536
		from := x % (size - 300)
		graph.add(from, from+1+i%299)
	}
	layers := graph.layers()
	cost := graph.cheapest(0, size-1, func(a, b int32) int32 { return 1 + (a^b)%100 })
	var sum int64
	for i, place := range graph.breadthFirst(0) {
		sum += int64(graph.vertices[place] ^ int32(i))
	}
	return sum + int64(layers)*31 + int64(cost) + int64(graph.strongGroups())
}

func main() { rounds(round) }
