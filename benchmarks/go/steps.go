// Whole-number arithmetic: counts the steps of the Collatz sequences.
package main

func steps(start int64) int32 {
	n := start
	var count int32
	for n != 1 {
		if n%2 == 0 {
			n /= 2
		} else {
			n = 3*n + 1
		}
		count++
	}
	return count
}

func round(int32) int64 {
	var total int64
	for i := int64(1); i < 100000; i++ {
		total += int64(steps(i))
	}
	return total
}

func main() { rounds(round) }
