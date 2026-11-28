package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.resources.ResourceRef;

/**
 * A source that lists itself (or a file that lists it back) in //SOURCES using
 * a path with "..", for example "//SOURCES ../.jbang/Launcher.java" inside
 * ".jbang/Launcher.java".
 */
public class TestSourcesSelfReference extends BaseTest {

	String launcher = "//SOURCES ../.jbang/Launcher.java\n"
			+ "\n"
			+ "public class Launcher {\n"
			+ "    public static void main(String args[]) {\n"
			+ "    }\n"
			+ "}\n";

	String classMain = "//SOURCES ../lib/A.java\n"
			+ "\n"
			+ "public class Main {\n"
			+ "    public static void main(String args[]) {\n"
			+ "        new A();\n"
			+ "    }\n"
			+ "}\n";

	String classA = "//SOURCES ../app/Main.java\n"
			+ "\n"
			+ "public class A {\n"
			+ "}\n";

	@Test
	void testSourceIncludingItselfThroughParentDir() throws IOException {
		Path launcherPath = cwdDir.resolve(".jbang").resolve("Launcher.java");
		Files.createDirectories(launcherPath.getParent());
		Files.write(launcherPath, launcher.getBytes());

		Source source = Source.forResource(".jbang/Launcher.java", null);
		Project prj = Project.builder().build(source);

		assertThat(fileNames(prj), containsInAnyOrder("Launcher.java"));
	}

	@Test
	void testSourcesIncludingEachOtherThroughParentDir() throws IOException {
		Path mainPath = cwdDir.resolve("app").resolve("Main.java");
		Path aPath = cwdDir.resolve("lib").resolve("A.java");
		Files.createDirectories(mainPath.getParent());
		Files.createDirectories(aPath.getParent());
		Files.write(mainPath, classMain.getBytes());
		Files.write(aPath, classA.getBytes());

		Source source = Source.forResource(mainPath.toString(), null);
		Project prj = Project.builder().build(source);

		assertThat(fileNames(prj), containsInAnyOrder("Main.java", "A.java"));
	}

	private static List<String> fileNames(Project prj) {
		return prj.getMainSourceSet()
			.getSources()
			.stream()
			.map(ResourceRef::getFile)
			.map(p -> p.getFileName().toString())
			.collect(Collectors.toList());
	}
}
