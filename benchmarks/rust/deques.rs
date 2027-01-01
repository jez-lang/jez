// Visits a tree breadth first, then keeps a limited queue of recent values.
mod rounds;

use std::collections::VecDeque;

fn round(seed: i32) -> i64 {
    let mut nodes = VecDeque::new();
    nodes.push_back(1);
    let mut sum = 0i64;
    while let Some(node) = nodes.pop_front() {
        sum += (node + seed) as i64;
        if node < 262144 {
            nodes.push_back(node * 2);
            nodes.push_back(node * 2 + 1);
        }
    }

    let mut recent = VecDeque::new();
    for i in 0..400000 {
        let value = (i + seed) % 4096;
        if i % 3 == 0 {
            if recent.len() == 1024 {
                recent.pop_back();
            }
            recent.push_front(value);
        } else {
            if recent.len() == 1024 {
                recent.pop_front();
            }
            recent.push_back(value);
        }
        if i % 8 == 0 {
            sum += recent[0] as i64 + recent[recent.len() - 1] as i64;
        }
    }
    while let (Some(first), Some(last)) = (recent.pop_front(), recent.pop_back()) {
        sum += first as i64 - last as i64;
    }
    sum
}

fn main() {
    rounds::rounds(round);
}
