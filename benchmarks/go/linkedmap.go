package main

// linkedMap is a map that knows the order of its entries, which the standard library doesn't have.
type linkedMap[K comparable, V any] struct {
	entries     map[K]*linkedEntry[K, V]
	first, last *linkedEntry[K, V]
}

type linkedEntry[K comparable, V any] struct {
	key           K
	value         V
	before, after *linkedEntry[K, V]
}

func newLinkedMap[K comparable, V any]() *linkedMap[K, V] {
	return &linkedMap[K, V]{entries: map[K]*linkedEntry[K, V]{}}
}

// put adds a new key at the end, and leaves one that is there already in its place.
func (m *linkedMap[K, V]) put(key K, value V) {
	if found := m.entries[key]; found != nil {
		found.value = value
		return
	}
	one := &linkedEntry[K, V]{key: key, value: value}
	m.entries[key] = one
	m.append(one)
}

// touch finds an entry, and moves it to the end.
func (m *linkedMap[K, V]) touch(key K) *linkedEntry[K, V] {
	found := m.entries[key]
	if found != nil && found != m.last {
		m.unlink(found)
		m.append(found)
	}
	return found
}

func (m *linkedMap[K, V]) remove(key K) {
	if found := m.entries[key]; found != nil {
		delete(m.entries, key)
		m.unlink(found)
	}
}

func (m *linkedMap[K, V]) all(yield func(K, V) bool) {
	for one := m.first; one != nil && yield(one.key, one.value); one = one.after {
	}
}

func (m *linkedMap[K, V]) append(one *linkedEntry[K, V]) {
	one.before, one.after = m.last, nil
	if m.last == nil {
		m.first = one
	} else {
		m.last.after = one
	}
	m.last = one
}

func (m *linkedMap[K, V]) unlink(one *linkedEntry[K, V]) {
	if one.before == nil {
		m.first = one.after
	} else {
		one.before.after = one.after
	}
	if one.after == nil {
		m.last = one.before
	} else {
		one.after.before = one.before
	}
}
