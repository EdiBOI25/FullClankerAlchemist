package fullclanker.mcp;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** alchemist-service over real HTTP: checks logins like the real one, unless a test sets another answer for a path. */
public class FakeAlchemist implements AutoCloseable {

	/** A request as it arrived; the login is the decoded {@code username:password}. */
	public record Request(String uri, String login) {
	}

	/** An answer without a content type or with an empty body leaves that part out. */
	public record Answer(int status, String contentType, String body) {

		public static Answer json(String body) {
			return new Answer(200, "application/json", body);
		}

		public static Answer problem(int status, String detail) {
			return new Answer(status, "application/problem+json", "{\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
		}

	}

	private record Received(String path, Headers headers) {
	}

	@FunctionalInterface
	private interface Handler {
		void handle(HttpExchange exchange) throws IOException;
	}

	private final Map<String, String> passwords = new ConcurrentHashMap<>();
	private final Map<String, String> items = new ConcurrentHashMap<>();
	private final Map<String, Handler> handlers = new ConcurrentHashMap<>();
	private final List<Request> requests = new CopyOnWriteArrayList<>();
	private final List<Received> received = new CopyOnWriteArrayList<>();
	private final CountDownLatch closed = new CountDownLatch(1);
	private final HttpServer server;

	public FakeAlchemist() {
		try {
			server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", this::handle);
		server.start();
	}

	public String url() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	/** Adds the player, or changes their password. */
	public void player(String username, String password) {
		passwords.put(username, password);
	}

	/** Sets the JSON that {@code GET /items} returns to the player, whatever the scope and tags; without it, an empty list. */
	public void items(String username, String json) {
		items.put(username, json);
	}

	/** Gives this answer to every request for the path, whoever is logged in. */
	public void answer(String path, Answer answer) {
		handlers.put(path, exchange -> send(exchange, answer));
	}

	/** Answers the path as usual, but only once this many requests for it are waiting at the same time. */
	public void answerTogether(String path, int waiting) {
		CyclicBarrier barrier = new CyclicBarrier(waiting);
		handlers.put(path, exchange -> {
			try {
				barrier.await(10, TimeUnit.SECONDS);
			} catch (Exception e) {
				throw new IOException(e);
			}
			send(exchange, defaultAnswer(exchange, login(exchange)));
		});
	}

	/** Never answers a request for the path. */
	public void hang(String path) {
		handlers.put(path, exchange -> {
			try {
				closed.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			exchange.close();
		});
	}

	/** Closes the connection of every request for the path without an answer. */
	public void hangUp(String path) {
		handlers.put(path, HttpExchange::close);
	}

	public List<Request> requests() {
		return requests;
	}

	/** The header's first value in each request for the path; null where it was missing. */
	public List<String> headers(String path, String name) {
		return received.stream()
				.filter(request -> request.path().equals(path))
				.map(request -> request.headers().getFirst(name))
				.toList();
	}

	/** Forgets the players, items, answers and requests so far. */
	public void reset() {
		passwords.clear();
		items.clear();
		handlers.clear();
		requests.clear();
		received.clear();
	}

	@Override
	public void close() {
		closed.countDown();
		server.stop(0);
	}

	private void handle(HttpExchange exchange) throws IOException {
		String login = login(exchange);
		requests.add(new Request(exchange.getRequestURI().toString(), login));
		received.add(new Received(exchange.getRequestURI().getPath(), exchange.getRequestHeaders()));
		handlers.getOrDefault(exchange.getRequestURI().getPath(), unset -> send(unset, defaultAnswer(unset, login))).handle(exchange);
	}

	private Answer defaultAnswer(HttpExchange exchange, String login) {
		String player = passwords.entrySet().stream()
				.filter(entry -> login != null && login.contains(":"))
				.filter(entry -> entry.getKey().equalsIgnoreCase(login.substring(0, login.indexOf(':'))))
				.filter(entry -> entry.getValue().equals(login.substring(login.indexOf(':') + 1)))
				.map(Map.Entry::getKey)
				.findFirst()
				.orElse(null);
		if (player == null) {
			return Answer.problem(401, "Invalid or missing credentials");
		}
		if (exchange.getRequestURI().getPath().equals("/auth/me")) {
			return Answer.json("{\"username\":\"" + player + "\",\"role\":\"USER\"}");
		}
		if (exchange.getRequestURI().getPath().equals("/items")) {
			return Answer.json(items.getOrDefault(player, "[]"));
		}
		return Answer.problem(404, "Not found");
	}

	private static String login(HttpExchange exchange) {
		String header = exchange.getRequestHeaders().getFirst("Authorization");
		if (header == null || !header.startsWith("Basic ")) {
			return null;
		}
		return new String(Base64.getDecoder().decode(header.substring("Basic ".length())), StandardCharsets.UTF_8);
	}

	private static void send(HttpExchange exchange, Answer answer) throws IOException {
		if (answer.contentType() != null) {
			exchange.getResponseHeaders().set("Content-Type", answer.contentType());
		}
		byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

}
