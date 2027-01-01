// Chains of steps over numbers and records, such as 'filter' and 'map'. Go has no such methods, so these are loops.
package main

type Sale struct {
	product, amount int32
	price           float64
}

func round(sales []Sale, number int32) float64 {
	var numbers int32
	for i := range int32(1000000) {
		if x := i*7 + number; x%3 != 0 {
			numbers += (x ^ 5) & 1023
		}
	}
	income := 0.0
	for _, s := range sales {
		if s.amount > number%5 {
			if x := float64(s.amount) * s.price; x > 20 {
				income += x
			}
		}
	}
	var products int32
	for _, s := range sales {
		if s.product%2 == 0 {
			products = (products*31 + s.product + number) & 65535
		}
	}
	pairs := 0
	for i := range int32(1000) {
		for _, x := range [...]int32{i, i + 1} {
			if (x*2+number)%3 == 0 {
				pairs++
			}
		}
	}
	return float64(numbers) + income + float64(products) + float64(pairs)
}

func main() {
	sales := make([]Sale, 200000)
	for i := range sales {
		sales[i] = Sale{int32(i % 100), int32(i % 11), float64(i%50) * 0.5}
	}
	rounds(func(i int32) float64 { return round(sales, i) })
}
