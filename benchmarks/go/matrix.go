// Multiplies matrices, which are slices of slices.
package main

func matrix(n, seed int) [][]float64 {
	result := make([][]float64, n)
	for i := range result {
		result[i] = make([]float64, n)
		for j := range result[i] {
			result[i][j] = float64((i*seed + j) % 10)
		}
	}
	return result
}

func multiply(a, b [][]float64) [][]float64 {
	result := make([][]float64, len(a))
	for i, row := range a {
		to := make([]float64, len(a))
		for k, by := range row {
			for j, y := range b[k] {
				to[j] += by * y
			}
		}
		result[i] = to
	}
	return result
}

func trace(a [][]float64) float64 {
	sum := 0.0
	for i := range a {
		sum += a[i][i]
	}
	return sum
}

func round(int32) float64 { return trace(multiply(matrix(250, 3), matrix(250, 7))) }

func main() { rounds(round) }
