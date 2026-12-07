package dev.jbang.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.jar.JarOutputStream;

import org.eclipse.aether.graph.DependencyNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.dependencies.ArtifactResolver;
import dev.jbang.dependencies.MavenRepo;

public class TestInfoDependencies extends BaseTest {

	// --- ArtifactResolver.resolveTree() ---

	@Test
	void testResolveTreeReturnsSingleRootWithChildren(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		writePom(repo, "a", "1.0", dep("b", "1.0"));
		writePom(repo, "b", "1.0", "");

		DependencyNode root = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolveTree(Arrays.asList("example:a:1.0"));

		// aether root node has no artifact; its children are the requested deps
		assertThat(root.getArtifact()).isNull();
		assertThat(root.getChildren()).hasSize(1);
		DependencyNode aNode = root.getChildren().get(0);
		assertThat(aNode.getArtifact().getArtifactId()).isEqualTo("a");
		assertThat(aNode.getChildren()).hasSize(1);
		DependencyNode bNode = aNode.getChildren().get(0);
		assertThat(bNode.getArtifact().getArtifactId()).isEqualTo("b");
	}

	@Test
	void testResolveTreeWithTransitiveDeps(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		writePom(repo, "a", "2.0", dep("b", "1.0") + dep("c", "1.0"));
		writePom(repo, "b", "1.0", dep("c", "1.0"));
		writePom(repo, "c", "1.0", "");

		DependencyNode root = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolveTree(Arrays.asList("example:a:2.0"));

		DependencyNode aNode = root.getChildren().get(0);
		assertThat(aNode.getArtifact().getArtifactId()).isEqualTo("a");
		List<DependencyNode> aChildren = aNode.getChildren();
		assertThat(aChildren).isNotEmpty();
	}

	// --- CLI command output format ---

	@Test
	void testInfoDependenciesTreeOutput(@TempDir Path tmp) throws Exception {
		Path repo = tmp.resolve("repo");
		writePom(repo, "a", "1.0", dep("b", "1.0"));
		writePom(repo, "b", "1.0", "");

		Path script = tmp.resolve("test.java");
		Files.write(script, Arrays.asList(
				"//REPOS testrepo=" + repo.toUri(),
				"//DEPS example:a:1.0",
				"class test { public static void main(String[] a) {} }"));

		CaptureResult<Integer> result = checkedRun("info", "dependencies", script.toString());

		assertThat(result.result).isEqualTo(0);
		assertThat(result.out).contains("\\--- example:a:1.0");
		// b is the only child of a, so it uses \--- (last connector)
		assertThat(result.out).contains("\\--- example:b:1.0");
	}

	@Test
	void testInfoDependenciesListOutput(@TempDir Path tmp) throws Exception {
		Path repo = tmp.resolve("repo");
		writePom(repo, "a", "1.0", dep("b", "1.0"));
		writePom(repo, "b", "1.0", "");

		Path script = tmp.resolve("test.java");
		Files.write(script, Arrays.asList(
				"//REPOS testrepo=" + repo.toUri(),
				"//DEPS example:a:1.0",
				"class test { public static void main(String[] a) {} }"));

		CaptureResult<Integer> result = checkedRun("info", "dependencies", "--list", script.toString());

		assertThat(result.result).isEqualTo(0);
		assertThat(result.out).contains("example:a:1.0");
		assertThat(result.out).contains("example:b:1.0");
		// flat list: each GAV on its own line, no tree connectors
		assertThat(result.out).doesNotContain("+---");
		assertThat(result.out).doesNotContain("\\---");
	}

	@Test
	void testInfoDependenciesJsonOutput(@TempDir Path tmp) throws Exception {
		Path repo = tmp.resolve("repo");
		writePom(repo, "a", "1.0", dep("b", "1.0"));
		writePom(repo, "b", "1.0", "");

		Path script = tmp.resolve("test.java");
		Files.write(script, Arrays.asList(
				"//REPOS testrepo=" + repo.toUri(),
				"//DEPS example:a:1.0",
				"class test { public static void main(String[] a) {} }"));

		CaptureResult<Integer> result = checkedRun("info", "dependencies", "--json", script.toString());

		assertThat(result.result).isEqualTo(0);
		assertThat(result.out).contains("\"gav\"");
		assertThat(result.out).contains("example:a:1.0");
		assertThat(result.out).contains("example:b:1.0");
	}

	@Test
	void testInfoDependenciesNoDeps(@TempDir Path tmp) throws Exception {
		Path script = tmp.resolve("test.java");
		Files.write(script, Arrays.asList(
				"class test { public static void main(String[] a) {} }"));

		CaptureResult<Integer> result = checkedRun("info", "dependencies", script.toString());

		assertThat(result.result).isEqualTo(0);
		// empty output: no deps declared
		assertThat(result.out.trim()).isEmpty();
	}

	// --- helpers (same pattern as DependencyResolverTest) ---

	private static String dep(String artifactId, String version) {
		return "<dependency><groupId>example</groupId><artifactId>" + artifactId + "</artifactId><version>" + version
				+ "</version></dependency>";
	}

	private static void writePom(Path repo, String artifactId, String version, String deps) throws IOException {
		Path dir = Files.createDirectories(repo.resolve("example").resolve(artifactId).resolve(version));
		Files.write(dir.resolve(artifactId + "-" + version + ".pom"), Collections.singletonList(
				"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
						+ "<groupId>example</groupId><artifactId>" + artifactId + "</artifactId><version>" + version
						+ "</version><dependencies>" + deps + "</dependencies></project>"));
		try (JarOutputStream jar = new JarOutputStream(
				Files.newOutputStream(dir.resolve(artifactId + "-" + version + ".jar")))) {
			// empty jar
		}
	}
}
