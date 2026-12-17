package dev.jbang.it;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Files for the --cp tests: cpglob/lib/a.jar, cpglob/lib/b.jar and
 * cpglob/lib/area/c.jar each have a resource "greet.txt" with their letter.
 * cpglob/cpres.java prints the sorted letters of all "greet.txt" resources on
 * the class path, for example "[a, b]". It does not need any classes in the jar
 * files, and it compiles with Java 8.
 */
final class ClassPathFixture {
	private ClassPathFixture() {
	}

	static void create(Path baseDir) throws IOException {
		Path dir = baseDir.resolve("cpglob");
		Path lib = Files.createDirectories(dir.resolve("lib"));
		writeJar(lib.resolve("a.jar"), "a");
		writeJar(lib.resolve("b.jar"), "b");
		writeJar(Files.createDirectories(lib.resolve("area")).resolve("c.jar"), "c");
		Files.write(lib.resolve("notes.txt"), "not a jar".getBytes(StandardCharsets.UTF_8));
		Files.write(dir.resolve("cpres.java"), ("import java.io.*;\n"
				+ "import java.net.URL;\n"
				+ "import java.util.*;\n"
				+ "\n"
				+ "public class cpres {\n"
				+ "\tpublic static void main(String... args) throws Exception {\n"
				+ "\t\tList<String> letters = new ArrayList<>();\n"
				+ "\t\tEnumeration<URL> e = cpres.class.getClassLoader().getResources(\"greet.txt\");\n"
				+ "\t\twhile (e.hasMoreElements()) {\n"
				+ "\t\t\ttry (BufferedReader r = new BufferedReader(\n"
				+ "\t\t\t\t\tnew InputStreamReader(e.nextElement().openStream(), \"UTF-8\"))) {\n"
				+ "\t\t\t\tletters.add(r.readLine().trim());\n"
				+ "\t\t\t}\n"
				+ "\t\t}\n"
				+ "\t\tCollections.sort(letters);\n"
				+ "\t\tSystem.out.println(letters);\n"
				+ "\t}\n"
				+ "}\n")
			.getBytes(StandardCharsets.UTF_8));
	}

	private static void writeJar(Path jar, String letter) throws IOException {
		try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar))) {
			jos.putNextEntry(new JarEntry("greet.txt"));
			jos.write(letter.getBytes(StandardCharsets.UTF_8));
			jos.closeEntry();
		}
	}
}
