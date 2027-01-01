package main

import "cmp"

// sortedMap is an AVL tree, because the standard library has no sorted map.
type sortedMap[K cmp.Ordered, V any] struct {
	root *entry[K, V]
	size int
}

type entry[K cmp.Ordered, V any] struct {
	key         K
	value       V
	left, right *entry[K, V]
	height      int
}

func (m *sortedMap[K, V]) get(key K) *entry[K, V] {
	here := m.root
	for here != nil && here.key != key {
		if key < here.key {
			here = here.left
		} else {
			here = here.right
		}
	}
	return here
}

// put changes the value of a key, or adds both.
func (m *sortedMap[K, V]) put(key K, value V) {
	m.root = m.insert(m.root, key, value)
}

func (m *sortedMap[K, V]) remove(key K) {
	m.root = m.without(m.root, key)
}

// lower finds the last entry before a key, or nil.
func (m *sortedMap[K, V]) lower(key K) *entry[K, V] {
	var found *entry[K, V]
	for here := m.root; here != nil; {
		if here.key < key {
			found, here = here, here.right
		} else {
			here = here.left
		}
	}
	return found
}

// floor finds the last entry up to a key, or nil.
func (m *sortedMap[K, V]) floor(key K) *entry[K, V] {
	var found *entry[K, V]
	for here := m.root; here != nil; {
		if here.key <= key {
			found, here = here, here.right
		} else {
			here = here.left
		}
	}
	return found
}

// ceiling finds the first entry from a key on, or nil.
func (m *sortedMap[K, V]) ceiling(key K) *entry[K, V] {
	var found *entry[K, V]
	for here := m.root; here != nil; {
		if here.key >= key {
			found, here = here, here.left
		} else {
			here = here.right
		}
	}
	return found
}

// all goes through the entries in order.
func (m *sortedMap[K, V]) all(yield func(K, V) bool) {
	m.root.walk(yield)
}

// from goes through the entries from a key on.
func (m *sortedMap[K, V]) from(key K) func(yield func(K, V) bool) {
	return func(yield func(K, V) bool) { m.root.walkFrom(key, yield) }
}

func (e *entry[K, V]) walk(yield func(K, V) bool) bool {
	return e == nil || e.left.walk(yield) && yield(e.key, e.value) && e.right.walk(yield)
}

func (e *entry[K, V]) walkFrom(key K, yield func(K, V) bool) bool {
	if e == nil {
		return true
	}
	if e.key < key {
		return e.right.walkFrom(key, yield)
	}
	return e.left.walkFrom(key, yield) && yield(e.key, e.value) && e.right.walk(yield)
}

func (m *sortedMap[K, V]) insert(here *entry[K, V], key K, value V) *entry[K, V] {
	if here == nil {
		m.size++
		return &entry[K, V]{key: key, value: value, height: 1}
	}
	if key == here.key {
		here.value = value
		return here
	}
	if key < here.key {
		here.left = m.insert(here.left, key, value)
	} else {
		here.right = m.insert(here.right, key, value)
	}
	return here.balanced()
}

func (m *sortedMap[K, V]) without(here *entry[K, V], key K) *entry[K, V] {
	if here == nil {
		return nil
	}
	if key < here.key {
		here.left = m.without(here.left, key)
	} else if key > here.key {
		here.right = m.without(here.right, key)
	} else {
		m.size--
		if here.left == nil {
			return here.right
		}
		if here.right == nil {
			return here.left
		}
		rest, first := here.right.withoutFirst()
		first.left, first.right = here.left, rest
		here = first
	}
	return here.balanced()
}

func (e *entry[K, V]) withoutFirst() (rest, first *entry[K, V]) {
	if e.left == nil {
		return e.right, e
	}
	e.left, first = e.left.withoutFirst()
	return e.balanced(), first
}

func (e *entry[K, V]) tall() int {
	if e == nil {
		return 0
	}
	return e.height
}

func (e *entry[K, V]) balanced() *entry[K, V] {
	left, right := e.left.tall(), e.right.tall()
	if left > right+1 {
		if e.left.left.tall() < e.left.right.tall() {
			e.left = e.left.turnedLeft()
		}
		return e.turnedRight()
	}
	if right > left+1 {
		if e.right.right.tall() < e.right.left.tall() {
			e.right = e.right.turnedRight()
		}
		return e.turnedLeft()
	}
	e.height = max(left, right) + 1
	return e
}

func (e *entry[K, V]) turnedLeft() *entry[K, V] {
	top := e.right
	e.right, top.left = top.left, e
	e.height = max(e.left.tall(), e.right.tall()) + 1
	top.height = max(e.height, top.right.tall()) + 1
	return top
}

func (e *entry[K, V]) turnedRight() *entry[K, V] {
	top := e.left
	e.left, top.right = top.right, e
	e.height = max(e.left.tall(), e.right.tall()) + 1
	top.height = max(top.left.tall(), e.height) + 1
	return top
}
