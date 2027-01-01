// Sets rates for spans of time, and looks up the rate at some times.
package main

type Rate struct{ end, value int32 }

// Rates are sorted by their starts.
type Rates struct{ sortedMap[int32, Rate] }

func (r *Rates) set(start, end, value int32) {
	if before := r.lower(start); before != nil && before.value.end > start {
		old := before.value
		before.value.end = start
		if old.end > end {
			r.put(end, old)
		}
	}
	for next := r.ceiling(start); next != nil && next.key < end; next = r.ceiling(start) {
		r.remove(next.key)
		if next.value.end > end {
			r.put(end, next.value)
		}
	}
	r.put(start, Rate{end, value})
}

func round(seed int32) int64 {
	var rates Rates
	rates.put(0, Rate{70000, 0})
	x := seed
	var sum int64
	for i := range int32(60000) {
		x = (x*1309 + 13849) % 65536
		rates.set(x, x+1+i%20, i)
		sum += int64(rates.floor(x ^ 1024).value.value)
	}
	for start, rate := range rates.all {
		sum = (sum*31 + int64(start^rate.end^rate.value)) % 1000000007
	}
	return sum + int64(rates.size)
}

func main() { rounds(round) }
