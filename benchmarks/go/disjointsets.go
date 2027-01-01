// Joins neighboring cells of a grid and measures its connected parts.
package main

type DisjointSet struct {
	positions map[int32]int32
	// The size of a group as a negative number, or the place of another value in the same group.
	parents    []int32
	groupCount int
}

func (d *DisjointSet) add(value int32) int32 {
	if index, ok := d.positions[value]; ok {
		return index
	}
	index := int32(len(d.parents))
	d.positions[value] = index
	d.parents = append(d.parents, -1)
	d.groupCount++
	return index
}

func (d *DisjointSet) root(index int32) int32 {
	for d.parents[index] >= 0 {
		parent := d.parents[index]
		if grandparent := d.parents[parent]; grandparent >= 0 {
			d.parents[index] = grandparent
			index = grandparent
		} else {
			index = parent
		}
	}
	return index
}

func (d *DisjointSet) union(a, b int32) bool {
	first := d.root(d.add(a))
	second := d.root(d.add(b))
	if first == second {
		return false
	}
	if d.parents[first] > d.parents[second] {
		first, second = second, first
	}
	d.parents[first] += d.parents[second]
	d.parents[second] = first
	d.groupCount--
	return true
}

func (d *DisjointSet) groupSize(value int32) int32 {
	if index, ok := d.positions[value]; ok {
		return -d.parents[d.root(index)]
	}
	return 1
}

func round(seed int32) int64 {
	const width = 300
	cells := DisjointSet{positions: map[int32]int32{}}
	x := seed
	for i := range int32(width * width) {
		cells.add(i)
		x = (x*1309 + 13849) % 65536
		if i%width != 0 && x < 34000 {
			cells.union(i, i-1)
		}
		x = (x*1309 + 13849) % 65536
		if i >= width && x < 34000 {
			cells.union(i, i-width)
		}
	}
	sum := int64(cells.groupCount)
	for i := range int32(width * width) {
		sum += int64(cells.groupSize(i))
	}
	return sum
}

func main() { rounds(round) }
