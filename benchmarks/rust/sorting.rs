// Sorts numbers, and people by one or two of their fields.
mod rounds;

struct Person {
    name: String,
    age: i32,
}

fn round(numbers: &[i32], people: &[Person]) -> i32 {
    let mut sorted = numbers.to_vec();
    sorted.sort_unstable();
    let mut by_age: Vec<&Person> = people.iter().collect();
    by_age.sort_by_key(|person| person.age);
    let mut by_name: Vec<&Person> = people.iter().collect();
    by_name.sort_by(|a, b| a.name.cmp(&b.name));
    let mut oldest: Vec<&Person> = people.iter().collect();
    oldest.sort_by(|a, b| (b.age, &b.name).cmp(&(a.age, &a.name)));
    sorted[1000] + by_age[10].name.len() as i32 + by_name[20].age + oldest[0].age
}

fn main() {
    let numbers: Vec<i32> = (0..100000).map(|i| i * 7919 % 1000003).collect();
    let people: Vec<Person> = (0..20000).map(|i| Person { name: format!("Person {}", i * 7919 % 100003), age: i * 31 % 97 }).collect();
    rounds::rounds(|_| round(&numbers, &people));
}
