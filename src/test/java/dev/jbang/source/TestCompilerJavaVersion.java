package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.jbang.BaseTest;
import dev.jbang.cli.TestJdk;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.sources.GroovySource;
import dev.jbang.source.sources.JavaSource;
import dev.jbang.source.sources.KotlinSource;

/**
 * When no Java version is requested, Kotlin and Groovy sources pick a JDK their
 * compiler runs on (#2820).
 */
public class TestCompilerJavaVersion extends BaseTest {

	@ParameterizedTest(name = "//KOTLIN {0} on Java {1} -> {2}")
	@CsvSource(nullValues = "-", value = {
			// kotlinc before 2.1.10 does not start on Java 25 and newer
			"1.9.25, 25, 21",
			"2.0.21, 26, 21",
			"2.1.0,  25, 21",
			"2.1.0,  24, -",
			"2.1.0,  17, -",
			"2.1.10, 25, -",
			"2.3.10, 28, -",
			// kotlinc from 2.5.0 needs Java 17
			"2.5.0,  11, 17+",
			"2.5.0,  17, -",
			"2.4.21, 11, -",
			"2.5.20-Beta1, 11, 17+",
	})
	void kotlin(String kotlin, int javaVersion, String expected) {
		Source src = new KotlinSource(ResourceRef.forLiteral("//KOTLIN " + kotlin + "\nfun main() {}"), null);

		assertThat(src.preferredJavaVersion(javaVersion), equalTo(expected));
	}

	@ParameterizedTest(name = "//GROOVY {0} on Java {1} -> {2}")
	@CsvSource(nullValues = "-", value = {
			"6.0.1,  11, 17+",
			"6.0.1,  17, -",
			"5.0.8,  8,  11+",
			"5.0.8,  11, -",
			"4.0.30, 8,  -",
			"3.0.25, 8,  -",
	})
	void groovy(String groovy, int javaVersion, String expected) {
		Source src = new GroovySource(ResourceRef.forLiteral("//GROOVY " + groovy + "\nprintln 'x'"), null);

		assertThat(src.preferredJavaVersion(javaVersion), equalTo(expected));
	}

	@Test
	void javaSourcesKeepTheDefault() {
		Source src = new JavaSource(ResourceRef.forLiteral("class A {}"), null);

		assertThat(src.preferredJavaVersion(8), nullValue());
		assertThat(src.preferredJavaVersion(28), nullValue());
	}

	@Test
	void explicitJavaVersionAlwaysWins() throws Exception {
		TestJdk.createMockJdk(25);
		Source src = new KotlinSource(ResourceRef.forLiteral("//KOTLIN 2.1.0\nfun main() {}"), null);

		CaptureResult<Integer> jdk = captureOutput(
				() -> Project.builder().javaVersion("25").build(src).projectJdk().majorVersion());

		assertThat(jdk.result, is(25));
		assertThat(jdk.err, not(containsString("does not run on Java")));
	}

	@Test
	void usesPreferredJavaVersionWhenNoneRequested() throws Exception {
		TestJdk.createMockJdk(21);
		Source src = new KotlinSource(ResourceRef.forLiteral("//KOTLIN 2.1.0\nfun main() {}"), null) {
			@Override
			public String preferredJavaVersion(int javaVersion) {
				// whatever JDK runs the tests, pretend the compiler cannot run on it
				return useJavaInstead("Kotlin 2.1.0", javaVersion, "21");
			}
		};

		CaptureResult<Integer> jdk = captureOutput(() -> Project.builder().build(src).projectJdk().majorVersion());

		assertThat(jdk.result, is(21));
		assertThat(jdk.err, containsString("Kotlin 2.1.0 does not run on Java "));
		assertThat(jdk.err, containsString("using Java 21 instead. Use --java or //JAVA to choose another version."));
	}
}
