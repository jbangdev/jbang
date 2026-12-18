package dev.jbang.resources.resolvers;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.net.TrustedSources;
import dev.jbang.util.Util;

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

	/**
	 * When stdin is not a terminal (piped installer scenario, issue #608), and no
	 * controlling terminal is available, askInput returns -1 and the error message
	 * tells the user to use 'jbang trust add' as a workaround.
	 */
	@Test
	void askInputGivesClearMessageWhenPipedAndNoTty() throws Exception {
		// Skip when /dev/tty is available: the TTY fallback works and the timed-out
		// path (default=0 / cancel) is tested instead of the no-tty error message.
		assumeTrue(Util.isWindows() || !Files.isReadable(Paths.get("/dev/tty")),
				"/dev/tty is available; TTY fallback path covers this scenario");
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "true");
		environmentVariables.set(Util.JBANG_NO_GUI, "true");
		Util.setAskInputTimeout(1);
		var result = captureOutput(() -> Util.askInput("pick one", 1, 0, "Option A"));
		assertThat(result.result, equalTo(-1));
		assertThat(result.err, containsString("stdin is not a terminal"));
		assertThat(result.err, containsString("trust command"));
	}
}
