// Moves bookings that can overlap, and finds those at some time. The standard library has no such
// collection, so this has a tree that is sorted by the starts and knows the latest end below each node.
mod rounds;

use std::collections::HashMap;

type Tree = Option<Box<Node>>;

struct Node {
    key: i32,
    start: i32,
    end: i32,
    latest: i32,
    number: u64,
    rank: u64,
    left: Tree,
    right: Tree,
}

impl Node {
    fn is_before(&self, start: i32, number: u64) -> bool {
        (self.start, self.number) < (start, number)
    }

    fn update(&mut self) {
        self.latest = [&self.left, &self.right].into_iter().flatten().fold(self.end, |latest, below| latest.max(below.latest));
    }
}

/// A number that looks random, so that the tree stays balanced.
fn rank(number: u64) -> u64 {
    let first = (number + 1).wrapping_mul(0x9E37_79B9_7F4A_7C15);
    let second = (first ^ (first >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    second ^ (second >> 31)
}

fn insert(tree: &mut Tree, mut node: Box<Node>) {
    match tree {
        Some(here) if here.rank >= node.rank => {
            insert(if here.is_before(node.start, node.number) { &mut here.right } else { &mut here.left }, node);
            here.update();
        }
        _ => {
            (node.left, node.right) = split(tree.take(), node.start, node.number);
            node.update();
            *tree = Some(node);
        }
    }
}

fn split(tree: Tree, start: i32, number: u64) -> (Tree, Tree) {
    let Some(mut here) = tree else { return (None, None) };
    if here.is_before(start, number) {
        let (before, after) = split(here.right.take(), start, number);
        here.right = before;
        here.update();
        (Some(here), after)
    } else {
        let (before, after) = split(here.left.take(), start, number);
        here.left = after;
        here.update();
        (before, Some(here))
    }
}

fn remove(tree: &mut Tree, start: i32, number: u64) {
    let Some(here) = tree else { return };
    if here.number == number {
        *tree = join(here.left.take(), here.right.take());
    } else {
        remove(if here.is_before(start, number) { &mut here.right } else { &mut here.left }, start, number);
        here.update();
    }
}

fn join(a: Tree, b: Tree) -> Tree {
    match (a, b) {
        (None, other) | (other, None) => other,
        (Some(mut a), Some(mut b)) => {
            if a.rank > b.rank {
                a.right = join(a.right.take(), Some(b));
                a.update();
                Some(a)
            } else {
                b.left = join(Some(a), b.left.take());
                b.update();
                Some(b)
            }
        }
    }
}

fn containing(tree: &Tree, x: i32, found: &mut impl FnMut(&Node)) {
    if let Some(here) = tree
        && here.latest > x
    {
        containing(&here.left, x, found);
        if here.start <= x {
            if here.end > x {
                found(here);
            }
            containing(&here.right, x, found);
        }
    }
}

fn round(seed: i32) -> i64 {
    let mut places: HashMap<i32, (i32, u64)> = HashMap::new();
    let mut tree = None;
    let mut x = seed;
    let mut sum = 0i64;
    for i in 0..20000 {
        x = (x * 1309 + 13849) % 65536;
        let (key, end, number) = (x % 5000, x + 1 + i % 50, i as u64);
        if let Some((start, number)) = places.insert(key, (x, number)) {
            remove(&mut tree, start, number);
        }
        insert(&mut tree, Box::new(Node { key, start: x, end, latest: end, number, rank: rank(number), left: None, right: None }));
        if i % 4 == 0
            && let Some((start, number)) = places.remove(&(i % 5000))
        {
            remove(&mut tree, start, number);
        }
        containing(&tree, x ^ 1024, &mut |node| sum += (node.key ^ node.end) as i64);
    }
    sum + places.len() as i64
}

fn main() {
    rounds::rounds(round);
}
