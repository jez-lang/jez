// Passes functions to the methods of a linked list. The functions use variables around them.
mod rounds;

struct Chain<T>(Option<Box<Link<T>>>);

struct Link<T> {
    head: T,
    tail: Chain<T>,
}

impl<T> Chain<T> {
    fn with(self, head: T) -> Chain<T> {
        Chain(Some(Box::new(Link { head, tail: self })))
    }

    /// Takes the list apart, so it can use its links again.
    fn reversed(self) -> Chain<T> {
        let mut result = Chain(None);
        let mut rest = self.0;
        while let Some(mut one) = rest {
            rest = one.tail.0.take();
            one.tail = result;
            result = Chain(Some(one));
        }
        result
    }

    fn mapped<U>(&self, f: impl Fn(&T) -> U) -> Chain<U> {
        let mut result = Chain(None);
        let mut rest = self;
        while let Some(one) = &rest.0 {
            result = result.with(f(&one.head));
            rest = &one.tail;
        }
        result.reversed()
    }

    fn filtered(&self, keep: impl Fn(&T) -> bool) -> Chain<T>
    where
        T: Clone,
    {
        let mut result = Chain(None);
        let mut rest = self;
        while let Some(one) = &rest.0 {
            if keep(&one.head) {
                result = result.with(one.head.clone());
            }
            rest = &one.tail;
        }
        result.reversed()
    }

    fn fold<U>(&self, start: U, f: impl Fn(U, &T) -> U) -> U {
        let mut result = start;
        let mut rest = self;
        while let Some(one) = &rest.0 {
            result = f(result, &one.head);
            rest = &one.tail;
        }
        result
    }

    fn total(&self, f: impl Fn(&T) -> i32) -> i64 {
        self.fold(0, |sum, x| sum + f(x) as i64)
    }
}

fn numbers(n: i32) -> Chain<i32> {
    (0..n).fold(Chain(None), |result, i| result.with(i))
}

fn round() -> i64 {
    let chain = numbers(10000);
    let mut total = 0;
    for n in 0..50 {
        let changed = chain.mapped(|x| x * 3 + n).filtered(|x| x % 2 == 0);
        total += changed.fold(0, |sum, &x| sum + x as i64);
        total += chain.total(|x| x ^ n);
    }
    total
}

fn main() {
    rounds::rounds(|_| round());
}
