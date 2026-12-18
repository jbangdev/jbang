package dev.jbang.resources.resolvers;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;

import dev.jbang.BaseTest;
import dev.jbang.net.TrustedSources;
import dev.jbang.resources.ResourceNotFoundException;
import dev.jbang.resources.ResourceRef;

@WireMockTest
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
	void testHttp403ErrorIncludedInNonVerboseMessage(WireMockRuntimeInfo wmri) {
		stubFor(get(urlEqualTo("/script.java"))
			.willReturn(aResponse()
				.withStatus(403)
				.withHeader("Content-Type", "text/plain")
				.withBody("Your token does not have the required scope.")));

		String url = wmri.getHttpBaseUrl() + "/script.java";
		RemoteResourceResolver resolver = new RemoteResourceResolver(true);
		ResourceRef ref = resolver.resolve(url, true);
		ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class, ref::getFile);
		assertThat(ex.getMessage(), containsString("Could not download"));
		assertThat(ex.getMessage(), containsString("HTTP 403"));
		assertThat(ex.getMessage(), containsString("Your token does not have the required scope."));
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
