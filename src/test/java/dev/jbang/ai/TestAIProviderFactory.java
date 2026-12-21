package dev.jbang.ai;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.contrib.java.lang.system.EnvironmentVariables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.sun.net.httpserver.HttpServer;

public class TestAIProviderFactory {

	private static final List<String> PROVIDER_KEYS = Arrays.asList("OPENAI_API_KEY", "OPENROUTER_API_KEY",
			"GEMINI_API_KEY", "OPENCODE_API_KEY", "AIMLAPI_API_KEY", "GITHUB_TOKEN", "SCROKROAD_API_KEY");

	/**
	 * Captures what the factory would hand to the OpenAI-compatible client.
	 */
	static class CapturingFactory extends AIProviderFactory {
		String provider;
		String key;
		String endpoint;
		String model;

		CapturingFactory(String defaultProvider) {
			super(defaultProvider, null, null, null);
		}

		@Override
		public AIProvider createProvider(String provider, String key, String endpoint, String model) {
			this.provider = provider;
			this.key = key;
			this.endpoint = endpoint;
			this.model = model;
			return super.createProvider(provider, key, endpoint, model);
		}
	}

	@Test
	void testAimlapiProviderIsRegistered() {
		CapturingFactory factory = new CapturingFactory("aimlapi");
		AIProvider provider = factory.createProvider();

		assertThat(provider, notNullValue());
		assertThat(provider.getName(), equalTo("aimlapi"));
		assertThat(provider.getModel(), equalTo("anthropic/claude-sonnet-4.6"));
		assertThat(factory.endpoint, equalTo("https://api.aimlapi.com/v1"));
	}

	@Test
	void testAimlapiProviderIsCaseInsensitive() {
		CapturingFactory factory = new CapturingFactory("AIMLAPI");
		assertThat(factory.createProvider(), notNullValue());
		assertThat(factory.endpoint, equalTo("https://api.aimlapi.com/v1"));
	}

	@Test
	void testAimlapiKeyOnlyGoesToExactHost() {
		CapturingFactory factory = new CapturingFactory("aimlapi");
		factory.createProvider();

		URI uri = URI.create(factory.endpoint);
		assertThat(uri.getScheme(), equalTo("https"));
		assertThat(uri.getHost(), equalTo("api.aimlapi.com"));
		assertThat(uri.getPort(), is(-1));
	}

	@Test
	void testScrokroadProviderIsRegistered() {
		CapturingFactory factory = new CapturingFactory("scrokroad");
		AIProvider provider = factory.createProvider();

		assertThat(provider, notNullValue());
		assertThat(provider.getName(), equalTo("scrokroad"));
		assertThat(provider.getModel(), equalTo("minimax-m3.1-flash"));
		assertThat(factory.endpoint, equalTo("https://api.scrokroad.com/v1"));
	}

	@Test
	void testScrokroadProviderIsCaseInsensitive() {
		CapturingFactory factory = new CapturingFactory("SCROKROAD");
		assertThat(factory.createProvider(), notNullValue());
		assertThat(factory.endpoint, equalTo("https://api.scrokroad.com/v1"));
	}

	@Test
	void testScrokroadDoesNotTakePrecedenceOverGithub() {
		assertThat(detectedProvider("GITHUB_TOKEN", "SCROKROAD_API_KEY"), equalTo("github"));
		assertThat(detectedProvider("SCROKROAD_API_KEY"), equalTo("scrokroad"));
	}

	/**
	 * Name of the provider auto-detected when only the given keys are set.
	 */
	private static String detectedProvider(String... keys) {
		EnvironmentVariables env = new EnvironmentVariables();
		Map<String, String> original = new HashMap<>();
		for (String key : PROVIDER_KEYS) {
			original.put(key, System.getenv(key));
			env.set(key, null);
		}
		try {
			for (String key : keys) {
				env.set(key, "test-secret");
			}
			return new AIProviderFactory().createProvider().getName();
		} finally {
			original.forEach(env::set);
		}
	}

	@Test
	void testBlankOptionsFallBackToProviderDefaults() {
		// AIOptions defaults to empty strings when JBANG_AI_* env vars are unset
		AIProvider provider = new AIProviderFactory("openai", "", "", "").createProvider();

		assertThat(provider.getName(), equalTo("openai"));
		assertThat(provider.getModel(), equalTo("gpt-5.1"));
	}

	@Test
	void testAuthorizationNotForwardedOnCrossHostRedirect() throws IOException {
		List<String> leaked = Collections.synchronizedList(new ArrayList<>());
		List<String> seen = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger reached = new AtomicInteger();

		// bound to whatever "localhost" resolves to (may be ::1), so the redirect
		// below can always reach it
		HttpServer other = HttpServer.create(new InetSocketAddress(InetAddress.getByName("localhost"), 0), 0);
		other.createContext("/", ex -> {
			reached.incrementAndGet();
			String auth = ex.getRequestHeaders().getFirst("Authorization");
			if (auth != null) {
				leaked.add(auth);
			}
			drain(ex.getRequestBody());
			byte[] body = "{\"choices\":[{\"message\":{\"content\":\"x\"}}]}".getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(200, body.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(body);
			}
		});
		other.start();

		// bound to the exact address used in the base URL below, so IPv6-preferred JVMs
		// (where the loopback address is ::1) still reach it
		HttpServer api = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
		api.createContext("/", ex -> {
			seen.add(ex.getRequestHeaders().getFirst("Authorization"));
			drain(ex.getRequestBody());
			// different host name than the one the request was sent to
			ex.getResponseHeaders()
				.add("Location", "http://localhost:" + other.getAddress().getPort() + "/v1/chat/completions");
			ex.sendResponseHeaders(302, -1);
			ex.close();
		});
		api.start();

		try {
			OpenAIProvider provider = new OpenAIProvider("aimlapi", "test-secret",
					"http://127.0.0.1:" + api.getAddress().getPort() + "/v1", "m");
			boolean refused = false;
			try {
				provider.generateCode("test", "java", "hello", "25");
			} catch (IllegalStateException e) {
				// only a redirect surfaced as a 3xx status counts as refused; any other
				// failure (including I/O errors reaching the target) fails the test
				if (e.getMessage() == null || !e.getMessage().contains("status: 302")) {
					throw e;
				}
				refused = true;
			}
			assertThat(seen, contains("Bearer test-secret"));
			// the redirect must have been either followed or refused
			assertThat("redirect target was neither reached nor refused", reached.get() > 0 || refused, is(true));
			assertThat(leaked, is(empty()));
		} finally {
			api.stop(0);
			other.stop(0);
		}
	}

	@Test
	// a blocked socket read ignores interrupts, so only a separate thread can fail
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void testUnresponsiveServerTimesOut() throws IOException {
		// the backlog completes the connection, but nothing ever answers
		try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			OpenAIProvider provider = new OpenAIProvider("test", "test-secret",
					"http://127.0.0.1:" + silent.getLocalPort() + "/v1", "m", 200);
			assertThrows(SocketTimeoutException.class,
					() -> provider.generateCode("test", "java", "hello", "25"));
		}
	}

	@Test
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void testTimeoutAfterResponseHeadersIsReported() throws Exception {
		// the server sends 200 and its headers, then never sends the body
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			Thread stalling = stallAfter(server, "HTTP/1.1 200 OK", "");
			OpenAIProvider provider = new OpenAIProvider("test", "test-secret",
					"http://127.0.0.1:" + server.getLocalPort() + "/v1", "m", 1000);
			SocketTimeoutException e = assertThrows(SocketTimeoutException.class,
					() -> provider.generateCode("test", "java", "hello", "25"));
			assertThat("timeout must come from the body read", readByScanner(e), is(true));
			stalling.interrupt();
		}
	}

	@Test
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void testTimeoutInErrorBodyKeepsStatus() throws Exception {
		// the server sends 401 and part of its error text, then stalls
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			Thread stalling = stallAfter(server, "HTTP/1.1 401 Unauthorized", "{\"error\":\"invalid key");
			OpenAIProvider provider = new OpenAIProvider("test", "test-secret",
					"http://127.0.0.1:" + server.getLocalPort() + "/v1", "m", 1000);
			IllegalStateException e = assertThrows(IllegalStateException.class,
					() -> provider.generateCode("test", "java", "hello", "25"));
			assertThat(e.getMessage(), containsString("status: 401"));
			assertThat(e.getMessage(), containsString("invalid key"));
			assertThat(e.getCause(), instanceOf(SocketTimeoutException.class));
			assertThat("timeout must come from the body read", readByScanner(e.getCause()), is(true));
			stalling.interrupt();
		}
	}

	/**
	 * Accepts one connection, answers with the status line, headers announcing a
	 * longer body and the given partial body, then sends nothing more.
	 */
	private static Thread stallAfter(ServerSocket server, String statusLine, String partialBody) {
		Thread stalling = new Thread(() -> {
			try (Socket client = server.accept()) {
				OutputStream out = client.getOutputStream();
				out.write((statusLine + "\r\nContent-Type: application/json\r\n"
						+ "Content-Length: 100\r\n\r\n" + partialBody)
					.getBytes(StandardCharsets.US_ASCII));
				out.flush();
				Thread.sleep(10_000);
			} catch (IOException | InterruptedException e) {
				// the test is over
			}
		});
		stalling.setDaemon(true);
		stalling.start();
		return stalling;
	}

	private static boolean readByScanner(Throwable t) {
		return Arrays.stream(t.getStackTrace())
			.anyMatch(f -> Scanner.class.getName().equals(f.getClassName()));
	}

	private static void drain(InputStream in) throws IOException {
		byte[] buf = new byte[4096];
		while (in.read(buf) != -1) {
			// discard
		}
	}
}
