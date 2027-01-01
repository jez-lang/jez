// Whole-number arithmetic: counts the steps of the Collatz sequences.
mod rounds;

fn steps(start: i64) -> i32 {
    let mut n = start;
    let mut count = 0;
    while n != 1 {
        n = if n % 2 == 0 { n / 2 } else { 3 * n + 1 };
        count += 1;
    }
    count
}

fn round() -> i64 {
    (1..100000).map(|i| steps(i) as i64).sum()
}

fn main() {
    rounds::rounds(|_| round());
}
