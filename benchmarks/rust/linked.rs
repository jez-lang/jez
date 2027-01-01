use std::collections::HashMap;
use std::hash::Hash;

const NONE: usize = usize::MAX;

/// A hash map that knows the order of its entries, which the standard library doesn't have.
pub struct LinkedMap<K, V> {
    places: HashMap<K, usize>,
    entries: Vec<Entry<K, V>>,
    free: Vec<usize>,
    first: usize,
    last: usize,
}

struct Entry<K, V> {
    key: K,
    value: V,
    before: usize,
    after: usize,
}

// Each program uses only some of it.
#[allow(dead_code)]
impl<K: Copy + Eq + Hash, V: Copy> LinkedMap<K, V> {
    pub fn new() -> Self {
        LinkedMap { places: HashMap::new(), entries: Vec::new(), free: Vec::new(), first: NONE, last: NONE }
    }

    pub fn len(&self) -> usize {
        self.places.len()
    }

    /// A new key comes last, and one that is there already keeps its place.
    pub fn insert(&mut self, key: K, value: V) {
        if let Some(&at) = self.places.get(&key) {
            self.entries[at].value = value;
            return;
        }
        let entry = Entry { key, value, before: NONE, after: NONE };
        let at = match self.free.pop() {
            Some(at) => {
                self.entries[at] = entry;
                at
            }
            None => {
                self.entries.push(entry);
                self.entries.len() - 1
            }
        };
        self.places.insert(key, at);
        self.append(at);
    }

    /// Finds a value, and moves it to the end.
    pub fn touch(&mut self, key: K) -> Option<&mut V> {
        let at = *self.places.get(&key)?;
        if at != self.last {
            self.unlink(at);
            self.append(at);
        }
        Some(&mut self.entries[at].value)
    }

    pub fn remove(&mut self, key: K) {
        if let Some(at) = self.places.remove(&key) {
            self.unlink(at);
            self.free.push(at);
        }
    }

    pub fn first(&self) -> Option<K> {
        self.entries.get(self.first).map(|entry| entry.key)
    }

    pub fn iter(&self) -> impl Iterator<Item = (K, V)> {
        let mut at = self.first;
        std::iter::from_fn(move || {
            let entry = self.entries.get(at)?;
            at = entry.after;
            Some((entry.key, entry.value))
        })
    }

    fn append(&mut self, at: usize) {
        self.entries[at].before = self.last;
        self.entries[at].after = NONE;
        if self.last == NONE {
            self.first = at
        } else {
            self.entries[self.last].after = at
        }
        self.last = at;
    }

    fn unlink(&mut self, at: usize) {
        let Entry { before, after, .. } = self.entries[at];
        if before == NONE {
            self.first = after
        } else {
            self.entries[before].after = after
        }
        if after == NONE { self.last = before } else { self.entries[after].before = before }
    }
}
