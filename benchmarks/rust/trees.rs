// Builds and walks many short-lived trees next to one that stays.
mod rounds;

type Tree = Option<Box<Node>>;

struct Node {
    left: Tree,
    right: Tree,
}

fn count(tree: &Tree) -> i32 {
    match tree {
        None => 0,
        Some(node) => count(&node.left) + count(&node.right) + 1,
    }
}

fn build(depth: i32) -> Tree {
    if depth == 0 { None } else { Some(Box::new(Node { left: build(depth - 1), right: build(depth - 1) })) }
}

fn round() -> i64 {
    (0..64).map(|_| count(&build(14)) as i64).sum()
}

fn main() {
    let long = build(18);
    rounds::rounds(|_| round());
    println!("{}", count(&long));
}
