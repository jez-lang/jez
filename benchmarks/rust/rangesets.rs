// Books and cancels spans of time, and asks what is free.
mod rounds;

use std::collections::BTreeMap;

/// The ends of the spans by their starts.
type Spans = BTreeMap<i32, i32>;

fn remove(spans: &mut Spans, start: i32, end: i32) {
    if let Some((_, last)) = spans.range_mut(..start).next_back()
        && *last > start
    {
        let old = *last;
        *last = start;
        if old > end {
            spans.insert(end, old);
        }
    }
    while let Some((&from, &to)) = spans.range(start..end).next() {
        spans.remove(&from);
        if to > end {
            spans.insert(end, to);
        }
    }
}

fn add(spans: &mut Spans, mut start: i32, mut end: i32) {
    if let Some((&from, &to)) = spans.range(..start).next_back()
        && to >= start
    {
        start = from;
        end = end.max(to);
    }
    while let Some((&from, &to)) = spans.range(start..=end).next() {
        end = end.max(to);
        spans.remove(&from);
    }
    spans.insert(start, end);
}

fn round(seed: i32) -> i64 {
    let mut booked = Spans::new();
    let mut x = seed;
    let mut sum = 0i64;
    for i in 0..60000 {
        x = (x * 1309 + 13849) % 65536;
        let end = x + 1 + i % 5;
        if i % 3 == 0 {
            remove(&mut booked, x, end)
        } else {
            add(&mut booked, x, end)
        }
        let asked = x ^ 1024;
        if booked.range(..=asked).next_back().is_some_and(|(_, &to)| to > asked) {
            sum += i as i64;
        }
    }
    for (&start, &end) in &booked {
        sum = (sum * 31 + start as i64 + end as i64) % 1000000007;
    }
    sum + booked.len() as i64
}

fn main() {
    rounds::rounds(round);
}
