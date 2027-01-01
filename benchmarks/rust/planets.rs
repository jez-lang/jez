// Moves two bodies around each other, with small records for the vectors.
mod rounds;

use std::ops::{Add, Mul, Sub};

#[derive(Clone, Copy)]
struct Vector {
    x: f64,
    y: f64,
    z: f64,
}

impl Vector {
    fn new(x: f64, y: f64, z: f64) -> Self {
        Vector { x, y, z }
    }

    fn dot(self, other: Self) -> f64 {
        self.x * other.x + self.y * other.y + self.z * other.z
    }
}

impl Add for Vector {
    type Output = Self;
    fn add(self, other: Self) -> Self {
        Vector::new(self.x + other.x, self.y + other.y, self.z + other.z)
    }
}

impl Sub for Vector {
    type Output = Self;
    fn sub(self, other: Self) -> Self {
        Vector::new(self.x - other.x, self.y - other.y, self.z - other.z)
    }
}

impl Mul<f64> for Vector {
    type Output = Self;
    fn mul(self, by: f64) -> Self {
        Vector::new(self.x * by, self.y * by, self.z * by)
    }
}

#[derive(Clone, Copy)]
struct Body {
    place: Vector,
    speed: Vector,
    mass: f64,
}

fn pulled(body: Body, by: Body, step: f64) -> Body {
    let way = by.place - body.place;
    let distance = way.dot(way) + 0.01;
    let speed = body.speed + way * (by.mass * step / (distance * distance));
    Body { place: body.place + speed * step, speed, mass: body.mass }
}

fn round() -> f64 {
    let mut a = Body { place: Vector::new(0.0, 0.0, 0.0), speed: Vector::new(0.0, 0.1, 0.0), mass: 5.0 };
    let mut b = Body { place: Vector::new(1.0, 0.5, 0.2), speed: Vector::new(0.0, -1.0, 0.3), mass: 1.0 };
    for _ in 0..2000000 {
        let next = pulled(a, b, 0.001);
        b = pulled(b, a, 0.001);
        a = next;
    }
    a.place.dot(b.place)
}

fn main() {
    rounds::rounds(|_| round());
}
