// Multiplies matrices, which are vectors of vectors.
mod rounds;

type Matrix = Vec<Vec<f64>>;

fn matrix(n: i32, seed: i32) -> Matrix {
    (0..n).map(|i| (0..n).map(|j| ((i * seed + j) % 10) as f64).collect()).collect()
}

fn multiply(a: &Matrix, b: &Matrix) -> Matrix {
    let n = a.len();
    let mut result = vec![vec![0.0; n]; n];
    for (to, row) in result.iter_mut().zip(a) {
        for (by, from) in row.iter().zip(b) {
            for (x, y) in to.iter_mut().zip(from) {
                *x += by * y;
            }
        }
    }
    result
}

fn trace(a: &Matrix) -> f64 {
    (0..a.len()).map(|i| a[i][i]).sum()
}

fn round() -> f64 {
    trace(&multiply(&matrix(250, 3), &matrix(250, 7)))
}

fn main() {
    rounds::rounds(|_| round());
}
