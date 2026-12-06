package dev.jbang.source.update;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestFileUpdaters {

	private static final String DEP = "com.google.code.gson:gson:2.10.1";

	@TempDir
	Path dir;

	@Test
	void javaFileKeepsUtf8Bytes() throws IOException {
		assertDepAddedAndBytesKept(new JavaFileUpdateStrategy(), "app.java", StandardCharsets.UTF_8,
				"///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n//DEPS info.picocli:picocli:4.7.6\n\n"
						+ "class app { String s = \"Á ł € 中 é\"; }\n",
				"//DEPS " + DEP);
	}

	@Test
	void javaFileKeepsNonUtf8Bytes() throws IOException {
		// windows-1252 encoded source: bytes that are not valid UTF-8
		assertDepAddedAndBytesKept(new JavaFileUpdateStrategy(), "app.java", Charset.forName("windows-1252"),
				"//DEPS info.picocli:picocli:4.7.6\n\nclass app { String s = \"É ü €\"; }\n",
				"//DEPS " + DEP);
	}

	@Test
	void buildJbangFileKeepsUtf8Bytes() throws IOException {
		assertDepAddedAndBytesKept(new BuildJbangFileUpdateStrategy(), "build.jbang", StandardCharsets.UTF_8,
				"# Ångström €\nDEPS info.picocli:picocli:4.7.6\n",
				"DEPS " + DEP);
	}

	@Test
	void buildJbangFileKeepsNonUtf8Bytes() throws IOException {
		assertDepAddedAndBytesKept(new BuildJbangFileUpdateStrategy(), "build.jbang", Charset.forName("windows-1252"),
				"# Ångström €\nDEPS info.picocli:picocli:4.7.6\n",
				"DEPS " + DEP);
	}

	// strategies are tested directly: FileUpdaters currently routes .jbang files to
	// JavaFileUpdateStrategy as well
	private void assertDepAddedAndBytesKept(FileUpdateStrategy strategy, String name, Charset cs,
			String content, String depLine)
			throws IOException {
		Path file = dir.resolve(name);
		byte[] original = content.getBytes(cs);
		Files.write(file, original);

		strategy.updateFile(file, Collections.singletonList(DEP));

		// all original bytes (incl. the final newline) are kept, plus the new line
		String latin1 = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
		assertThat(latin1).contains(depLine + "\n");
		assertThat(latin1.replace(depLine + "\n", "").getBytes(StandardCharsets.ISO_8859_1))
			.isEqualTo(original);
	}
}
