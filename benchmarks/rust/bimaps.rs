// Changes a map and looks up keys and values in both directions.
mod rounds;

use std::collections::HashMap;

fn round(seed: i32) -> i32 {
    let mut forward: HashMap<i32, i32> = HashMap::new();
    let mut backward: HashMap<i32, i32> = HashMap::new();
    let mut x = seed;
    for i in 0..100000 {
        x = (x * 1309 + 13849) % 65536;
        let key = x % 10000;
        let value = key * 2 + i / 10000 % 2;
        if !backward.contains_key(&value) {
            if let Some(old) = forward.insert(key, value) {
                backward.remove(&old);
            }
            backward.insert(value, key);
        }
        if i % 5 == 0
            && let Some(old) = forward.remove(&((key + 1) % 10000))
        {
            backward.remove(&old);
        }
    }
    let mut sum = forward.len() as i32;
    for key in 0..10000 {
        if let Some(value) = forward.get(&key) {
            sum += value + backward[value];
        }
    }
    sum
}

fn main() {
    rounds::rounds(round);
}
