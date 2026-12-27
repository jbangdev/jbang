package dev.jbang.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.io.FileMatchers.aReadableFile;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.source.TestSource;

public class TestEditWithPackage extends BaseTest {

	final String classA = "//SOURCES person/B.java\n"
			+ "\n"
			+ "import person.B;\n"
			+ "\n"
			+ "public class A {\n"
			+ "    \n"
			+ "    public static void main(String args[]) {\n"
			+ "        new B();\n"
			+ "    }\n"
			+ "}\n";

	final String classB = "package           person          ;\n"
			+ "\n"
			+ "//SOURCES model/C.java\n"
			+ "\n"
			+ "import person.model.C;\n"
			+ "\n"
			+ "public class B {\n"
			+ "    \n"
			+ "	public B() {\n"
			+ "        new C();\n"
			+ "    }\n"
			+ "}\n";

	final String classC = "            package person.model;\n"
			+ "\n"
			+ "public class C {\n"
			+ "	public C() {}\n"
			+ "}\n";

	final String classMain = "package com.example;\n"
			+ "\n"
			+ "//SOURCES Helper.java\n"
			+ "\n"
			+ "public class Main {\n"
			+ "    public static void main(String[] args) {}\n"
			+ "}\n";

	final String classHelper = "package com.example;\n"
			+ "\n"
			+ "public class Helper {}\n";

	/**
	 * When the main file declares a package, only the package-relative symlink
	 * should be created (src/com/example/Main.java). No duplicate root-level
	 * symlink (src/Main.java) should exist — it would cause the class to appear
	 * twice in Gradle's sourceSets and break compilation. Fixes #843.
	 */
	@Test
	void testEditMainFileWithPackageNoDuplicateRootLink(@TempDir Path tempDir) throws IOException {
		Path mainPath = TestSource.createTmpFileWithContent(tempDir, "", "Main.java", classMain);
		TestSource.createTmpFileWithContent(tempDir, "", "Helper.java", classHelper);
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(mainPath.toString());
		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		// package-aware link must exist
		Path packageLink = project.resolve("src/com/example/Main.java");
		assertTrue(Files.exists(packageLink), "src/com/example/Main.java must exist");

		// root-level duplicate must NOT exist
		Path rootLink = project.resolve("src/Main.java");
		assertFalse(Files.exists(rootLink), "src/Main.java must NOT exist when main file has a package");

		// helper also gets package-aware link
		Path helperLink = project.resolve("src/com/example/Helper.java");
		assertTrue(Files.exists(helperLink), "src/com/example/Helper.java must exist");
	}

	/**
	 * When a script adds a package after its sandbox was created without one,
	 * re-running edit must remove the stale root-level link and keep only the
	 * package-relative one. Fixes #843 (sandbox reuse path).
	 */
	@Test
	void testEditSandboxReuseRemovesStaleRootLink(@TempDir Path tempDir) throws IOException {
		// First run: no package → root link is created.
		String noPackage = "public class Main {\n"
				+ "    public static void main(String[] args) {}\n"
				+ "}\n";
		Path mainPath = TestSource.createTmpFileWithContent(tempDir, "", "Main.java", noPackage);
		Project prj1 = Project.builder().build(mainPath.toString());
		Path project1 = new Edit().createProjectForLinkedEdit(prj1, Collections.emptyList(), false);
		Path rootLink = project1.resolve("src/Main.java");
		Path pkgLink = project1.resolve("src/com/example/Main.java");
		assertTrue(Files.exists(rootLink), "src/Main.java must exist for no-package script");
		assertFalse(Files.exists(pkgLink), "src/com/example/Main.java must NOT exist yet");

		// Second run: same file, now with a package → stale root link must be removed.
		String withPackage = "package com.example;\n"
				+ "public class Main {\n"
				+ "    public static void main(String[] args) {}\n"
				+ "}\n";
		Files.write(mainPath, withPackage.getBytes());
		Project prj2 = Project.builder().build(mainPath.toString());
		Path project2 = new Edit().createProjectForLinkedEdit(prj2, Collections.emptyList(), false);
		assertFalse(Files.exists(project2.resolve("src/Main.java")),
				"src/Main.java must be removed after script gains a package");
		assertTrue(Files.exists(project2.resolve("src/com/example/Main.java")),
				"src/com/example/Main.java must exist after script gains a package");
	}

	@Test
	void testEditPackage() throws IOException {
		Path mainPath = TestSource.createTmpFileWithContent("", "A.java", classA);
		Path BPath = TestSource.createTmpFileWithContent(mainPath.getParent(), "person", "B.java", classB);
		Path CPath = TestSource.createTmpFileWithContent(BPath.getParent(), "model", "C.java", classC);
		assertTrue(mainPath.toFile().exists());
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(mainPath.toString());
		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);
		assertTrue(Files.exists(project.resolve("src/A.java")));
		assertTrue(Files.exists(project.resolve("src/person/B.java")));
		assertTrue(Files.exists(project.resolve("src/person/model/C.java")));

		Path javaC = project.resolve("src/person/model/C.java");

		// first check for symlink. in some cases on windows (non admin privileg)
		// symlink cannot be created, as fallback a hardlink will be created.
		assertTrue(Files.isSymbolicLink(javaC) || Files.exists(javaC));
		assertTrue(Files.isSameFile(javaC, CPath));

		Arrays.asList("A.java", "person/B.java", "person/model/C.java")
			.forEach(f -> {
				Path java = project.resolve("src/" + f);

				assertThat(f + " not found", java.toFile(), aReadableFile());
			});
	}

}
