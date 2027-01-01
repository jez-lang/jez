// Joins neighboring cells of a grid and measures its connected parts.
mod rounds;

use std::collections::HashMap;
use std::collections::hash_map::Entry;

struct DisjointSet {
    positions: HashMap<i32, usize>,
    // The size of a group as a negative number, or the place of another value in the same group.
    parents: Vec<i32>,
    group_count: i32,
}

impl DisjointSet {
    fn new() -> Self {
        DisjointSet { positions: HashMap::new(), parents: Vec::new(), group_count: 0 }
    }

    fn add(&mut self, value: i32) -> usize {
        match self.positions.entry(value) {
            Entry::Occupied(found) => *found.get(),
            Entry::Vacant(place) => {
                let index = self.parents.len();
                place.insert(index);
                self.parents.push(-1);
                self.group_count += 1;
                index
            }
        }
    }

    fn root(&mut self, mut index: usize) -> usize {
        while self.parents[index] >= 0 {
            let parent = self.parents[index] as usize;
            let grandparent = self.parents[parent];
            if grandparent >= 0 {
                self.parents[index] = grandparent;
                index = grandparent as usize;
            } else {
                index = parent;
            }
        }
        index
    }

    fn union(&mut self, a: i32, b: i32) -> bool {
        let first = self.add(a);
        let mut first = self.root(first);
        let second = self.add(b);
        let mut second = self.root(second);
        if first == second {
            return false;
        }
        if self.parents[first] > self.parents[second] {
            std::mem::swap(&mut first, &mut second);
        }
        self.parents[first] += self.parents[second];
        self.parents[second] = first as i32;
        self.group_count -= 1;
        true
    }

    fn group_size(&mut self, value: i32) -> i32 {
        match self.positions.get(&value) {
            Some(&index) => {
                let root = self.root(index);
                -self.parents[root]
            }
            None => 1,
        }
    }
}

fn round(seed: i32) -> i64 {
    let width = 300;
    let mut cells = DisjointSet::new();
    let mut x = seed;
    for i in 0..width * width {
        cells.add(i);
        x = (x * 1309 + 13849) % 65536;
        if i % width != 0 && x < 34000 {
            cells.union(i, i - 1);
        }
        x = (x * 1309 + 13849) % 65536;
        if i >= width && x < 34000 {
            cells.union(i, i - width);
        }
    }
    let mut sum = cells.group_count as i64;
    for i in 0..width * width {
        sum += cells.group_size(i) as i64;
    }
    sum
}

fn main() {
    rounds::rounds(round);
}
