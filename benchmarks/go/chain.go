// Builds a linked list, makes a changed copy, reverses it and adds it up.
package main

type Chain[T any] struct {
	head T
	tail *Chain[T]
}

func numbers(n int32) *Chain[int32] {
	var result *Chain[int32]
	for i := range n {
		result = &Chain[int32]{i, result}
	}
	return result
}

func tripled(from *Chain[int32]) *Chain[int32] {
	var result *Chain[int32]
	for ; from != nil; from = from.tail {
		result = &Chain[int32]{from.head * 3, result}
	}
	return result
}

func reversed[T any](from *Chain[T]) *Chain[T] {
	var result *Chain[T]
	for ; from != nil; from = from.tail {
		result = &Chain[T]{from.head, result}
	}
	return result
}

func sum(chain *Chain[int32]) int64 {
	var result int64
	for ; chain != nil; chain = chain.tail {
		result += int64(chain.head)
	}
	return result
}

func round(int32) int64 {
	var total int64
	for range 100 {
		chain := numbers(10000)
		changed := reversed(tripled(chain))
		total += sum(chain) + sum(changed)
	}
	return total
}

func main() { rounds(round) }
