package dev.jbang.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.io.FileMatchers.aReadableFile;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.stream.Collectors;

import org.hamcrest.MatcherAssert;
import org.hamcrest.io.FileMatchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.*;
import dev.jbang.ExitException;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.util.Util;

public class TestEdit extends BaseTest {

	StringWriter output;

	@BeforeEach
	void setup() {
		output = new StringWriter();
	}

	@Test
	void testEdit(@TempDir Path outputDir) throws IOException {

		String s = outputDir.resolve("edit.java").toString();
		JBang.execute("init", s);
		assertThat(new File(s).exists(), is(true));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(s);

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		assertThat(project.resolve("src").toFile(), FileMatchers.anExistingDirectory());
		Path build = project.resolve("build.gradle");
		assert (Files.exists(build));
		MatcherAssert.assertThat(Util.readString(build), containsString("dependencies"));
		Path src = project.resolve("src/edit.java");

		// first check for symlink. in some cases on windows (non admin privileg)
		// symlink cannot be created, as fallback a hardlink will be created.
		assert (Files.isSymbolicLink(src) || Files.exists(src));

		// check eclipse is there
		assertThat(Files.list(project).map(p -> p.getFileName().toString()).collect(Collectors.toList()),
				containsInAnyOrder(".project", ".classpath", ".eclipse", "src", "build.gradle", ".vscode",
						"README.md"));
		Path launchfile = project.resolve(".eclipse/edit.launch");
		assert (Files.exists(launchfile));
		assertThat(Util.readString(launchfile), containsString("launching.PROJECT_ATTR"));
		assertThat(Util.readString(launchfile), containsString("PROGRAM_ARGUMENTS\" value=\"\""));

		launchfile = project.resolve(".eclipse/edit-port-4004.launch");
		assert (Files.exists(launchfile));
		assertThat(Util.readString(launchfile), containsString("launching.PROJECT_ATTR"));
		assertThat(Util.readString(launchfile), containsString("4004"));
	}

	@Test
	void testEditDeps(@TempDir Path outputDir) throws IOException {

		Path p = outputDir.resolve("edit.java");
		String s = p.toString();
		writePlainScript(p);

		Util.writeString(p, "//DEPS org.openjfx:javafx-graphics:11.0.2${bougus:}\n" + Util.readString(p));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(s);

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		String buildGradle = Util.readString(gradle);
		assertThat(buildGradle, not(containsString("bogus")));
		assertThat(buildGradle, containsString("id 'application'"));
		assertThat(buildGradle, containsString("mainClass = 'edit'"));
		assertThat(buildGradle, containsString("repo.maven.apache.org")); // auto-added maven
		assertThat(buildGradle, not(containsString("jitpack.io"))); // auto-added jitpack repo
		// no //JAVA directive → sandbox build.gradle must not force a toolchain
		assertThat(buildGradle, not(containsString("JavaLanguageVersion")));

		Path java = project.resolve("src/edit.java");

		// first check for symlink. in some cases on windows (non admin privileg)
		// symlink cannot be created, as fallback a hardlink will be created.
		assert (Files.isSymbolicLink(java) || Files.exists(java));

		assertThat(Files.isSameFile(java, p), equalTo(true));
	}

	@Test
	void testEditJavaVersionToolchain(@TempDir Path outputDir) throws IOException {
		// //JAVA must surface as a Gradle toolchain in edit --sandbox build.gradle
		// (#2023)
		Path p = outputDir.resolve("edit.java");
		String s = p.toString();
		writePlainScript(p);

		Util.writeString(p, "//JAVA 21\n" + Util.readString(p));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(s);
		assertThat(prj.getJavaVersion(), equalTo("21"));

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		String buildGradle = Util.readString(gradle);
		assertThat(buildGradle, containsString("JavaLanguageVersion.of(21)"));
		assertThat(buildGradle, containsString("toolchain"));
	}

	@Test
	void testEditJavaVersionPlusToolchain(@TempDir Path outputDir) throws IOException {
		// //JAVA 17+ should use min major version 17 for the toolchain
		Path p = outputDir.resolve("edit.java");
		String s = p.toString();
		writePlainScript(p);

		Util.writeString(p, "//JAVA 17+\n" + Util.readString(p));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(s);
		assertThat(prj.getJavaVersion(), equalTo("17+"));

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		String buildGradle = Util.readString(project.resolve("build.gradle"));
		assertThat(buildGradle, containsString("JavaLanguageVersion.of(17)"));
	}

	/**
	 * A script without any directives. Not created with `jbang init`, whose default
	 * template depends on the Java version running the tests (it adds `//JAVA 25+`
	 * on Java 25+).
	 */
	private static void writePlainScript(Path p) throws IOException {
		Util.writeString(p, "class edit {\n\tpublic static void main(String... args) {\n\t}\n}\n");
	}

	@Test
	void testEditDepsNoJitpack(@TempDir Path outputDir) throws IOException {

		Path p = outputDir.resolve("edit.java");
		String s = p.toString();
		JBang.execute("init", s);
		assertThat(new File(s).exists(), is(true));

		Util.writeString(p, "//DEPS com.github.lalyos:jfiglet:0.0.8\n" + Util.readString(p));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(p.toString());

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		String buildGradle = Util.readString(gradle);
		assertThat(buildGradle, not(containsString("bogus")));
		assertThat(buildGradle, containsString("id 'application'"));
		assertThat(buildGradle, containsString("mainClass = 'edit'"));
		assertThat(buildGradle, containsString("repo.maven.apache.org")); // auto-added maven
		assertThat(buildGradle, not(containsString("jitpack.io"))); // auto-added jitpack repo

		Path java = project.resolve("src/edit.java");

		// first check for symlink. in some cases on windows (non admin privileg)
		// symlink cannot be created, as fallback a hardlink will be created.
		assert (Files.isSymbolicLink(java) || Files.exists(java));

		assertThat(Files.isSameFile(java, p), equalTo(true));
	}

	@Test
	void testEditJitPackDepAndRepo(@TempDir Path outputDir) throws IOException {

		Path p = outputDir.resolve("edit.java");
		String s = p.toString();
		JBang.execute("init", s);
		assertThat(new File(s).exists(), is(true));

		Util.writeString(p, "//DEPS https://github.com/oldskoolsh/libvirt-schema/tree/0.0.2\n" + Util.readString(p));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(p.toString());

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		String buildGradle = Util.readString(gradle);
		assertThat(buildGradle, not(containsString("github.com"))); // should be com.github
		assertThat(buildGradle, containsString("repo.maven.apache.org")); // auto-added maven
		assertThat(buildGradle, containsString("jitpack.io")); // auto-added jitpack repo
		assertThat(buildGradle, containsString("implementation 'com.github.oldskoolsh:libvirt-schema:0.0.2'"));
	}

	@Test
	void testEditDepsReleaseAndLatest(@TempDir Path outputDir) throws IOException {
		Path repo = outputDir.resolve("repo");
		writeTestArtifact(repo, "rel", "1.0");
		writeTestArtifact(repo, "lat", "1.0");
		writeTestArtifact(repo, "spring", "1.0.RELEASE");

		Path p = outputDir.resolve("edit.java");
		Util.writeString(p, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:rel:RELEASE\n"
				+ "//DEPS example:lat:LATEST\n"
				+ "//DEPS example:spring:1.0.RELEASE\n"
				+ "class edit { public static void main(String... args) {} }\n");

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(p.toString());

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		// Gradle doesn't know Maven's RELEASE and LATEST, it uses latest.release and
		// latest.integration instead
		String buildGradle = Util.readString(project.resolve("build.gradle"));
		assertThat(buildGradle, containsString("implementation 'example:rel:latest.release'"));
		assertThat(buildGradle, containsString("implementation 'example:lat:latest.integration'"));
		// a regular version that merely ends in RELEASE is left alone
		assertThat(buildGradle, containsString("implementation 'example:spring:1.0.RELEASE'"));
	}

	@Test
	void testEditMultiSource(@TempDir Path outputDir) throws IOException {

		Path p = examplesTestFolder.resolve("one.java");
		assertThat(p.toFile().exists(), is(true));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(p.toString());

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		assertThat(Util.readString(gradle), not(containsString("bogus")));

		Arrays.asList("one.java", "Two.java", "gh_fetch_release_assets.java", "gh_release_stats.java")
			.forEach(f -> {
				Path java = project.resolve("src/" + f);

				assertThat(f + " not found", java.toFile(), aReadableFile());
			});
	}

	@Test
	void testEditNonJava(@TempDir Path outputDir) throws IOException {
		Path p = outputDir.resolve("kube-example");
		int result = JBang.execute("init", p.toString());
		String s = p.toString();
		assertThat(result, is(0));
		assertThat(new File(s).exists(), is(true));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(s);

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path java = project.resolve("src/KubeExample.java");

		// first check for symlink. in some cases on windows (non admin privileg)
		// symlink cannot be created, as fallback a hardlink will be created.
		assert (Files.isSymbolicLink(java) || Files.exists(java));
		assertThat(Files.isSameFile(java, p), equalTo(true));
	}

	@Test
	void testEditNoExtensionLinksToOriginalFile(@TempDir Path outputDir) throws IOException {
		Path p = outputDir.resolve("hello");
		Util.writeString(p,
				"///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\nclass hello { public static void main(String... args) {} }\n");

		Project prj = Project.builder().build(p.toString());
		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path java = project.resolve("src/hello.java");
		assert (Files.isSymbolicLink(java) || Files.exists(java));
		assertThat(Files.isSameFile(java, p), equalTo(true));
	}

	@Test
	void testEditNoExtensionWithPackageLinksToOriginalFile(@TempDir Path outputDir) throws IOException {
		Path p = outputDir.resolve("hello");
		Util.writeString(p,
				"package com.example;\npublic class hello { public static void main(String... args) {} }\n");

		Project prj = Project.builder().build(p.toString());
		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path java = project.resolve("src/com/example/hello.java");
		assert (Files.isSymbolicLink(java) || Files.exists(java));
		assertThat(Files.isSameFile(java, p), equalTo(true));
	}

	@Test
	void testEditNoExtensionWithShebangLinksToCacheCopy(@TempDir Path outputDir) throws IOException {
		Path p = outputDir.resolve("hello");
		Util.writeString(p, "#!/usr/bin/env jbang\nclass hello { public static void main(String... args) {} }\n");

		Project prj = Project.builder().build(p.toString());
		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path java = project.resolve("src/hello.java");
		assert (Files.isSymbolicLink(java) || Files.exists(java));
		assertThat(Files.isSameFile(java, p), equalTo(false));
	}

	@Test
	void testEditFile(@TempDir Path outputDir) throws IOException {

		Path p = examplesTestFolder.resolve("res/resource.java");
		assertThat(p.toFile().exists(), is(true));

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(p.toString());

		Path project = new Edit().createProjectForLinkedEdit(prj, Collections.emptyList(), false);

		Path gradle = project.resolve("build.gradle");
		assert (Files.exists(gradle));
		assertThat(Util.readString(gradle), not(containsString("bogus")));

		Arrays.asList("resource.java", "resource.properties", "renamed.properties", "META-INF/application.properties")
			.forEach(f -> {
				Path java = project.resolve("src/" + f);

				assertThat(f + " not found", java.toFile(), aReadableFile());
			});
	}

	@Test
	void testEditSandboxShebangScriptWarns(@TempDir Path outputDir) throws Exception {
		Path p = outputDir.resolve("hello");
		Util.writeString(p, "#!/usr/bin/env jbang\nclass hello { public static void main(String... args) {} }\n");

		CaptureResult<Integer> result = captureOutput(
				() -> JBang.execute("edit", "-b", "--no-open", p.toString()));

		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.normalizedErr(), containsString("#!"));
		assertThat(result.normalizedErr(), containsString("///usr/bin/env jbang"));
	}

	@Test
	void testEditSandboxExtensionlessPortableHeaderWarns(@TempDir Path outputDir) throws Exception {
		// Without a known extension JBang edits a copy, also with the '///' header.
		Path p = outputDir.resolve("hello");
		Util.writeString(p,
				"///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\nclass hello { public static void main(String... args) {} }\n");

		CaptureResult<Integer> result = captureOutput(
				() -> JBang.execute("edit", "-b", "--no-open", p.toString()));

		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.normalizedErr(), containsString("no known extension"));
		assertThat(result.normalizedErr(), not(containsString("replace '#!'")));
	}

	@Test
	void testEditSandboxJavaFileNoWarning(@TempDir Path outputDir) throws Exception {
		// A '.java' file is edited in place, so there is no warning.
		Path p = outputDir.resolve("hello.java");
		Util.writeString(p,
				"///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\nclass hello { public static void main(String... args) {} }\n");

		CaptureResult<Integer> result = captureOutput(
				() -> JBang.execute("edit", "-b", "--no-open", p.toString()));

		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.normalizedErr(), not(containsString("[WARN]")));
	}

	@Test
	void testShebangCheckIgnoresUrlAndInvalidPath(@TempDir Path outputDir) throws Exception {
		// A URL is not a local file. On Windows it is not even a valid path.
		// The check must skip it and must not throw.
		Path copy = outputDir.resolve("hello.java");
		Util.writeString(copy, "class hello {}\n");
		Edit edit = new Edit();
		edit.warnIfShebangConflict(
				new Project(ResourceRef.forResolvedResource("https://example.com/hello", copy)));
		edit.warnIfShebangConflict(new Project(ResourceRef.forResolvedResource("bad\u0000name", copy)));
	}

	@Test
	void testSandboxEditNonSource() {
		assertThrows(ExitException.class, () -> {
			Path jar = examplesTestFolder.resolve("hellojar.jar");
			Edit edit = JBang.parseCommand("edit", "-b", "--no-open", jar.toString());
			edit.doCall();
		});
	}

	@Test
	void testSandboxEdit() throws IOException {
		Path src = examplesTestFolder.resolve("helloworld.java");
		Edit edit = JBang.parseCommand("edit", "-b", "--no-open", src.toString());
		edit.doCall();
	}

	@Test
	void testEditSandboxWithoutScriptShowsUsage() throws Exception {
		// used to fail with a NullPointerException
		CaptureResult<Integer> result = captureOutput(() -> JBang.execute("edit", "--sandbox"));
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Missing required parameter"));
		assertThat(result.err, containsString("Usage:"));
	}
}
