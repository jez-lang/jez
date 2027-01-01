package main

import (
	"fmt"
	"strings"
	"time"
)

// rounds runs the same work 40 times. First come the results, and then how long each round took,
// so that printing doesn't count. 'run.py' reads both.
func rounds[T any](round func(i int32) T) {
	var results []T
	var times strings.Builder
	times.WriteString("times")
	for i := range int32(40) {
		start := time.Now()
		result := round(i)
		fmt.Fprintf(&times, " %d", time.Since(start).Nanoseconds())
		results = append(results, result)
	}
	for _, result := range results {
		fmt.Println(result)
	}
	fmt.Println(times.String())
}
