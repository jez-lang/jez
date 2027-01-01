// Counts numbers and strings, joins two counters, and finds the most common values.
mod rounds;

use std::collections::HashMap;

fn most_common<T>(counts: &HashMap<T, i32>) -> i32 {
    let mut sorted: Vec<(&T, &i32)> = counts.iter().collect();
    sorted.sort_by(|a, b| b.1.cmp(a.1));
    sorted.iter().take(10).map(|(_, count)| **count).sum()
}

fn round(seed: i32) -> i32 {
    let names: Vec<String> = (0..500).map(|i| format!("name{i}")).collect();
    let mut numbers: HashMap<i32, i32> = HashMap::new();
    let mut words: HashMap<&str, i32> = HashMap::new();
    let mut x = seed;
    for _ in 0..200000 {
        x = (x * 1309 + 13849) % 65536;
        *numbers.entry(x % 5000).or_insert(0) += 1;
        *words.entry(&names[(x * (x % 7) % 500) as usize]).or_insert(0) += 1;
    }
    let mut others: HashMap<i32, i32> = HashMap::new();
    for i in [1, 2, 3, 4].into_iter().chain(0..20000) {
        *others.entry(i).or_insert(0) += 1;
    }
    let mut sum = numbers.clone();
    for (&value, count) in &others {
        *sum.entry(value).or_insert(0) += count;
    }
    let mut smaller: HashMap<i32, i32> = HashMap::new();
    for (&value, &count) in &numbers {
        if let Some(&other) = others.get(&value) {
            smaller.insert(value, count.min(other));
        }
    }
    sum.values().sum::<i32>() + smaller.values().sum::<i32>() + most_common(&numbers) + most_common(&words)
}

fn main() {
    rounds::rounds(round);
}
