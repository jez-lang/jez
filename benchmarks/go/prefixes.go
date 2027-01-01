// Completes words, and finds the rule with the longest prefix of a path. The standard library has no
// prefix tree, so this does the same with a sorted map.
package main

import (
	"fmt"
	"strings"
)

func longestPrefixOf(rules *sortedMap[string, int32], path string) *entry[string, int32] {
	for {
		found := rules.floor(path)
		if found == nil || strings.HasPrefix(path, found.key) {
			return found
		}
		same := 0
		for same < len(path) && same < len(found.key) && path[same] == found.key[same] {
			same++
		}
		path = path[:same]
	}
}

func round(seed int32) int64 {
	var words, rules sortedMap[string, int32]
	x := seed
	for i := range int32(20000) {
		x = (x*1309 + 13849) % 65536
		words.put(fmt.Sprintf("w%d", x), i)
		if i%10 == 0 {
			rules.put(fmt.Sprintf("/%d/%d", x%40, x%7), i)
			rules.put(fmt.Sprintf("/%d", x%40), i)
		}
	}
	var sum int64
	for i := range 10000 {
		x = (x*1309 + 13849) % 65536
		prefix := fmt.Sprintf("w%d", x%5000)
		for word, value := range words.from(prefix) {
			if !strings.HasPrefix(word, prefix) {
				break
			}
			sum += int64(value ^ int32(len(word)))
		}
		if found := longestPrefixOf(&rules, fmt.Sprintf("/%d/%d/page%d", x%50, x%9, i)); found != nil {
			sum += int64(found.value) + int64(len(found.key))
		} else {
			sum++
		}
	}
	return sum
}

func main() { rounds(round) }
