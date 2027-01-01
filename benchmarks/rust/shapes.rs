// Keeps objects of several types behind a trait, moves them and adds up their areas.
mod rounds;

trait Shape {
    fn area(&self) -> f64;
    fn shift(&mut self, by: f64);
    fn is_large(&self) -> bool {
        self.area() > 50.0
    }
}

struct Circle {
    x: f64,
    r: f64,
}

impl Shape for Circle {
    fn area(&self) -> f64 {
        3.0 * self.r * self.r + self.x
    }
    fn shift(&mut self, by: f64) {
        self.x += by;
    }
}

struct Square {
    x: f64,
    side: f64,
}

impl Shape for Square {
    fn area(&self) -> f64 {
        self.side * self.side + self.x
    }
    fn shift(&mut self, by: f64) {
        self.x -= by;
    }
}

struct Rect {
    x: f64,
    w: f64,
    h: f64,
}

impl Shape for Rect {
    fn area(&self) -> f64 {
        self.w * self.h
    }
    fn shift(&mut self, by: f64) {
        self.x += by;
        self.w += by;
    }
    fn is_large(&self) -> bool {
        self.w > 10.0
    }
}

struct Dot {
    moves: i32,
}

impl Shape for Dot {
    fn area(&self) -> f64 {
        self.moves as f64
    }
    fn shift(&mut self, _by: f64) {
        self.moves += 1;
    }
}

type Chain<T> = Option<Box<Link<T>>>;

struct Link<T> {
    head: T,
    tail: Chain<T>,
}

fn shape(i: i32) -> Box<dyn Shape> {
    let size = i as f64 / 1000.0;
    match i * 7 % 4 {
        0 => Box::new(Circle { x: 0.0, r: size }),
        1 => Box::new(Square { x: 0.0, side: size }),
        2 => Box::new(Rect { x: 0.0, w: 1.0, h: size }),
        _ => Box::new(Dot { moves: 0 }),
    }
}

fn shapes(n: i32) -> Chain<Box<dyn Shape>> {
    let mut result = None;
    for i in 0..n {
        result = Some(Box::new(Link { head: shape(i), tail: result }));
    }
    result
}

fn shift(mut chain: &mut Chain<Box<dyn Shape>>, by: f64) {
    while let Some(one) = chain {
        one.head.shift(by);
        chain = &mut one.tail;
    }
}

fn total(mut chain: &Chain<Box<dyn Shape>>) -> f64 {
    let mut result = 0.0;
    while let Some(one) = chain {
        result += if one.head.is_large() { one.head.area() } else { 1.0 };
        chain = &one.tail;
    }
    result
}

fn round() -> f64 {
    let mut chain = shapes(10000);
    let mut result = 0.0;
    for _ in 0..200 {
        shift(&mut chain, 0.5);
        result += total(&chain);
    }
    result
}

fn main() {
    rounds::rounds(|_| round());
}
