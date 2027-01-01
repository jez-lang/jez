// Builds and walks many short-lived trees next to one that stays.
package main

import "fmt"

type Tree struct {
	left, right *Tree
}

func (t *Tree) count() int32 {
	if t == nil {
		return 0
	}
	return t.left.count() + t.right.count() + 1
}

func build(depth int) *Tree {
	if depth == 0 {
		return nil
	}
	return &Tree{build(depth - 1), build(depth - 1)}
}

func round(int32) int64 {
	var total int64
	for range 64 {
		total += int64(build(14).count())
	}
	return total
}

func main() {
	long := build(18)
	rounds(round)
	fmt.Println(long.count())
}
