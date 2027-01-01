// Finds primes in a slice of bools, and sorts numbers in a slice.
package main

func primes(n int) int32 {
	isComposite := make([]bool, n+1)
	var count int32
	for i := 2; i <= n; i++ {
		if !isComposite[i] {
			count++
			for j := i + i; j <= n; j += i {
				isComposite[j] = true
			}
		}
	}
	return count
}

func sort(xs []int32, from, to int) {
	middle := xs[(from+to)/2]
	i, j := from, to
	for i <= j {
		for xs[i] < middle {
			i++
		}
		for xs[j] > middle {
			j--
		}
		if i <= j {
			xs[i], xs[j] = xs[j], xs[i]
			i++
			j--
		}
	}
	if from < j {
		sort(xs, from, j)
	}
	if i < to {
		sort(xs, i, to)
	}
}

func round(int32) int64 {
	seed := int64(42)
	numbers := make([]int32, 200000)
	for i := range numbers {
		seed = (seed*1103515245 + 12345) % 2147483648
		numbers[i] = int32(seed)
	}
	sort(numbers, 0, len(numbers)-1)
	sum := int64(primes(1000000))
	for i := 0; i < len(numbers); i += 1000 {
		sum += int64(numbers[i])
	}
	return sum
}

func main() { rounds(round) }
