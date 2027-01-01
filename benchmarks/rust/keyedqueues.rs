// Finds the shortest paths from one vertex to all others in a graph.
mod rounds;

use std::cmp::Reverse;
use std::collections::BinaryHeap;

fn round(seed: i32) -> i32 {
    let size = 20000;
    let mut x = seed as u32 + 1;
    let mut targets = vec![0; size * 6];
    let mut costs = vec![0; size * 6];
    for i in 0..size {
        for edge in 0..6 {
            let index = i * 6 + edge;
            x = x.wrapping_mul(1103515245).wrapping_add(12345);
            targets[index] = if edge == 0 { (i + 1) % size } else { (x >> 8) as usize % size } as i32;
            x = x.wrapping_mul(1103515245).wrapping_add(12345);
            costs[index] = 1 + (x >> 8) as i32 % 100;
        }
    }
    let mut distances = vec![i32::MAX; size];
    let mut queue = BinaryHeap::new();
    distances[0] = 0;
    queue.push(Reverse((0, 0)));
    while let Some(Reverse((distance, node))) = queue.pop() {
        if distance != distances[node as usize] {
            continue;
        }
        let edges = node as usize * 6..node as usize * 6 + 6;
        for (&next, &cost) in targets[edges.clone()].iter().zip(&costs[edges]) {
            let total = distance + cost;
            if total < distances[next as usize] {
                distances[next as usize] = total;
                queue.push(Reverse((total, next)));
            }
        }
    }
    distances.iter().sum()
}

fn main() {
    rounds::rounds(round);
}
