// Inserts keys into a red-black tree that never changes: each insertion makes a new path.
mod rounds;

use std::cmp::Ordering;
use std::rc::Rc;

#[derive(Clone, Copy, PartialEq)]
enum Color {
    Red,
    Black,
}

type Tree = Option<Rc<Node>>;

struct Node {
    color: Color,
    left: Tree,
    key: i32,
    right: Tree,
}

fn tree(color: Color, left: Tree, key: i32, right: Tree) -> Tree {
    Some(Rc::new(Node { color, left, key, right }))
}

fn node(left: Tree, key: i32, right: Tree) -> Tree {
    tree(Color::Black, left, key, right)
}

fn split(a: Tree, x: i32, b: Tree, y: i32, c: Tree, z: i32, d: Tree) -> Tree {
    tree(Color::Red, node(a, x, b), y, node(c, z, d))
}

fn red(tree: &Tree) -> Option<&Node> {
    tree.as_deref().filter(|node| node.color == Color::Red)
}

fn balance(left: Tree, key: i32, right: Tree) -> Tree {
    if let Some(l) = red(&left) {
        if let Some(ll) = red(&l.left) {
            return split(ll.left.clone(), ll.key, ll.right.clone(), l.key, l.right.clone(), key, right);
        }
        if let Some(lr) = red(&l.right) {
            return split(l.left.clone(), l.key, lr.left.clone(), lr.key, lr.right.clone(), key, right);
        }
    }
    if let Some(r) = red(&right) {
        if let Some(rl) = red(&r.left) {
            return split(left, key, rl.left.clone(), rl.key, rl.right.clone(), r.key, r.right.clone());
        }
        if let Some(rr) = red(&r.right) {
            return split(left, key, r.left.clone(), r.key, rr.left.clone(), rr.key, rr.right.clone());
        }
    }
    node(left, key, right)
}

fn insert_below(from: &Tree, key: i32) -> Tree {
    let Some(n) = from else { return tree(Color::Red, None, key, None) };
    match key.cmp(&n.key) {
        Ordering::Less => {
            let left = insert_below(&n.left, key);
            if n.color == Color::Black { balance(left, n.key, n.right.clone()) } else { tree(n.color, left, n.key, n.right.clone()) }
        }
        Ordering::Greater => {
            let right = insert_below(&n.right, key);
            if n.color == Color::Black { balance(n.left.clone(), n.key, right) } else { tree(n.color, n.left.clone(), n.key, right) }
        }
        Ordering::Equal => from.clone(),
    }
}

fn insert(tree: &Tree, key: i32) -> Tree {
    insert_below(tree, key).and_then(|n| node(n.left.clone(), n.key, n.right.clone()))
}

fn height(tree: &Tree) -> i32 {
    match tree {
        None => 0,
        Some(n) => height(&n.left).max(height(&n.right)) + 1,
    }
}

fn round() -> i32 {
    let mut tree = None;
    let mut key = 1i64;
    for _ in 0..50000 {
        key = key * 1103515245 % 2147483647;
        tree = insert(&tree, key as i32);
    }
    height(&tree)
}

fn main() {
    rounds::rounds(|_| round());
}
