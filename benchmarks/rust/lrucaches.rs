// Reads, updates and replaces entries in a cache of recent values.
mod linked;
mod rounds;

use linked::LinkedMap;

struct Cache {
    entries: LinkedMap<i32, i32>,
    limit: usize,
}

impl Cache {
    fn add(&mut self, key: i32, value: i32) {
        if self.entries.len() == self.limit
            && let Some(oldest) = self.entries.first()
        {
            self.entries.remove(oldest);
        }
        self.entries.insert(key, value);
    }

    fn put(&mut self, key: i32, value: i32) {
        match self.entries.touch(key) {
            Some(found) => *found = value,
            None => self.add(key, value),
        }
    }

    fn get_or_add(&mut self, key: i32, value: i32) -> i32 {
        if let Some(found) = self.entries.touch(key) {
            return *found;
        }
        self.add(key, value);
        value
    }
}

fn round(seed: i32) -> i64 {
    let mut cache = Cache { entries: LinkedMap::new(), limit: 1024 };
    let mut x = seed;
    let mut sum = 0i64;
    for i in 0..180000 {
        x = (x * 1309 + 13849) % 65536;
        let key = x / 32;
        if i % 7 == 0 {
            cache.entries.remove(key);
        } else if i % 3 == 0 {
            cache.put(key, i);
        } else {
            sum += cache.get_or_add(key, i) as i64;
        }
    }
    cache.entries.iter().fold(sum, |sum, (key, value)| (sum + key as i64) * 31 % 1000000007 + value as i64)
}

fn main() {
    rounds::rounds(round);
}
