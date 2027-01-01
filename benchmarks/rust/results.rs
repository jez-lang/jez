// Evaluates formulas made of digits, and passes errors up through several functions.
mod rounds;

enum Problem {
    UnknownSymbol(i32),
    DividedByZero(i32),
    Unfinished,
}

struct Reader {
    codes: Vec<i32>,
    position: usize,
}

impl Reader {
    fn next(&mut self) -> Result<i32, Problem> {
        let code = *self.codes.get(self.position).ok_or(Problem::Unfinished)?;
        self.position += 1;
        Ok(code)
    }

    fn digit(&mut self) -> Result<i32, Problem> {
        let code = self.next()?;
        if code < 10 { Ok(code) } else { Err(Problem::UnknownSymbol(self.position as i32)) }
    }

    // 10 multiplies and 11 divides.
    fn product(&mut self) -> Result<i32, Problem> {
        let mut result = self.digit()?;
        while self.position < self.codes.len() && self.codes[self.position] < 12 {
            let operator = self.next()?;
            let other = self.digit()?;
            result = if operator == 10 { result * other % 1000 } else { self.divide(result, other)? };
        }
        Ok(result)
    }

    fn divide(&self, a: i32, b: i32) -> Result<i32, Problem> {
        if b == 0 { Err(Problem::DividedByZero(self.position as i32)) } else { Ok(a / b) }
    }

    // 12 adds and 13 subtracts.
    fn sum(&mut self) -> Result<i32, Problem> {
        let mut result = self.product()?;
        while self.position < self.codes.len() {
            let operator = self.next()?;
            let other = self.product()?;
            if operator == 12 {
                result += other;
            } else {
                result -= other;
            }
        }
        Ok(result)
    }
}

fn round() -> i64 {
    let mut next = 1u32;
    let mut total = 0i64;
    for _ in 0..20000 {
        let mut codes = vec![0; 31];
        for (i, code) in codes.iter_mut().enumerate() {
            next = next.wrapping_mul(1103515245).wrapping_add(12345);
            let number = (next >> 8) as i32;
            *code = if i % 2 == 0 { number % 50 % 10 } else { 10 + number % 4 };
        }
        if next >> 8 & 7 == 0 {
            codes[30] = 12;
        }
        match (Reader { codes, position: 0 }).sum() {
            Ok(value) => total += value as i64,
            Err(Problem::UnknownSymbol(at)) => total += at as i64 * 1000,
            Err(Problem::DividedByZero(at)) => total -= at as i64,
            Err(Problem::Unfinished) => total += 7,
        }
    }
    total
}

fn main() {
    rounds::rounds(|_| round());
}
