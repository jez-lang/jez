// Builds strings, goes through their characters, and keeps and compares them.
mod rounds;

fn word(n: i32) -> String {
    let mut result = String::new();
    let mut rest = n;
    while rest > 0 {
        result.push(b"abcdefghij"[(rest % 10) as usize] as char);
        rest /= 10;
    }
    result
}

fn vowels(text: &str) -> usize {
    text.chars().filter(|c| matches!(c, 'a' | 'e' | 'i')).count()
}

fn round() -> usize {
    let words: Vec<String> = (0..20000).map(|i| word(i * 7919 % 100003)).collect();
    let mut text = String::new();
    let mut smallest = &words[0];
    let mut same = 0;
    for w in &words {
        text.push_str(w);
        text.push_str(", ");
        if w < smallest {
            smallest = w;
        }
        if w == "abcd" {
            same += 1;
        }
    }
    vowels(&text) + text.len() + smallest.len() + same
}

fn main() {
    rounds::rounds(|_| round());
}
