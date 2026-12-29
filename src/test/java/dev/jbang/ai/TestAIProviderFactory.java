package dev.jbang.ai;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

public class TestAIProviderFactory {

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
	void testTrustedRouterProviderIsRegistered() {
		CapturingFactory factory = new CapturingFactory("trustedrouter");
		AIProvider provider = factory.createProvider();

		assertThat(provider, notNullValue());
		assertThat(provider.getName(), equalTo("trustedrouter"));
		assertThat(provider.getModel(), equalTo("deepseek/deepseek-v4-flash"));
		assertThat(factory.endpoint, equalTo("https://api.trustedrouter.com/v1"));
	}

	@Test
	void testTitleHeaderOnlySentToTrustedRouter() throws IOException {
		List<String> titles = Collections.synchronizedList(new ArrayList<>());
		HttpServer api = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
		api.createContext("/", ex -> {
			titles.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Title")));
			drain(ex.getRequestBody());
			byte[] body = "{\"choices\":[{\"message\":{\"content\":\"x\"}}]}".getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(200, body.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(body);
			}
		});
		api.start();

		try {
			String endpoint = "http://127.0.0.1:" + api.getAddress().getPort() + "/v1";
			new OpenAIProvider("trustedrouter", "k", endpoint, "m").generateCode("test", "java", "hello", "25");
			// The factory accepts any case of a provider's name and passes it on as typed
			new OpenAIProvider("TrustedRouter", "k", endpoint, "m").generateCode("test", "java", "hello", "25");
			new OpenAIProvider("openrouter", "k", endpoint, "m").generateCode("test", "java", "hello", "25");
			assertThat(titles, contains("JBang", "JBang", "null"));
		} finally {
			api.stop(0);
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

	private static void drain(InputStream in) throws IOException {
		byte[] buf = new byte[4096];
		while (in.read(buf) != -1) {
			// discard
		}
	}
}
