package dev.jbang.source.update;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public interface FileUpdateStrategy {
	boolean canHandle(Path file);

	void updateFile(Path file, List<String> dependencies) throws IOException;

	/**
	 * Reads a file for in-place editing. ISO-8859-1 maps every byte to exactly one
	 * char and back, so bytes we don't touch are written back unchanged whatever
	 * the file's real encoding is (UTF-8, windows-1252, ...). The platform default
	 * charset can't do that: on JDK < 18 on Windows it's windows-1252, which
	 * mangles UTF-8 sequences containing bytes it doesn't define.
	 */
	static String read(Path file) throws IOException {
		return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
	}

	/** Writes content read with {@link #read(Path)}. */
	static void write(Path file, String content) throws IOException {
		Files.write(file, content.getBytes(StandardCharsets.ISO_8859_1));
	}
}
