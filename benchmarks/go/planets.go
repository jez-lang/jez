// Moves two bodies around each other, with small records for the vectors.
// The conversions keep Go from joining '*' and '+' into one step, which rounds differently.
package main

type Vec struct{ x, y, z float64 }

func (v Vec) plus(other Vec) Vec  { return Vec{v.x + other.x, v.y + other.y, v.z + other.z} }
func (v Vec) minus(other Vec) Vec { return Vec{v.x - other.x, v.y - other.y, v.z - other.z} }
func (v Vec) times(by float64) Vec {
	return Vec{float64(v.x * by), float64(v.y * by), float64(v.z * by)}
}
func (v Vec) dot(other Vec) float64 {
	return float64(v.x*other.x) + float64(v.y*other.y) + float64(v.z*other.z)
}

type Body struct {
	place, speed Vec
	mass         float64
}

func pulled(body, by Body, step float64) Body {
	way := by.place.minus(body.place)
	distance := way.dot(way) + 0.01
	speed := body.speed.plus(way.times(by.mass * step / (distance * distance)))
	return Body{body.place.plus(speed.times(step)), speed, body.mass}
}

func round(int32) float64 {
	a := Body{Vec{0, 0, 0}, Vec{0, 0.1, 0}, 5}
	b := Body{Vec{1, 0.5, 0.2}, Vec{0, -1, 0.3}, 1}
	for range 2000000 {
		next := pulled(a, b, 0.001)
		b = pulled(b, a, 0.001)
		a = next
	}
	return a.place.dot(b.place)
}

func main() { rounds(round) }
