// Finds prime numbers, and changes and combines sets of numbers. The standard library has no bit set.
mod rounds;

struct BitSet(Vec<u64>);

impl BitSet {
    /// For numbers below the limit.
    fn new(limit: i32) -> Self {
        BitSet(vec![0; limit as usize / 64 + 1])
    }

    fn insert(&mut self, number: i32) {
        self.0[number as usize / 64] |= 1 << (number % 64);
    }

    fn remove(&mut self, number: i32) {
        self.0[number as usize / 64] &= !(1 << (number % 64));
    }

    fn contains(&self, number: i32) -> bool {
        self.0[number as usize / 64] >> (number % 64) & 1 == 1
    }

    fn intersect(&self, other: &BitSet) -> BitSet {
        BitSet(self.0.iter().zip(&other.0).map(|(a, b)| a & b).collect())
    }

    /// The other set has to have room for all numbers of this one.
    fn diff(&self, other: &BitSet) -> BitSet {
        BitSet(self.0.iter().zip(&other.0).map(|(a, b)| a & !b).collect())
    }

    fn len(&self) -> u32 {
        self.0.iter().map(|word| word.count_ones()).sum()
    }

    fn iter(&self) -> impl Iterator<Item = i32> {
        self.0.iter().enumerate().flat_map(|(i, &word)| {
            let mut rest = word;
            std::iter::from_fn(move || {
                if rest == 0 {
                    return None;
                }
                let bit = rest.trailing_zeros();
                rest &= rest - 1;
                Some(i as i32 * 64 + bit as i32)
            })
        })
    }
}

fn primes(limit: i32) -> BitSet {
    let mut result = BitSet::new(limit);
    for i in 2..limit {
        result.insert(i);
    }
    for i in 2..500 {
        if result.contains(i) {
            for j in (i * i..limit).step_by(i as usize) {
                result.remove(j);
            }
        }
    }
    result
}

fn round(seed: i32) -> i64 {
    let all = primes(250000);
    let mut numbers = BitSet::new(65536);
    let mut x = seed;
    let mut sum = 0i64;
    for i in 0..50000 {
        x = (x * 1309 + 13849) % 65536;
        if i % 3 == 0 {
            numbers.remove(x ^ 77)
        } else {
            numbers.insert(x)
        }
        if i % 100 == 0 {
            sum += numbers.intersect(&all).len() as i64 + numbers.diff(&all).len() as i64;
        }
    }
    for number in all.iter() {
        sum += (number ^ seed) as i64;
    }
    sum + all.len() as i64
}

fn main() {
    rounds::rounds(round);
}
