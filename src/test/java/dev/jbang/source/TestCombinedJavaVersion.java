package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.jbang.BaseTest;

/**
 * When several //JAVA directives apply to a project, the most demanding one
 * wins: from the main script and the files it includes with //SOURCES, or from
 * several //JAVA lines in one file. Higher beats lower, and for the same
 * version exact (17) beats open (17+), since only 17 satisfies both.
 */
public class TestCombinedJavaVersion extends BaseTest {

	@ParameterizedTest
	@CsvSource({
			"21, 17, 21",
			"17, 21, 21",
			"17+, 21, 21",
			"21, 17+, 21",
			"17+, 25+, 25+",
			"25+, 17+, 25+",
			"17, 17+, 17",
			"17+, 17, 17"
	})
	void testMainAndSourcesUseMostDemandingVersion(String mainVersion, String sourceVersion, String expected)
			throws IOException {
		Path main = cwdDir.resolve("main.java");
		Files.write(main, ("//JAVA " + mainVersion + "\n"
				+ "//SOURCES other.java\n"
				+ "class main { public static void main(String... args) {} }\n")
			.getBytes());
		Files.write(cwdDir.resolve("other.java"), ("//JAVA " + sourceVersion + "\n"
				+ "class other {}\n")
			.getBytes());

		Project prj = Project.builder().build(main.toString());

		assertThat(prj.getJavaVersion(), equalTo(expected));
	}

	@ParameterizedTest
	@CsvSource({
			"17+, 21, 21",
			"21, 17+, 21",
			"17+, 25+, 25+",
			"25+, 17+, 25+",
			"17+, 17, 17"
	})
	void testSeveralJavaLinesUseMostDemandingVersion(String first, String second, String expected)
			throws IOException {
		Path main = cwdDir.resolve("main.java");
		Files.write(main, ("//JAVA " + first + "\n"
				+ "//JAVA " + second + "\n"
				+ "class main { public static void main(String... args) {} }\n")
			.getBytes());

		Project prj = Project.builder().build(main.toString());

		assertThat(prj.getJavaVersion(), equalTo(expected));
	}
}
