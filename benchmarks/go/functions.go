// Passes functions to functions on a linked list. They use variables around them.
package main

type Chain[T any] struct {
	head T
	tail *Chain[T]
}

func reversed[T any](from *Chain[T]) *Chain[T] {
	var result *Chain[T]
	for ; from != nil; from = from.tail {
		result = &Chain[T]{from.head, result}
	}
	return result
}

func mapped[T, U any](from *Chain[T], f func(T) U) *Chain[U] {
	var result *Chain[U]
	for ; from != nil; from = from.tail {
		result = &Chain[U]{f(from.head), result}
	}
	return reversed(result)
}

func filtered[T any](from *Chain[T], keep func(T) bool) *Chain[T] {
	var result *Chain[T]
	for ; from != nil; from = from.tail {
		if keep(from.head) {
			result = &Chain[T]{from.head, result}
		}
	}
	return reversed(result)
}

func fold[T, U any](from *Chain[T], start U, f func(U, T) U) U {
	result := start
	for ; from != nil; from = from.tail {
		result = f(result, from.head)
	}
	return result
}

func total[T any](from *Chain[T], f func(T) int32) int64 {
	var result int64
	for ; from != nil; from = from.tail {
		result += int64(f(from.head))
	}
	return result
}

func numbers(n int32) *Chain[int32] {
	var result *Chain[int32]
	for i := range n {
		result = &Chain[int32]{i, result}
	}
	return result
}

func round(int32) int64 {
	chain := numbers(10000)
	var sum int64
	for n := range int32(50) {
		changed := filtered(mapped(chain, func(x int32) int32 { return x*3 + n }), func(x int32) bool { return x%2 == 0 })
		sum += fold(changed, int64(0), func(sum int64, x int32) int64 { return sum + int64(x) })
		sum += total(chain, func(x int32) int32 { return x ^ n })
	}
	return sum
}

func main() { rounds(round) }
