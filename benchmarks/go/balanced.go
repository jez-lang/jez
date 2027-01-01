// Inserts keys into a red-black tree that never changes: each insertion makes a new path.
package main

type Color bool

const (
	red   Color = false
	black Color = true
)

type Tree struct {
	color Color
	left  *Tree
	key   int32
	right *Tree
}

func node(left *Tree, key int32, right *Tree) *Tree { return &Tree{black, left, key, right} }

func split(a *Tree, x int32, b *Tree, y int32, c *Tree, z int32, d *Tree) *Tree {
	return &Tree{red, node(a, x, b), y, node(c, z, d)}
}

func (t *Tree) isRed() bool { return t != nil && t.color == red }

func balance(left *Tree, key int32, right *Tree) *Tree {
	if left.isRed() {
		if ll := left.left; ll.isRed() {
			return split(ll.left, ll.key, ll.right, left.key, left.right, key, right)
		}
		if lr := left.right; lr.isRed() {
			return split(left.left, left.key, lr.left, lr.key, lr.right, key, right)
		}
	}
	if right.isRed() {
		if rl := right.left; rl.isRed() {
			return split(left, key, rl.left, rl.key, rl.right, right.key, right.right)
		}
		if rr := right.right; rr.isRed() {
			return split(left, key, right.left, right.key, rr.left, rr.key, rr.right)
		}
	}
	return node(left, key, right)
}

func insertBelow(t *Tree, key int32) *Tree {
	switch {
	case t == nil:
		return &Tree{red, nil, key, nil}
	case key < t.key:
		left := insertBelow(t.left, key)
		if t.color == black {
			return balance(left, t.key, t.right)
		}
		return &Tree{t.color, left, t.key, t.right}
	case key > t.key:
		right := insertBelow(t.right, key)
		if t.color == black {
			return balance(t.left, t.key, right)
		}
		return &Tree{t.color, t.left, t.key, right}
	default:
		return t
	}
}

func insert(t *Tree, key int32) *Tree {
	below := insertBelow(t, key)
	return node(below.left, below.key, below.right)
}

func height(t *Tree) int {
	if t == nil {
		return 0
	}
	return max(height(t.left), height(t.right)) + 1
}

func round(int32) int {
	var tree *Tree
	key := int64(1)
	for range 50000 {
		key = key * 1103515245 % 2147483647
		tree = insert(tree, int32(key))
	}
	return height(tree)
}

func main() { rounds(round) }
