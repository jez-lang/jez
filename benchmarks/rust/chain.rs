// Builds a linked list, makes a changed copy, reverses it and adds it up.
mod rounds;

type Chain<T> = Option<Box<Link<T>>>;

struct Link<T> {
    head: T,
    tail: Chain<T>,
}

fn link<T>(head: T, tail: Chain<T>) -> Chain<T> {
    Some(Box::new(Link { head, tail }))
}

fn numbers(n: i32) -> Chain<i32> {
    let mut result = None;
    for i in 0..n {
        result = link(i, result);
    }
    result
}

fn tripled(mut from: &Chain<i32>) -> Chain<i32> {
    let mut result = None;
    while let Some(one) = from {
        result = link(one.head * 3, result);
        from = &one.tail;
    }
    result
}

/// Takes the list apart, so it can use its links again.
fn reversed<T>(mut from: Chain<T>) -> Chain<T> {
    let mut result = None;
    while let Some(mut one) = from {
        from = one.tail.take();
        one.tail = result;
        result = Some(one);
    }
    result
}

fn sum(mut chain: &Chain<i32>) -> i64 {
    let mut result = 0;
    while let Some(one) = chain {
        result += one.head as i64;
        chain = &one.tail;
    }
    result
}

fn round() -> i64 {
    let mut total = 0;
    for _ in 0..100 {
        let chain = numbers(10000);
        let changed = reversed(tripled(&chain));
        total += sum(&chain) + sum(&changed);
    }
    total
}

fn main() {
    rounds::rounds(|_| round());
}
