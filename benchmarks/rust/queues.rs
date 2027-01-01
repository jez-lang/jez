// Takes numbers and tasks out of priority queues, also while more are added.
mod rounds;

use std::cmp::{Ordering, Reverse};
use std::collections::BinaryHeap;

struct Task<'a> {
    name: &'a str,
    due: i32,
}

// The standard queue has the largest first, so the one that is due earlier is larger.
impl Ord for Task<'_> {
    fn cmp(&self, other: &Self) -> Ordering {
        other.due.cmp(&self.due)
    }
}

impl PartialOrd for Task<'_> {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl PartialEq for Task<'_> {
    fn eq(&self, other: &Self) -> bool {
        self.due == other.due
    }
}

impl Eq for Task<'_> {}

fn round(names: &[String]) -> i32 {
    let mut numbers = BinaryHeap::new();
    let mut next = 1u32;
    for _ in 0..100000 {
        next = next.wrapping_mul(1103515245).wrapping_add(12345);
        numbers.push(Reverse((next >> 8) as i32));
    }
    let mut result = 0i32;
    while let Some(Reverse(number)) = numbers.pop() {
        result = result.wrapping_mul(31).wrapping_add(number);
    }

    let mut tasks = BinaryHeap::new();
    for name in names {
        next = next.wrapping_mul(1103515245).wrapping_add(12345);
        tasks.push(Task { name, due: (next >> 20) as i32 });
    }
    for _ in 0..100000 {
        let task = tasks.pop().unwrap();
        next = next.wrapping_mul(1103515245).wrapping_add(12345);
        tasks.push(Task { name: task.name, due: task.due + (next >> 20) as i32 });
        result = result.wrapping_mul(31).wrapping_add(task.due);
    }
    result
}

fn main() {
    let names: Vec<String> = (0..1000).map(|i| format!("Task {i}")).collect();
    rounds::rounds(|_| round(&names));
}
