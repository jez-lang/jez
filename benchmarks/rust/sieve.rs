// Finds primes in an array of bools, and sorts numbers in an array.
mod rounds;

fn primes(n: usize) -> i32 {
    let mut is_composite = vec![false; n + 1];
    let mut count = 0;
    for i in 2..=n {
        if !is_composite[i] {
            count += 1;
            for j in (i + i..=n).step_by(i) {
                is_composite[j] = true;
            }
        }
    }
    count
}

fn sort(xs: &mut [i32], from: i32, to: i32) {
    let middle = xs[((from + to) / 2) as usize];
    let mut i = from;
    let mut j = to;
    while i <= j {
        while xs[i as usize] < middle {
            i += 1;
        }
        while xs[j as usize] > middle {
            j -= 1;
        }
        if i <= j {
            xs.swap(i as usize, j as usize);
            i += 1;
            j -= 1;
        }
    }
    if from < j {
        sort(xs, from, j);
    }
    if i < to {
        sort(xs, i, to);
    }
}

fn round() -> i64 {
    let mut seed = 42i64;
    let mut numbers: Vec<i32> = (0..200000)
        .map(|_| {
            seed = (seed * 1103515245 + 12345) % 2147483648;
            seed as i32
        })
        .collect();
    let last = numbers.len() as i32 - 1;
    sort(&mut numbers, 0, last);
    primes(1000000) as i64 + numbers.iter().step_by(1000).map(|&n| n as i64).sum::<i64>()
}

fn main() {
    rounds::rounds(|_| round());
}
