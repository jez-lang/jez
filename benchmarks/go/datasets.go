// Filters, groups, sorts and joins a table of records.
package main

import (
	"cmp"
	"fmt"
	"math"
	"slices"
)

type Sale struct {
	id    int32
	shop  string
	item  int32
	price float64
	count int32
	day   int32
}

type Shop struct {
	name string
	area int32
}

type Item struct {
	sold    int32
	highest float64
}

type Both struct {
	sale *Sale
	shop *Shop
}

func sale(i int) Sale {
	return Sale{int32(i), fmt.Sprintf("shop %d", i%101), int32(i * 31 % 1009), float64(i*7%1000) / 10, int32(i % 9), int32(i * 13 % 365)}
}

func round(sales []Sale, shops []Shop) int {
	chosen := 0
	for i := range sales {
		if s := &sales[i]; s.day >= 10 && s.day <= 200 && s.price > 50 {
			chosen++
		}
	}

	items := map[int32]*Item{}
	for i := range sales {
		s := &sales[i]
		item := items[s.item]
		if item == nil {
			item = &Item{0, math.Inf(-1)}
			items[s.item] = item
		}
		item.sold += s.count
		item.highest = max(item.highest, s.price)
	}
	often := 0
	for _, item := range items {
		if item.sold > 700 {
			often++
		}
	}

	totals := map[string]float64{}
	for i := range sales {
		totals[sales[i].shop] += sales[i].price
	}
	best, most := "", math.Inf(-1)
	for shop, total := range totals {
		if total > most {
			best, most = shop, total
		}
	}

	sorted := make([]*Sale, len(sales))
	for i := range sales {
		sorted[i] = &sales[i]
	}
	slices.SortFunc(sorted, func(a, b *Sale) int { return cmp.Or(cmp.Compare(b.price, a.price), cmp.Compare(a.id, b.id)) })
	first := 0
	for _, s := range sorted[:10] {
		first += int(s.id)
	}

	byName := map[string]*Shop{}
	for i := range shops {
		byName[shops[i].name] = &shops[i]
	}
	var large []Both
	for i := range sales {
		if shop := byName[sales[i].shop]; shop != nil && shop.area > 50 {
			large = append(large, Both{&sales[i], shop})
		}
	}
	return chosen + often + len(best) + first + len(large)
}

func main() {
	sales := make([]Sale, 200000)
	for i := range sales {
		sales[i] = sale(i)
	}
	shops := make([]Shop, 101)
	for i := range shops {
		shops[i] = Shop{fmt.Sprintf("shop %d", i), int32(i)}
	}
	rounds(func(int32) int { return round(sales, shops) })
}
