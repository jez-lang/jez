// Counts numbers and words in maps, and looks them up again.
package main

import "fmt"

func round(words []string) int {
	counts := map[int32]int32{}
	next := uint32(1)
	for range 300000 {
		next = next*1103515245 + 12345
		counts[int32(next>>8)%50000]++
	}
	for i := int32(0); i < 50000; i += 3 {
		delete(counts, i)
	}
	result := len(counts)
	for i := range int32(50000) {
		if count, ok := counts[i]; ok {
			result += int(count)
		}
	}

	wordCounts := map[string]int32{}
	for range 10 {
		for _, word := range words {
			wordCounts[word]++
		}
	}
	seen := map[string]struct{}{}
	for word, count := range wordCounts {
		if count > 10 {
			seen[word] = struct{}{}
		}
	}
	return result + len(wordCounts) + len(seen)
}

func main() {
	words := make([]string, 20000)
	for i := range words {
		words[i] = fmt.Sprintf("word %d", i*7919%15013)
	}
	rounds(func(int32) int { return round(words) })
}
