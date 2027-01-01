// Adds to sorted maps, finds and removes keys, and goes through them in order.
mod rounds;

use std::collections::BTreeMap;

fn round(seed: i32) -> i32 {
    let names: Vec<String> = (0..2000).map(|i| format!("name{}", i * 7919 % 2003)).collect();
    let mut numbers: BTreeMap<i32, i32> = BTreeMap::new();
    let mut words: BTreeMap<&str, i32> = BTreeMap::new();
    let mut x = seed;
    for i in 0..50000 {
        x = (x * 1309 + 13849) % 65536;
        numbers.insert(x, i);
        *words.entry(&names[x as usize % 2000]).or_insert(0) += 1;
    }
    let mut sum = 0i32;
    for i in 0..50000 {
        x = (x * 1309 + 13849) % 65536;
        if let Some((key, value)) = numbers.range(x..).next() {
            sum = sum.wrapping_add(key ^ value);
        }
        if i % 2 == 0 {
            numbers.remove(&x);
        }
    }
    for (key, value) in &numbers {
        sum = sum.wrapping_mul(31).wrapping_add(key ^ value);
    }
    for (name, count) in &words {
        sum = sum.wrapping_mul(31).wrapping_add(name.len() as i32 + count);
    }
    sum
}

fn main() {
    rounds::rounds(round);
}
