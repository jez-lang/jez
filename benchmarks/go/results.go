// Evaluates formulas made of digits, and passes errors up through several functions.
package main

import (
	"errors"
	"fmt"
)

type UnknownSymbol struct{ position int }
type DividedByZero struct{ position int }

func (e UnknownSymbol) Error() string { return fmt.Sprintf("unknown symbol at %d", e.position) }
func (e DividedByZero) Error() string { return fmt.Sprintf("divided by zero at %d", e.position) }

var errUnfinished = errors.New("unfinished")

type Reader struct {
	codes    []int32
	position int
}

func (r *Reader) next() (int32, error) {
	if r.position >= len(r.codes) {
		return 0, errUnfinished
	}
	r.position++
	return r.codes[r.position-1], nil
}

func (r *Reader) digit() (int32, error) {
	code, err := r.next()
	if err != nil {
		return 0, err
	}
	if code >= 10 {
		return 0, UnknownSymbol{r.position}
	}
	return code, nil
}

// 10 multiplies and 11 divides.
func (r *Reader) product() (int32, error) {
	result, err := r.digit()
	if err != nil {
		return 0, err
	}
	for r.position < len(r.codes) && r.codes[r.position] < 12 {
		operator, err := r.next()
		if err != nil {
			return 0, err
		}
		other, err := r.digit()
		if err != nil {
			return 0, err
		}
		if operator == 10 {
			result = result * other % 1000
		} else if result, err = r.divide(result, other); err != nil {
			return 0, err
		}
	}
	return result, nil
}

func (r *Reader) divide(a, b int32) (int32, error) {
	if b == 0 {
		return 0, DividedByZero{r.position}
	}
	return a / b, nil
}

// 12 adds and 13 subtracts.
func (r *Reader) sum() (int32, error) {
	result, err := r.product()
	if err != nil {
		return 0, err
	}
	for r.position < len(r.codes) {
		operator, err := r.next()
		if err != nil {
			return 0, err
		}
		other, err := r.product()
		if err != nil {
			return 0, err
		}
		if operator == 12 {
			result += other
		} else {
			result -= other
		}
	}
	return result, nil
}

func round(int32) int64 {
	next := uint32(1)
	var total int64
	for range 20000 {
		codes := make([]int32, 31)
		for i := range codes {
			next = next*1103515245 + 12345
			number := int32(next >> 8)
			if i%2 == 0 {
				codes[i] = number % 50 % 10
			} else {
				codes[i] = 10 + number%4
			}
		}
		if next>>8&7 == 0 {
			codes[30] = 12
		}
		reader := Reader{codes: codes}
		value, err := reader.sum()
		switch err := err.(type) {
		case nil:
			total += int64(value)
		case UnknownSymbol:
			total += int64(err.position) * 1000
		case DividedByZero:
			total -= int64(err.position)
		default:
			total += 7
		}
	}
	return total
}

func main() { rounds(round) }
