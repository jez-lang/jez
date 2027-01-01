// Moves bookings that can overlap, and finds those at some time. The standard library has no such
// collection, so this has a tree that is sorted by the starts and knows the latest end below each node.
package main

type Node struct {
	key, start, end, latest int32
	number, rank            uint64
	left, right             *Node
}

func (n *Node) isBefore(start int32, number uint64) bool {
	return n.start < start || n.start == start && n.number < number
}

func (n *Node) updated() *Node {
	n.latest = n.end
	if n.left != nil {
		n.latest = max(n.latest, n.left.latest)
	}
	if n.right != nil {
		n.latest = max(n.latest, n.right.latest)
	}
	return n
}

// rank is a number that looks random, so that the tree stays balanced.
func rank(number uint64) uint64 {
	first := (number + 1) * 0x9E3779B97F4A7C15
	second := (first ^ first>>30) * 0xBF58476D1CE4E5B9
	return second ^ second>>31
}

func insert(tree, node *Node) *Node {
	if tree == nil || tree.rank < node.rank {
		node.left, node.right = split(tree, node.start, node.number)
		return node.updated()
	}
	if tree.isBefore(node.start, node.number) {
		tree.right = insert(tree.right, node)
	} else {
		tree.left = insert(tree.left, node)
	}
	return tree.updated()
}

func split(tree *Node, start int32, number uint64) (before, after *Node) {
	if tree == nil {
		return nil, nil
	}
	if tree.isBefore(start, number) {
		tree.right, after = split(tree.right, start, number)
		return tree.updated(), after
	}
	before, tree.left = split(tree.left, start, number)
	return before, tree.updated()
}

func remove(tree *Node, start int32, number uint64) *Node {
	if tree.number == number {
		return join(tree.left, tree.right)
	}
	if tree.isBefore(start, number) {
		tree.right = remove(tree.right, start, number)
	} else {
		tree.left = remove(tree.left, start, number)
	}
	return tree.updated()
}

func join(a, b *Node) *Node {
	if a == nil {
		return b
	}
	if b == nil {
		return a
	}
	if a.rank > b.rank {
		a.right = join(a.right, b)
		return a.updated()
	}
	b.left = join(a, b.left)
	return b.updated()
}

func (n *Node) containing(x int32, found func(*Node)) {
	if n == nil || n.latest <= x {
		return
	}
	n.left.containing(x, found)
	if n.start <= x {
		if n.end > x {
			found(n)
		}
		n.right.containing(x, found)
	}
}

type Place struct {
	start  int32
	number uint64
}

func round(seed int32) int64 {
	places := map[int32]Place{}
	var tree *Node
	x := seed
	var sum int64
	for i := range int32(20000) {
		x = (x*1309 + 13849) % 65536
		key, number := x%5000, uint64(i)
		if old, ok := places[key]; ok {
			tree = remove(tree, old.start, old.number)
		}
		places[key] = Place{x, number}
		tree = insert(tree, &Node{key: key, start: x, end: x + 1 + i%50, number: number, rank: rank(number)})
		if i%4 == 0 {
			if gone, ok := places[i%5000]; ok {
				delete(places, i%5000)
				tree = remove(tree, gone.start, gone.number)
			}
		}
		tree.containing(x^1024, func(n *Node) { sum += int64(n.key ^ n.end) })
	}
	return sum + int64(len(places))
}

func main() { rounds(round) }
