package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Collections;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.util.Util;
import dev.jbang.util.WarTestFixtures;

public class TestBuildContext extends BaseTest {

	private static final String SCRIPT = "public class cpapp { public static void main(String... a) {} }\n";

	@Test
	void testGetJarFileForWar() throws IOException {
		Path warPath = Files.createTempFile("test", ".war");
		try {
			WarTestFixtures.createExecutableWar(warPath, "TestMain");
			Project project = Project.builder().build(warPath);
			BuildContext ctx = BuildContext.forProject(project);
			Path jarFile = ctx.getJarFile();
			assertNotNull(jarFile);
			assertEquals(warPath, jarFile);
		} finally {
			Files.deleteIfExists(warPath);
		}
	}

	/**
	 * Without a class path the build key is only made from the sources, as before,
	 * so a script that does not use <code>--cp</code> is not built again after an
	 * upgrade.
	 */
	@Test
	void testBuildKeyWithoutClassPath() throws IOException {
		Path src = writeScript();
		Project project = Project.builder().build(src);
		assertThat(project.getStableId(), equalTo(Util.getStableID(Stream.of(SCRIPT))));
	}

	/**
	 * A jar on the class path that changes gives a new build folder (#2921).
	 */
	@Test
	void testBuildDirChangesWhenClassPathJarChanges() throws IOException {
		Path src = writeScript();
		Path jar = Files.createDirectory(cwdDir.resolve("lib")).resolve("a.jar");
		writeJar(jar, "one", 1_000_000_000_000L);

		Path first = jarFile(src, "lib/a.jar");
		assertThat(jarFile(src, "lib/a.jar"), equalTo(first));

		// same contents, other time (as for "touch lib/a.jar")
		writeJar(jar, "one", 1_000_000_060_000L);
		Path touched = jarFile(src, "lib/a.jar");
		assertThat(touched, not(equalTo(first)));

		// other contents
		writeJar(jar, "other", 1_000_000_060_000L);
		assertThat(jarFile(src, "lib/a.jar"), not(equalTo(touched)));
	}

	/**
	 * An other jar on the class path gives a new build folder, also when it has the
	 * same contents.
	 */
	@Test
	void testBuildDirChangesForOtherClassPathJar() throws IOException {
		Path src = writeScript();
		writeJar(cwdDir.resolve("a.jar"), "same", 1_000_000_000_000L);
		writeJar(cwdDir.resolve("b.jar"), "same", 1_000_000_000_000L);

		assertThat(jarFile(src, "a.jar"), not(equalTo(jarFile(src, "b.jar"))));
	}

	/**
	 * A glob on the class path that matches other files gives a new build folder.
	 */
	@Test
	void testBuildDirChangesWhenClassPathGlobMatchesOtherFiles() throws IOException {
		Path src = writeScript();
		Path lib = Files.createDirectory(cwdDir.resolve("lib"));
		writeJar(lib.resolve("a.jar"), "a", 1_000_000_000_000L);

		Path first = jarFile(src, "lib/*.jar");
		assertThat(jarFile(src, "lib/*.jar"), equalTo(first));

		writeJar(lib.resolve("b.jar"), "b", 1_000_000_000_000L);
		Path added = jarFile(src, "lib/*.jar");
		assertThat(added, not(equalTo(first)));

		Files.delete(lib.resolve("a.jar"));
		assertThat(jarFile(src, "lib/*.jar"), not(equalTo(added)));
	}

	private Path writeScript() throws IOException {
		Path src = cwdDir.resolve("cpapp.java");
		Files.write(src, SCRIPT.getBytes(StandardCharsets.UTF_8));
		return src;
	}

	private static void writeJar(Path jar, String contents, long time) throws IOException {
		Files.write(jar, contents.getBytes(StandardCharsets.UTF_8));
		Files.setLastModifiedTime(jar, FileTime.fromMillis(time));
	}

	private static Path jarFile(Path src, String classPath) {
		Project project = Project.builder()
			.additionalClasspaths(Collections.singletonList(classPath))
			.build(src);
		return BuildContext.forProject(project).getJarFile();
	}
}
