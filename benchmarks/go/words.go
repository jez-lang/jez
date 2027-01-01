// Builds strings, goes through their characters, and keeps and compares them.
package main

import "strings"

func word(n int) string {
	var result strings.Builder
	for rest := n; rest > 0; rest /= 10 {
		result.WriteByte("abcdefghij"[rest%10])
	}
	return result.String()
}

func vowels(text string) int {
	count := 0
	for _, c := range text {
		if c == 'a' || c == 'e' || c == 'i' {
			count++
		}
	}
	return count
}

func round(int32) int {
	words := make([]string, 20000)
	for i := range words {
		words[i] = word(i * 7919 % 100003)
	}
	// As in Java, '+=' would copy the text each time.
	var builder strings.Builder
	smallest := words[0]
	same := 0
	for _, w := range words {
		builder.WriteString(w)
		builder.WriteString(", ")
		if w < smallest {
			smallest = w
		}
		if w == "ab"+"cd" {
			same++
		}
	}
	text := builder.String()
	return vowels(text) + len(text) + len(smallest) + same
}

func main() { rounds(round) }
