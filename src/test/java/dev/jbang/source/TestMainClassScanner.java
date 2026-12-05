package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.source.MainClassScanner.MainScan;

public class TestMainClassScanner {

	/**
	 * A ClassBytesSource over a directory of compiled .class files (skips inner
	 * classes).
	 */
	private static MainClassScanner.ClassBytesSource dirSource(Path dir) {
		return consumer -> {
			try (Stream<Path> paths = Files.walk(dir)) {
				List<Path> classes = paths.filter(Files::isRegularFile)
					.filter(p -> p.getFileName().toString().endsWith(".class"))
					.filter(p -> !p.getFileName().toString().contains("$"))
					.collect(Collectors.toList());
				for (Path c : classes) {
					try (InputStream is = Files.newInputStream(c)) {
						consumer.accept(c.toString(), is);
					}
				}
			}
		};
	}

	@Test
	void findsMainAgentAndPremainCandidates(@TempDir Path dir) throws Exception {
		Path src = dir.resolve("src");
		Files.createDirectories(src.resolve("a"));
		Files.write(src.resolve("a/Main1.java"),
				"package a; public class Main1 { public static void main(String... x){} }".getBytes());
		Files.write(src.resolve("a/Main2.java"),
				"package a; public class Main2 { public static void main(String... x){} }".getBytes());
		Files.write(src.resolve("a/Agent.java"),
				("package a; import java.lang.instrument.Instrumentation;"
						+ " public class Agent {"
						+ " public static void agentmain(String s, Instrumentation i){}"
						+ " public static void premain(String s, Instrumentation i){} }")
					.getBytes());
		Path classes = dir.resolve("classes");
		javac(classes, src.resolve("a/Main1.java"), src.resolve("a/Main2.java"), src.resolve("a/Agent.java"));

		MainScan scan = MainClassScanner.scan(dirSource(classes));

		assertThat(scan.getMainClasses(), containsInAnyOrder("a.Main1", "a.Main2"));
		assertThat(scan.getAgentMain().orElse(null), equalTo("a.Agent"));
		assertThat(scan.getPreMain().orElse(null), equalTo("a.Agent"));
	}

	@Test
	void skipsUnparseableClassesWithoutFailing(@TempDir Path dir) throws Exception {
		Path src = dir.resolve("src");
		Files.createDirectories(src.resolve("a"));
		Files.write(src.resolve("a/Good.java"),
				"package a; public class Good { public static void main(String... x){} }".getBytes());
		Path classes = dir.resolve("classes");
		javac(classes, src.resolve("a/Good.java"));
		// a bogus .class file must not abort the scan
		Files.write(classes.resolve("a/Bogus.class"), "not a class file".getBytes());

		MainScan scan = MainClassScanner.scan(dirSource(classes));

		assertThat(scan.getMainClasses(), containsInAnyOrder("a.Good"));
	}

	// kotlinc compiles `suspend fun main()` to a main(Continuation) plus a
	// synthetic
	// main(String[]), which is the only JVM entry point (#1672)
	@Test
	void findsMainThatOnlyExistsAsSyntheticMethod(@TempDir Path dir) throws Exception {
		Path src = dir.resolve("src");
		Files.createDirectories(src.resolve("a"));
		Files.write(src.resolve("a/SuspendKt.java"),
				("package a; public class SuspendKt {"
						+ " public static Object main(Object continuation){ return null; }"
						+ " public static void main(String[] x){} }")
					.getBytes());
		Files.write(src.resolve("a/NoMain.java"),
				"package a; public class NoMain { public static Object main(Object continuation){ return null; } }"
					.getBytes());
		Path classes = dir.resolve("classes");
		javac(classes, src.resolve("a/SuspendKt.java"), src.resolve("a/NoMain.java"));
		Path suspendKt = classes.resolve("a/SuspendKt.class");
		Files.write(suspendKt, markSynthetic(Files.readAllBytes(suspendKt), "main", "([Ljava/lang/String;)V"));

		MainScan scan = MainClassScanner.scan(dirSource(classes));

		assertThat(scan.getMainClasses(), containsInAnyOrder("a.SuspendKt"));
	}

	private static final int ACC_SYNTHETIC = 0x1000;

	/**
	 * Sets ACC_SYNTHETIC on the given method of a compiled class, javac has no way
	 * to produce a synthetic method with a chosen name.
	 */
	private static byte[] markSynthetic(byte[] classBytes, String name, String descriptor) throws IOException {
		ByteBuffer buf = ByteBuffer.wrap(classBytes);
		buf.position(8); // magic, minor, major
		int cpCount = buf.getShort() & 0xFFFF;
		String[] utf8 = new String[cpCount];
		for (int i = 1; i < cpCount; i++) {
			int tag = buf.get();
			switch (tag) {
			case 1: // Utf8
				byte[] chars = new byte[buf.getShort() & 0xFFFF];
				buf.get(chars);
				utf8[i] = new String(chars, StandardCharsets.UTF_8);
				break;
			case 5: // Long
			case 6: // Double
				buf.position(buf.position() + 8);
				i++; // takes two entries
				break;
			case 7: // Class
			case 8: // String
			case 16: // MethodType
			case 19: // Module
			case 20: // Package
				buf.position(buf.position() + 2);
				break;
			case 15: // MethodHandle
				buf.position(buf.position() + 3);
				break;
			default: // Integer, Float, *ref, NameAndType, Dynamic, InvokeDynamic
				buf.position(buf.position() + 4);
			}
		}
		buf.position(buf.position() + 6); // access_flags, this_class, super_class
		buf.position(buf.position() + 2 + 2 * (buf.getShort(buf.position()) & 0xFFFF)); // interfaces
		for (int members = 0; members < 2; members++) { // fields, then methods
			int count = buf.getShort() & 0xFFFF;
			for (int i = 0; i < count; i++) {
				int flagsPos = buf.position();
				int flags = buf.getShort() & 0xFFFF;
				String memberName = utf8[buf.getShort() & 0xFFFF];
				String memberDescriptor = utf8[buf.getShort() & 0xFFFF];
				if (members == 1 && name.equals(memberName) && descriptor.equals(memberDescriptor)) {
					buf.putShort(flagsPos, (short) (flags | ACC_SYNTHETIC));
					return classBytes;
				}
				int attributes = buf.getShort() & 0xFFFF;
				for (int a = 0; a < attributes; a++) {
					buf.position(buf.position() + 2); // attribute_name_index
					buf.position(buf.position() + 4 + buf.getInt(buf.position()));
				}
			}
		}
		throw new IOException("No method " + name + descriptor + " found");
	}

	private static void javac(Path outDir, Path... sources) throws Exception {
		Files.createDirectories(outDir);
		String javac = System.getProperty("java.home") + "/bin/javac";
		List<String> cmd = new ArrayList<>();
		cmd.add(javac);
		cmd.add("-d");
		cmd.add(outDir.toString());
		for (Path s : sources) {
			cmd.add(s.toString());
		}
		Process p = new ProcessBuilder(cmd).inheritIO().start();
		if (p.waitFor() != 0) {
			throw new IllegalStateException("javac failed");
		}
	}
}
