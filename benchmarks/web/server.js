// The API of the web benchmark, as 'run.py' describes it. Usage: node server.js PORT
// Only the module 'http', in one process.

const http = require("http");

// POST writes to the 1000 ids after the first users in turn, so the store stays this small.
const COUNT = 10000;
const SLOTS = 1000;
const users = new Map();
let posted = 0;
for (let id = 1; id <= COUNT; id++) {
  users.set(id, { id, name: `User ${id}`, email: `user${id}@example.com`, age: 20 + (id % 50), active: id % 3 === 0 });
}

const PROBLEM = "application/problem+json";
const MISSING = '{"title":"Not Found","status":404,"detail":"there is nothing at this address"}';

function send(response, status, kind, text) {
  response.writeHead(status, { "Content-Type": kind, "Content-Length": Buffer.byteLength(text) });
  response.end(text);
}

function json(response, status, value) {
  send(response, status, "application/json", JSON.stringify(value));
}

function create(request, response, body) {
  if (request.headers["content-type"] !== "application/json") return send(response, 415, "text/plain; charset=utf-8", "not JSON");
  let given;
  try {
    given = JSON.parse(body);
  } catch {
    return send(response, 400, "text/plain; charset=utf-8", "wrong fields");
  }
  const { name, email, age, active } = given;
  if (typeof name !== "string" || typeof email !== "string" || !Number.isInteger(age) || typeof active !== "boolean") {
    return send(response, 400, "text/plain; charset=utf-8", "wrong fields");
  }
  const id = COUNT + 1 + posted;
  posted = (posted + 1) % SLOTS;
  const user = { id, name, email, age, active };
  users.set(id, user);
  json(response, 201, user);
}

function answer(request, response) {
  const { method, url } = request;
  const mark = url.indexOf("?");
  const path = mark < 0 ? url : url.slice(0, mark);
  if (method === "POST" && path === "/users") {
    const parts = [];
    request.on("data", (part) => parts.push(part));
    request.on("end", () => create(request, response, Buffer.concat(parts).toString()));
  } else if (method === "GET" && path === "/health") {
    send(response, 200, "text/plain; charset=utf-8", "ok");
  } else if (method === "GET" && path.startsWith("/users/")) {
    const part = path.slice(7);
    if (!/^-?\d+$/.test(part)) {
      const detail = `id: expected a whole number, found "${part}"`;
      return send(response, 400, PROBLEM, JSON.stringify({ title: "Bad Request", status: 400, detail }));
    }
    const user = users.get(Number(part));
    if (user === undefined) send(response, 404, PROBLEM, MISSING);
    else json(response, 200, user);
  } else if (method === "GET" && path === "/users") {
    const query = mark < 0 ? "" : url.slice(mark + 1);
    const limit = query.startsWith("limit=") ? parseInt(query.slice(6), 10) : 20;
    const list = [];
    for (let id = 1; id <= Math.min(limit, 100); id++) list.push(users.get(id));
    json(response, 200, list);
  } else {
    send(response, 404, PROBLEM, MISSING);
  }
}

http.createServer(answer).listen({ port: Number(process.argv[2]), host: "127.0.0.1", backlog: 1024 });
