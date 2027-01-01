// Chains of steps over numbers and records, such as 'filter' and 'map'.
mod rounds;

struct Sale {
    product: i32,
    amount: i32,
    price: f64,
}

fn round(sales: &[Sale], number: i32) -> f64 {
    let numbers: i32 = (0..1000000).map(|x| x * 7 + number).filter(|x| x % 3 != 0).map(|x| (x ^ 5) & 1023).sum();
    let income: f64 = sales.iter().filter(|s| s.amount > number % 5).map(|s| s.amount as f64 * s.price).filter(|&x| x > 20.0).sum();
    let products = sales.iter().map(|s| s.product).filter(|x| x % 2 == 0).map(|x| x + number).fold(0, |a, b| (a * 31 + b) & 65535);
    let pairs = (0..1000).flat_map(|x| [x, x + 1]).map(|x| x * 2 + number).filter(|x| x % 3 == 0).count();
    numbers as f64 + income + products as f64 + pairs as f64
}

fn main() {
    let sales: Vec<Sale> = (0..200000).map(|i| Sale { product: i % 100, amount: i % 11, price: (i % 50) as f64 * 0.5 }).collect();
    rounds::rounds(|i| round(&sales, i));
}
