// Filters, groups, sorts and joins a table of records.
mod rounds;

use std::collections::HashMap;

struct Sale {
    id: i32,
    shop: String,
    item: i32,
    price: f64,
    count: i32,
    day: i32,
}

struct Shop {
    name: String,
    area: i32,
}

struct Item {
    sold: i32,
    highest: f64,
}

fn sale(i: i32) -> Sale {
    Sale { id: i, shop: format!("shop {}", i % 101), item: i * 31 % 1009, price: (i * 7 % 1000) as f64 / 10.0, count: i % 9, day: i * 13 % 365 }
}

fn round(sales: &[Sale], shops: &[Shop]) -> i32 {
    let chosen = sales.iter().filter(|s| (10..=200).contains(&s.day)).filter(|s| s.price > 50.0).count();

    let mut items: HashMap<i32, Item> = HashMap::new();
    for s in sales {
        let item = items.entry(s.item).or_insert(Item { sold: 0, highest: f64::NEG_INFINITY });
        item.sold += s.count;
        item.highest = item.highest.max(s.price);
    }
    let often = items.values().filter(|item| item.sold > 700).count();

    let mut totals: HashMap<&str, f64> = HashMap::new();
    for s in sales {
        *totals.entry(&s.shop).or_insert(0.0) += s.price;
    }
    let best = totals.iter().max_by(|a, b| a.1.total_cmp(b.1)).unwrap().0;

    let mut sorted: Vec<&Sale> = sales.iter().collect();
    sorted.sort_by(|a, b| b.price.total_cmp(&a.price).then(a.id.cmp(&b.id)));
    let first: i32 = sorted.iter().take(10).map(|s| s.id).sum();

    let by_name: HashMap<&str, &Shop> = shops.iter().map(|shop| (shop.name.as_str(), shop)).collect();
    let large: Vec<(&Sale, &Shop)> =
        sales.iter().filter_map(|s| by_name.get(s.shop.as_str()).map(|&shop| (s, shop))).filter(|(_, shop)| shop.area > 50).collect();

    (chosen + often + best.len() + large.len()) as i32 + first
}

fn main() {
    let sales: Vec<Sale> = (0..200000).map(sale).collect();
    let shops: Vec<Shop> = (0..101).map(|i| Shop { name: format!("shop {i}"), area: i }).collect();
    rounds::rounds(|_| round(&sales, &shops));
}
