// Groups numbers and strings one by one, in many small groups and a few large ones, and takes some out again.
mod rounds;

use std::collections::HashMap;

fn round() -> i32 {
    let names: Vec<String> = (0..100).map(|i| format!("name{i}")).collect();
    let mut small: HashMap<i32, Vec<i32>> = HashMap::new();
    let mut large: HashMap<i32, Vec<&str>> = HashMap::new();
    let mut x = 1;
    for i in 0..100000 {
        x = (x * 1309 + 13849) % 65536;
        small.entry(x % 20000).or_default().push(i);
        large.entry(x % 8).or_default().push(&names[x as usize % 100]);
    }
    for key in 0..5000 {
        small.remove(&(key * 2));
    }
    let mut sum = small.values().map(|values| values.len() as i32).sum();
    for (key, values) in &small {
        for value in values {
            sum += (key ^ value) % 100;
        }
    }
    for key in 0..8 {
        if let Some(names) = large.get(&key) {
            sum += names.iter().map(|name| name.len() as i32).sum::<i32>();
        }
    }
    sum
}

fn main() {
    rounds::rounds(|_| round());
}
