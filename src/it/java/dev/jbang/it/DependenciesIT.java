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
	public void testDepsProjectDirectory() throws IOException {
		Path lib = Files.createDirectories(scratch().resolve("lib"));
		Path common = Files.createDirectories(scratch().resolve("common"));
		Files.writeString(common.resolve("main.java"),
				"class Common { static String hello() { return \"Hello from lib\"; } }");
		Files.writeString(lib.resolve("helper"), "class helper { static String suffix() { return \"!\"; } }");
		Files.writeString(lib.resolve("build.jbang"), "DEPS ./helper\nDEPS ../common\nSOURCES Greeting.java\n");
		Files.writeString(lib.resolve("Greeting.java"),
				"public class Greeting { public static String hello() { return Common.hello() + helper.suffix(); } }");
		Path app = Files.createDirectories(scratch().resolve("my app")).resolve("App.java");
		Files.writeString(app, "//DEPS ../lib\n"
				+ "public class App { public static void main(String... args) { System.out.println(Greeting.hello()); } }");

		assertThat(shell("jbang --fresh --preview \"" + app + "\"")).succeeded().outContains("Hello from lib!");
	}

	@Test
	public void testSharedDirectoryDependency() throws IOException {
		Path common = Files.createDirectories(scratch().resolve("common"));
		Files.writeString(common.resolve("main.java"), "class Common { static String greet() { return \"Hi\"; } }");
		for (String name : new String[] { "Left", "Right" }) {
			Path dir = Files.createDirectories(scratch().resolve(name));
			Files.writeString(dir.resolve("main.java"), "//DEPS ../common\n"
					+ "class " + name + " { static String greet() { return Common.greet(); } }");
		}
		Path app = scratch().resolve("App.java");
		Files.writeString(app, "//DEPS ./Left\n//DEPS ./Right\n"
				+ "public class App { public static void main(String... args) {"
				+ " System.out.println(Left.greet() + Right.greet()); } }");

		assertThat(shell("jbang --fresh \"" + app + "\"")).succeeded().outContains("HiHi");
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
