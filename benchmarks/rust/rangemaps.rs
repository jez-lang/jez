// Sets rates for spans of time, and looks up the rate at some times.
mod rounds;

use std::collections::BTreeMap;

#[derive(Clone, Copy)]
struct Rate {
    end: i32,
    value: i32,
}

/// The rates by their starts.
type Rates = BTreeMap<i32, Rate>;

fn put(rates: &mut Rates, start: i32, end: i32, value: i32) {
    if let Some((_, rate)) = rates.range_mut(..start).next_back()
        && rate.end > start
    {
        let old = *rate;
        rate.end = start;
        if old.end > end {
            rates.insert(end, old);
        }
    }
    while let Some((&from, &rate)) = rates.range(start..end).next() {
        rates.remove(&from);
        if rate.end > end {
            rates.insert(end, rate);
        }
    }
    rates.insert(start, Rate { end, value });
}

fn round(seed: i32) -> i64 {
    let mut rates = Rates::from([(0, Rate { end: 70000, value: 0 })]);
    let mut x = seed;
    let mut sum = 0i64;
    for i in 0..60000 {
        x = (x * 1309 + 13849) % 65536;
        put(&mut rates, x, x + 1 + i % 20, i);
        sum += rates.range(..=x ^ 1024).next_back().unwrap().1.value as i64;
    }
    for (start, rate) in &rates {
        sum = (sum * 31 + (start ^ rate.end ^ rate.value) as i64) % 1000000007;
    }
    sum + rates.len() as i64
}

fn main() {
    rounds::rounds(round);
}
