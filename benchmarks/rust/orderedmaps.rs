// Changes an ordered map and goes through the entries in insertion order.
mod linked;
mod rounds;

use linked::LinkedMap;

fn round(seed: i32) -> i32 {
    let mut numbers = LinkedMap::new();
    let mut x = seed;
    for i in 0..150000 {
        x = (x * 1309 + 13849) % 65536;
        let key = x % 10000;
        numbers.insert(key, i);
        if i % 5 == 0 {
            numbers.remove((key + 1) % 10000);
        }
        if i % 10 == 0
            && let Some(first) = numbers.first()
        {
            numbers.remove(first);
        }
    }
    numbers.iter().fold(numbers.len() as i32, |sum, (key, value)| (sum * 31 + key + value) % 1000003)
}

fn main() {
    rounds::rounds(round);
}
