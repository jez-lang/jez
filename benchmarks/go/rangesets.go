// Books and cancels spans of time, and asks what is free.
package main

// Spans are the ends of the spans by their starts.
type Spans struct{ sortedMap[int32, int32] }

func (s *Spans) cancel(start, end int32) {
	if before := s.lower(start); before != nil && before.value > start {
		old := before.value
		before.value = start
		if old > end {
			s.put(end, old)
		}
	}
	for next := s.ceiling(start); next != nil && next.key < end; next = s.ceiling(start) {
		s.remove(next.key)
		if next.value > end {
			s.put(end, next.value)
		}
	}
}

func (s *Spans) book(start, end int32) {
	if before := s.lower(start); before != nil && before.value >= start {
		start = before.key
		end = max(end, before.value)
	}
	for next := s.ceiling(start); next != nil && next.key <= end; next = s.ceiling(start) {
		end = max(end, next.value)
		s.remove(next.key)
	}
	s.put(start, end)
}

func round(seed int32) int64 {
	var booked Spans
	x := seed
	var sum int64
	for i := range int32(60000) {
		x = (x*1309 + 13849) % 65536
		end := x + 1 + i%5
		if i%3 == 0 {
			booked.cancel(x, end)
		} else {
			booked.book(x, end)
		}
		if found := booked.floor(x ^ 1024); found != nil && found.value > x^1024 {
			sum += int64(i)
		}
	}
	for start, end := range booked.all {
		sum = (sum*31 + int64(start) + int64(end)) % 1000000007
	}
	return sum + int64(booked.size)
}

func main() { rounds(round) }
