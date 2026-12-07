package dev.jbang.util;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.hamcrest.io.FileMatchers.anExistingFile;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.matching.EqualToPattern;
import com.github.tomakehurst.wiremock.matching.MatchResult;
import com.github.tomakehurst.wiremock.matching.ValueMatcher;

import dev.jbang.BaseTest;
import dev.jbang.Configuration;

@WireMockTest
public class TestUtilDownloads extends BaseTest {

	@BeforeEach
	void resetConfig() {
		Configuration.instance(null);
	}

	@Test
	@Timeout(60)
	void testConcurrentDownloadsOfSameUrl(WireMockRuntimeInfo wmri) throws Exception {
		// Several jbang processes may fetch the same URL into the same cache at once,
		// e.g. the foojay JDK list (#2447). A slow response makes the downloads
		// overlap.
		String body = "{\"result\":[{\"java_version\":\"21.0.9\"},{\"java_version\":\"25.0.1\"}]}";
		stubFor(get(urlEqualTo("/jdks.json"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "application/json")
				.withBody(body)
				.withChunkedDribbleDelay(5, 1000)));

		String url = wmri.getHttpBaseUrl() + "/jdks.json";
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			// each file is read right after its own download returns, while the other
			// downloads may still be replacing the folder
			List<Future<String>> downloads = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				downloads.add(pool.submit(() -> Util.readString(NetUtil.downloadAndCacheFile(url))));
			}
			for (Future<String> download : downloads) {
				assertThat(download.get(), is(body));
			}
			// no temporary folders are left behind
			Path cacheDir = NetUtil.getUrlCacheDir(url).getParent();
			try (Stream<Path> entries = Files.list(cacheDir)) {
				assertThat(entries.map(e -> e.getFileName().toString())
					.filter(n -> n.contains(".tmp")
							|| n.contains(".old"))
					.count(), is(0L));
			}
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	void test1ReqSimple(WireMockRuntimeInfo wmri) throws IOException {
		stubFor(get(urlEqualTo("/test.txt"))
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));
	}

	@Test
	void test2ReqSimple(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		backdateCachedFile(file);
		FileTime backdatedLmt = Files.getLastModifiedTime(file);
		ZonedDateTime zlmt = ZonedDateTime.ofInstant(backdatedLmt.toInstant(), ZoneId.of("GMT"));
		String cachedLastModified = DateTimeFormatter.RFC_1123_DATE_TIME.format(zlmt);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.withHeader("If-Modified-Since", new EqualToPattern(
					cachedLastModified))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("test2")));

		Util.withCacheEvict("0", () -> {
			Path file2 = NetUtil.downloadAndCacheFile(url);
			assertThat(file2.toFile(), anExistingFile());
			assertThat(file2, equalTo(file));
			assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
			assertThat(Util.readString(file2), is("test2"));
			return 0;
		});
	}

	@Test
	void test2ReqSimpleFresh(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		backdateCachedFile(file);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("test2")));

		Util.freshly(() -> {
			Path file2 = NetUtil.downloadAndCacheFile(url);
			assertThat(file2.toFile(), anExistingFile());
			assertThat(file2, equalTo(file));
			assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
			assertThat(Util.readString(file2), is("test2"));
			return null;
		});
	}

	@Test
	void test2ReqWithLastModifiedSame(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		ZonedDateTime zlmt = ZonedDateTime.ofInstant(lmt.toInstant(), ZoneId.of("GMT"));
		String cachedLastModified = DateTimeFormatter.RFC_1123_DATE_TIME.format(zlmt);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.withHeader("If-Modified-Since", new EqualToPattern(
					cachedLastModified))
			.willReturn(aResponse()
				.withStatus(304)
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test2")));

		Path file2 = NetUtil.downloadAndCacheFile(url);
		assertThat(file2.toFile(), anExistingFile());
		assertThat(file2, equalTo(file));
		assertThat(Files.getLastModifiedTime(file2), greaterThanOrEqualTo(lmt));
		assertThat(Util.readString(file2), is("test"));
	}

	@Test
	void test2ReqWithLastModifiedUpdated(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		backdateCachedFile(file);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Sun, 02 Feb 3023 22:22:49 GMT")
				.withBody("test2")));

		Util.withCacheEvict("0", () -> {
			Path file2 = NetUtil.downloadAndCacheFile(url);
			assertThat(file2.toFile(), anExistingFile());
			assertThat(file2, equalTo(file));
			assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
			assertThat(Util.readString(file2), is("test2"));
			return 0;
		});
	}

	@Test
	void test2ReqWithLastModifiedUpdatedNeverEvict(WireMockRuntimeInfo wmri) throws IOException {
		Configuration.instance().put("cache-evict", "never");

		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Sun, 02 Feb 3023 22:22:49 GMT")
				.withBody("test2")));

		Path file2 = NetUtil.downloadAndCacheFile(url);
		assertThat(file2.toFile(), anExistingFile());
		assertThat(file2, equalTo(file));
		assertThat(Files.getLastModifiedTime(file2), equalTo(lmt));
		assertThat(Util.readString(file2), is("test"));
	}

	@Test
	void test2ReqWithLastModifiedUpdatedEvict1(WireMockRuntimeInfo wmri) throws IOException {
		Configuration.instance().put("cache-evict", "1");

		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		backdateCachedFile(file);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Sun, 02 Feb 3023 22:22:49 GMT")
				.withBody("test2")));

		Path file2 = NetUtil.downloadAndCacheFile(url);
		assertThat(file2.toFile(), anExistingFile());
		assertThat(file2, equalTo(file));
		assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
		assertThat(Util.readString(file2), is("test2"));
	}

	@Test
	void test2ReqWithLastModifiedUpdatedEvictPT1S(WireMockRuntimeInfo wmri) throws IOException {
		Configuration.instance().put("cache-evict", "pt1s");

		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Thu, 02 Feb 2023 22:22:49 GMT")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));

		backdateCachedFile(file);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("Last-Modified",
						"Sun, 02 Feb 3023 22:22:49 GMT")
				.withBody("test2")));

		Path file2 = NetUtil.downloadAndCacheFile(url);
		assertThat(file2.toFile(), anExistingFile());
		assertThat(file2, equalTo(file));
		assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
		assertThat(Util.readString(file2), is("test2"));
	}

	@Test
	void test2ReqWithETagSame(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("ETag", "tag1")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		ZonedDateTime zlmt = ZonedDateTime.ofInstant(lmt.toInstant(), ZoneId.of("GMT"));
		String cachedLastModified = DateTimeFormatter.RFC_1123_DATE_TIME.format(zlmt);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));
		Path etag = NetUtil.etagFile(file, NetUtil.getCacheMetaDir(file.getParent()));
		assertThat(etag.toFile(), anExistingFile());
		assertThat(Util.readString(etag), is("tag1"));

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.withHeader("If-None-Match", new EqualToPattern("tag1"))
			.withHeader("If-Modified-Since", new EqualToPattern(cachedLastModified))
			.willReturn(aResponse()
				.withStatus(304)
				.withHeader("Content-Type", "text/plain")
				.withHeader("ETag", "tag1")
				.withBody("test2")));

		Path file2 = NetUtil.downloadAndCacheFile(url);
		assertThat(file2.toFile(), anExistingFile());
		assertThat(file2, equalTo(file));
		assertThat(Files.getLastModifiedTime(file2), greaterThanOrEqualTo(lmt));
		assertThat(Util.readString(file2), is("test"));
		Path etag2 = NetUtil.etagFile(file, NetUtil.getCacheMetaDir(file2.getParent()));
		assertThat(etag2.toFile(), anExistingFile());
		assertThat(Util.readString(etag2), is("tag1"));
	}

	@Test
	void test2ReqWithETagUpdated(WireMockRuntimeInfo wmri) throws IOException {
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/test.txt"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("ETag", "tag1")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt";
		Path file = NetUtil.downloadAndCacheFile(url);
		FileTime lmt = Files.getLastModifiedTime(file);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));
		Path etag = NetUtil.etagFile(file, NetUtil.getCacheMetaDir(file.getParent()));
		assertThat(etag.toFile(), anExistingFile());
		assertThat(Util.readString(etag), is("tag1"));

		backdateCachedFile(file);

		editStub(get(urlEqualTo("/test.txt"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withHeader("ETag", "tag2")
				.withBody("test2")));

		Util.withCacheEvict("0", () -> {
			Path file2 = NetUtil.downloadAndCacheFile(url);
			assertThat(file2.toFile(), anExistingFile());
			assertThat(file2, equalTo(file));
			assertThat(Files.getLastModifiedTime(file2), not(equalTo(lmt)));
			assertThat(Util.readString(file2), is("test2"));
			Path etag2 = NetUtil.etagFile(file, NetUtil.getCacheMetaDir(file2.getParent()));
			assertThat(etag2.toFile(), anExistingFile());
			assertThat(Util.readString(etag2), is("tag2"));
			return 0;
		});
	}

	@Test
	void testReqUrlWithParams(WireMockRuntimeInfo wmri) throws IOException {
		stubFor(get(urlEqualTo("/test.txt?path=foo/bar"))
			.andMatching(withoutHeader("If-None-Match"))
			.andMatching(withoutHeader("If-Modified-Since"))
			.willReturn(aResponse()
				.withHeader("Content-Type",
						"text/plain")
				.withBody("test")));

		String url = wmri.getHttpBaseUrl() + "/test.txt?path=foo/bar";
		Path file = NetUtil.downloadAndCacheFile(url);
		assertThat(file.toFile(), anExistingFile());
		assertThat(Util.readString(file), is("test"));
	}

	@Test
	void testTruncatedDownloadIsNotCached(WireMockRuntimeInfo wmri) throws IOException {
		// Server announces more bytes than it sends, like a dropped connection
		UUID id = UUID.randomUUID();
		stubFor(get(urlEqualTo("/jdk.tar.gz"))
			.withId(id)
			.willReturn(aResponse()
				.withHeader("ETag", "tag1")
				.withHeader("Content-Length", "1000")
				.withBody("partial")));

		String url = wmri.getHttpBaseUrl() + "/jdk.tar.gz";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadAndCacheFile(url));
		assertThat(ex.getMessage(), containsString("received 7 of 1000 bytes"));

		// Neither the partial file nor its ETag may end up in the cache, otherwise
		// it would be reused (and kept by 304 responses)
		Path saveDir = NetUtil.getUrlCacheDir(url);
		assertThat(Files.exists(saveDir), is(false));
		assertThat(Files.exists(NetUtil.getCacheMetaDir(saveDir)), is(false));

		// The next attempt downloads unconditionally and succeeds
		editStub(get(urlEqualTo("/jdk.tar.gz"))
			.withId(id)
			.andMatching(withoutHeader("If-None-Match"))
			.willReturn(aResponse()
				.withHeader("ETag", "tag1")
				.withBody("complete")));
		Path file = NetUtil.downloadAndCacheFile(url);
		assertThat(Util.readString(file), is("complete"));
	}

	// One valid chunk, then the connection drops in the middle of the next one.
	// WireMock (Jetty) controls the chunk framing so it can't produce this; the
	// failure must happen after some bytes were written to be meaningful.
	private static final String TRUNCATED_CHUNKED_RESPONSE = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n"
			+ "ETag: \"tag1\"\r\nConnection: close\r\n\r\n" + "5\r\nhello\r\n" + "10\r\npart";

	@Test
	@Timeout(30)
	void testTruncatedChunkedDownloadIsNotCached() throws Exception {
		withRawResponse(TRUNCATED_CHUNKED_RESPONSE, url -> {
			assertThrows(IOException.class, () -> NetUtil.downloadAndCacheFile(url));
			assertNotCached(url);
		});
	}

	@Test
	@Timeout(30)
	void testTruncatedChunkedUncachedDownloadLeavesNoFile(@TempDir Path dir) throws Exception {
		withRawResponse(TRUNCATED_CHUNKED_RESPONSE, url -> {
			assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
			assertThat(Files.exists(dir.resolve("download.tar.gz")), is(false));
		});
	}

	@Test
	void testFailureBeforeWritingKeepsExistingFile(WireMockRuntimeInfo wmri, @TempDir Path dir)
			throws IOException {
		// The download fails before it opened the target, so an existing file must
		// not be deleted by the cleanup of partial downloads
		Path existing = dir.resolve("file.txt");
		Files.write(existing, "old".getBytes(StandardCharsets.UTF_8));
		assumeTrue(existing.toFile().setReadOnly() && !Files.isWritable(existing),
				"read-only files must not be writable (e.g. not running as root)");
		try {
			stubFor(get(urlEqualTo("/file.txt")).willReturn(aResponse().withBody("new")));

			String url = wmri.getHttpBaseUrl() + "/file.txt";
			assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
			assertThat(Files.exists(existing), is(true));
			assertThat(Util.readString(existing), is("old"));
		} finally {
			existing.toFile().setWritable(true);
		}
	}

	@Test
	@Timeout(30)
	void testContentLengthCheckedWithNonChunkedTransferEncoding() throws Exception {
		// The JDK only decodes "chunked"; for anything else the body is read by
		// Content-Length, so a short body must still be rejected
		withRawResponse("HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip\r\nContent-Length: 1000\r\n"
				+ "ETag: \"tag1\"\r\nConnection: close\r\n\r\n" + "partial", url -> {
					assertThrows(IOException.class, () -> NetUtil.downloadAndCacheFile(url));
					assertNotCached(url);
				});
	}

	private static void assertNotCached(String url) {
		Path saveDir = NetUtil.getUrlCacheDir(url);
		assertThat(Files.exists(saveDir), is(false));
		assertThat(Files.exists(NetUtil.getCacheMetaDir(saveDir)), is(false));
	}

	private interface UrlClient {
		void run(String url) throws Exception;
	}

	/**
	 * Serves a raw, hand-written HTTP response (for framing WireMock can't produce)
	 * to the given client. Afterwards it verifies the response was actually
	 * delivered, so a broken fixture can't make an expected client failure pass.
	 */
	private static void withRawResponse(String response, UrlClient client) throws Exception {
		try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
			CompletableFuture<Void> delivered = new CompletableFuture<>();
			// Serve every connection (HttpURLConnection may retry a GET), so a failing
			// fixture makes the client fail fast instead of hanging on a retry
			Thread t = new Thread(() -> {
				while (!server.isClosed()) {
					try (Socket s = server.accept()) {
						BufferedReader in = new BufferedReader(
								new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
						String line;
						while ((line = in.readLine()) != null && !line.isEmpty()) {
							// skip request headers
						}
						s.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
						s.getOutputStream().flush();
						delivered.complete(null);
					} catch (Throwable e) {
						if (!server.isClosed()) {
							delivered.completeExceptionally(e);
						}
					}
				}
			});
			t.setDaemon(true);
			t.start();

			client.run("http://localhost:" + server.getLocalPort() + "/download.tar.gz");
			delivered.get(10, TimeUnit.SECONDS);
		}
	}

	@Test
	void testTruncatedUncachedDownloadLeavesNoFile(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/file.zip"))
			.willReturn(aResponse()
				.withHeader("Content-Length", "1000")
				.withBody("partial")));

		String url = wmri.getHttpBaseUrl() + "/file.zip";
		assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(Files.exists(dir.resolve("file.zip")), is(false));
	}

	@Test
	void testHttp401IncludesBodySnippetInMessage(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/secret.txt"))
			.willReturn(aResponse()
				.withStatus(401)
				.withHeader("Content-Type", "text/plain")
				.withBody("Unauthorized: missing or invalid token")));

		String url = wmri.getHttpBaseUrl() + "/secret.txt";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(ex.getMessage(), containsString("401"));
		assertThat(ex.getMessage(), containsString("Unauthorized: missing or invalid token"));
	}

	@Test
	void testHttp403IncludesBodySnippetInMessage(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/forbidden.txt"))
			.willReturn(aResponse()
				.withStatus(403)
				.withHeader("Content-Type", "text/plain")
				.withBody("Access denied")));

		String url = wmri.getHttpBaseUrl() + "/forbidden.txt";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(ex.getMessage(), containsString("403"));
		assertThat(ex.getMessage(), containsString("Access denied"));
	}

	@Test
	void testHttp403WithJsonMessageField(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/api/resource"))
			.willReturn(aResponse()
				.withStatus(403)
				.withHeader("Content-Type", "application/json")
				.withBody("{\"message\":\"Must have push access to the repository\"}")));

		String url = wmri.getHttpBaseUrl() + "/api/resource";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(ex.getMessage(), containsString("403"));
		assertThat(ex.getMessage(), containsString("Must have push access to the repository"));
	}

	@Test
	void testHttp500IncludesBodySnippetInMessage(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/broken.txt"))
			.willReturn(aResponse()
				.withStatus(500)
				.withHeader("Content-Type", "text/plain")
				.withBody("Internal Server Error: something exploded")));

		String url = wmri.getHttpBaseUrl() + "/broken.txt";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(ex.getMessage(), containsString("500"));
		assertThat(ex.getMessage(), containsString("Internal Server Error: something exploded"));
	}

	@Test
	void testHttp404ThrowsFileNotFoundException(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		stubFor(get(urlEqualTo("/missing.txt"))
			.willReturn(aResponse()
				.withStatus(404)
				.withHeader("Content-Type", "text/plain")
				.withBody("Not found")));

		String url = wmri.getHttpBaseUrl() + "/missing.txt";
		assertThrows(FileNotFoundException.class, () -> NetUtil.downloadFile(url, dir));
	}

	@Test
	void testLongBodyIsTruncatedInMessage(WireMockRuntimeInfo wmri, @TempDir Path dir) {
		String longBody = "x".repeat(500) + "END";
		stubFor(get(urlEqualTo("/big-error.txt"))
			.willReturn(aResponse()
				.withStatus(400)
				.withBody(longBody)));

		String url = wmri.getHttpBaseUrl() + "/big-error.txt";
		IOException ex = assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
		assertThat(ex.getMessage(), containsString("400"));
		assertThat(ex.getMessage(), containsString("..."));
		assertThat(ex.getMessage().length() < longBody.length(), is(true));
	}

	@Test
	void testVerboseModeLogsResponseHeaders(WireMockRuntimeInfo wmri, @TempDir Path dir) throws Exception {
		stubFor(get(urlEqualTo("/auth-required.txt"))
			.willReturn(aResponse()
				.withStatus(401)
				.withHeader("WWW-Authenticate", "Bearer realm=\"api\"")
				.withHeader("Content-Type", "text/plain")
				.withBody("Unauthorized")));

		Util.setVerbose(true);
		String url = wmri.getHttpBaseUrl() + "/auth-required.txt";
		CaptureResult<Void> result = captureOutput(() -> {
			assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
			return null;
		});
		assertThat(result.err, containsString("Response headers"));
		assertThat(result.err, containsString("WWW-Authenticate"));
	}

	@Test
	void testSensitiveResponseHeadersRedactedInVerbose(WireMockRuntimeInfo wmri, @TempDir Path dir) throws Exception {
		stubFor(get(urlEqualTo("/auth-check.txt"))
			.willReturn(aResponse()
				.withStatus(401)
				.withHeader("Set-Cookie", "session=supersecret; Path=/")
				.withBody("Unauthorized")));

		Util.setVerbose(true);
		String url = wmri.getHttpBaseUrl() + "/auth-check.txt";
		CaptureResult<Void> result = captureOutput(() -> {
			assertThrows(IOException.class, () -> NetUtil.downloadFile(url, dir));
			return null;
		});
		assertThat(result.err, containsString("[REDACTED]"));
		assertThat(result.err, not(containsString("supersecret")));
	}

	/**
	 * Backdates a file's last-modified time by 2 seconds so cache-evict checks see
	 * it as stale, without needing Thread.sleep(1100).
	 */
	private static void backdateCachedFile(Path file) throws IOException {
		Instant past = Instant.now().minusSeconds(2);
		Files.setLastModifiedTime(file, FileTime.from(past));
	}

	private static ValueMatcher<Request> withoutHeader(String hdr) {
		return req -> MatchResult.of(!req.containsHeader(hdr));
	}

}
