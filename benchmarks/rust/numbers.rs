// Adds numbers to a collection one by one, and takes them through several methods.
mod rounds;

fn round() -> i64 {
    let mut numbers = Vec::new();
    let mut next = 1u32;
    for _ in 0..300000 {
        next = next.wrapping_mul(1103515245).wrapping_add(12345);
        numbers.push((next >> 8) as i32 % 1000003);
    }
    let even: Vec<i32> = numbers.iter().map(|n| n / 3).filter(|n| n % 2 == 0).collect();
    let products: i64 = even.iter().zip(even.iter().rev()).map(|(&a, &b)| a as i64 * b as i64).sum();
    products + *even.iter().max().unwrap() as i64 + even.iter().filter(|&&n| n > 1000).count() as i64
}

fn main() {
    rounds::rounds(|_| round());
}
