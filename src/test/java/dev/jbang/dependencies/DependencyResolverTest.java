package dev.jbang.dependencies;

import static dev.jbang.dependencies.DependencyUtil.toMavenRepo;
import static dev.jbang.util.JavaUtil.defaultJdkManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.devkitman.Jdk;
import dev.jbang.util.PropertiesValueResolver;
import dev.jbang.util.Util;

class DependencyResolverTest extends BaseTest {

	@Test
	void testFormatVersion() {
		assertEquals("[1.0,)", DependencyUtil.formatVersion("1.0+"));
	}

	@Test
	void testToGradleGav() {
		assertEquals("g:a:latest.release", DependencyUtil.toGradleGav("g:a:RELEASE"));
		assertEquals("g:a:latest.integration", DependencyUtil.toGradleGav("g:a:LATEST"));
		assertEquals("g:a:latest.release:linux@zip", DependencyUtil.toGradleGav("g:a:RELEASE:linux@zip"));
		assertEquals("g:a:latest.integration:linux@zip", DependencyUtil.toGradleGav("g:a:LATEST:linux@zip"));
		assertEquals("g:a:latest.release@pom", DependencyUtil.toGradleGav("g:a:RELEASE@pom"));
		assertEquals("g:a:latest.integration@pom", DependencyUtil.toGradleGav("g:a:LATEST@pom"));
		// anything else is left alone, including versions that only contain RELEASE
		assertEquals("g:a:1.0", DependencyUtil.toGradleGav("g:a:1.0"));
		assertEquals("g:a:1.0+", DependencyUtil.toGradleGav("g:a:1.0+"));
		assertEquals("g:a:5.3.0.RELEASE", DependencyUtil.toGradleGav("g:a:5.3.0.RELEASE"));
		assertEquals("g:a:1.0.RELEASE@pom", DependencyUtil.toGradleGav("g:a:1.0.RELEASE@pom"));
		assertEquals("g:a:1.0:RELEASE", DependencyUtil.toGradleGav("g:a:1.0:RELEASE"));
		assertEquals("g:a", DependencyUtil.toGradleGav("g:a"));
	}

	@BeforeEach
	void clearCache() {
		Util.deletePath(Settings.getCacheDir(), true);
	}

	@Test
	void testdepIdToArtifact() {
		MavenCoordinate artifact = MavenCoordinate.fromString("com.offbytwo:docopt:0.6.0.20150202:redhat@doc");
		assertEquals("com.offbytwo", artifact.getGroupId());
		assertEquals("docopt", artifact.getArtifactId());
		assertEquals("0.6.0.20150202", artifact.getVersion());
		assertEquals("redhat", artifact.getClassifier());
		assertEquals("doc", artifact.getType());

		artifact = MavenCoordinate.fromString("com.offbytwo:docopt:0.6.0.20150202");
		assertEquals("com.offbytwo", artifact.getGroupId());
		assertEquals("docopt", artifact.getArtifactId());
		assertEquals("0.6.0.20150202", artifact.getVersion());
		assertNull(artifact.getClassifier());
		assertEquals("jar", artifact.getType());

		artifact = MavenCoordinate.fromString("com.offbytwo:docopt:0.6+");
		assertEquals("com.offbytwo", artifact.getGroupId());
		assertEquals("docopt", artifact.getArtifactId());
		assertEquals("[0.6,)", artifact.getVersion());
		assertNull(artifact.getClassifier());
		assertEquals("jar", artifact.getType());

		assertThrows(IllegalStateException.class, () -> MavenCoordinate.fromString("bla?f"));
	}

	@Test
	void testdecodeEnv() {
		assertThrows(IllegalStateException.class, () -> DependencyUtil.decodeEnv("{{wonka}}"));
		assertEquals("wonka", DependencyUtil.decodeEnv("wonka"));

		environmentVariables.set("test.value", "wonka");

		assertEquals("wonka", DependencyUtil.decodeEnv("{{test.value}}"));
	}

	@Test
	void testdepIdWithPlaceHoldersToArtifact() {
		Detector detector = new Detector();
		Properties p = new Properties();
		detector.detect(p, Collections.emptyList());

		String gav = PropertiesValueResolver.replaceProperties(
				"com.example:my-native-library:1.0.0:${os.detected.jfxname}", p);

		MavenCoordinate artifact = MavenCoordinate.fromString(gav);
		assertEquals("com.example", artifact.getGroupId());
		assertEquals("my-native-library", artifact.getArtifactId());
		assertEquals("1.0.0", artifact.getVersion());
		assertEquals(p.getProperty("os.detected.jfxname"), artifact.getClassifier());
		assertEquals("jar", artifact.getType());
	}

	@Test
	void testResolveJavaFXWithAether() {
		Detector detector = new Detector();
		Properties p = new Properties();
		detector.detect(p, Collections.emptyList());

		List<String> deps = Collections.singletonList(
				PropertiesValueResolver.replaceProperties("org.openjfx:javafx-base:18.0.2:${os.detected.jfxname}", p));
		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create().build().resolve(deps);
		assertEquals(1, artifacts.size());
	}

	@Test
	void testResolveDependenciesWithAether() {
		List<String> deps = Arrays.asList("com.offbytwo:docopt:0.6.0.20150202", "log4j:log4j:1.2+");
		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create().build().resolve(deps);
		assertEquals(2, artifacts.size());
	}

	/**
	 * A custom local repository folder must receive the resolved artifacts. The
	 * folder is empty for every run, so the artifacts come from a file repository
	 * of the test and not from Maven Central (which rate limits CI with HTTP 429).
	 */
	@Test
	void testResolveDependenciesAltRepo(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		writePom(repo, "alt-a", "1.0", "");
		writePom(repo, "alt-b", "1.2", "");
		writePom(repo, "alt-b", "1.3", "");
		Files.write(repo.resolve("example/alt-b/maven-metadata.xml"), Collections.singletonList(
				"<metadata><groupId>example</groupId><artifactId>alt-b</artifactId><versioning><versions>"
						+ "<version>1.2</version><version>1.3</version></versions></versioning></metadata>"));
		Path altrepo = tmp.resolve("altrepo");

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder
			.create()
			.localFolder(altrepo)
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:alt-a:1.0", "example:alt-b:1.2+"));

		assertThat(artifacts.stream().map(a -> a.getCoordinate().toCanonicalForm()).collect(Collectors.toList()),
				containsInAnyOrder("example:alt-a:jar:1.0", "example:alt-b:jar:1.3"));
		for (ArtifactInfo artifact : artifacts) {
			assertTrue(artifact.getFile().startsWith(altrepo),
					artifact.getFile() + " is not in the custom local repository " + altrepo);
			assertTrue(Files.isRegularFile(artifact.getFile()), artifact.getFile() + " does not exist");
		}
	}

	/**
	 * apache/maven-resolver#2325: b declares a hard range c:[1.0,2.0) inside the a
	 * <-> b cycle while c:2.0 is nearer to the root. The classic conflict resolver
	 * ignores the range and picks c:2.0, the path conflict resolver we use honors
	 * it.
	 */
	@Test
	void testHardVersionRangeInsideCycleIsHonored(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		writePom(repo, "p", "1.0", dep("a", "1.0"));
		writePom(repo, "a", "1.0", dep("b", "1.0"));
		writePom(repo, "b", "1.0", dep("a", "1.0") + dep("c", "[1.0,2.0)"));
		writePom(repo, "c", "1.0", "");
		writePom(repo, "c", "2.0", "");
		Files.write(repo.resolve("example/c/maven-metadata.xml"), Collections.singletonList(
				"<metadata><groupId>example</groupId><artifactId>c</artifactId><versioning><versions>"
						+ "<version>1.0</version><version>2.0</version></versions></versioning></metadata>"));

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder
			.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:p:1.0", "example:c:2.0"));

		assertThat(artifacts.stream().map(a -> a.getCoordinate().toCanonicalForm()).collect(Collectors.toList()),
				hasItem("example:c:jar:1.0"));
	}

	/**
	 * Reproduces #1938: a dependency whose POM has <packaging>pom</packaging> (no
	 * jar artifact) must contribute its transitive dependencies to the classpath —
	 * not itself (which is only a POM).
	 */
	@Test
	void testPomPackagedDependencyContributesTransitivesToClasspath(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		// aggregator: packaging=pom, no jar, depends on lib
		writePomOnly(repo, "aggregator", "1.0", dep("lib", "1.0"));
		// lib: regular jar
		writePom(repo, "lib", "1.0", "");

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:aggregator:1.0"));

		List<String> artifactIds = artifacts.stream()
			.map(a -> a.getCoordinate().getArtifactId())
			.collect(Collectors.toList());
		// aggregator itself has no jar; only lib should be on classpath
		assertThat(artifactIds, hasItem("lib"));
		assertThat(artifactIds, not(hasItem("aggregator")));
	}

	/**
	 * A pure BOM declares no dependencies. With @pom it gives only the managed
	 * versions, as before (#1683).
	 */
	@Test
	void testPomOfPureBomAddsOnlyManagedVersions(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		// bom: packaging=pom, has dependencyManagement but no deps
		writePomWithBom(repo, "bom", "1.0", dep("lib", "2.0"));
		// lib jars for two versions
		writePom(repo, "lib", "1.0", "");
		writePom(repo, "lib", "2.0", "");

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:bom:1.0@pom", "example:lib"));

		List<String> artifactIds = artifacts.stream()
			.map(a -> a.getCoordinate().getArtifactId())
			.collect(Collectors.toList());
		// bom itself must NOT be on classpath; only lib (at version 2.0 from BOM)
		assertThat(artifactIds, not(hasItem("bom")));
		assertThat(artifactIds, hasItem("lib"));
		String libVersion = artifacts.stream()
			.filter(a -> "lib".equals(a.getCoordinate().getArtifactId()))
			.map(a -> a.getCoordinate().getVersion())
			.findFirst()
			.orElse(null);
		assertThat(libVersion, equalTo("2.0"));
	}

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

	/**
	 * #1683: @pom is a dependency of type pom, as in Maven. The dependencies that
	 * the POM declares go on the classpath. The POM file itself does not.
	 */
	@Test
	void testPomDependencyAddsDependenciesOfPom(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		writePomOnly(repo, "aggregator", "1.0", dep("lib", "1.0"));
		writePom(repo, "lib", "1.0", "");

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:aggregator:1.0@pom"));

		List<String> artifactIds = artifacts.stream()
			.map(a -> a.getCoordinate().getArtifactId())
			.collect(Collectors.toList());
		assertThat(artifactIds, hasItem("lib"));
		assertThat(artifactIds, not(hasItem("aggregator")));
		for (ArtifactInfo a : artifacts) {
			assertThat(a.getFile().toString(), not(endsWith(".pom")));
		}
	}

	/**
	 * A POM can have managed versions and dependencies. @pom uses both.
	 */
	@Test
	void testPomDependencyWithManagedVersionsAndDependencies(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		Path dir = Files.createDirectories(repo.resolve("example").resolve("both").resolve("1.0"));
		Files.write(dir.resolve("both-1.0.pom"), Collections.singletonList(
				"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
						+ "<packaging>pom</packaging>"
						+ "<groupId>example</groupId><artifactId>both</artifactId><version>1.0</version>"
						+ "<dependencyManagement><dependencies>" + dep("managed", "2.0")
						+ "</dependencies></dependencyManagement>"
						+ "<dependencies>" + dep("lib", "1.0") + "</dependencies></project>"));
		writePom(repo, "lib", "1.0", "");
		writePom(repo, "managed", "2.0", "");

		List<ArtifactInfo> artifacts = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build()
			.resolve(Arrays.asList("example:both:1.0@pom", "example:managed"));

		List<String> coords = artifacts.stream()
			.map(a -> a.getCoordinate().getArtifactId() + ":" + a.getCoordinate().getVersion())
			.collect(Collectors.toList());
		assertThat(coords, hasItem("lib:1.0"));
		assertThat(coords, hasItem("managed:2.0"));
		assertThat(coords, not(hasItem("both:1.0")));
	}

	/**
	 * The fallback to type pom is only for an artifact with packaging pom. A
	 * missing jar of a normal artifact is still an error.
	 */
	@Test
	void testMissingJarOfJarPackagedDependencyStillFails(@TempDir Path tmp) throws IOException {
		Path repo = tmp.resolve("repo");
		Path dir = Files.createDirectories(repo.resolve("example").resolve("nojar").resolve("1.0"));
		Files.write(dir.resolve("nojar-1.0.pom"), Collections.singletonList(
				"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
						+ "<groupId>example</groupId><artifactId>nojar</artifactId><version>1.0</version>"
						+ "<dependencies>" + dep("lib", "1.0") + "</dependencies></project>"));
		writePom(repo, "lib", "1.0", "");

		ArtifactResolver resolver = ArtifactResolver.Builder.create()
			.localFolder(tmp.resolve("local"))
			.repositories(Collections.singletonList(new MavenRepo("testrepo", repo.toUri().toString())))
			.build();
		ExitException e = assertThrows(ExitException.class,
				() -> resolver.resolve(Arrays.asList("example:nojar:1.0")));
		assertThat(e.getMessage(), containsString("example:nojar"));
	}

	/** Creates a POM-packaged artifact (no jar file — the artifact IS the pom). */
	private static void writePomOnly(Path repo, String artifactId, String version, String deps) throws IOException {
		Path dir = Files.createDirectories(repo.resolve("example").resolve(artifactId).resolve(version));
		Files.write(dir.resolve(artifactId + "-" + version + ".pom"), Collections.singletonList(
				"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
						+ "<packaging>pom</packaging>"
						+ "<groupId>example</groupId><artifactId>" + artifactId + "</artifactId><version>" + version
						+ "</version><dependencies>" + deps + "</dependencies></project>"));
		// No jar — this is intentional for pom-packaging artifacts
	}

	/**
	 * Creates a POM-packaged BOM artifact (packaging=pom, dependencyManagement
	 * entries, no jar).
	 */
	private static void writePomWithBom(Path repo, String artifactId, String version, String managedDeps)
			throws IOException {
		Path dir = Files.createDirectories(repo.resolve("example").resolve(artifactId).resolve(version));
		Files.write(dir.resolve(artifactId + "-" + version + ".pom"), Collections.singletonList(
				"<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
						+ "<packaging>pom</packaging>"
						+ "<groupId>example</groupId><artifactId>" + artifactId + "</artifactId><version>" + version
						+ "</version><dependencyManagement><dependencies>" + managedDeps
						+ "</dependencies></dependencyManagement></project>"));
	}

	@Test
	void testRedHatJBossRepos() {
		assertEquals(toMavenRepo("jbossorg").getUrl(), "https://repository.jboss.org/nexus/content/groups/public/");
		assertEquals(toMavenRepo("redhat").getUrl(), "https://maven.repository.redhat.com/ga/");
	}

	@Test
	void testRelativePathsRepos() {
		assertThat(toMavenRepo("local=./build/repo").getUrl().toString())
			.startsWith("file:///")
			.endsWith("/build/repo");
	}

	@Test
	void test() {
		assertEquals(toMavenRepo("jbossorg").getUrl(), "https://repository.jboss.org/nexus/content/groups/public/");
		assertEquals(toMavenRepo("redhat").getUrl(), "https://maven.repository.redhat.com/ga/");
	}

	@Test
	void testResolveDependencies() {
		List<String> deps = Arrays.asList("com.offbytwo:docopt:0.6.0.20150202", "log4j:log4j:1.2+");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		// if returns 5 its because optional deps are included which they shouldn't
		assertEquals(2, classpath.getClassPaths().size());
	}

	@Test
	void testResolveDependenciesNoDuplicates() {
		List<String> deps = Arrays.asList("org.apache.commons:commons-configuration2:2.7",
				"org.apache.commons:commons-text:1.8");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		// if returns with duplicates its because some dependencies are multiple times
		// in the
		// classpath (commons-text-1.8, commons-lang3-3.9)
		List<String> cps = classpath.getClassPaths();

		HashSet<String> othercps = new HashSet<>(cps);

		assertThat(cps, containsInAnyOrder(othercps.toArray()));
	}

	@Test
	void testResolveNativeDependencies() {
		Detector detector = new Detector();
		detector.detect(new Properties(), Collections.emptyList());

		// using shrinkwrap resolves in ${os.detected.version} not being resolved
		List<String> deps = Collections.singletonList("com.github.docker-java:docker-java:3.1.5");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		assertEquals(46, classpath.getClassPaths().size());
	}

	@Test
	void testResolveJavaModules() throws IOException {
		// using shrinkwrap resolves in ${os.detected.version} not being resolved
		List<String> deps = Arrays.asList("org.openjfx:javafx-graphics:11.0.2:mac", "com.offbytwo:docopt:0.6+");

		ModularClassPath cp = new ModularClassPath(
				DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false, false, true, false)
					.getArtifacts()) {
			@Override
			protected boolean supportsModules(Jdk jdk) {
				return true;
			}
		};

		List<String> ma = cp.getAutoDectectedModuleArguments(defaultJdkManager().getOrInstallJdk(null));

		assertThat(ma, hasItem("--module-path"));

		assertThat(ma, not(hasItem("docopt")));

		assertThat(cp.getClassPath(), containsString("docopt"));
	}

	@Test
	void testImportPOM() {

		List<String> deps = Arrays.asList("org.slf4j:slf4j-bom:2.0.17@pom", "org.slf4j:slf4j-api");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		assertEquals(1, classpath.getArtifacts().size());
	}

	@Test
	void testImportMultipleBoms() {
		List<String> deps = Arrays.asList("io.vertx:vertx-stack-depchain:4.2.3@pom", // if not listed then vertx.core
																						// will be version 3.9.5
				"org.apache.camel:camel-bom:3.9.0@pom",
				// "io.vertx:vertx-core",
				"org.apache.camel:camel-core",
				"org.apache.camel:camel-vertx",
				"org.slf4j:slf4j-simple:1.7.30");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		Optional<ArtifactInfo> coord = classpath.getArtifacts()
			.stream()
			.filter(ai -> ai.getCoordinate()
				.toCanonicalForm()
				.startsWith("io.vertx:vertx-core"))
			.findFirst();

		assertEquals("4.2.3", coord.get().getCoordinate().getVersion());

		coord = classpath.getArtifacts()
			.stream()
			.filter(ai -> ai.getCoordinate().toCanonicalForm().startsWith("org.slf4j:slf4j-simple:"))
			.findFirst();

		assertEquals("1.7.30", coord.get().getCoordinate().getVersion());

		coord = classpath.getArtifacts()
			.stream()
			.filter(ai -> ai.getCoordinate()
				.toCanonicalForm()
				.startsWith("org.apache.camel:camel-vertx"))
			.findFirst();

		assertEquals(coord.get().getCoordinate().getVersion(), "3.9.0");

		deps = Arrays.asList(
				"org.apache.camel:camel-bom:3.9.0@pom",
				"org.apache.camel:camel-core",
				"org.apache.camel:camel-vertx",
				"org.slf4j:slf4j-simple:1.7.30");
		classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false, false, true, false);

		coord = classpath.getArtifacts()
			.stream()
			.filter(ai -> ai.getCoordinate().toCanonicalForm().startsWith("io.vertx:vertx-core"))
			.findFirst();

		assertEquals("3.9.5", coord.get().getCoordinate().getVersion());
	}

	@Test
	void testResolveTestJar() {
		List<String> deps = Arrays.asList("org.infinispan:infinispan-commons:13.0.5.Final@test-jar");

		ModularClassPath classpath = DependencyUtil.resolveDependencies(deps, Collections.emptyList(), false, false,
				false,
				true, false);

		assertThat(classpath.getArtifacts(), hasSize(7));
		ArtifactInfo ai = classpath.getArtifacts().get(0);
		assertThat(ai.getCoordinate().toCanonicalForm(),
				equalTo("org.infinispan:infinispan-commons:tests:jar:13.0.5.Final"));
		assertThat(ai.getFile().toString(),
				endsWith("infinispan-commons-13.0.5.Final-tests.jar"));
	}

	@Test
	void testUrlWithEquals() {
		MavenRepo repo = toMavenRepo("https://example.com?token=x");

		assertEquals("https://example.com?token=x", repo.getUrl());
	}

	@Test
	void testRegularUrl() {
		MavenRepo repo = toMavenRepo("https://example.com");
		assertEquals("https://example.com", repo.getUrl());
	}

	@Test
	void testNamedRepo() {
		MavenRepo repo = toMavenRepo("acme=https://example.com");

		assertEquals("acme", repo.getId());
		assertEquals("https://example.com", repo.getUrl());
	}

	@Test
	void testNamedRepoWithEquals() {
		MavenRepo repo = toMavenRepo("acme=https://example.com?token=x&key=y");

		assertEquals("acme", repo.getId());
		assertEquals("https://example.com?token=x&key=y", repo.getUrl());
	}

	@Test
	void testHttpUrlWithEquals() {
		MavenRepo repo = toMavenRepo("http://example.com?token=x");

		assertEquals("http://example.com?token=x", repo.getUrl());
	}

	@Test
	void testFileUrlWithEquals() {
		MavenRepo repo = toMavenRepo("file:///tmp/repo?token=x");

		assertEquals("file:///tmp/repo?token=x", repo.getUrl());
	}

	@Test
	void testRepoAlias() {
		MavenRepo repo = toMavenRepo("central");

		assertEquals("central", repo.getId());
		assertEquals("https://repo.maven.apache.org/maven2/", repo.getUrl());
	}

	@Test
	void testNamedRepoAlias() {
		MavenRepo repo = toMavenRepo("acme=central");

		assertEquals("acme", repo.getId());
		assertEquals("https://repo.maven.apache.org/maven2/", repo.getUrl());
	}

	@Test
	void testInvalidRepoReference() {
		assertThrows(ExitException.class, () -> toMavenRepo(""));
		assertThrows(ExitException.class, () -> toMavenRepo("="));
		assertThrows(ExitException.class, () -> toMavenRepo("acme="));
		assertThrows(ExitException.class, () -> toMavenRepo("=https://example.com"));
	}

	private List<Path> classPathOf(String... entries) {
		DependencyResolver resolver = new DependencyResolver();
		for (String entry : entries) {
			resolver.addClassPath(entry);
		}
		return resolver.resolve().getArtifacts().stream().map(ArtifactInfo::getFile).collect(Collectors.toList());
	}

	private Path lib() throws IOException {
		Path lib = Files.createDirectories(cwdDir.resolve("lib"));
		Files.createFile(lib.resolve("a.jar"));
		Files.createFile(lib.resolve("b.jar"));
		Files.createFile(lib.resolve("notes.txt"));
		Files.createDirectories(lib.resolve("area"));
		Files.createFile(lib.resolve("area").resolve("c.jar"));
		return lib;
	}

	@Test
	void testClassPathGlobStarIsAllFilesInTheFolder() throws IOException {
		Path lib = lib();
		// a glob, as for //SOURCES: files only, no subfolders, sorted
		assertThat(classPathOf("lib/*")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"),
				lib.resolve("notes.txt"));
	}

	@Test
	void testClassPathGlobForJars() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("lib/*.jar")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
	}

	@Test
	void testClassPathGlobInSubfolders() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("lib/**.jar")).containsExactly(lib.resolve("a.jar"),
				lib.resolve("area").resolve("c.jar"), lib.resolve("b.jar"));
	}

	@Test
	void testClassPathGlobWithAbsolutePath() throws IOException {
		Path lib = lib();
		assertThat(classPathOf(lib.toAbsolutePath() + "/*.jar")).containsExactly(lib.resolve("a.jar"),
				lib.resolve("b.jar"));
	}

	@Test
	void testClassPathEntryWithPathSeparator() throws IOException {
		Path lib = lib();
		Path other = Files.createFile(cwdDir.resolve("other.jar"));
		// one entry with two paths, as for "java -cp"; the order is kept
		assertThat(classPathOf(other + File.pathSeparator + "lib/*.jar")).containsExactly(other,
				lib.resolve("a.jar"), lib.resolve("b.jar"));
	}

	@Test
	void testClassPathGlobWithoutMatch() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("missing/*.jar", "lib/*.zip", "lib/a.jar")).containsExactly(Paths.get("lib/a.jar"));
	}

	@Test
	void testClassPathGlobWithDoubleSlash() throws IOException {
		Path lib = lib();
		// the part after the folder must stay "*.jar", also when the path has "//"
		assertThat(classPathOf("lib//*.jar")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
	}

	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testClassPathGlobSkipsUnreadableFolder() throws IOException {
		Path lib = lib();
		Path blocked = Files.createDirectories(lib.resolve("blocked"));
		Files.createFile(blocked.resolve("d.jar"));
		Files.setPosixFilePermissions(blocked, Collections.emptySet());
		try {
			assumeFalse(Files.isReadable(blocked), "the test needs a folder that cannot be read (not root)");
			// "*" does not go into subfolders, so the blocked folder is not opened
			assertThat(classPathOf("lib/*.jar")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
			// "**" goes into subfolders and skips the one that cannot be read
			assertThat(classPathOf("lib/**.jar")).containsExactly(lib.resolve("a.jar"),
					lib.resolve("area").resolve("c.jar"), lib.resolve("b.jar"));
		} finally {
			Files.setPosixFilePermissions(blocked, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testClassPathGlobThroughSymlink() throws IOException {
		Path target = Files.createDirectories(cwdDir.resolve("outside").resolve("target"));
		Path jar = Files.createFile(Files.createDirectories(cwdDir.resolve("outside").resolve("lib")).resolve("x.jar"));
		Files.createSymbolicLink(cwdDir.resolve("alias"), target);
		// "alias/.." is "outside" for the file system, so the path must not be
		// normalized to "lib/x.jar"
		List<Path> cp = classPathOf("alias/../lib/*.jar");
		assertThat(cp).hasSize(1);
		assertThat(Files.isSameFile(cp.get(0), jar)).isTrue();
	}

	@Test
	void testEmptyClassPathPartIsTheCurrentFolder() throws IOException {
		Path other = Files.createFile(cwdDir.resolve("other.jar"));
		// as for java: "" and an empty part ("a.jar:", ":a.jar", "a.jar::b.jar") are
		// the current folder
		assertThat(classPathOf("")).containsExactly(Paths.get(""));
		assertThat(classPathOf(other + File.pathSeparator)).containsExactly(other, Paths.get(""));
		assertThat(classPathOf(File.pathSeparator + other)).containsExactly(Paths.get(""), other);
	}

	@Test
	void testClassPathGlobWithQuestionMark() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("lib/?.jar")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
	}

	@Test
	void testClassPathGlobWithBraces() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("lib/*.{jar,txt}")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"),
				lib.resolve("notes.txt"));
	}

	@Test
	void testClassPathGlobWithParentFolder() throws IOException {
		Path lib = lib();
		Util.setCwd(Files.createDirectories(cwdDir.resolve("work")));
		List<Path> cp = classPathOf("../lib/*.jar");
		assertThat(cp).hasSize(2);
		assertThat(Files.isSameFile(cp.get(0), lib.resolve("a.jar"))).isTrue();
		assertThat(Files.isSameFile(cp.get(1), lib.resolve("b.jar"))).isTrue();
	}

	@Test
	void testClassPathGlobWithSpaceInFolderName() throws IOException {
		Path lib = Files.createDirectories(cwdDir.resolve("my lib"));
		Path a = Files.createFile(lib.resolve("a.jar"));
		assertThat(classPathOf("my lib/*.jar")).containsExactly(a);
	}

	@Test
	void testClassPathGlobWithoutMatchWarns() throws Exception {
		lib();
		CaptureResult<List<Path>> result = captureOutput(() -> classPathOf("missing/*.jar", "lib/*.zip"));
		assertThat(result.result).isEmpty();
		assertThat(result.err).contains("Class path entry 'missing/*.jar' matches no files");
		assertThat(result.err).contains("Class path entry 'lib/*.zip' matches no files");
	}

	@Test
	void testSameFileTwiceOnTheClassPath() throws IOException {
		Path lib = lib();
		// a plain relative entry is relative to the folder of the process (tests
		// change only Util.getCwd()), so use an absolute path here
		String a = lib.resolve("a.jar").toAbsolutePath().toString();
		// both are kept here; ModularClassPath and export remove the second one
		assertThat(classPathOf(a, "lib/*.jar")).containsExactly(Paths.get(a), lib.resolve("a.jar"),
				lib.resolve("b.jar"));
		assertThat(new DependencyResolver().addClassPath(a)
			.addClassPath("lib/*.jar")
			.resolve()
			.getClassPaths()).containsExactly(a, lib.resolve("b.jar").toAbsolutePath().toString());
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testClassPathGlobWithDriveRelativePathOnWindows() throws IOException {
		Path lib = lib();
		// "C:lib\*.jar" is relative to the current folder on drive C:
		String drive = cwdDir.toAbsolutePath().getRoot().toString().substring(0, 2);
		List<Path> cp = classPathOf(drive + "lib\\*.jar");
		assertThat(cp).hasSize(2);
		assertThat(Files.isSameFile(cp.get(0), lib.resolve("a.jar"))).isTrue();
		assertThat(Files.isSameFile(cp.get(1), lib.resolve("b.jar"))).isTrue();
		// a plain drive-relative entry is kept as it is
		assertThat(classPathOf(drive + "lib\\a.jar")).containsExactly(Paths.get(drive + "lib\\a.jar"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testClassPathGlobWithWindowsPathFormsOnWindows() throws IOException {
		Path lib = lib().toAbsolutePath();
		String abs = lib.toString();
		// lowercase drive letter, mixed separators, path from the root of the drive
		String lower = Character.toLowerCase(abs.charAt(0)) + abs.substring(1);
		String mixed = abs.replace('\\', '/') + "\\*.jar";
		String rootRelative = abs.substring(2) + "\\*.jar";
		for (String glob : Arrays.asList(lower + "\\*.jar", mixed, rootRelative)) {
			List<Path> cp = classPathOf(glob);
			assertThat(cp).as(glob).hasSize(2);
			assertThat(Files.isSameFile(cp.get(0), lib.resolve("a.jar"))).as(glob).isTrue();
			assertThat(Files.isSameFile(cp.get(1), lib.resolve("b.jar"))).as(glob).isTrue();
		}
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testClassPathGlobIgnoresCaseOnWindows() throws IOException {
		Path lib = lib();
		// file names on Windows do not depend on case, and neither does the glob
		assertThat(classPathOf("lib\\*.JAR")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
	}

	@Test
	void testPlainClassPathEntryIsKept() {
		// no glob: the entry is used as it is, also when it does not exist (yet)
		assertThat(classPathOf("classes", "nosuch.jar")).containsExactly(Paths.get("classes"),
				Paths.get("nosuch.jar"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testClassPathGlobWithBackslashOnWindows() throws IOException {
		Path lib = lib();
		assertThat(classPathOf("lib\\*.jar")).containsExactly(lib.resolve("a.jar"), lib.resolve("b.jar"));
		assertThat(classPathOf("lib\\**.jar")).containsExactly(lib.resolve("a.jar"),
				lib.resolve("area").resolve("c.jar"), lib.resolve("b.jar"));
		// a backslash after the first wildcard is a path separator too
		assertThat(classPathOf("lib\\**\\*.jar")).containsExactly(lib.resolve("area").resolve("c.jar"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testClassPathWithDriveLettersOnWindows() throws IOException {
		Path lib = lib().toAbsolutePath();
		Path other = Files.createFile(cwdDir.resolve("other.jar")).toAbsolutePath();
		// ';' separates the paths on Windows, so the ':' of a drive letter does not
		assertThat(classPathOf(other + ";" + lib + "\\*.jar")).containsExactly(other, lib.resolve("a.jar"),
				lib.resolve("b.jar"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testInvalidClassPathEntryOnWindows() {
		ExitException e = assertThrows(ExitException.class, () -> classPathOf("lib|x.jar"));
		assertThat(e.getMessage()).contains("Class path entry 'lib|x.jar' is not a valid path");
	}

}
