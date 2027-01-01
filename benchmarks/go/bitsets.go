// Finds prime numbers, and changes and combines sets of numbers. The standard library has no bit set.
package main

import "math/bits"

type BitSet []uint64

// newBitSet has room for the numbers below the limit.
func newBitSet(limit int32) BitSet { return make(BitSet, limit/64+1) }

func (b BitSet) add(number int32)           { b[number/64] |= 1 << (number % 64) }
func (b BitSet) remove(number int32)        { b[number/64] &^= 1 << (number % 64) }
func (b BitSet) contains(number int32) bool { return b[number/64]>>(number%64)&1 == 1 }

func (b BitSet) intersect(other BitSet) BitSet {
	result := make(BitSet, min(len(b), len(other)))
	for i := range result {
		result[i] = b[i] & other[i]
	}
	return result
}

// diff needs a set with room for all numbers of this one.
func (b BitSet) diff(other BitSet) BitSet {
	result := make(BitSet, len(b))
	for i := range result {
		result[i] = b[i] &^ other[i]
	}
	return result
}

func (b BitSet) size() int {
	count := 0
	for _, word := range b {
		count += bits.OnesCount64(word)
	}
	return count
}

func (b BitSet) all(yield func(int32) bool) {
	for i, word := range b {
		for ; word != 0; word &= word - 1 {
			if !yield(int32(i*64 + bits.TrailingZeros64(word))) {
				return
			}
		}
	}
}

func primes(limit int32) BitSet {
	result := newBitSet(limit)
	for i := int32(2); i < limit; i++ {
		result.add(i)
	}
	for i := int32(2); i < 500; i++ {
		if result.contains(i) {
			for j := i * i; j < limit; j += i {
				result.remove(j)
			}
		}
	}
	return result
}

func round(seed int32) int64 {
	all := primes(250000)
	numbers := newBitSet(65536)
	x := seed
	var sum int64
	for i := range 50000 {
		x = (x*1309 + 13849) % 65536
		if i%3 == 0 {
			numbers.remove(x ^ 77)
		} else {
			numbers.add(x)
		}
		if i%100 == 0 {
			sum += int64(numbers.intersect(all).size() + numbers.diff(all).size())
		}
	}
	for number := range all.all {
		sum += int64(number ^ seed)
	}
	return sum + int64(all.size())
}

func main() { rounds(round) }
