use std::fmt::{Display, Write};
use std::hint::black_box;
use std::time::Instant;

/// Runs the same work 40 times. First come the results, and then how long each round took,
/// so that printing doesn't count. 'run.py' reads both.
pub fn rounds<T: Display>(mut round: impl FnMut(i32) -> T) {
    // So that the compiler doesn't see that all rounds are the same, and runs only one.
    let round: &mut dyn FnMut(i32) -> T = black_box(&mut round);
    let mut results = Vec::new();
    let mut times = String::from("times");
    for i in 0..40 {
        let start = Instant::now();
        results.push(round(i));
        write!(times, " {}", start.elapsed().as_nanos()).unwrap();
    }
    for result in results {
        println!("{result}");
    }
    println!("{times}");
}
