// Completes words, and finds the rule with the longest prefix of a path. The standard library has no
// prefix tree, so this does the same with a sorted map.
mod rounds;

use std::collections::BTreeMap;
use std::ops::Bound::{Included, Unbounded};

fn longest_prefix_of<'a>(rules: &'a BTreeMap<String, i32>, path: &str) -> Option<(&'a str, i32)> {
    let mut rest = path;
    loop {
        let (rule, &value) = rules.range::<str, _>((Unbounded, Included(rest))).next_back()?;
        if rest.starts_with(rule.as_str()) {
            return Some((rule, value));
        }
        let same = rest.bytes().zip(rule.bytes()).take_while(|(a, b)| a == b).count();
        rest = &rest[..same];
    }
}

fn round(seed: i32) -> i64 {
    let mut words: BTreeMap<String, i32> = BTreeMap::new();
    let mut rules: BTreeMap<String, i32> = BTreeMap::new();
    let mut x = seed;
    for i in 0..20000 {
        x = (x * 1309 + 13849) % 65536;
        words.insert(format!("w{x}"), i);
        if i % 10 == 0 {
            rules.insert(format!("/{}/{}", x % 40, x % 7), i);
            rules.insert(format!("/{}", x % 40), i);
        }
    }
    let mut sum = 0i64;
    for i in 0..10000 {
        x = (x * 1309 + 13849) % 65536;
        let prefix = format!("w{}", x % 5000);
        for (word, value) in words.range::<str, _>((Included(prefix.as_str()), Unbounded)).take_while(|(word, _)| word.starts_with(&prefix)) {
            sum += (value ^ word.len() as i32) as i64;
        }
        sum += match longest_prefix_of(&rules, &format!("/{}/{}/page{i}", x % 50, x % 9)) {
            Some((rule, value)) => value as i64 + rule.len() as i64,
            None => 1,
        };
    }
    sum
}

fn main() {
    rounds::rounds(round);
}
