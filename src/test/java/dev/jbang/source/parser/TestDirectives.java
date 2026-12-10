package dev.jbang.source.parser;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;

import java.nio.file.Path;
import java.util.List;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.dependencies.MavenRepo;

public class TestDirectives {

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
	void testRepositoriesRelativePathWithBaseDir(@TempDir Path tempDir) {
		// //REPOS with a bare relative path resolves against the given base directory
		List<MavenRepo> repos = new Directives.Extended("//REPOS local=build/repo", null)
			.repositories(tempDir);
		assertThat(repos, hasSize(1));
		String url = repos.get(0).getUrl();
		assertThat(url, Matchers.startsWith("file:///"));
		assertThat(url, Matchers.endsWith("/build/repo"));
		assertThat(url, Matchers.containsString(
				tempDir.toString().replace("\\", "/")));
	}

	@Test
	void testRepositoriesRelativePathDotSlashWithBaseDir(@TempDir Path tempDir) {
		// //REPOS with ./relative path resolves against the given base directory
		List<MavenRepo> repos = new Directives.Extended("//REPOS local=./build/repo", null)
			.repositories(tempDir);
		assertThat(repos, hasSize(1));
		String url = repos.get(0).getUrl();
		assertThat(url, Matchers.startsWith("file:///"));
		assertThat(url, Matchers.endsWith("/build/repo"));
	}

	@Test
	void testRepositoriesAliasNotAffectedByBaseDir(@TempDir Path tempDir) {
		// known aliases should not be affected by baseDir
		List<MavenRepo> repos = new Directives.Extended("//REPOS central", null)
			.repositories(tempDir);
		assertThat(repos, hasSize(1));
		assertThat(repos, hasItem(new MavenRepo("central", "https://repo.maven.apache.org/maven2/")));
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
}
