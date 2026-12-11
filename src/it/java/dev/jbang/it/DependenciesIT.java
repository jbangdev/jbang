package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Test;

public class DependenciesIT extends BaseIT {

	// Feature: dependency fetching

	// Scenario: fetch dependencies
	// * command('jbang --verbose version')
	// When command('jbang classpath_log.java', { JBANG_REPO: scratch + "/newrepo"})
	// Then match err == '[jbang] Resolving dependencies...\n[jbang]
	// log4j:log4j:1.2.17\n[jbang] Dependencies resolved\n[jbang] Building jar for
	// classpath_log.java...\n'
	// And fileexist(scratch + "/newrepo")
	// And match exit == 0
	@Test
	public void testFetchDependencies() {
		shell("jbang --verbose version");

		Path newRepo = scratch().resolve("newrepo");
		assertThat(
				shell(Collections.singletonMap("JBANG_REPO", newRepo.toAbsolutePath().toString()),
						"jbang classpath_log.java"))
			.succeeded()
			.errEquals(
					"[jbang] Resolving dependencies...\n[jbang]    log4j:log4j:1.2.17\n[jbang] Dependencies resolved\n[jbang] Building jar for classpath_log.java...\n"
						.replace(
								"\n", System.lineSeparator()));

		assertThat(Files.exists(newRepo)).isTrue();
	}

	@Test
	public void testDepsAddToBuildJbang() throws IOException {
		Path dir = scratch().resolve("depsaddbuild");
		Files.createDirectories(dir);
		Files.write(dir.resolve("hello.java"),
				("public class hello { public static void main(String... args) {"
						+ " System.out.println(\"log4j \" + org.apache.log4j.Logger.class.getSimpleName()); } }\n")
					.getBytes(StandardCharsets.UTF_8));
		Path build = dir.resolve("build.jbang");
		Files.write(build, "SOURCES hello.java\n".getBytes(StandardCharsets.UTF_8));

		assertThat(shell("jbang deps add log4j:log4j:1.2.17 " + build)).succeeded();
		assertThat(shell("jbang --preview " + build))
			.succeeded()
			.outContains("log4j Logger");
	}
}
