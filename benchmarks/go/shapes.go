// Keeps objects of several types behind an interface, moves them and adds up their areas.
// The conversions keep Go from joining '*' and '+' into one step, which rounds differently.
package main

type Shape interface {
	area() float64
	move(by float64)
	isLarge() bool
}

type Circle struct{ x, r float64 }

func (c *Circle) area() float64   { return float64(3*c.r*c.r) + c.x }
func (c *Circle) move(by float64) { c.x += by }
func (c *Circle) isLarge() bool   { return c.area() > 50 }

type Square struct{ x, side float64 }

func (s *Square) area() float64   { return float64(s.side*s.side) + s.x }
func (s *Square) move(by float64) { s.x -= by }
func (s *Square) isLarge() bool   { return s.area() > 50 }

type Rect struct{ x, w, h float64 }

func (r *Rect) area() float64   { return float64(r.w * r.h) }
func (r *Rect) move(by float64) { r.x += by; r.w += by }
func (r *Rect) isLarge() bool   { return r.w > 10 }

type Dot struct{ moves int32 }

func (d *Dot) area() float64 { return float64(d.moves) }
func (d *Dot) move(float64)  { d.moves++ }
func (d *Dot) isLarge() bool { return d.area() > 50 }

type Chain[T any] struct {
	head T
	tail *Chain[T]
}

func shape(i int) Shape {
	size := float64(i) / 1000
	switch i * 7 % 4 {
	case 0:
		return &Circle{0, size}
	case 1:
		return &Square{0, size}
	case 2:
		return &Rect{0, 1, size}
	default:
		return &Dot{0}
	}
}

func shapes(n int) *Chain[Shape] {
	var result *Chain[Shape]
	for i := range n {
		result = &Chain[Shape]{shape(i), result}
	}
	return result
}

func move(chain *Chain[Shape], by float64) {
	for ; chain != nil; chain = chain.tail {
		chain.head.move(by)
	}
}

func total(chain *Chain[Shape]) float64 {
	result := 0.0
	for ; chain != nil; chain = chain.tail {
		if chain.head.isLarge() {
			result += chain.head.area()
		} else {
			result++
		}
	}
	return result
}

func round(int32) float64 {
	chain := shapes(10000)
	result := 0.0
	for range 200 {
		move(chain, 0.5)
		result += total(chain)
	}
	return result
}

func main() { rounds(round) }
