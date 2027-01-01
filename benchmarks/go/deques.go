// Visits a tree breadth first, then keeps a limited queue of recent values.
package main

// Deque is a ring in a slice, because the standard library only has a linked list. Its room is a power of two.
type Deque[T any] struct {
	items       []T
	first, size int
}

func (d *Deque[T]) at(i int) *T { return &d.items[(d.first+i)&(len(d.items)-1)] }

func (d *Deque[T]) grow() {
	if d.size < len(d.items) {
		return
	}
	items := make([]T, max(8, 2*len(d.items)))
	count := copy(items, d.items[d.first:])
	copy(items[count:], d.items[:d.first])
	d.items, d.first = items, 0
}

func (d *Deque[T]) addFirst(item T) {
	d.grow()
	d.first = (d.first - 1) & (len(d.items) - 1)
	d.size++
	*d.at(0) = item
}

func (d *Deque[T]) add(item T) {
	d.grow()
	d.size++
	*d.at(d.size - 1) = item
}

func (d *Deque[T]) removeFirst() T {
	item := *d.at(0)
	d.first = (d.first + 1) & (len(d.items) - 1)
	d.size--
	return item
}

func (d *Deque[T]) removeLast() T {
	d.size--
	return *d.at(d.size)
}

func round(seed int32) int64 {
	var nodes Deque[int32]
	nodes.add(1)
	var sum int64
	for nodes.size > 0 {
		node := nodes.removeFirst()
		sum += int64(node + seed)
		if node < 262144 {
			nodes.add(node * 2)
			nodes.add(node*2 + 1)
		}
	}

	var recent Deque[int32]
	for i := range int32(400000) {
		value := (i + seed) % 4096
		if i%3 == 0 {
			if recent.size == 1024 {
				recent.removeLast()
			}
			recent.addFirst(value)
		} else {
			if recent.size == 1024 {
				recent.removeFirst()
			}
			recent.add(value)
		}
		if i%8 == 0 {
			sum += int64(*recent.at(0)) + int64(*recent.at(recent.size - 1))
		}
	}
	for recent.size > 0 {
		sum += int64(recent.removeFirst())
		sum -= int64(recent.removeLast())
	}
	return sum
}

func main() { rounds(round) }
