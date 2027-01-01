// The API of the web benchmark, as 'run.py' describes it. Usage: Server PORT
// Only the JDK: its own HTTP server, a virtual thread for each request, and JSON by hand.

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public class Server {
    record User(int id, String name, String email, int age, boolean active) {
        void write(StringBuilder out) {
            out.append("{\"id\":").append(id).append(",\"name\":");
            text(out, name);
            out.append(",\"email\":");
            text(out, email);
            out.append(",\"age\":").append(age).append(",\"active\":").append(active).append('}');
        }
    }

    // POST writes to the 1000 ids after the first users in turn, so the store stays this small.
    static final int COUNT = 10000;
    static final int SLOTS = 1000;
    static final Map<Integer, User> users = new ConcurrentHashMap<>();
    static final AtomicLong posted = new AtomicLong();
    static final String PROBLEM = "application/problem+json";

    public static void main(String[] args) throws IOException {
        for (int id = 1; id <= COUNT; id++) {
            users.put(id, new User(id, "User " + id, "user" + id + "@example.com", 20 + id % 50, id % 3 == 0));
        }
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0])), 1024);
        server.createContext("/", Server::answer);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    static void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getRawPath();
            String method = exchange.getRequestMethod();
            InputStream in = exchange.getRequestBody();
            byte[] body = in.readAllBytes();
            if (method.equals("GET") && path.equals("/health")) {
                send(exchange, 200, "text/plain; charset=utf-8", "ok");
            } else if (method.equals("GET") && path.startsWith("/users/")) {
                String part = path.substring(7);
                Integer id = whole(part);
                User user = id == null ? null : users.get(id);
                if (id == null) {
                    send(exchange, 400, PROBLEM, "{\"title\":\"Bad Request\",\"status\":400,\"detail\":\"id: expected a whole number, found \\\""
                            + part + "\\\"\"}");
                } else if (user == null) {
                    missing(exchange);
                } else {
                    var out = new StringBuilder(128);
                    user.write(out);
                    send(exchange, 200, "application/json", out.toString());
                }
            } else if (method.equals("GET") && path.equals("/users")) {
                String query = exchange.getRequestURI().getRawQuery();
                int limit = query != null && query.startsWith("limit=") ? number(query.substring(6), 20) : 20;
                var out = new StringBuilder(2048).append('[');
                for (int id = 1; id <= Math.min(limit, 100); id++) {
                    if (id > 1) out.append(',');
                    users.get(id).write(out);
                }
                send(exchange, 200, "application/json", out.append(']').toString());
            } else if (method.equals("POST") && path.equals("/users")) {
                create(exchange, new String(body, StandardCharsets.UTF_8));
            } else {
                missing(exchange);
            }
        }
    }

    static void create(HttpExchange exchange, String body) throws IOException {
        if (!"application/json".equals(exchange.getRequestHeaders().getFirst("Content-Type"))) {
            send(exchange, 415, "text/plain; charset=utf-8", "not JSON");
            return;
        }
        Map<String, Object> fields = object(body);
        if (fields != null && fields.get("name") instanceof String name && fields.get("email") instanceof String email
                && fields.get("age") instanceof Integer age && fields.get("active") instanceof Boolean active) {
            int id = COUNT + 1 + (int) (posted.getAndIncrement() % SLOTS);
            var user = new User(id, name, email, age, active);
            users.put(id, user);
            var out = new StringBuilder(128);
            user.write(out);
            send(exchange, 201, "application/json", out.toString());
        } else {
            send(exchange, 400, "text/plain; charset=utf-8", "wrong fields");
        }
    }

    static void missing(HttpExchange exchange) throws IOException {
        send(exchange, 404, PROBLEM,
                "{\"title\":\"Not Found\",\"status\":404,\"detail\":\"there is nothing at this address\"}");
    }

    static void send(HttpExchange exchange, int status, String kind, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", kind);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    static Integer whole(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static int number(String text, int otherwise) {
        Integer value = whole(text);
        return value == null ? otherwise : value;
    }

    static void text(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < ' ') out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        out.append('"');
    }

    // A flat object of texts without escapes, whole numbers and booleans, which is all that is sent. Otherwise null.
    static Map<String, Object> object(String json) {
        String trimmed = json.strip();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null;
        var fields = new HashMap<String, Object>();
        int at = 1;
        int end = trimmed.length() - 1;
        while (at < end) {
            int open = trimmed.indexOf('"', at);
            int close = trimmed.indexOf('"', open + 1);
            int colon = trimmed.indexOf(':', close + 1);
            if (open < 0 || close < 0 || colon < 0) return null;
            String key = trimmed.substring(open + 1, close);
            int from = colon + 1;
            while (trimmed.charAt(from) == ' ') from++;
            int next;
            if (trimmed.charAt(from) == '"') {
                int last = trimmed.indexOf('"', from + 1);
                if (last < 0) return null;
                fields.put(key, trimmed.substring(from + 1, last));
                next = trimmed.indexOf(',', last + 1);
            } else {
                next = trimmed.indexOf(',', from);
                String value = trimmed.substring(from, next < 0 ? end : next).strip();
                if (value.equals("true") || value.equals("false")) fields.put(key, value.equals("true"));
                else fields.put(key, number(value, -1));
            }
            at = next < 0 ? end : next + 1;
        }
        return fields;
    }
}
