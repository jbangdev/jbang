package dev.jbang.source.parser;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.dependencies.MavenRepo;

public class TestDirectives extends BaseTest {

	@Test
	void testExtractDependencies() {
		Directives tr = new Directives.Extended(
				"//DEPS foo:bar, abc:DEF:123, https://github.com/jbangdev/jbang, something", null);

		List<String> deps = tr.binaryDependencies();
		assertThat(deps, hasSize(3));
		assertThat(deps, containsInAnyOrder("foo:bar", "abc:DEF:123", "https://github.com/jbangdev/jbang"));

		List<String> subs = tr.sourceDependencies();
		assertThat(subs, containsInAnyOrder("something"));
	}

	@Test
	void testExtractDependenciesSeparator() {
		Directives tr = new Directives.Extended(
				"//DEPS foo:bar, abc:DEF:123, \thttps://github.com/jbangdev/jbang \tsomething\t ", null);

		List<String> deps = tr.binaryDependencies();
		assertThat(deps, hasSize(3));
		assertThat(deps, containsInAnyOrder("foo:bar", "abc:DEF:123", "https://github.com/jbangdev/jbang"));

		List<String> subs = tr.sourceDependencies();
		assertThat(subs, containsInAnyOrder("something"));
	}

	@Test
	void testExtractDependenciesQuoted() {
		Directives tr = new Directives.Extended(
				"//DEPS abc:DEF:123, 'ch.qos.reload4j:reload4j:[1.2.18,1.2.19)', 'some thing'", null);

		List<String> deps = tr.binaryDependencies();
		assertThat(deps, hasSize(2));
		assertThat(deps, containsInAnyOrder("abc:DEF:123", "ch.qos.reload4j:reload4j:[1.2.18,1.2.19)"));

		List<String> subs = tr.sourceDependencies();
		assertThat(subs, containsInAnyOrder("some thing"));
	}

	@Test
	void textExtractRepositories() {
		List<MavenRepo> repos = new Directives.Extended("//REPOS jcenter=https://xyz.org", null).repositories();

		assertThat(repos, hasItem(new MavenRepo("jcenter", "https://xyz.org")));

		repos = new Directives.Extended("//REPOS jcenter=https://xyz.org localMaven xyz=file://~test",
				null)
			.repositories();

		assertThat(repos, hasItem(new MavenRepo("jcenter", "https://xyz.org")));
		assertThat(repos, hasItem(new MavenRepo("localmaven", "localMaven")));
		assertThat(repos, hasItem(new MavenRepo("xyz", "file://~test")));
	}

	@Test
	void testEnvKotlinVersionViaDirective() {
		// JBANG_APP_KOTLIN env var must be visible via collectDirectives for
		// KotlinSource
		environmentVariables.set("JBANG_APP_KOTLIN", "1.8.0");
		List<String> versions = new Directives.Extended("", null)
			.collectDirectives(Directives.Names.KOTLIN)
			.collect(Collectors.toList());
		assertThat(versions, hasSize(1));
		assertThat(versions, contains("1.8.0"));
	}

	@Test
	void testEnvGroovyVersionViaDirective() {
		// JBANG_APP_GROOVY env var must be visible via collectDirectives for
		// GroovySource
		environmentVariables.set("JBANG_APP_GROOVY", "4.0.0");
		List<String> versions = new Directives.Extended("", null)
			.collectDirectives(Directives.Names.GROOVY)
			.collect(Collectors.toList());
		assertThat(versions, hasSize(1));
		assertThat(versions, contains("4.0.0"));
	}

	@Test
	void testEnvGlobalDirectivesNotAppliedViaCollectDirective() {
		// Global directives must NOT be applied in collectDirective (handled once at
		// project level)
		environmentVariables.set("JBANG_APP_JAVA_OPTIONS", "-Xmx256m");
		environmentVariables.set("JBANG_APP_RUNTIME_OPTIONS", "-Dfoo=bar");
		environmentVariables.set("JBANG_APP_COMPILE_OPTIONS", "--verbose");
		environmentVariables.set("JBANG_APP_JAVAC_OPTIONS", "--release 11");
		environmentVariables.set("JBANG_APP_NATIVE_OPTIONS", "-O1");
		Directives d = new Directives.Extended("", null);
		assertThat(d.runtimeOptions().isEmpty(), is(true));
		assertThat(d.compileOptions().isEmpty(), is(true));
		assertThat(d.nativeOptions().isEmpty(), is(true));
	}

	@Test
	void textExtractRepositoriesGrape() {
		List<MavenRepo> deps = new Directives.Extended(
				"@GrabResolver(name=\"restlet.org\", root=\"http://maven.restlet.org\")", null)
			.repositories();

		assertThat(deps, hasItem(new MavenRepo("restlet.org", "http://maven.restlet.org")));

		deps = new Directives.Extended("@GrabResolver(\"http://maven.restlet.org\")", null)
			.repositories();

		assertThat(deps, hasItem(new MavenRepo("http://maven.restlet.org", "http://maven.restlet.org")));

	}

	@Test
	void testFilesValueWithEqualsSign() {
		Directives tr = new Directives.Extended("//FILES data.json=https://example.com/data.json?v=1&x=2", null);

		List<KeyValue> files = assertDoesNotThrow(tr::files);
		assertThat(files, hasSize(1));
		assertThat(files.get(0).getKey(), equalTo("data.json"));
		assertThat(files.get(0).getValue(), equalTo("https://example.com/data.json?v=1&x=2"));
	}

	@Test
	void testFilesUrlWithQueryKeepsAliasAsFileTarget() {
		String url = "http://127.0.0.1:38568/actual.json?v=1&x=2";
		List<String> refs = Directives.explodeFileRef(null, java.nio.file.Paths.get("."),
				new KeyValue("data.json", url));

		assertThat(refs, containsInAnyOrder("data.json=" + url));
	}

	@Test
	void testFilesUrlWithSlashInQueryKeepsAliasAsFileTarget() {
		String url = "https://example.com/actual.json?path=a/b&x=2";
		List<String> refs = Directives.explodeFileRef(null, java.nio.file.Paths.get("."),
				new KeyValue("data.json", url));

		assertThat(refs, containsInAnyOrder("data.json=" + url));
	}

	@Test
	void testFilesUrlWithQueryIsKeptForRemoteScript() {
		String url = "https://example.com/actual.json?v=1&x=2";
		List<String> refs = Directives.explodeFileRef("https://example.com/script.java",
				java.nio.file.Paths.get("."), new KeyValue("data.json", url));

		assertThat(refs, containsInAnyOrder("data.json=" + url));
	}

	@Test
	void testFilesBareUrlWithQueryHasNoAlias() {
		String url = "https://example.com/actual.json?path=a/b&x=2";
		List<KeyValue> files = new Directives.Extended("//FILES " + url, null).files();

		assertThat(files, hasSize(1));
		assertThat(files.get(0).getKey(), equalTo(url));
		assertThat(files.get(0).getValue(), nullValue());

		List<String> refs = Directives.explodeFileRef("https://example.com/script.java",
				java.nio.file.Paths.get("."), files.get(0));
		assertThat(refs, containsInAnyOrder(url));
	}
}
