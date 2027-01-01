// Counts numbers and words in maps, and looks them up again.
mod rounds;

use std::collections::{HashMap, HashSet};

fn round(words: &[String]) -> i32 {
    let mut counts: HashMap<i32, i32> = HashMap::new();
    let mut next = 1u32;
    for _ in 0..300000 {
        next = next.wrapping_mul(1103515245).wrapping_add(12345);
        *counts.entry((next >> 8) as i32 % 50000).or_insert(0) += 1;
    }
    for i in (0..50000).step_by(3) {
        counts.remove(&i);
    }
    let mut result = counts.len() as i32;
    for i in 0..50000 {
        if let Some(count) = counts.get(&i) {
            result += count;
        }
    }

    let mut word_counts: HashMap<&str, i32> = HashMap::new();
    for _ in 0..10 {
        for word in words {
            *word_counts.entry(word).or_insert(0) += 1;
        }
    }
    let seen: HashSet<&str> = word_counts.iter().filter(|&(_, &count)| count > 10).map(|(&word, _)| word).collect();
    result + word_counts.len() as i32 + seen.len() as i32
}

fn main() {
    let words: Vec<String> = (0..20000).map(|i| format!("word {}", i * 7919 % 15013)).collect();
    rounds::rounds(|_| round(&words));
}
