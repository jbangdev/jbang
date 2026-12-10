package dev.jbang.cli;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.hamcrest.io.FileMatchers.anExistingDirectory;
import static org.hamcrest.io.FileMatchers.anExistingFile;
import static org.hamcrest.io.FileMatchers.anExistingFileOrDirectory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
import dev.jbang.util.Util;

public class TestExport extends BaseTest {

	@Test
	void testExportFile() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		String outFile = cwdDir.resolve("subdir/helloworld.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "local", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*helloworld.jar.*"));
		assertThat(new File(outFile), anExistingFile());
	}

	@Test
	void testExportFileName() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		String outFile = cwdDir.resolve("helloworld").toString();
		CaptureResult<Integer> result = checkedRun("export", "local", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*helloworld.jar.*"));
		assertThat(new File(outFile + ".jar"), anExistingFile());
	}

	@Test
	void testExportNoFileName() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		String outFile = cwdDir.resolve("helloworld.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "local", src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*helloworld.jar.*"));
		assertThat(new File(outFile), anExistingFile());
	}

	@Test
	void testExportPortableNoclasspath() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		String outFile = cwdDir.resolve("helloworld.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "portable", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*helloworld.jar.*"));
		assertThat(new File(outFile), anExistingFile());
		assertThat(cwdDir.resolve(Export.ExportPortable.LIB).toFile(), not(anExistingFileOrDirectory()));
	}

	@Test
	void testExportPortableWithClasspath() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		String outFile = cwdDir.resolve("classpath_log.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "portable", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*classpath_log.jar.*"));
		assertThat(new File(outFile), anExistingFile());
		assertThat(cwdDir.resolve(Export.ExportPortable.LIB).toFile(), anExistingDirectory());
		assertThat(cwdDir.resolve(Export.ExportPortable.LIB).toFile().listFiles().length, Matchers.equalTo(1));

		File jar = new File(outFile);

		try (JarInputStream jarStream = new JarInputStream(new FileInputStream(jar))) {
			Manifest mf = jarStream.getManifest();

			String cp = mf.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
			assertThat(cp, not(containsString("m2")));
		}

		Files.delete(jar.toPath());
	}

	@Test
	void testExportWithClasspath() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		String outFile = cwdDir.resolve("classpath_log.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "local", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*classpath_log.jar.*"));
		assertThat(new File(outFile), anExistingFile());
		assertThat(cwdDir.resolve(Export.ExportPortable.LIB).toFile(), not(anExistingDirectory()));

		File jar = new File(outFile);

		try (JarInputStream jarStream = new JarInputStream(new FileInputStream(jar))) {
			Manifest mf = jarStream.getManifest();

			String cp = mf.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
			assertThat(cp, containsString(mavenTempDir.getFileName().toString()));
		}
		Files.delete(jar.toPath());

	}

	@Test
	void testExportMavenPublishNoclasspath() throws Exception {
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "-O", outFile.toString(),
				"--group=my.thing.right", examplesTestFolder.resolve("helloworld.java").toString());
		assertThat(result.err, matchesPattern("(?s).*Exported to.*target.*"));
		assertThat(
				outFile.toPath().resolve("my/thing/right/helloworld/999-SNAPSHOT/helloworld-999-SNAPSHOT.jar").toFile(),
				anExistingFile());
		assertThat(
				outFile.toPath().resolve("my/thing/right/helloworld/999-SNAPSHOT/helloworld-999-SNAPSHOT.pom").toFile(),
				anExistingFile());

	}

	@Test
	void testExportMavenPublishNoOutputdir() throws Exception {
		File outFile = jbangTempDir.resolve("target").toFile();
		// outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "-O", outFile.toString(),
				"--group=my.thing.right", examplesTestFolder.resolve("helloworld.java").toString());
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));

	}

	@Test
	void testExportMavenPublishNoGroup() throws Exception {
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force", "-O",
				outFile.toString(), examplesTestFolder.resolve("helloworld.java").toString());
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Add --group=<group id> and run again"));
	}

	@Test
	void testExportMavenPublishWithClasspath() throws Exception {
		Path outFile = mavenTempDir;
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"--group=g.a.v", examplesTestFolder.resolve("classpath_log.java").toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(outFile.resolve("g/a/v/classpath_log/999-SNAPSHOT/classpath_log-999-SNAPSHOT.jar").toFile(),
				anExistingFile());
		assertThat(outFile.resolve("g/a/v/classpath_log/999-SNAPSHOT/classpath_log-999-SNAPSHOT.pom").toFile(),
				anExistingFile());

		Files.walk(outFile.resolve("g"))
			.sorted(Comparator.reverseOrder())
			.map(Path::toFile)
			.forEach(File::delete);

	}

	@Test
	void testExportMavenPublishWithGAV() throws Exception {
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "-O", outFile.toString(),
				examplesTestFolder.resolve("quote.java").toString());
		assertThat(result.err, matchesPattern("(?s).*Exported to.*target.*"));
		assertThat(
				outFile.toPath().resolve("dev/jbang/itests/quote/999-SNAPSHOT/quote-999-SNAPSHOT.jar").toFile(),
				anExistingFile());
		assertThat(
				outFile.toPath().resolve("dev/jbang/itests/quote/999-SNAPSHOT/quote-999-SNAPSHOT.pom").toFile(),
				anExistingFile());

	}

	@Test
	void testExportMissingScript() throws Exception {
		CaptureResult<Integer> result = captureOutput(() -> JBang.execute("export", "local"));
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Missing required parameter"));
		assertThat(result.err, containsString("Usage:"));
	}

	@Test
	void testExportFatJar() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		String outFile = cwdDir.resolve("subdir/helloworld.jar").toString();
		CaptureResult<Integer> result = checkedRun("export", "fatjar", "-O", outFile, src);
		assertThat(result.err, matchesPattern("(?s).*Exported to.*helloworld.jar.*"));
		assertThat(new File(outFile), anExistingFile());
	}

	@Test
	void testExportGradleProjectFromJava() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/classpath_log.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'classpath_log'"));
	}

	@Test
	void testExportGradleRunTaskMatchesGradleCharset() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		String build = Util.readString(outFile.toPath().resolve("build.gradle"));
		// the //RUNTIME_OPTIONS stay in applicationDefaultJvmArgs...
		assertThat(build, containsString("applicationDefaultJvmArgs = ['-Dfoo=bar'"));
		// ...and the run task keeps them while adding the encoding flags
		assertThat(build, matchesPattern("(?s).*tasks\\.named\\('run'\\) \\{\\s*"
				+ "def enc = java\\.nio\\.charset\\.Charset\\.defaultCharset\\(\\)\\.name\\(\\)\\s*"
				+ "jvmArgs = application\\.applicationDefaultJvmArgs \\+ "
				+ "\\['-Dstdout\\.encoding=' \\+ enc, '-Dstderr\\.encoding=' \\+ enc\\]\\s*}.*"));
		// the flags must not leak into the start scripts generated by
		// installDist/distZip
		Matcher application = Pattern.compile("(?s)\napplication \\{.*?\n}").matcher(build);
		assertThat(application.find(), is(true));
		assertThat(application.group(), not(containsString("encoding")));
	}

	@Test
	void testExportGradleProjectWrapperInOutputDir() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		Path outDir = jbangTempDir.resolve("exports/gradleproject");
		CaptureResult<Integer> result = checkedRun("export", "gradle", "-O", outDir.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(outDir.resolve("gradlew").toFile(), anExistingFile());
		assertThat(outDir.resolve("gradlew.bat").toFile(), anExistingFile());
		assertThat(outDir.resolve("gradle/wrapper/gradle-wrapper.properties").toFile(), anExistingFile());
		assertThat(outDir.resolve("gradle/wrapper/gradle-wrapper.jar").toFile(), anExistingFile());
		if (!Util.isWindows()) {
			assertThat(Files.isExecutable(outDir.resolve("gradlew")), is(true));
		}
	}

	@Test
	@Disabled("Causes overly large file to be downloaded during testing")
	void testExportGradleProjectFromGroovy() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.groovy").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/groovy/classpath_log.groovy");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'classpath_log'"));
	}

	@Test
	@Disabled("Causes overly large file to be downloaded during testing")
	void testExportGradleProjectFromKotlin1() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.kt").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/kotlin/classpath_log.kt");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'classpath_log'"));
	}

	@Test
	@Disabled("Causes overly large file to be downloaded during testing")
	void testExportGradleProjectFromKotlin2() throws Exception {
		String src = examplesTestFolder.resolve("classpath_main.kt").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/kotlin/classpath_main.kt");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'Classpath_mainKt'"));
	}

	@Test
	void testExportGradleProjectWithGAV() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(),
				"-g", "dev.jbang.test", "-a", "app", "-v", "1.2.3", src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/classpath_log.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package ")));
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'classpath_log'"));
	}

	@Test
	void testExportGradleProjectWithBOM() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log_bom.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve(
					"src/main/java/classpath_log_bom.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package ")));
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation platform ('org.apache.logging.log4j:log4j-bom:2.24.3')"));
		assertThat(build, containsString("implementation 'org.apache.logging.log4j:log4j-api'"));
		assertThat(build, containsString("implementation 'org.apache.logging.log4j:log4j-core'"));
		assertThat(build, not(containsString("languageVersion = JavaLanguageVersion.of")));
		assertThat(build, containsString("mainClass = 'classpath_log_bom'"));
	}

	@Test
	void testExportGradleProjectWithReleaseAndLatest(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifact(repo, "rel", "1.0");
		writeTestArtifact(repo, "lat", "1.0");
		writeTestArtifact(repo, "spring", "1.0.RELEASE");
		Path src = temp.resolve("metaversions.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:rel:RELEASE\n"
				+ "//DEPS example:lat:LATEST\n"
				+ "//DEPS example:spring:1.0.RELEASE\n"
				+ "public class metaversions { public static void main(String... args) {} }\n");
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(),
				src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation 'example:rel:latest.release'"));
		assertThat(build, containsString("implementation 'example:lat:latest.integration'"));
		assertThat(build, containsString("implementation 'example:spring:1.0.RELEASE'"));
	}

	@Test
	void testExportGradleProjectWithTags() throws Exception {
		String src = examplesTestFolder.resolve("exporttags.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/exporttags.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(startsWith("package ")));

		Path src1Path = outFile.toPath()
			.resolve("src/main/java/Two.java");
		assertThat(src1Path.toFile(), anExistingFile());
		Path nested1Path = outFile.toPath()
			.resolve("src/main/java/nested/NestedOne.java");
		assertThat(nested1Path.toFile(), anExistingFile());
		Path nested2Path = outFile.toPath()
			.resolve("src/main/java/nested/NestedTwo.java");
		assertThat(nested2Path.toFile(), anExistingFile());
		Path otherPath = outFile.toPath()
			.resolve("src/main/java/othernested/OtherThree.java");
		assertThat(otherPath.toFile(), anExistingFile());

		Path res1Path = outFile.toPath()
			.resolve("src/main/resources/resource.properties");
		assertThat(res1Path.toFile(), anExistingFile());
		Path res2Path = outFile.toPath()
			.resolve("src/main/resources/renamed.properties");
		assertThat(res2Path.toFile(), anExistingFile());
		Path res3Path = outFile.toPath()
			.resolve("src/main/resources/META-INF/application.properties");
		assertThat(res3Path.toFile(), anExistingFile());

		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("description = 'some description'"));
		assertThat(build, containsString("implementation 'log4j:log4j:1.2.17'"));
		assertThat(build, containsString("languageVersion = JavaLanguageVersion.of"));
		assertThat(build, not(containsString("JavaLanguageVersion.of(8)")));
		assertThat(build, containsString("JavaLanguageVersion.of(11)"));
		assertThat(build, not(containsString("JavaLanguageVersion.of(17)")));
		assertThat(build, not(containsString("JavaLanguageVersion.of(21+)")));
		assertThat(build, containsString("mainClass = 'exporttags'"));
		assertThat(build, not(containsString("JavaLanguageVersion.of(11+)")));
	}

	@Test
	void testExportMavenProject() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/classpath_log.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package org.example.project.classpath_log;")));
		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, stringContainsInOrder(
				"<groupId>org.example.project</groupId>",
				"<artifactId>classpath_log</artifactId>",
				"<version>999-SNAPSHOT</version>",
				"<dependencies>",
				"<groupId>log4j</groupId>",
				"<artifactId>log4j</artifactId>",
				"<version>1.2.17</version>",
				"<mainClass>classpath_log</mainClass>"));
		assertThat(pom, not(containsString("<properties>")));
		assertThat(pom, not(containsString("<dependencyManagement>")));
		assertThat(pom, not(containsString("<repositories>")));
		assertThat(pom, not(containsString("<release>")));
	}

	@Test
	void testExportMavenProjectWrapperInOutputDir() throws Exception {
		String src = examplesTestFolder.resolve("helloworld.java").toString();
		Path outDir = jbangTempDir.resolve("exports/mavenproject");
		CaptureResult<Integer> result = checkedRun("export", "maven", "-O", outDir.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(outDir.resolve("mvnw").toFile(), anExistingFile());
		assertThat(outDir.resolve("mvnw.cmd").toFile(), anExistingFile());
		assertThat(outDir.resolve(".mvn/wrapper/maven-wrapper.properties").toFile(), anExistingFile());
		if (!Util.isWindows()) {
			assertThat(Files.isExecutable(outDir.resolve("mvnw")), is(true));
		}
	}

	@Test
	void testExportMavenProjectWithPackages() throws Exception {
		String src = examplesTestFolder.resolve("RootOne.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/RootOne.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package org.example.project.classpath_log;")));
		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, stringContainsInOrder(
				"<groupId>org.example.project</groupId>",
				"<artifactId>RootOne</artifactId>",
				"<version>999-SNAPSHOT</version>"));
		assertThat(pom, not(containsString("<dependencies>")));
		assertThat(pom, not(containsString("<properties>")));
		assertThat(pom, not(containsString("<dependencyManagement>")));
		assertThat(pom, not(containsString("<repositories>")));
	}

	@Test
	void testExportMavenProjectWithGAV() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(),
				"-g", "dev.jbang.test", "-a", "app", "-v", "1.2.3", src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/classpath_log.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package ")));
		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, stringContainsInOrder(
				"<groupId>dev.jbang.test</groupId>",
				"<artifactId>app</artifactId>",
				"<version>1.2.3</version>",
				"<dependencies>",
				"<groupId>log4j</groupId>",
				"<artifactId>log4j</artifactId>",
				"<version>1.2.17</version>",
				"<mainClass>classpath_log</mainClass>"));
		assertThat(pom, not(containsString("<properties>")));
		assertThat(pom, not(containsString("<dependencyManagement>")));
		assertThat(pom, not(containsString("<repositories>")));
		assertThat(pom, not(containsString("<release>")));
	}

	@Test
	void testExportMavenProjectWithBOM() throws Exception {
		String src = examplesTestFolder.resolve("classpath_log_bom.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		Path targetSrcPath = outFile.toPath()
			.resolve(
					"src/main/java/classpath_log_bom.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package org.example.project.classpath_log_bom;")));
		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, stringContainsInOrder(
				"<groupId>org.example.project</groupId>",
				"<artifactId>classpath_log_bom</artifactId>",
				"<version>999-SNAPSHOT</version>",
				"<dependencyManagement>",
				"<groupId>org.apache.logging.log4j</groupId>",
				"<artifactId>log4j-bom</artifactId>",
				"<version>2.24.3</version>",
				"<dependencies>",
				"<groupId>org.apache.logging.log4j</groupId>",
				"<artifactId>log4j-api</artifactId>",
				"<groupId>org.apache.logging.log4j</groupId>",
				"<artifactId>log4j-core</artifactId>",
				"<mainClass>classpath_log_bom</mainClass>"));
		assertThat(pom, not(containsString("<properties>")));
		assertThat(pom, not(containsString("<repositories>")));
	}

	@Test
	void testExportMavenProjectWithTags() throws Exception {
		String src = examplesTestFolder.resolve("exporttags.java").toString();
		File outFile = jbangTempDir.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(), src);
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path targetSrcPath = outFile.toPath()
			.resolve("src/main/java/exporttags.java");
		assertThat(targetSrcPath.toFile(), anExistingFile());
		String targetSrc = Util.readString(targetSrcPath);
		assertThat(targetSrc, not(containsString("package org.example.exporttags;")));

		Path src1Path = outFile.toPath()
			.resolve("src/main/java/Two.java");
		assertThat(src1Path.toFile(), anExistingFile());
		Path nested1Path = outFile.toPath()
			.resolve("src/main/java/nested/NestedOne.java");
		assertThat(nested1Path.toFile(), anExistingFile());
		Path nested2Path = outFile.toPath()
			.resolve("src/main/java/nested/NestedTwo.java");
		assertThat(nested2Path.toFile(), anExistingFile());
		Path otherPath = outFile.toPath()
			.resolve("src/main/java/othernested/OtherThree.java");
		assertThat(otherPath.toFile(), anExistingFile());

		Path res1Path = outFile.toPath()
			.resolve("src/main/resources/resource.properties");
		assertThat(res1Path.toFile(), anExistingFile());
		Path res2Path = outFile.toPath()
			.resolve("src/main/resources/renamed.properties");
		assertThat(res2Path.toFile(), anExistingFile());
		Path res3Path = outFile.toPath()
			.resolve("src/main/resources/META-INF/application.properties");
		assertThat(res3Path.toFile(), anExistingFile());

		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, stringContainsInOrder(
				"<groupId>org.example</groupId>",
				"<artifactId>exporttags</artifactId>",
				"<version>1.2.3</version>",
				"<description>some description</description>",
				"<dependencies>",
				"<groupId>log4j</groupId>",
				"<artifactId>log4j</artifactId>",
				"<version>1.2.17</version>",
				"<repositories>",
				"<id>jitpack</id>",
				"<url>https://jitpack.io/</url>"));
		assertThat(pom, containsString("<release>")); // Properties key may be in any order
		assertThat(pom, not(containsString("<release>8</release>")));
		assertThat(pom, containsString("<release>11</release>"));
		assertThat(pom, not(containsString("<release>17</release>")));
		assertThat(pom, not(containsString("<release>11+</release>")));
	}

	@Test
	void testExportFatjarFileDirConflict1(@TempDir Path temp) throws Exception {
		Util.writeString(temp.resolve("LICENSE"), "A dummy license file");
		Util.writeString(temp.resolve("src1.java"), "//FILES LICENSE");
		Util.writeString(temp.resolve("src2.java"), "//FILES LICENSE/LICENSE=LICENSE");
		Util.writeString(temp.resolve("src3.java"), "//FILES LICENSE/LICENSE/NESTED=LICENSE");
		Util.writeString(temp.resolve("src4.java"), "//FILES LICENSE/LICENSE/NESTED/NESTED=LICENSE");
		String code = "//DEPS src1.java src2.java src3.java src4.java\n";
		Path src = temp.resolve("test.java");
		Util.writeString(src, code);
		CaptureResult<Integer> result = checkedRun("export", "fatjar", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.err, containsString("[WARN] Skipping conflicting duplicate file vs directory:"));
	}

	@Test
	void testExportFatjarFileDirConflict2(@TempDir Path temp) throws Exception {
		Util.writeString(temp.resolve("LICENSE"), "A dummy license file");
		Util.writeString(temp.resolve("src1.java"), "//FILES LICENSE");
		Util.writeString(temp.resolve("src2.java"), "//FILES LICENSE/LICENSE=LICENSE");
		Util.writeString(temp.resolve("src3.java"), "//FILES LICENSE/LICENSE/NESTED=LICENSE");
		Util.writeString(temp.resolve("src4.java"), "//FILES LICENSE/LICENSE/NESTED/NESTED=LICENSE");
		String code = "//DEPS src2.java src3.java src4.java src1.java\n";
		Path src = temp.resolve("test.java");
		Util.writeString(src, code);
		CaptureResult<Integer> result = checkedRun("export", "fatjar", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.err, containsString("[WARN] Skipping conflicting duplicate file vs directory:"));
	}

	@Test
	void testExportFatjarSignatures(@TempDir Path temp) throws Exception {
		Util.writeString(temp.resolve("SIG"), "A dummy signature file");
		String code1 = "" +
				"//FILES META-INF/DUMMY.SF=SIG\n" +
				"//FILES META-INF/DUMMY.DSA=SIG\n" +
				"//FILES META-INF/DUMMY.RSA=SIG\n";
		Util.writeString(temp.resolve("src.java"), code1);
		String code2 = "//DEPS src.java\n";
		Path src = temp.resolve("test.java");
		Util.writeString(src, code2);
		CaptureResult<Integer> result = checkedRun("--verbose", "export", "fatjar", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.err, containsString("Removing signature file:"));
		assertThat(result.err, containsString("DUMMY.SF"));
		assertThat(result.err, containsString("DUMMY.DSA"));
		assertThat(result.err, containsString("DUMMY.RSA"));
	}

	@Test
	void testExportMavenRepoWithBOM(@TempDir Path temp) throws Exception {
		Path src = temp.resolve("bommain.java");
		Util.writeString(src, "//DEPS org.apache.logging.log4j:log4j-bom:2.24.3@pom\n"
				+ "//DEPS org.apache.logging.log4j:log4j-api\n"
				+ "public class bommain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/bommain/999-SNAPSHOT/bommain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<dependencyManagement>"));
		assertThat(pom, containsString("<artifactId>log4j-bom</artifactId>"));
		assertThat(pom, containsString("<version>2.24.3</version>"));
		assertThat(pom, containsString("<type>pom</type>"));
		assertThat(pom, containsString("<scope>import</scope>"));
		assertThat(pom, containsString("<artifactId>log4j-api</artifactId>"));
	}

	@Test
	void testExportMavenRepoOnlyDirectDependencies(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifact(repo, "direct", "1.0", "example", "transitive", "1.0");
		writeTestArtifact(repo, "transitive", "1.0");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:direct:1.0\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<artifactId>direct</artifactId>"));
		assertThat(pom, not(containsString("<artifactId>transitive</artifactId>")));
	}

	@Test
	void testExportMavenProjectWithBOM(@TempDir Path temp) throws Exception {
		Path src = temp.resolve("bommaven.java");
		Util.writeString(src, "//DEPS org.apache.logging.log4j:log4j-bom:2.24.3@pom\n"
				+ "//DEPS org.apache.logging.log4j:log4j-api\n"
				+ "public class bommaven { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "maven", "--force", "-O", outFile.toString(),
				src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("pom.xml");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<dependencyManagement>"));
		assertThat(pom, containsString("<artifactId>log4j-bom</artifactId>"));
		assertThat(pom, containsString("<type>pom</type>"));
		assertThat(pom, containsString("<scope>import</scope>"));
		assertThat(pom, containsString("<artifactId>log4j-api</artifactId>"));
		assertThat(pom, not(containsString("log4j-bom</artifactId>\n"
				+ "\t\t\t<scope>compile")));
	}

	@Test
	void testExportGradleProjectWithBOM(@TempDir Path temp) throws Exception {
		Path src = temp.resolve("bomgradle.java");
		Util.writeString(src, "//DEPS org.apache.logging.log4j:log4j-bom:2.24.3@pom\n"
				+ "//DEPS org.apache.logging.log4j:log4j-api\n"
				+ "public class bomgradle { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("target").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "gradle", "--force", "-O", outFile.toString(),
				src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path buildPath = outFile.toPath().resolve("build.gradle");
		assertThat(buildPath.toFile(), anExistingFile());
		String build = Util.readString(buildPath);
		assertThat(build, containsString("implementation platform ('"));
		assertThat(build, containsString("log4j-bom"));
		assertThat(build, containsString("implementation 'org.apache.logging.log4j:log4j-api"));
	}

	@Test
	void testExportMavenRepoWithSourceDep(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifact(repo, "real", "1.0");

		Path sub = temp.resolve("Sub.java");
		Util.writeString(sub, "public class Sub {}\n");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS Sub.java\n"
				+ "//DEPS example:real:1.0\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<artifactId>real</artifactId>"));
		assertThat(pom, not(containsString("Sub")));
	}

	@Test
	void testExportMavenRepoWithJitPackUrl(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifactWithGroup(repo, "com.github.testowner", "testrepo", "1.0");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS https://github.com/testowner/testrepo/tree/1.0\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<groupId>com.github.testowner</groupId>"));
		assertThat(pom, containsString("<artifactId>testrepo</artifactId>"));
		assertThat(pom, containsString("<version>1.0</version>"));
	}

	@Test
	void testExportMavenRepoWithFatjarType(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifact(repo, "direct", "1.0");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:direct:1.0@fatjar\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<artifactId>direct</artifactId>"));
		assertThat(pom, containsString("<version>1.0</version>"));
	}

	@Test
	void testExportMavenRepoWithRelocatedArtifact(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestArtifactWithGroup(repo, "example", "new-name", "1.0");
		writeRelocatedArtifact(repo, "example", "old-name", "1.0", "example", "new-name");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:old-name:1.0\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<artifactId>old-name</artifactId>"));
	}

	@Test
	void testExportMavenRepoSubProjectBom(@TempDir Path temp) throws Exception {
		Path repo = temp.resolve("repo");
		writeTestBom(repo, "example", "sub-bom", "1.0", "example", "sub-dep", "1.0");
		writeTestArtifactWithGroup(repo, "example", "sub-dep", "1.0");
		writeTestArtifactWithGroup(repo, "example", "main-dep", "2.0");

		Path sub = temp.resolve("Sub.java");
		Util.writeString(sub, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS example:sub-bom:1.0@pom\n"
				+ "//DEPS example:sub-dep\n"
				+ "public class Sub {}\n");

		Path src = temp.resolve("mymain.java");
		Util.writeString(src, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS Sub.java\n"
				+ "//DEPS example:main-dep:2.0\n"
				+ "public class mymain { public static void main(String... args) {} }\n");

		File outFile = temp.resolve("mavenrepo").toFile();
		outFile.mkdirs();
		CaptureResult<Integer> result = checkedRun("export", "mavenrepo", "--force",
				"-O", outFile.toString(), "--group=test.group", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		Path pomPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.pom");
		assertThat(pomPath.toFile(), anExistingFile());
		String pom = Util.readString(pomPath);
		assertThat(pom, containsString("<artifactId>main-dep</artifactId>"));
		// JBang applies the BOM of a source dependency to the whole project, so the
		// POM imports it. The dependencies of the source dependency stay out.
		assertThat(pom, containsString("<artifactId>sub-bom</artifactId>"));
		assertThat(pom, containsString("<scope>import</scope>"));
		assertThat(pom, not(containsString("sub-dep")));

		// A dependency without a version that only that BOM manages stays without a
		// version, as in the script. It is valid because the POM imports the BOM.
		Path src2 = temp.resolve("versionless.java");
		Util.writeString(src2, "//REPOS testrepo=" + repo.toUri() + "\n"
				+ "//DEPS Sub.java\n"
				+ "//DEPS example:sub-dep\n"
				+ "public class versionless { public static void main(String... args) {} }\n");
		for (String type : new String[] { "mavenrepo", "maven", "gradle" }) {
			File out = temp.resolve("out-" + type).toFile();
			out.mkdirs();
			assertThat(checkedRun("export", type, "--force", "-O", out.toString(), "--group=test.group",
					src2.toString()).result, equalTo(ExitException.EXIT_OK));
			String build;
			if ("mavenrepo".equals(type)) {
				build = Util.readString(out.toPath()
					.resolve("test/group/versionless/999-SNAPSHOT/versionless-999-SNAPSHOT.pom"));
			} else {
				build = Util.readString(out.toPath().resolve("maven".equals(type) ? "pom.xml" : "build.gradle"));
			}
			String compact = build.replaceAll("\\s+", "");
			if ("gradle".equals(type)) {
				assertThat(build, containsString("implementation platform ('example:sub-bom:1.0')"));
				assertThat(build, containsString("implementation 'example:sub-dep'"));
			} else {
				assertThat(type, compact, containsString("<artifactId>sub-bom</artifactId><version>1.0</version>"));
				assertThat(type, compact, containsString("<artifactId>sub-dep</artifactId><scope>compile</scope>"));
			}
		}

		Path jarPath = outFile.toPath().resolve("test/group/mymain/999-SNAPSHOT/mymain-999-SNAPSHOT.jar");
		assertThat(jarPath.toFile(), anExistingFile());
		try (JarInputStream jarStream = new JarInputStream(new FileInputStream(jarPath.toFile()))) {
			JarEntry entry;
			String jarPom = null;
			while ((entry = jarStream.getNextJarEntry()) != null) {
				if (entry.getName().endsWith("pom.xml")) {
					jarPom = new String(jarStream.readAllBytes(), StandardCharsets.UTF_8);
					break;
				}
			}
			assertThat("jar must contain a pom.xml", jarPom, is(notNullValue()));
			assertThat(jarPom, containsString("<artifactId>sub-bom</artifactId>"));
			assertThat(jarPom, containsString("<type>pom</type>"));
			assertThat(jarPom, containsString("<scope>import</scope>"));
		}
	}

	private static void writeTestArtifactWithGroup(Path repo, String groupId, String artifactId, String version)
			throws IOException {
		Path dir = Files.createDirectories(repo.resolve(groupId.replace('.', '/')).resolve(artifactId));
		Util.writeString(dir.resolve("maven-metadata.xml"),
				"<metadata><groupId>" + groupId + "</groupId><artifactId>" + artifactId + "</artifactId><versioning>"
						+ "<latest>" + version + "</latest><release>" + version + "</release>"
						+ "<versions><version>" + version + "</version></versions></versioning></metadata>");
		Path versionDir = Files.createDirectories(dir.resolve(version));
		Util.writeString(versionDir.resolve(artifactId + "-" + version + ".pom"),
				"<project><modelVersion>4.0.0</modelVersion><groupId>" + groupId + "</groupId><artifactId>"
						+ artifactId + "</artifactId><version>" + version + "</version></project>");
		try (JarOutputStream jar = new JarOutputStream(
				Files.newOutputStream(versionDir.resolve(artifactId + "-" + version + ".jar")))) {
		}
	}

	private static void writeRelocatedArtifact(Path repo, String groupId, String artifactId, String version,
			String newGroupId, String newArtifactId) throws IOException {
		Path dir = Files.createDirectories(repo.resolve(groupId.replace('.', '/')).resolve(artifactId));
		Util.writeString(dir.resolve("maven-metadata.xml"),
				"<metadata><groupId>" + groupId + "</groupId><artifactId>" + artifactId + "</artifactId><versioning>"
						+ "<latest>" + version + "</latest><release>" + version + "</release>"
						+ "<versions><version>" + version + "</version></versions></versioning></metadata>");
		Path versionDir = Files.createDirectories(dir.resolve(version));
		Util.writeString(versionDir.resolve(artifactId + "-" + version + ".pom"),
				"<project><modelVersion>4.0.0</modelVersion><groupId>" + groupId + "</groupId><artifactId>"
						+ artifactId + "</artifactId><version>" + version + "</version>"
						+ "<distributionManagement><relocation><groupId>" + newGroupId + "</groupId><artifactId>"
						+ newArtifactId + "</artifactId></relocation></distributionManagement></project>");
		try (JarOutputStream jar = new JarOutputStream(
				Files.newOutputStream(versionDir.resolve(artifactId + "-" + version + ".jar")))) {
		}
	}

	private static void writeTestBom(Path repo, String groupId, String artifactId, String version,
			String managedGroupId, String managedArtifactId, String managedVersion) throws IOException {
		Path dir = Files.createDirectories(repo.resolve(groupId.replace('.', '/')).resolve(artifactId));
		Util.writeString(dir.resolve("maven-metadata.xml"),
				"<metadata><groupId>" + groupId + "</groupId><artifactId>" + artifactId + "</artifactId><versioning>"
						+ "<latest>" + version + "</latest><release>" + version + "</release>"
						+ "<versions><version>" + version + "</version></versions></versioning></metadata>");
		Path versionDir = Files.createDirectories(dir.resolve(version));
		Util.writeString(versionDir.resolve(artifactId + "-" + version + ".pom"),
				"<project><modelVersion>4.0.0</modelVersion><groupId>" + groupId + "</groupId><artifactId>"
						+ artifactId + "</artifactId><version>" + version + "</version><packaging>pom</packaging>"
						+ "<dependencyManagement><dependencies><dependency><groupId>" + managedGroupId
						+ "</groupId><artifactId>" + managedArtifactId + "</artifactId><version>" + managedVersion
						+ "</version></dependency></dependencies></dependencyManagement></project>");
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "\n", "\r\n", "\r" })
	void testExportFatjarServiceFileMerging(String lineEnding, @TempDir Path temp) throws Exception {
		// Create two jars with overlapping META-INF/services/ entries
		String serviceFile = "META-INF/services/com.example.Service";

		Path jar1 = temp.resolve("dep1.jar");
		try (JarOutputStream jos = new JarOutputStream(new FileOutputStream(jar1.toFile()))) {
			jos.putNextEntry(new ZipEntry(serviceFile));
			jos.write(("com.example.Impl1" + lineEnding).getBytes(StandardCharsets.UTF_8));
			jos.closeEntry();
		}

		Path jar2 = temp.resolve("dep2.jar");
		try (JarOutputStream jos = new JarOutputStream(new FileOutputStream(jar2.toFile()))) {
			jos.putNextEntry(new ZipEntry(serviceFile));
			jos.write("com.example.Impl2".getBytes(StandardCharsets.UTF_8));
			jos.closeEntry();
		}

		// Create a script that depends on both jars
		String code = "//DEPS " + jar1.toAbsolutePath() + "\n"
				+ "//DEPS " + jar2.toAbsolutePath() + "\n"
				+ "public class svctest { public static void main(String... a) {} }\n";
		Path src = temp.resolve("svctest.java");
		Util.writeString(src, code);

		CaptureResult<Integer> result = checkedRun("export", "fatjar", src.toString());
		assertThat(result.result, equalTo(ExitException.EXIT_OK));

		// Verify the merged service file contains both implementations
		Path fatjar = cwdDir.resolve("svctest-fatjar.jar");
		assertThat(fatjar.toFile(), anExistingFile());

		try (JarInputStream jis = new JarInputStream(new FileInputStream(fatjar.toFile()))) {
			JarEntry entry;
			String serviceContent = null;
			while ((entry = jis.getNextJarEntry()) != null) {
				if (serviceFile.equals(entry.getName())) {
					byte[] buf = new byte[4096];
					int n = jis.read(buf);
					serviceContent = new String(buf, 0, n, StandardCharsets.UTF_8);
					break;
				}
			}
			assertThat("Service file should exist in fatjar", serviceContent, is(notNullValue()));
			assertThat("Service providers should be on separate lines",
					Arrays.asList(serviceContent.split("[\\r\\n]+")),
					contains("com.example.Impl1", "com.example.Impl2"));
		}
	}

}
