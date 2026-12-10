package dev.jbang.util;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;

public class TestGitHubSourceExpander extends BaseTest {

	private static final String TREE_RESPONSE = "{"
			+ "\"sha\":\"abc\","
			+ "\"url\":\"https://api.github.com/repos/owner/repo/git/trees/main\","
			+ "\"tree\":["
			+ "{\"path\":\"madrlint.java\",\"type\":\"blob\",\"sha\":\"1\"},"
			+ "{\"path\":\"app/src/main/java/com/example/Foo.java\",\"type\":\"blob\",\"sha\":\"2\"},"
			+ "{\"path\":\"app/src/main/java/com/example/Bar.java\",\"type\":\"blob\",\"sha\":\"3\"},"
			+ "{\"path\":\"app/src/main/java/com/example/sub/Baz.java\",\"type\":\"blob\",\"sha\":\"4\"},"
			+ "{\"path\":\"app/src/test/java/com/example/FooTest.java\",\"type\":\"blob\",\"sha\":\"5\"},"
			+ "{\"path\":\"app/src/main/java\",\"type\":\"tree\",\"sha\":\"6\"},"
			+ "{\"path\":\"README.md\",\"type\":\"blob\",\"sha\":\"7\"}"
			+ "],"
			+ "\"truncated\":false"
			+ "}";

	@Test
	void testParseRawGitHubUrl() {
		GitHubSourceExpander.GitHubRef ref = GitHubSourceExpander
			.parseGitHubRef("https://raw.githubusercontent.com/owner/repo/main/script.java");
		assertNotNull(ref);
		assertEquals("owner", ref.owner);
		assertEquals("repo", ref.repo);
		assertEquals("main", ref.branch);
		assertEquals("", ref.scriptDirPath);
	}

	@Test
	void testParseRawGitHubUrlInSubdir() {
		GitHubSourceExpander.GitHubRef ref = GitHubSourceExpander
			.parseGitHubRef("https://raw.githubusercontent.com/owner/repo/main/subdir/script.java");
		assertNotNull(ref);
		assertEquals("owner", ref.owner);
		assertEquals("repo", ref.repo);
		assertEquals("main", ref.branch);
		assertEquals("subdir", ref.scriptDirPath);
	}

	@Test
	void testParseBlobGitHubUrl() {
		GitHubSourceExpander.GitHubRef ref = GitHubSourceExpander
			.parseGitHubRef("https://github.com/owner/repo/blob/main/script.java");
		assertNotNull(ref);
		assertEquals("owner", ref.owner);
		assertEquals("repo", ref.repo);
		assertEquals("main", ref.branch);
		assertEquals("", ref.scriptDirPath);
	}

	@Test
	void testParseNonGitHubUrl() {
		assertNull(GitHubSourceExpander.parseGitHubRef("https://example.com/script.java"));
		assertNull(GitHubSourceExpander.parseGitHubRef("https://gitlab.com/owner/repo/raw/main/script.java"));
	}

	@Test
	void testBuildEffectivePatternRootScript() {
		assertEquals("app/src/main/java/**/*.java",
				GitHubSourceExpander.buildEffectivePattern("", "app/src/main/java/**/*.java"));
	}

	@Test
	void testBuildEffectivePatternSubdirScript() {
		assertEquals("subdir/lib/**/*.java",
				GitHubSourceExpander.buildEffectivePattern("subdir", "lib/**/*.java"));
	}

	@Test
	void testBuildEffectivePatternDotDot() {
		assertEquals("app/src/**/*.java",
				GitHubSourceExpander.buildEffectivePattern("subdir", "../app/src/**/*.java"));
	}

	@Test
	void testBuildEffectivePatternBareGlob() {
		assertEquals("**/*.java",
				GitHubSourceExpander.buildEffectivePattern("", "**/*.java"));
	}

	@Test
	void testBuildEffectivePatternBareGlobWithScriptDir() {
		assertEquals("subdir/**/*.java",
				GitHubSourceExpander.buildEffectivePattern("subdir", "**/*.java"));
	}

	@Test
	void testExpandWildcardViaGitHubApi() {
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse()
				.withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(TREE_RESPONSE)));

		List<String> result = GitHubSourceExpander.expand(
				"https://raw.githubusercontent.com/owner/repo/main/madrlint.java",
				"app/src/main/java/**/*.java");

		assertThat(result, containsInAnyOrder(
				"https://raw.githubusercontent.com/owner/repo/main/app/src/main/java/com/example/Foo.java",
				"https://raw.githubusercontent.com/owner/repo/main/app/src/main/java/com/example/Bar.java",
				"https://raw.githubusercontent.com/owner/repo/main/app/src/main/java/com/example/sub/Baz.java"));

		assertThat(result, not(hasItem(containsString("test"))));
		assertThat(result, not(hasItem(containsString("README"))));
	}

	@Test
	void testExpandDoubleStarGlob() {
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse()
				.withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(TREE_RESPONSE)));

		List<String> result = GitHubSourceExpander.expand(
				"https://raw.githubusercontent.com/owner/repo/main/madrlint.java",
				"**.java");

		assertThat(result, hasItem(containsString("madrlint.java")));
		assertThat(result, hasItem(containsString("Foo.java")));
		assertThat(result, not(hasItem(containsString("README"))));
	}

	@Test
	void testExpandUsesExplodeIntegration() {
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse()
				.withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(TREE_RESPONSE)));

		List<String> result = Util.explode(
				"https://raw.githubusercontent.com/owner/repo/main/madrlint.java",
				null,
				"app/src/main/java/**/*.java");

		assertThat(result, hasSize(3));
		assertThat(result, hasItem(containsString("Foo.java")));
	}

	@Test
	void testExpandNonGitHubUrlWarnsAndReturnsEmpty() {
		List<String> result = GitHubSourceExpander.expand(
				"https://example.com/script.java",
				"src/**/*.java");

		assertThat(result, empty());
	}

	@Test
	void testExpandApiError() {
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse().withStatus(404)));

		List<String> result = GitHubSourceExpander.expand(
				"https://raw.githubusercontent.com/owner/repo/main/madrlint.java",
				"src/**/*.java");

		assertThat(result, empty());
	}

	@Test
	void testExpandTruncatedTreeWarns() {
		String truncatedResponse = "{\"sha\":\"abc\",\"tree\":[{\"path\":\"Foo.java\",\"type\":\"blob\",\"sha\":\"1\"}],\"truncated\":true}";
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse()
				.withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(truncatedResponse)));

		ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
		PrintStream originalErr = System.err;
		System.setErr(new PrintStream(errBuf));
		try {
			List<String> result = GitHubSourceExpander.expand(
					"https://raw.githubusercontent.com/owner/repo/main/script.java",
					"**.java");
			assertThat(result, hasSize(1));
			assertThat(errBuf.toString(), containsString("too large"));
		} finally {
			System.setErr(originalErr);
		}
	}

	@Test
	void testExpandBlobUrl() {
		globalwms.stubFor(get(urlPathEqualTo("/repos/owner/repo/git/trees/main"))
			.withQueryParam("recursive", equalTo("1"))
			.willReturn(aResponse()
				.withStatus(200)
				.withHeader("Content-Type", "application/json")
				.withBody(TREE_RESPONSE)));

		List<String> result = GitHubSourceExpander.expand(
				"https://github.com/owner/repo/blob/main/madrlint.java",
				"app/src/main/java/**/*.java");

		assertThat(result, hasSize(3));
	}
}
