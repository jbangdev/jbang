package dev.jbang.resources.resolvers;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.net.TrustedSources;

public class TestRemoteResourceResolver extends BaseTest {

	@TempDir
	Path tempDir;

	@Test
	void testTrustOnceOnlyTrustsTheUrl() throws IOException, URISyntaxException {
		Path storage = tempDir.resolve("trusted-sources.json");
		Files.write(storage, "[]".getBytes());
		TrustedSources ts = TrustedSources.load(storage);
		String scriptUrl = "https://example.com/scripts/hello.java";

		boolean trusted = RemoteResourceResolver.applyTrustChoice(ts, 1, scriptUrl, "https://example.com/scripts/",
				null);

		assertThat(trusted, equalTo(true));
		assertThat(ts.isURLTrusted(new URI(scriptUrl)), equalTo(true));
		assertThat("the suggested broader URL is not trusted by 'Trust once'",
				ts.isURLTrusted(new URI("https://example.com/scripts/other.java")), equalTo(false));
		assertThat("nothing is persisted", ts.getTrustedSources().length, equalTo(0));
	}

	@Test
	void testCancelDoesNotTrust() throws IOException {
		Path storage = tempDir.resolve("trusted-sources.json");
		Files.write(storage, "[]".getBytes());
		TrustedSources ts = TrustedSources.load(storage);

		assertThat(RemoteResourceResolver.applyTrustChoice(ts, 0, "https://example.com/a.java",
				"https://example.com/", null), equalTo(false));
		assertThat(RemoteResourceResolver.applyTrustChoice(ts, -1, "https://example.com/a.java",
				"https://example.com/", null), equalTo(false));
	}
}
