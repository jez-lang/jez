package main

import "container/heap"

// queue is a priority queue on top of the standard one, which needs these methods and takes 'any'.
type queue[T any] struct {
	items  []T
	before func(a, b T) bool
}

func (q *queue[T]) Len() int           { return len(q.items) }
func (q *queue[T]) Less(i, j int) bool { return q.before(q.items[i], q.items[j]) }
func (q *queue[T]) Swap(i, j int)      { q.items[i], q.items[j] = q.items[j], q.items[i] }
func (q *queue[T]) Push(item any)      { q.items = append(q.items, item.(T)) }

func (q *queue[T]) Pop() any {
	last := len(q.items) - 1
	item := q.items[last]
	q.items = q.items[:last]
	return item
}

func (q *queue[T]) add(item T)    { heap.Push(q, item) }
func (q *queue[T]) removeHead() T { return heap.Pop(q).(T) }
