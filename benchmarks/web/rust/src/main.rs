// The API of the web benchmark, as 'run.py' describes it. Usage: server PORT
// axum on tokio, with a thread for each core, and JSON from serde.

use std::collections::HashMap;
use std::sync::{Arc, RwLock};

use axum::extract::{Path, Query, State};
use axum::http::{StatusCode, header};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::serve::ListenerExt;
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use tokio::net::TcpListener;

#[derive(Serialize)]
struct User {
    id: i32,
    name: String,
    email: String,
    age: i32,
    active: bool,
}

#[derive(Deserialize)]
struct NewUser {
    name: String,
    email: String,
    age: i32,
    active: bool,
}

#[derive(Serialize)]
struct Problem {
    title: &'static str,
    status: u16,
    detail: String,
}

#[derive(Deserialize)]
struct Page {
    #[serde(default = "twenty")]
    limit: i32,
}

fn twenty() -> i32 {
    20
}

struct Store {
    users: HashMap<i32, User>,
    posted: i32,
}

type Shared = Arc<RwLock<Store>>;

// POST writes to the 1000 ids after the first users in turn, so the store stays this small.
const COUNT: i32 = 10000;
const SLOTS: i32 = 1000;

fn problem(status: StatusCode, title: &'static str, detail: String) -> Response {
    let body = Json(Problem { title, status: status.as_u16(), detail });
    (status, [(header::CONTENT_TYPE, "application/problem+json")], body).into_response()
}

async fn missing() -> Response {
    problem(StatusCode::NOT_FOUND, "Not Found", "there is nothing at this address".into())
}

async fn find(State(store): State<Shared>, Path(part): Path<String>) -> Response {
    let Ok(id) = part.parse::<i32>() else {
        return problem(StatusCode::BAD_REQUEST, "Bad Request", format!("id: expected a whole number, found \"{part}\""));
    };
    if let Some(user) = store.read().unwrap().users.get(&id) {
        return Json(user).into_response();
    }
    missing().await
}

async fn list(State(store): State<Shared>, Query(page): Query<Page>) -> Response {
    let store = store.read().unwrap();
    let users: Vec<&User> = (1..=page.limit.min(100)).map(|id| &store.users[&id]).collect();
    Json(users).into_response()
}

async fn create(State(store): State<Shared>, Json(new): Json<NewUser>) -> Response {
    let mut store = store.write().unwrap();
    let id = COUNT + 1 + store.posted;
    store.posted = (store.posted + 1) % SLOTS;
    let user = User { id, name: new.name, email: new.email, age: new.age, active: new.active };
    let answer = (StatusCode::CREATED, Json(&user)).into_response();
    store.users.insert(id, user);
    answer
}

#[tokio::main]
async fn main() {
    let port: u16 = std::env::args().nth(1).and_then(|port| port.parse().ok()).unwrap_or(8080);
    let users = (1..=COUNT)
        .map(|id| (id, User { id, name: format!("User {id}"), email: format!("user{id}@example.com"), age: 20 + id % 50, active: id % 3 == 0 }))
        .collect();
    let store = Arc::new(RwLock::new(Store { users, posted: 0 }));
    let app = Router::new()
        .route("/users", get(list).post(create))
        .route("/users/{id}", get(find))
        .route("/health", get(|| async { "ok" }))
        .fallback(missing)
        .with_state(store);
    let listener = TcpListener::bind(("127.0.0.1", port)).await.unwrap().tap_io(|stream| {
        // Only the delay of small answers depends on it.
        let _ = stream.set_nodelay(true);
    });
    axum::serve(listener, app).await.unwrap();
}
