// Builds a graph with 20,000 vertices, searches it, puts it in layers, and finds a cheap path.
// The standard library has no graphs, so this has numbered vertices, and lists of neighbors.
mod rounds;

use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap, HashSet};

#[derive(Default)]
struct Graph {
    places: HashMap<i32, u32>,
    vertices: Vec<i32>,
    edges: HashSet<(u32, u32)>,
    next: Vec<Vec<u32>>,
    previous: Vec<Vec<u32>>,
}

impl Graph {
    fn place(&mut self, vertex: i32) -> u32 {
        *self.places.entry(vertex).or_insert_with(|| {
            self.vertices.push(vertex);
            self.next.push(Vec::new());
            self.previous.push(Vec::new());
            self.vertices.len() as u32 - 1
        })
    }

    fn add(&mut self, from: i32, to: i32) {
        let a = self.place(from);
        let b = self.place(to);
        if self.edges.insert((a, b)) {
            self.next[a as usize].push(b);
            self.previous[b as usize].push(a);
        }
    }

    fn layers(&self) -> i32 {
        let mut missing: Vec<usize> = self.previous.iter().map(Vec::len).collect();
        let mut layers = vec![0; self.vertices.len()];
        let mut ready: Vec<u32> = (0..self.vertices.len() as u32).filter(|&i| missing[i as usize] == 0).collect();
        let mut count = 0;
        let mut i = 0;
        while i < ready.len() {
            let vertex = ready[i] as usize;
            let layer = layers[vertex] + 1;
            count = count.max(layer);
            for &neighbor in &self.next[vertex] {
                let at = neighbor as usize;
                layers[at] = layers[at].max(layer);
                missing[at] -= 1;
                if missing[at] == 0 {
                    ready.push(neighbor);
                }
            }
            i += 1;
        }
        count
    }

    fn cheapest(&self, from: i32, to: i32, cost: impl Fn(i32, i32) -> i32) -> Option<i32> {
        let start = self.places[&from];
        let end = self.places[&to];
        let mut costs = vec![i32::MAX; self.vertices.len()];
        let mut queue = BinaryHeap::new();
        costs[start as usize] = 0;
        queue.push(Reverse((0, start)));
        while let Some(Reverse((spent, place))) = queue.pop() {
            if place == end {
                return Some(spent);
            }
            if spent != costs[place as usize] {
                continue;
            }
            let here = self.vertices[place as usize];
            for &neighbor in &self.next[place as usize] {
                let total = spent + cost(here, self.vertices[neighbor as usize]);
                if total < costs[neighbor as usize] {
                    costs[neighbor as usize] = total;
                    queue.push(Reverse((total, neighbor)));
                }
            }
        }
        None
    }

    fn breadth_first(&self, from: i32) -> Vec<u32> {
        let start = self.places[&from];
        let mut seen = vec![false; self.vertices.len()];
        seen[start as usize] = true;
        let mut order = vec![start];
        let mut i = 0;
        while i < order.len() {
            for &neighbor in &self.next[order[i] as usize] {
                if !seen[neighbor as usize] {
                    seen[neighbor as usize] = true;
                    order.push(neighbor);
                }
            }
            i += 1;
        }
        order
    }

    /// The number of strongly connected components.
    fn strong_groups(&self) -> i32 {
        let size = self.vertices.len();
        let mut numbers = vec![0; size];
        let mut lowest = vec![0; size];
        let mut next_ones = vec![0; size];
        let mut is_done = vec![false; size];
        let mut open = Vec::new();
        let mut path = Vec::new();
        let mut number = 0;
        let mut count = 0;
        for start in 0..size {
            if numbers[start] != 0 {
                continue;
            }
            path.push(start);
            while let Some(&vertex) = path.last() {
                if numbers[vertex] == 0 {
                    number += 1;
                    numbers[vertex] = number;
                    lowest[vertex] = number;
                    open.push(vertex);
                }
                if let Some(&neighbor) = self.next[vertex].get(next_ones[vertex]) {
                    let neighbor = neighbor as usize;
                    next_ones[vertex] += 1;
                    if numbers[neighbor] == 0 {
                        path.push(neighbor);
                    } else if !is_done[neighbor] {
                        lowest[vertex] = lowest[vertex].min(numbers[neighbor]);
                    }
                } else {
                    path.pop();
                    if lowest[vertex] == numbers[vertex] {
                        while let Some(member) = open.pop() {
                            is_done[member] = true;
                            if member == vertex {
                                break;
                            }
                        }
                        count += 1;
                    }
                    if let Some(&parent) = path.last() {
                        lowest[parent] = lowest[parent].min(lowest[vertex]);
                    }
                }
            }
        }
        count
    }
}

fn round(seed: i32) -> i64 {
    let size = 20000;
    let mut x = seed;
    let mut graph = Graph::default();
    for i in 1..size {
        graph.add(i - 1, i);
    }
    for i in 0..60000 {
        x = (x * 1309 + 13849) % 65536;
        let from = x % (size - 300);
        graph.add(from, from + 1 + i % 299);
    }
    let layers = graph.layers();
    let cost = graph.cheapest(0, size - 1, |a, b| 1 + (a ^ b) % 100).unwrap_or(0);
    let order = graph.breadth_first(0);
    let sum: i64 = order.iter().enumerate().map(|(i, &place)| (graph.vertices[place as usize] ^ i as i32) as i64).sum();
    sum + layers as i64 * 31 + cost as i64 + graph.strong_groups() as i64
}

fn main() {
    rounds::rounds(round);
}
