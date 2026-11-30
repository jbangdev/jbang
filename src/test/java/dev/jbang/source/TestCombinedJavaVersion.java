package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.jbang.BaseTest;

/**
 * When several //JAVA directives apply to a project they're combined: "N" means
 * exactly N, "N+" means N or higher. That covers the main script and the files
 * it includes with //SOURCES as well as several //JAVA lines in one file. On a
 * conflict the main script (what came first) wins.
 */
public class TestCombinedJavaVersion extends BaseTest {

	@ParameterizedTest
	@CsvSource({
			"17+, 21+, 21+",
			"17+, 21, 21",
			"21, 17+, 21",
			"17, 17+, 17",
			"17+, 17, 17",
			"17+, 25+, 25+",
			"25+, 17+, 25+",
			// conflicts: the main script wins
			"17, 21, 17",
			"21, 17, 21",
			"21, 25, 21",
			"21, 25+, 21"
	})
	void testMainAndSources(String mainVersion, String sourceVersion, String expected) throws IOException {
		Path main = writeMain(mainVersion, "other.java");
		Files.write(cwdDir.resolve("other.java"), ("//JAVA " + sourceVersion + "\n"
				+ "class other {}\n")
			.getBytes());

		Project prj = Project.builder().build(main.toString());

		assertThat(prj.getJavaVersion(), equalTo(expected));
	}

	@ParameterizedTest
	@CsvSource({
			"17+, 21+, 21+",
			"17+, 21, 21",
			"21, 17+, 21",
			"17+, 17, 17",
			"21, 25+, 21"
	})
	void testSeveralLinesInOneFile(String first, String second, String expected) throws IOException {
		Path main = cwdDir.resolve("main.java");
		Files.write(main, ("//JAVA " + first + "\n"
				+ "//JAVA " + second + "\n"
				+ "class main { public static void main(String... args) {} }\n")
			.getBytes());

		Project prj = Project.builder().build(main.toString());

		assertThat(prj.getJavaVersion(), equalTo(expected));
	}

	@Test
	void testRaisedThenPinned() throws Exception {
		// 17+ is raised to exactly 21 by a.java, so b.java's 25 conflicts
		Path main = writeMain("17+", "a.java b.java");
		Files.write(cwdDir.resolve("a.java"), "//JAVA 21\nclass a {}\n".getBytes());
		Files.write(cwdDir.resolve("b.java"), "//JAVA 25\nclass b {}\n".getBytes());

		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(main.toString()));

		assertThat(result.result.getJavaVersion(), equalTo("21"));
		assertThat(result.err, containsString("b.java conflicts with //JAVA 21, using 21"));
	}

	@Test
	void testConflictWarnsUnlessJavaIsGiven() throws Exception {
		Path main = writeMain("17", "other.java");
		Files.write(cwdDir.resolve("other.java"), "//JAVA 21\nclass other {}\n".getBytes());

		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(main.toString()));
		assertThat(result.result.getJavaVersion(), equalTo("17"));
		assertThat(result.err, containsString("other.java conflicts with //JAVA 17, using 17"));

		CaptureResult<Project> withJava = captureOutput(
				() -> Project.builder().javaVersion("25").build(main.toString()));
		assertThat(withJava.result.getJavaVersion(), equalTo("25"));
		assertThat(withJava.err, not(containsString("conflicts with")));
	}

	private Path writeMain(String version, String sources) throws IOException {
		Path main = cwdDir.resolve("main.java");
		Files.write(main, ("//JAVA " + version + "\n"
				+ "//SOURCES " + sources + "\n"
				+ "class main { public static void main(String... args) {} }\n")
			.getBytes());
		return main;
	}
}
