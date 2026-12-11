package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import io.qameta.allure.Description;

public class CDSIT extends BaseIT {

	@Test
	@Description("Testing that CDS warns it is unsupported on Java versions before 13")
	public void testCDSUnsupportedBeforeJava13() throws IOException {
		assumeTrue(testJavaMajorVersion < 13, "CDS is supported on Java 13+");
		assertThat(shell("jbang --cds echo.java"))
			.errContains("ClassDataSharing can only be used on Java versions 13 and later");
	}

	@Test
	@Description("Testing that CDS generates JSA file and uses it on subsequent runs")
	public void testCDSGeneratesJSAFile() throws IOException {
		assumeTrue(testJavaMajorVersion >= 13, "CDS requires Java 13+");

		// First run: should create JSA file
		assertThat(shell("jbang --verbose --cds echo.java"))
			.succeeded()
			.errContains("-XX:ArchiveClassesAtExit=")
			.errNotContains("-XX:SharedArchiveFile=")
			.errContains("CDS: Archiving Classes At Exit");

		// Find the JSA file in the cache
		Path jarsCache = scratch().resolve("itest-jbang").resolve("cache").resolve("jars");
		Path jsaFile = findJSAFile(jarsCache, "echo");
		assertThat(jsaFile).as("JSA file should exist after first run with CDS")
			.isNotNull()
			.exists();

		// Second run: should use existing JSA file
		assertThat(shell("jbang --verbose --cds echo.java"))
			.succeeded()
			.errContains("CDS: Using shared archive classes");

		// Rebuilding the jar must drop the now stale JSA file and archive again
		assertThat(shell("jbang --verbose --cds --fresh echo.java"))
			.succeeded()
			.errContains("CDS: Archiving Classes At Exit");

		// The regenerated JSA file must be accepted by the JVM
		assertThat(shell("jbang --verbose --cds echo.java"))
			.succeeded()
			.errContains("CDS: Using shared archive classes")
			.outNotContains("Unable to use shared archive")
			.errNotContains("Unable to use shared archive");
	}

	private Path findJSAFile(Path jarsCache, String name) throws IOException {
		if (!Files.exists(jarsCache)) {
			return null;
		}
		try (Stream<Path> paths = Files.walk(jarsCache)) {
			return paths
				.filter(Files::isRegularFile)
				.filter(p -> p.getFileName().toString().equals(name + ".jsa"))
				.findFirst()
				.orElse(null);
		}
	}
}
