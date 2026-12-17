package dev.jbang.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static dev.jbang.ExitException.EXIT_EXECUTE;
import static dev.jbang.source.Project.ATTR_AGENT_CLASS;
import static dev.jbang.source.Project.ATTR_PREMAIN_CLASS;
import static dev.jbang.util.JavaUtil.defaultJdkManager;
import static dev.jbang.util.Util.writeString;
import static org.hamcrest.CoreMatchers.endsWith;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.hamcrest.MatcherAssert;
import org.hamcrest.collection.IsCollectionWithSize;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;

import dev.jbang.BaseTest;
import dev.jbang.Cache;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.catalog.Alias;
import dev.jbang.catalog.Catalog;
import dev.jbang.catalog.CatalogUtil;
import dev.jbang.net.TrustedSources;
import dev.jbang.resources.ResourceNotFoundException;
import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.resolvers.LiteralScriptResourceResolver;
import dev.jbang.source.BuildContext;
import dev.jbang.source.Builder;
import dev.jbang.source.CmdGenerator;
import dev.jbang.source.CmdGeneratorBuilder;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.source.Source;
import dev.jbang.source.buildsteps.JarBuildStep;
import dev.jbang.source.generators.JshCmdGenerator;
import dev.jbang.source.generators.NativeCmdGenerator;
import dev.jbang.source.sources.JavaSource;
import dev.jbang.util.CommandBuffer;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.NetUtil;
import dev.jbang.util.Util;
import dev.jbang.util.WarTestFixtures;

public class TestRun extends BaseTest {

	@Test
	void testHelloWorld() throws IOException {
		testHelloWorld(true);
	}

	@Test
	void testHelloWorldTwice() throws IOException {
		testHelloWorld(true);
		testHelloWorld(false);
	}

	void testHelloWorld(boolean first) throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		String extracp = examplesTestFolder.resolve("hellojar.jar").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--deps", "info.picocli:picocli:4.6.3",
				"--cp", extracp, arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(arg);
		BuildContext ctx = BuildContext.forProject(code);

		assertThat(Files.exists(ctx.getJarFile()), equalTo(!first));

		String result = Project.codeBuilder(ctx).build().build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, endsWith("helloworld"));
		assertThat(result, containsString("classpath"));
		assertThat(result, matchesRegex(".*helloworld\\.java\\.[a-z0-9]+.helloworld\\.jar.*"));
		assertThat(result, containsString("picocli-4.6.3.jar"));
		assertThat(result, containsString("hellojar.jar"));
		assertThat(result, containsString("-Dfoo=bar"));
		assertThat(result, containsString(CommandBuffer.escapeShellArgument("-Dbar=aap noot mies", Util.getShell())));
		// Make sure the opts only appear once
		assertThat(result.replaceFirst(Pattern.quote("-Dfoo=bar"), ""),
				not(containsString("-Dfoo=bar")));
		assertThat(result.replaceFirst(Pattern.quote("-Dbar=aap noot mies"), ""),
				not(containsString("-Dbar=aap noot mies")));
		// Make sure the opts only appear unquoted
		assertThat(result,
				not(containsString(
						CommandBuffer.escapeShellArgument("-Dfoo=bar -Dbar=aap noot mies", Util.getShell()))));
		// assertThat(result, containsString("--source 11"));
	}

	@Test
	void testHelloWorldAlias() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		Path cat = examplesTestFolder.resolve("jbang-catalog.json").toAbsolutePath();
		Run run = JBang.parseCommand("run", "--catalog", cat.toString(), "helloworld");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.catalog(cat.toFile());
		String result = run.updateGeneratorForRun(pb.build("helloworld").codeBuilder().build()).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, endsWith("helloworld"));
		assertThat(result, containsString("classpath"));
		assertThat(result, containsString(".jar"));
		assertThat(result, containsString("-Dfoo=bar"));
		assertThat(result, containsString(CommandBuffer.escapeShellArgument("-Dbar=aap noot mies", Util.getShell())));
		assertThat(result, containsString("-showversion"));
		// Make sure the opts only appear once
		assertThat(result.replaceFirst(Pattern.quote("-Dfoo=bar"), ""),
				not(containsString("-Dfoo=bar")));
		assertThat(result.replaceFirst(Pattern.quote("-Dbar=aap noot mies"), ""),
				not(containsString("-Dbar=aap noot mies")));
		assertThat(result.replaceFirst(Pattern.quote("-showversion"), ""),
				not(containsString("-showversion")));
		// Make sure the opts only appear unquoted
		assertThat(result,
				not(containsString(
						CommandBuffer.escapeShellArgument("-Dfoo=bar -Dbar=aap noot mies", Util.getShell()))));
		// assertThat(result, containsString("--source 11"));
	}

	@Test
	void testHelloWorldShell() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.jsh").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result,
				matchesPattern("^.*jshell(.exe(\\^\")?)? --execution=local -J--add-modules=ALL-SYSTEM --startup.*$"));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString(arg));
		assertThat(result.split(Pattern.quote(arg), -1).length, equalTo(2));
		assertThat(result, not(containsString("--source 11")));
		assertThat(result, containsString("--startup=DEFAULT"));
		assertThat(result, matchesPattern(".*--startup=[^ ]*helloworld.jsh.*"));
		assertThat(result, not(containsString("blah")));
		assertThat(result, containsString("jbang_exit_"));
	}

	@Test
	void testNestedDeps() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("ec.jsh").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "-s", arg, "-c", "Collector2.class");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(
				LiteralScriptResourceResolver.stringToResourceRef(null, "Collector2.class", null));

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result,
				matchesPattern(
						"^.*jshell(.exe(\\^\")?)? --execution=local -J--add-modules=ALL-SYSTEM (\\^\\\")?--class-path=.*(\\^\\\")? (\\^\\\")?-J--class-path=.*(\\^\\\")? --startup=DEFAULT (\\^\\\")?--startup.*$"));
		assertThat(result, containsString("eclipse-collections-api"));
	}

	@Test
	void testCodeWithArgs() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		Path hw = examplesTestFolder.resolve("helloworld.java");
		String hwtxt = Util.readFileContent(hw);
		Run run = JBang.parseCommand("run", "-c", hwtxt, "firstarg");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(
				LiteralScriptResourceResolver.stringToResourceRef(null, hwtxt, null));

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)?.*$"));
		assertThat(result, containsString("firstarg"));
	}

	@Test
	void testMarkdown() throws IOException {
		String arg = examplesTestFolder.resolve("readme.md").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)?.+--class-path=.*figlet.*? --startup.*$"));
	}

	@Test
	void testMarkdownWithMainMethod() throws IOException {
		Path readme = jbangTempDir.resolve("readme.md");
		writeString(readme,
				"```java\nclass Readme {\n    public static void main(String... args) {\n        System.out.println(\"Hello\");\n    }\n}\n```\n");

		Run run = JBang.parseCommand("run", readme.toString());
		Project prj = run.createProjectBuilderForRun().build(readme.toString());
		CmdGeneratorBuilder genb = Project.codeBuilder(BuildContext.forProject(prj)).build();

		String result = run.updateGeneratorForRun(genb).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\\\")?)? .*$"));
		assertThat(result, containsString("Readme"));
	}

	@Test
	void testMarkdownWithUnnamedMainMethod() throws Exception {
		assumeTrue(JavaUtil.getCurrentMajorJavaVersion() >= 25);
		Path readme = jbangTempDir.resolve("readme.md");
		writeString(readme,
				"```java\nvoid main() {\n    System.out.println(\"Hello unnamed\");\n}\n```\n");

		CaptureResult<Integer> result = checkedRun(readme.toString());

		// markdown with a main method must be built as a java app (jar), not run via
		// jshell
		assertThat(result.out, containsString("-classpath"));
		assertThat(result.out, containsString(".jar"));
		assertThat(result.out, not(containsString("jshell")));
	}

	@Test
	void testMarkdownWindows() throws IOException {
		Path readmeFileOrg = examplesTestFolder.resolve("readme.md");
		String readmeText = Util.readString(readmeFileOrg);

		Path readmeFileWin = jbangTempDir.resolve("readme.md");
		Files.write(readmeFileWin, readmeText.replace("\n", "\r\n").getBytes());

		String arg = readmeFileWin.toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)?.+--class-path=.*figlet.*? --startup.*$"));
	}

	@Test
	void testRemoteMarkdown() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/readme.md"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBodyFile("readme.md")
				.withBody(
						Util.readString(examplesTestFolder.resolve("readme.md")))));

		wms.start();
		String arg = "http://localhost:" + wms.port() + "/readme.md";
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)?.+--class-path=.*figlet.*? --startup.*$"));
	}

	@Test
	void testEmptyInteractiveShell(@TempDir File dir) throws IOException {

		environmentVariables.clear("JAVA_HOME");
		Run run = JBang.parseCommand("run", "a");

		File empty = new File(dir, "empty.jsh");
		empty.createNewFile();

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(empty.toString());

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result,
				matchesPattern("^.*jshell(.exe(\\^\")?)? --execution=local -J--add-modules=ALL-SYSTEM --startup.*$"));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString("empty.jsh"));
		assertThat(result, not(containsString("--source 11")));
		assertThat(result, containsString("--startup=DEFAULT"));
		assertThat(result, matchesPattern(".*--startup=[^ ]*empty.jsh.*"));
	}

	@Test
	void testForceShell() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("hellojsh").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--jsh", arg, "helloworld");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result,
				matchesPattern("^.*jshell(.exe(\\^\")?)? --execution=local -J--add-modules=ALL-SYSTEM --startup.*$"));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString("hellojsh"));
		assertThat(result, not(containsString("--source 11")));
		assertThat(result, containsString("--startup=DEFAULT"));
		assertThat(result, matchesPattern(".*--startup=[^ ]*hellojsh.*"));
		assertThat(result, containsString("jbang_exit_"));
	}

	@Test
	void testHelloWorldJar() throws IOException {

		environmentVariables.clear("JAVA_HOME");

		String jar = examplesTestFolder.resolve("hellojar.jar").toAbsolutePath().toString();

		Run run = JBang.parseCommand("run", "--deps", "info.picocli:picocli:4.6.3",
				"--cp", "dummy.jar", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();
		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)?.*"));
		assertThat(code.getMainClass(), not(nullValue()));

		assertThat(result, containsString("picocli-4.6.3.jar"));
		assertThat(result, containsString("dummy.jar"));
		assertThat(result, containsString("hellojar.jar"));

		assertThat(code.getResourceRef().getFile().toString(), equalTo(jar));
		assertThat(code.isExecutableArchive(), equalTo(true));

		run.doCall();
	}

	@Test
	void testJarViaHttps(@TempDir Path tdir) throws IOException {

		String jar = "https://repo1.maven.org/maven2/io/joshworks/runnable-jar/0.2/runnable-jar-0.2.jar";

		try {
			TrustedSources.instance().add(jar, tdir.resolve("test.trust").toFile());

			environmentVariables.clear("JAVA_HOME");
			Run run = JBang.parseCommand("run", jar);

			ProjectBuilder pb = run.createProjectBuilderForRun();
			Project code = pb.build(jar);

			String cmdline = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

			assertThat(cmdline, not(containsString("https")));

			assertThat(cmdline, not(containsString(".jar.java")));

		} finally {
			TrustedSources.instance().remove(Collections.singletonList(jar), tdir.resolve("test.trust").toFile());
		}
	}

	@Test
	void testHelloWorldGAVWithNoMain() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		assertThat(code.getResourceRef().getFile().toString(),
				matchesPattern(".*" + Pattern.quote(mavenTempDir.getFileName().toString()) + ".*codegen-4.6.3.jar"));

		ExitException e = Assertions.assertThrows(ExitException.class,
				() -> run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate());

		assertThat(e.getMessage(), startsWith("No main class"));
		assertThat(e.getMessage(), containsString("- picocli.codegen.docgen.manpage.ManPageGenerator"));
	}

	@Test
	void testGAVDependenciesAreResolvedOnceWhenFresh() throws Exception {
		environmentVariables.clear("JAVA_HOME");
		Util.setFresh(true);

		CaptureResult<Project> result = captureOutput(() -> {
			Run run = JBang.parseCommand("run", "--fresh", "info.picocli:picocli-codegen:4.6.3");
			Project project = run.createProjectBuilderForRun().build("info.picocli:picocli-codegen:4.6.3");
			BuildContext.forProject(project).resolveClassPath();
			return project;
		});

		assertThat(result.err.split("Resolving dependencies\\.\\.\\.", -1).length - 1, equalTo(1));
	}

	@Test
	void testHelloWorldGAVInteractiveWithNoMain() throws IOException {

		environmentVariables.clear("JAVA_HOME");

		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", "-i", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		assertThat(code.getResourceRef().getFile().toString(),
				matchesPattern(".*" + Pattern.quote(mavenTempDir.getFileName().toString()) + ".*codegen-4.6.3.jar"));

		String result = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();
		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)?.*"));
		assertThat(code.getMainClass(), nullValue());

		assertThat(code.isExecutableArchive(), equalTo(true));

		run.doCall();
	}

	@Test
	void testHelloWorldGAVWithAMainViaAlias(@TempDir File jbangTempDir, @TempDir File testTempDir) throws IOException {

		final String aliases = "{\n" +
				"  \"aliases\": {\n" +
				"    \"qcli\": {\n" +
				"      \"script-ref\": \"com.github.lalyos:jfiglet:0.0.8\"\n" +
				"    }\n" +
				"  }\n" +
				"}";

		environmentVariables.set("JBANG_DIR", jbangTempDir.getPath());
		Files.write(jbangTempDir.toPath().resolve(Catalog.JBANG_CATALOG_JSON), aliases.getBytes());

		environmentVariables.clear("JAVA_HOME");
		String jar = "qcli";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		assertThat(code.getResourceRef().getFile().toString(), matchesPattern(".*.jar"));

		String cmd = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		if (Util.getShell() == Util.Shell.bash) {
			assertThat(cmd, matchesPattern(".*jfiglet-0.0.8.jar.*"));
		} else {
			// TODO On Windows the command is using an @file, we should parse
			// the name, read the file and assert against it contents.
		}

		assertThat(code.getMainClass(), equalTo("com.github.lalyos.jfiglet.JFiglet"));

	}

	@Test
	void testHelloWorldGAVWithAMain() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "org.eclipse.jgit:org.eclipse.jgit.pgm:5.9.0.202009080501-r";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		assertThat(code.getResourceRef().getFile().toString(),
				matchesPattern(
						".*" + Pattern.quote(mavenTempDir.getFileName().toString()) + ".*eclipse.jgit.pgm.*.jar"));

		run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		assertThat(code.getMainClass(), equalTo("org.eclipse.jgit.pgm.Main"));

	}

	@Test
	void testGAVJarIsOnTheClassPathOnce() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "com.github.lalyos:jfiglet:0.0.9";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		String cmd = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		assertThat(cmd.split(Pattern.quote("jfiglet-0.0.9.jar"), -1).length - 1, equalTo(1));
	}

	@Test
	void testHelloWorldGAVWithExplicitMainClass() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", "--main",
				"picocli.codegen.aot.graalvm.ReflectionConfigGenerator", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		String cmd = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		assertThat(code.getMainClass(), nullValue());
		assertThat(cmd, endsWith("picocli.codegen.aot.graalvm.ReflectionConfigGenerator"));

		assertThat(code.getResourceRef().getFile().toString(),
				matchesPattern(".*" + Pattern.quote(mavenTempDir.getFileName().toString()) + ".*codegen-4.6.3.jar"));

		assertThat(cmd, matchesPattern(".* -classpath .*picocli-4.6.3.jar.*"));
		assertThat(cmd, not(containsString(" -jar ")));
	}

	@Test
	void testHelloWorldGAVWithModule() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", "--module=", "--main",
				"picocli.codegen.aot.graalvm.ReflectionConfigGenerator", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		String cmd = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		assertThat(code.getMainClass(), nullValue());
		assertThat(cmd, endsWith("info.picocli.codegen/picocli.codegen.aot.graalvm.ReflectionConfigGenerator"));

		assertThat(code.getResourceRef().getFile().toString(),
				matchesPattern(".*" + Pattern.quote(mavenTempDir.getFileName().toString()) + ".*codegen-4.6.3.jar"));

		assertThat(cmd, matchesPattern(".* -p .*picocli-4.6.3.jar.*"));
		assertThat(cmd, not(containsString(" -jar ")));
	}

	@Test
	void testAliasWithRepo(@TempDir File output) throws IOException {
		final String aliases = "{\n" +
				"  \"aliases\": {\n" +
				"    \"aliaswithrepo\": {\n" +
				"      \"script-ref\": \"dummygroup:dummyart:0.1\",\n" +
				"      \"repositories\": [ \"https://dummyrepo\" ]\n" +
				"    }\n" +
				"  }\n" +
				"}";

		environmentVariables.set("JBANG_DIR", jbangTempDir.toString());
		Files.write(jbangTempDir.resolve(Catalog.JBANG_CATALOG_JSON), aliases.getBytes());

		Run run = JBang.parseCommand("run", "aliaswithrepo");

		ProjectBuilder pb = run.createProjectBuilderForRun();

		try {
			pb.build("aliaswithrepo");
			fail("Should have thrown exception");
		} catch (ExitException ex) {
			StringWriter sw = new StringWriter();
			ex.printStackTrace(new PrintWriter(sw));
			assertThat(sw.toString(), containsString(
					"Could not transfer artifact dummygroup:dummyart:pom:0.1 from/to https://dummyrepo"));
		}
	}

	void testGAVWithExtraDeps() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "org.eclipse.jgit:org.eclipse.jgit.pgm:5.9.0.202009080501-r";
		String extracp = examplesTestFolder.resolve("hellojar.jar").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--deps", "info.picocli:picocli:4.6.3",
				"--cp", extracp, jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		assertThat(code.getResourceRef().getFile().toString(), matchesPattern(".*\\.m2.*eclipse.jgit.pgm.*.jar"));

		String result = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();

		assertThat(result, containsString("picocli-4.6.3.jar"));
		assertThat(result, containsString("hellojar.jar"));
	}

	@Test
	void testHelloWorldShellNoExit() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.jsh").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--interactive", arg,
				"blah");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)? .*$"));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString("helloworld.jsh"));
		assertThat(result, not(containsString("--source 11")));
		assertThat(result, containsString("--startup=DEFAULT"));
		assertThat(result, matchesPattern(".*--startup=[^ ]*helloworld.jsh.*"));
		assertThat(result, not(containsString("blah")));
		assertThat(result, not(containsString("jbang_exit_")));
	}

	@Test
	void testWithSourcesShell() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("main.jsh").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result,
				matchesPattern("^.*jshell(.exe(\\^\")?)? --execution=local -J--add-modules=ALL-SYSTEM --startup.*$"));
		assertThat(result, containsString("funcs.jsh"));
		assertThat(result, containsString("main.jsh"));
		assertThat(result, containsString("--startup=DEFAULT"));
		assertThat(result, containsString("jbang_exit_"));
	}

	@Test
	void testDebug() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--debug", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, containsString("helloworld.java"));
		assertThat(result, containsString("classpath"));
//		assertThat(result, containsString(" --source 11 "));
		assertThat(result, containsString("jdwp"));
		assertThat(result, not(containsString("  ")));
	}

	@Test
	void testDebugHost() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--debug=server=n", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, containsString("helloworld.java"));
		assertThat(result, containsString("classpath"));
		assertThat(result, containsString("-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=4004"));
		assertThat(result, not(containsString("  ")));
	}

	@Test
	void testDebugHostWithCustomPort() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--debug=5000", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, containsString("helloworld.java"));
		assertThat(result, containsString("classpath"));
		assertThat(result, containsString("-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=5000"));
		assertThat(result, not(containsString("  ")));
	}

	@Test
	void testDependencies() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("classpath_example.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, containsString("classpath_example.java"));
//		assertThat(result, containsString(" --source 11 "));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString("classpath"));
		assertThat(result, containsString("log4j"));
	}

	@Test
	void testDependenciesInteractive() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("classpath_example.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--interactive", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*jshell(.exe(\\^\")?)? .*$"));
		assertThat(result, (containsString("classpath_example.java")));
//		assertThat(result, containsString(" --source 11 "));
		assertThat(result, not(containsString("  ")));
		assertThat(result, containsString("classpath"));
		assertThat(result, containsString("log4j"));
		assertThat(result, not(endsWith(arg)));
	}

	@Test
	void testProperties() throws IOException {

		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("classpath_example.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "-Dwonka=panda", "-Dquoted=see this",
				arg, "-Dafter=wonka");

		assertThat(run.userParams.size(), is(1));

		assertThat(run.dependencyInfoMixin.getProperties().size(), is(2));

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, containsString("-Dwonka=panda"));
		if (Util.isWindows()) {
			assertThat(result, containsString("^\"-Dquoted=see^ this^\""));
		} else {
			assertThat(result, containsString("'-Dquoted=see this'"));
		}
		String[] split = result.split("example.java");
		assertEquals(2, split.length);
		assertThat(split[0], not(containsString("after=wonka")));
		assertThat(split[1], containsString("after=wonka"));
	}

	@Test
	void testURLPrepare() throws IOException {

		String url = examplesTestFolder.resolve("classpath_example.java").toFile().toURI().toString();

		ProjectBuilder ppb = Project.builder();
		Project pre = ppb.build(url);

		MatcherAssert.assertThat(Util.readString(pre.getResourceRef().getFile()),
				containsString("Logger.getLogger(classpath_example.class);"));

		Run run = JBang.parseCommand("run", url);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(url);

		String s = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(s, not(containsString("file:")));
	}

	@Test
	public void testMetaCharacters() throws IOException {
		String url = examplesTestFolder.resolve("classpath_example.java").toFile().toURI().toString();
		Run run = JBang.parseCommand("run", url, " ~!@#$%^&*()-+\\:;'`<>?/,.{}[]\"");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(url);

		String s = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();
		if (Util.isWindows()) {
			assertThat(s, containsString("^\"^ ~^!@#$^%^^^&*^(^)-+\\:;'`^<^>?/,.{}[]\\^\"^\""));
		} else {
			assertThat(s, containsString("' ~!@#$%^&*()-+\\:;'\\''`<>?/,.{}[]\"'"));
		}
	}

	@Test
	void testDependenciesWithRanges() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("classpath_log_grab_with_ranges.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(arg);

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, containsString("reload4j-1.2.18.5.jar"));
	}

	@Test
	void testURLPrepareDoesNotExist() throws IOException {

		String url = examplesTestFolder.resolve("classpath_example.java.dontexist").toFile().toURI().toString();

		assertThrows(ResourceNotFoundException.class, () -> Project.builder().build(url));
	}

	@Test
	void testCreateJar(@TempDir Path rootdir) throws IOException {

		Path dir = rootdir.resolve("content");

		File basedir = dir.resolve("a/b/c").toFile();
		boolean mkdirs = basedir.mkdirs();
		assert (mkdirs);
		File classfile = new File(basedir, "mymain.class");
		classfile.setLastModified(System.currentTimeMillis());
		classfile.createNewFile();
		assert (classfile.exists());

		Path out = rootdir.resolve("content.jar");

		Source src = new JavaSource(ResourceRef.forLiteral(""), null);
		Project prj = Project.builder().build(src);
		prj.setMainClass("wonkabear");

		JarBuildStep.createJar(prj, dir, out);

		try (JarFile jf = new JarFile(out.toFile())) {

			assertThat(Collections.list(jf.entries()), IsCollectionWithSize.hasSize(6));

			assertThat(jf.getManifest().getMainAttributes().getValue(Attributes.Name.MAIN_CLASS), equalTo("wonkabear"));

			assert (Files.exists(out));
		}

	}

	@Test
	void testGenArgs() {

		Map<String, String> properties = new HashMap<>();

		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(), properties),
				equalTo("String[] args = {  }"));

		assertThat(JshCmdGenerator.generateArgs(Collections.singletonList("one"), properties),
				equalTo("String[] args = { \"one\" }"));

		assertThat(JshCmdGenerator.generateArgs(Arrays.asList("one", "two"), properties),
				equalTo("String[] args = { \"one\", \"two\" }"));

		assertThat(JshCmdGenerator.generateArgs(Arrays.asList("one", "two", "three \"quotes\""), properties),
				equalTo("String[] args = { \"one\", \"two\", \"three \\\"quotes\\\"\" }"));

		properties.put("value", "this value");
		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(), properties),
				equalTo("String[] args = {  }\nSystem.setProperty(\"value\",\"this value\");"));

	}

	@Test
	void testGenArgsEscapesProperties() {

		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(),
				Collections.singletonMap("dir", "C:\\temp\\new")),
				equalTo("String[] args = {  }\nSystem.setProperty(\"dir\",\"C:\\\\temp\\\\new\");"));

		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(),
				Collections.singletonMap("msg", "say \"hi\"")),
				equalTo("String[] args = {  }\nSystem.setProperty(\"msg\",\"say \\\"hi\\\"\");"));

		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(),
				Collections.singletonMap("a\\b", "x")),
				equalTo("String[] args = {  }\nSystem.setProperty(\"a\\\\b\",\"x\");"));

		assertThat(JshCmdGenerator.generateArgs(Collections.emptyList(),
				Collections.singletonMap("plain.key", "plain value")),
				equalTo("String[] args = {  }\nSystem.setProperty(\"plain.key\",\"plain value\");"));

	}

	@Test
	void testBuildPom(@TempDir File output) throws IOException, ParserConfigurationException, SAXException {

		String base = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n" +
				"//DEPS info.picocli:picocli:4.6.3\n" +
				"//GAV dev.jbang.tests:aclass\n" +
				"\n" +
				"import static java.lang.System.*;\n" +
				"\n" +
				"public class aclass {\n" +
				"\n" +
				"    public static void main(String... args) {\n" +
				"        out.println(\"Hello \" + (args.length>0?args[0]:\"World\"));\n" +
				"    }\n" +
				"}\n";

		Path f = output.toPath().resolve("aclass.java");

		writeString(f, base);

		Project prj = Project.builder().build(f);
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainClass(), equalTo("aclass"));

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {
			Path fileToExtract = fileSystem.getPath("META-INF/maven/dev/jbang/tests/pom.xml");

			ByteArrayOutputStream s = new ByteArrayOutputStream();

			Files.copy(fileToExtract, s);

			String xml = s.toString("UTF-8");

			assertThat(xml, not(containsString("NOT")));

			DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
			DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
			Document doc = dBuilder.parse(new InputSource(new StringReader(xml)));

			assertThat(doc, hasXPath("/project/dependencies/dependency"));
		}

	}

	@Test
	void testDualClasses(@TempDir File output) throws IOException, ParserConfigurationException, SAXException {

		String base = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n" +
				"// //DEPS <dependency1> <dependency2>\n" +
				"\n" +
				"import static java.lang.System.*;\n" +
				"\n" +
				"class firstclass {\n" +
				"\n" +
				"}\n" +
				"\n" +
				"public class dualclass {\n" +
				"\n" +
				"    public static void main(String... args) {\n" +
				"        out.println(\"Hello \" + (args.length>0?args[0]:\"World\"));\n" +
				"    }\n" +
				"}\n";

		Path f = output.toPath().resolve("dualclass.java");

		Util.writeString(f, base);

		Project prj = Project.builder().build(f);
		prj.codeBuilder().build();

		assertThat(prj.getMainClass(), equalTo("dualclass"));

	}

	@Test
	void testShExtension(@TempDir File output) throws IOException {
		String base = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n" +
				"// //DEPS <dependency1> <dependency2>\n" +
				"\n" +
				"import static java.lang.System.*;\n" +
				"\n" +
				"class firstclass {\n" +
				"\n" +
				"}\n" +
				"\n" +
				"public class dualclass {\n" +
				"\n" +
				"    public static void main(String... args) {\n" +
				"        out.println(\"Hello \" + (args.length>0?args[0]:\"World\"));\n" +
				"    }\n" +
				"}\n";

		File f = new File(output, "dualclass.sh");

		Util.writeString(f.toPath(), base);

		String arg = f.getAbsolutePath();
		Run run = JBang.parseCommand("run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);
		prj.codeBuilder().build();

		assertThat(prj.getMainClass(), equalTo("dualclass"));

	}

	// started failing 403 when run in github...
	/*
	 * @Test
	 *
	 * @DisabledIfEnvironmentVariable(named = "GITHUB_WORKFLOW", matches = ".*")
	 *
	 * @Ignore("started failing when running locally - 403") void
	 * testFetchFromGitLab(@TempDir Path dir) throws IOException {
	 *
	 * Path x = NetUtil.downloadFile(
	 * "https://gitlab.com/maxandersen/jbang-gitlab/-/raw/HEAD/helloworld.java",
	 * dir.toFile()); assertEquals(x.getFileName().toString(), "helloworld.java"); }
	 */

	@Test
	void testFetchFromGist(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL("https://gist.github.com/maxandersen/590b8a0e824faeb3ee7ddfad741ce842");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "checklabeler.java");
	}

	@Test
	void testFetchFromGistWithFilename(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL(
				"https://gist.github.com/tivrfoa/503c88fb5123b1000c37a3f2832d4773#file-file2-java");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "file2.java");
	}

	@Test
	void testFetchFromGistWithDashInFilename(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL(
				"https://gist.github.com/tivrfoa/503c88fb5123b1000c37a3f2832d4773#file-dash-test-java");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "dash-test.java");
	}

	// TODO It doesn't work because it's not from a trusted source.
	// FIX: This test should be added to JBang
	// @Test
	// void testFetchFromGistReferencingAnotherURL(@TempDir Path dir) throws
	// IOException {

	// Script script = BaseScriptCommand.prepareScript(
	// "https://gist.github.com/tivrfoa/39a0dee0ef32a75a064fe9c59c2bd68a",
	// new ArrayList<>(), new HashMap<>(), new ArrayList<>(), new ArrayList<>());

	// assertEquals(script.getResolvedSourcePaths().size(), 1);
	// assertEquals(script.getResolvedSourcePaths().get(0).getFileName().toString(),
	// "t3.java");
	// }

	@Test
	void testFetchjshFromGist(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL("https://gist.github.com/maxandersen/d4fa63eb16d8fc99448d37b10c7d8980");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "hello.jsh");
	}

	@Test
	void testFetchjshFromGistWithFilename(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL(
				"https://gist.github.com/tivrfoa/503c88fb5123b1000c37a3f2832d4773#file-file3-jsh");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "file3.jsh");
	}

	@Test
	void testFetchjshFromGistWithDashInFilename(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL(
				"https://gist.github.com/tivrfoa/503c88fb5123b1000c37a3f2832d4773#file-java-shell-script-jsh");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals(x.getFileName().toString(), "java-shell-script.jsh");
	}

	@Test
	void testNotThere() throws IOException {

	}

	@Test
	void testFetchFromRedirected(@TempDir Path dir) throws IOException {
		String url = "https://git.io/JLyV8";
		Path x = Util.swizzleContent(url, NetUtil.downloadFile(url, dir));
		assertEquals(x.getFileName().toString(), "helloworld.java");

		String s = Util.readString(x);

		assertThat("should be redirect thus no html tag", s, not(containsString("html>")));

	}

	@Test
	void testFetchFromGistWithoutUsername(@TempDir Path dir) throws IOException {

		String u = Util.swizzleURL("https://gist.github.com/590b8a0e824faeb3ee7ddfad741ce842");

		Path x = NetUtil.downloadFile(u, dir);
		assertEquals("checklabeler.java", x.getFileName().toString());
	}

	@Test
	@Disabled("twitter stopped supporting non-javascript get")
	void testFetchFromTwitter(@TempDir Path dir) throws IOException {

		verifyHello("https://twitter.com/maxandersen/status/1266329490927616001", dir);
	}

	@Test
	@Disabled("Service doesn't seem very stable")
	void testFetchFromBluesky(@TempDir Path dir) throws IOException {

		verifyHello("https://bsky.app/profile/maxandersen.xam.dk/post/3lb2vbnfpns24", dir, false);
	}

	@Test
	void testFetchFromMastdon(@TempDir Path dir) throws IOException {
		verifyHello("https://mastodon.social/@maxandersen/109361828562755062", dir);
		verifyHello("https://fosstodon.org/@jbangdev/109367735752497165", dir);
	}

	/*
	 * carbon gist rate limited so it fails
	 *
	 * @Test void testFetchFromCarbon(@TempDir Path dir) throws IOException {
	 *
	 * verifyHello("https://carbon.now.sh/ae51bf967c98f31a13cba976903030d5", dir); }
	 */

	private void verifyHello(String url, Path dir) throws IOException {
		verifyHello(url, dir, true);
	}

	private void verifyHello(String url, Path dir, boolean expectFile) throws IOException {
		String u = Util.swizzleURL(url);
		Path x = Util.swizzleContent(u, NetUtil.downloadFile(u, dir));
		if (expectFile) {
			assertEquals("hello.java", x.getFileName().toString());
		}
		String java = Util.readString(x);
		assertThat(java, containsString("//DEPS"));
		assertThat(java, not(containsString("&gt;")));
		assertThat(java, containsString("\n"));
	}

	@Test
	@Disabled("twitter stopped supporting non-javascript get")
	void testTwitterjsh(@TempDir Path dir) throws IOException {
		String u = Util.swizzleURL("https://twitter.com/maxandersen/status/1266904846239752192");
		Path x = Util.swizzleContent(u, NetUtil.downloadFile(u, dir));
		assertEquals("1266904846239752192.jsh", x.getFileName().toString());
		String java = Util.readString(x);
		assertThat(java, startsWith("//DEPS"));
		assertThat(java, not(containsString("&gt;")));
		assertThat(java, containsString("\n"));
		assertThat(java, containsString("/exit"));

	}

	@Test
	void testSwizzle(@TempDir Path dir) throws IOException {

		assertThat(
				Util.swizzleURL("https://github.com/jbangdev/jbang/blob/HEAD/examples/helloworld.java"),
				equalTo("https://raw.githubusercontent.com/jbangdev/jbang/HEAD/examples/helloworld.java"));

		assertThat(
				Util.swizzleURL("https://gitlab.com/jbangdev/jbang-gitlab/-/blob/HEAD/helloworld.java"),
				equalTo("https://gitlab.com/jbangdev/jbang-gitlab/-/raw/HEAD/helloworld.java"));

		assertThat(
				Util.swizzleURL("https://bitbucket.org/Shoeboom/test/src/HEAD/helloworld.java"),
				equalTo("https://bitbucket.org/Shoeboom/test/raw/HEAD/helloworld.java"));

	}

	@Test
	void testCDSNotPresent() {
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", arg);

		assert (run.runMixin.getCds() == null);
	}

	@Test
	void testCDSPresentOnCli() throws IOException {
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--cds", arg);

		assert (run.runMixin.getCds() != null);
		assert (run.runMixin.getCds());
	}

	@Test
	void testCDSPresentInSource(@TempDir Path output) throws Exception {
		String source = "//CDS\nclass cds { }";
		Path p = output.resolve("cds.java");
		writeString(p, source);

		Run run = JBang.parseCommand("run", p.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project code = pb.build(p);

		if (JavaUtil.getCurrentMajorJavaVersion() >= 13) {
			String commandLine = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();
			assertThat(commandLine, containsString("-XX:ArchiveClassesAtExit="));
		} else {
			CaptureResult<String> cap = captureOutput(
					() -> run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate());
			assertThat(cap.err, containsString("ClassDataSharing can only be used on Java versions 13 and later"));
		}
	}

	@Test
	void testCDSCreatesArchiveFolderForJar() throws IOException {
		assumeTrue(JavaUtil.getCurrentMajorJavaVersion() >= 13);
		String jar = examplesTestFolder.resolve("hellojar.jar").toAbsolutePath().toString();

		Run run = JBang.parseCommand("run", "--cds", jar);
		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project prj = pb.build(jar);
		Path jsaDir = BuildContext.forProject(prj).getJsaFile().getParent();
		assertThat(Files.exists(jsaDir), is(false));

		String commandLine = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(commandLine, containsString("-XX:ArchiveClassesAtExit="));
		assertThat(Files.isDirectory(jsaDir), is(true));
	}

	@Test
	void testNoCDSPresent() {
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--no-cds", arg);

		assert (run.runMixin.getCds() != null);
		assert (!run.runMixin.getCds());
	}

	String agent = "//JAVAAGENT Can-Redefine-Classes=false Can-Retransform-Classes\n" +
			"public class Agent {\n" +
			"public static void premain(String xyz) { };\n" +
			"public static void agentmain(String xyz, java.lang.instrument.Instrumentation inst) { };" +
			"" +
			"}";

	String preagent = "//JAVAAGENT\n" +
			"public class Agent {\n" +
			"public static void premain(String xyz) { };\n" +
			"" +
			"}";

	@Test
	void testAgent(@TempDir Path output) throws IOException {
		Path p = output.resolve("Agent.java");
		writeString(p, agent);

		Build build = JBang.parseCommand("build", p.toFile().getAbsolutePath());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(p.toFile().getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainSource().isAgent(), is(true));

		assertThat(prj.getManifestAttributes().get(ATTR_AGENT_CLASS), is("Agent"));
		assertThat(prj.getManifestAttributes().get(ATTR_PREMAIN_CLASS), is("Agent"));

		try (JarFile jf = new JarFile(ctx.getJarFile().toFile())) {
			Attributes attrs = jf.getManifest().getMainAttributes();
			assertThat(attrs.getValue("Premain-class"), equalTo("Agent"));
			assertThat(attrs.getValue("Can-Retransform-Classes"), equalTo("true"));
			assertThat(attrs.getValue("Can-Redefine-Classes"), equalTo("false"));
		}

	}

	@Test
	void testpreAgent(@TempDir Path output) throws IOException {
		Path p = output.resolve("Agent.java");
		writeString(p, preagent);

		Build build = JBang.parseCommand("build", p.toFile().getAbsolutePath());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(p.toFile().getAbsolutePath());
		prj.codeBuilder().build();

		assertThat(prj.getMainSource().isAgent(), is(true));

		assertThat(prj.getManifestAttributes().get(ATTR_AGENT_CLASS), is(nullValue()));
		assertThat(prj.getManifestAttributes().get(ATTR_PREMAIN_CLASS), is("Agent"));

	}

	@Test
	void testJavaAgentWithOptionParsing(@TempDir File output) throws IOException {

		String base = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n" +
				"// //DEPS <dependency1> <dependency2>\n" +
				"//JAVAAGENT\n" +
				"\n" +
				"import static java.lang.System.*;\n" +
				"\n" +
				"class firstclass {\n" +
				"\n" +
				"}\n" +
				"\n" +
				"public class dualclass {\n" +
				"\n" +
				"    public static void main(String... args) {\n" +
				"        out.println(\"Hello \" + (args.length>0?args[0]:\"World\"));\n" +
				"    }\n" +
				"}\n";

		Path agentFile = output.toPath().resolve("agent.java");
		Util.writeString(agentFile, base.replace("dualclass", "agent"));

		Path mainFile = output.toPath().resolve("main.java");
		Util.writeString(mainFile, base.replace("dualclass", "main"));

		Run run = JBang.parseCommand("run",
				"--javaagent=" + agentFile.toAbsolutePath() + "=optionA",
				"--javaagent=org.jboss.byteman:byteman:4.0.13",
				mainFile.toAbsolutePath().toString());

		assertThat(run.runMixin.getJavaAgentSlots().containsKey(agentFile.toAbsolutePath().toString()), is(true));
		assertThat(run.runMixin.getJavaAgentSlots().get(agentFile.toAbsolutePath().toString()), equalTo("optionA"));

		ProjectBuilder pb = run.createProjectBuilderForRun().mainClass("fakemain");
		Project prj = pb.build(mainFile);
		Project ass1 = pb.build(agentFile);
		BuildContext ctx = BuildContext.forProject(prj);

		assertThat(ass1.getMainSource().isAgent(), is(true));

		run.buildAgents(ctx);

		CmdGeneratorBuilder bgen = CmdGenerator.builder(prj);
		String result = run.updateGeneratorForRun(bgen).build().generate();

		assertThat(result, containsString("-javaagent"));
		assertThat(result, containsString("=optionA"));
		assertThat(result, containsString("byteman"));
		assertThat(result, not(containsString("null")));
	}

	@Test
	void testJavaAgentParsing() {
		Run run = JBang.parseCommand("run", "--javaagent=xyz.jar", "wonka.java");

		assertThat(run.runMixin.getJavaAgentSlots(), hasKey("xyz.jar"));
	}

	@Test
	void testJavaAgentViaGAV() {
		Run run = JBang.parseCommand("run",
				"--javaagent=org.jboss.byteman:byteman:4.0.13", "wonka.java");

		assertThat(run.runMixin.getJavaAgentSlots(), hasKey("org.jboss.byteman:byteman:4.0.13"));
	}

	@Test
	void testAssertions() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Run run = JBang.parseCommand("run", "--ea", f.getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(f.getAbsolutePath());

		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("-ea"));
	}

	@Test
	void testSystemAssertions() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Run run = JBang.parseCommand("run", "--esa", "--main",
				"fakemain",
				f.getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(f.getAbsolutePath());

		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("-esa"));
	}

	@Test
	void testEnablePreviewInSource(@TempDir Path output) throws Exception {
		String source = "//PREVIEW\nclass cds { }";
		Path p = output.resolve("cds.java");
		writeString(p, source);

		Run run = JBang.parseCommand("run", p.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");
		Project code = pb.build(p);

		String commandLine = run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate();
		assertThat(commandLine, containsString("--enable-preview"));
	}

	@Test
	void testEnablePreview() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Run run = JBang.parseCommand("run", "--enable-preview", "--main",
				"fakemain",
				f.getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(f.getAbsolutePath());

		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("--enable-preview"));
	}

	@Test
	void testEnablePreviewJsh() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Run run = JBang.parseCommand("run", "--enable-preview", "-i", "--main",
				"fakemain",
				f.getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(f.getAbsolutePath());

		BuildContext ctx = BuildContext.forProject(prj, null);
		CmdGeneratorBuilder genb = Project.codeBuilder(ctx).build();

		String cmdline = run.updateGeneratorForRun(genb).build().generate();

		assertThat(cmdline, containsString("--enable-preview"));
		assertThat(cmdline, containsString("-C--enable-preview"));
		assertThat(cmdline, containsString("-J--enable-preview"));
	}

	@Test
	void testEnablePreviewJava() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Run run = JBang.parseCommand("run", "--enable-preview", "--main",
				"fakemain",
				f.getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(f.getAbsolutePath());

		BuildContext ctx = BuildContext.forProject(prj, null);
		CmdGeneratorBuilder genb = Project.codeBuilder(ctx).build();

		String cmdline = run.updateGeneratorForRun(genb).build().generate();

		assertThat(cmdline, containsString("--enable-preview"));
		assertThat(cmdline, not(containsString("-C--enable-preview")));
		assertThat(cmdline, not(containsString("-J--enable-preview")));
	}

	@Test
	void testFilePresentB() throws IOException {
		File f = examplesTestFolder.resolve("resource.java").toFile();

		Project prj = Project.builder().build(f.getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainClass(), equalTo("resource"));

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {

			Arrays.asList("resource.properties", "renamed.properties", "META-INF/application.properties")
				.forEach(path -> {
					try {
						Path fileToExtract = fileSystem.getPath(path);

						ByteArrayOutputStream s = new ByteArrayOutputStream();
						Files.copy(fileToExtract, s);
						String xml = s.toString("UTF-8");
						assertThat(xml, not(containsString("message=hello")));
					} catch (Exception e) {
						fail(e);
					}
				});

		}

	}

	@Test
	void testFileNotPresent() throws IOException {
		File f = examplesTestFolder.resolve("brokenresource.java").toFile();

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(f.getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		assertThat(prj.getMainSourceSet().getResources().size(), equalTo(1));
		assertThat(prj.getMainSourceSet().getResources().get(0).getSource().exists(), is(false));

		ResourceNotFoundException root = assertThrows(ResourceNotFoundException.class,
				() -> Project.codeBuilder(ctx).build());
		assertThat(root.toString(), containsString("'resourcethatdoesnotexist.properties"));
		assertThat(root.toString(), containsString("brokenresource.java"));
	}

	@Test
	void testMultiSources() throws IOException {
		Cache.clearCache(Cache.CacheClass.jars);
		File f = examplesTestFolder.resolve("one.java").toFile();

		Project prj = Project.builder().build(f.getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainClass(), equalTo("one"));

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {
			Arrays.asList("one.class", "Two.class", "gh_release_stats.class", "fetchlatestgraalvm.class")
				.forEach(path -> {
					try {
						Path fileToExtract = fileSystem.getPath(path);
						ByteArrayOutputStream s = new ByteArrayOutputStream();
						Files.copy(fileToExtract, s);
						// String xml = s.toString("UTF-8");
						// assertThat(xml, );
					} catch (Exception e) {
						fail(e);
					}
				});

		}

		assertThat("duplication of deps fixed", ctx.resolveClassPath().getArtifacts(), hasSize(7));
	}

	@Test
	void testMultiResources() throws IOException {
		Cache.clearCache(Cache.CacheClass.jars);
		File f = examplesTestFolder.resolve("resources.java").toFile();

		Project prj = Project.builder().build(f.getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainClass(), equalTo("resources"));

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {
			Arrays.asList("resources.class", "resource.properties", "test.properties")
				.forEach(path -> {
					try {
						Path fileToExtract = fileSystem.getPath(path);
						ByteArrayOutputStream s = new ByteArrayOutputStream();
						Files.copy(fileToExtract, s);
					} catch (Exception e) {
						fail(e);
					}
				});

		}
	}

	@Test
	void testMultiResourcesMounted() throws IOException {
		Cache.clearCache(Cache.CacheClass.jars);
		File f = examplesTestFolder.resolve("resourcesmnt.java").toFile();

		Project prj = Project.builder().build(f.getAbsolutePath());
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		assertThat(prj.getMainClass(), equalTo("resourcesmnt"));

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {
			Arrays.asList("resourcesmnt.class", "somedir/resource.properties", "somedir/test.properties")
				.forEach(path -> {
					try {
						Path fileToExtract = fileSystem.getPath(path);
						ByteArrayOutputStream s = new ByteArrayOutputStream();
						Files.copy(fileToExtract, s);
					} catch (Exception e) {
						fail(e);
					}
				});

		}
	}

	@Test
	void multiSourcesHttp() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/sub/one.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("//SOURCES two.java\n" +
						"public class one {" +
						"public static void main(String... args) {" +
						"System.out.println(new two());" +
						"}" +
						"}")));

		wms.stubFor(WireMock.get(urlEqualTo("/sub/two.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("//SOURCES three.java\n" +
						"public class two {" +
						" static { three.hi(); }" +
						" public String toString() { return \"two for two\"; }" +
						"}")));

		wms.stubFor(WireMock.get(urlEqualTo("/sub/three.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("//SOURCES **/*.java\n" +
						"public class three {" +
						" public static void hi() { System.out.println(\"hi\"); }" +
						"}")));
		wms.start();

		String url = "http://localhost:" + wms.port() + "/sub/one.java";
		Project.builder().build(url).codeBuilder().build();
	}

	String script = "" +
			"class One {\n" +
			"}" +
			"class Two {\n" +
			"public static void main(String... args) { };\n" +
			"}" +
			"class Three {\n" +
			"}";

	@Test
	void testMultiSourcesNonPublic(@TempDir Path output) throws IOException {
		Path p = output.resolve("script");
		writeString(p, script);

		Build build = JBang.parseCommand("build", p.toFile().getAbsolutePath());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(p.toFile().getAbsolutePath());
		prj.codeBuilder().build();

		assertThat(prj.getMainClass(), equalTo("Two"));

	}

	String ambigiousScript = "" +
			"class One {\n" +
			"public static void main(String... args) { };\n" +
			"}" +
			"class Two {\n" +
			"public static void main(String... args) { };\n" +
			"}" +
			"class Three {\n" +
			"public static void main(String... args) { };\n" +
			"}";

	@Test
	void testMultiSourcesNonPublicAmbigious(@TempDir Path output) throws IOException {
		Path p = output.resolve("script");
		writeString(p, ambigiousScript);

		Build build = JBang.parseCommand("build", p.toFile().getAbsolutePath());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(p.toFile().getAbsolutePath());
		prj.codeBuilder().build();

		assertThat(prj.getMainClass(), equalTo("One"));

	}

	@Test
	void testMultiSourcesNonPublicMakeNonAmbigious(@TempDir Path output) throws IOException {
		Path p = output.resolve("script");
		writeString(p, ambigiousScript);

		Build build = JBang.parseCommand("build", "-m", "Three",
				p.toFile().getAbsolutePath());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(p.toFile().getAbsolutePath());
		prj.codeBuilder().build();

		assertThat(prj.getMainClass(), equalTo("Three"));

	}

	@Test
	void testAdditionalSources() throws IOException {
		String mainFile = examplesTestFolder.resolve("foo.java").toString();
		String incFile = examplesTestFolder.resolve("bar/Bar.java").toString();

		Build build = JBang.parseCommand("build", "-s", incFile, mainFile);

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(mainFile);
		BuildContext ctx = BuildContext.forProject(prj);

		new JavaSource.JavaAppBuilder(ctx) {
			@Override
			protected Builder<Project> getCompileBuildStep() {
				return new JavaCompileBuildStep() {
					@Override
					protected void runCompiler(List<String> optionList) {
						assertThat(optionList, hasItem(mainFile));
						assertThat(optionList, hasItem(incFile));
						// Skip the compiler
					}
				};
			}
		}.setFresh(true).build();
	}

	@Test
	void testAdditionalResources() throws IOException {
		Util.setCwd(examplesTestFolder);
		Path mainFile = Paths.get("foo.java");
		Path resFile = Paths.get("res/resource.properties");

		Build build = JBang.parseCommand("build", "--files", resFile.toString(), mainFile.toString());

		ProjectBuilder pb = build.createProjectBuilderForBuild();
		Project prj = pb.build(mainFile.toString());
		BuildContext ctx = BuildContext.forProject(prj);

		new JavaSource.JavaAppBuilder(ctx) {
			@Override
			protected Builder<Project> getCompileBuildStep() {
				return new JavaCompileBuildStep() {
					@Override
					protected void runCompiler(List<String> optionList) {
						assertThat(optionList, hasItem(endsWith(File.separator + "foo.java")));
						// Skip the compiler
					}
				};
			}

			@Override
			protected Builder<Project> getJarBuildStep() {
				return new JarBuildStep(ctx) {
					@Override
					public Project build() {
						Project project = ctx.getProject();
						assertThat(project.getMainSourceSet().getResources().size(), is(1));
						List<String> ps = project.getMainSourceSet()
							.getResources()
							.stream()
							.map(r -> r.getSource().getFile().toString())
							.collect(Collectors.toList());
						assertThat(ps, hasItem(endsWith("resource.properties")));
						return project;
					}
				};
			}
		}.setFresh(true).build();
	}

	WireMockServer wms;

	@BeforeEach
	void setupMock() {
		wms = new WireMockServer(options().dynamicPort());
	}

	@AfterEach
	void tearDown() {
		wms.stop();
	}

	@Test
	void filesHttp() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/sub/one.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("//FILES index.html\n" +
						"public class one {" +
						"public static void main(String... args) {" +
						"System.out.println(\"Hello\");" +
						"}" +
						"}")));

		wms.stubFor(WireMock.get(urlEqualTo("/sub/index.html"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("<h1>Yay!</hi>")));

		wms.start();

		String url = "http://localhost:" + wms.port() + "/sub/one.java";
		Project prj = Project.builder().build(url);
		BuildContext ctx = BuildContext.forProject(prj);

		Project.codeBuilder(ctx).build();

		try (FileSystem fileSystem = FileSystems.newFileSystem(ctx.getJarFile(), (ClassLoader) null)) {
			Arrays.asList("one.class", "index.html")
				.forEach(path -> {
					try {
						Path fileToExtract = fileSystem.getPath(path);
						ByteArrayOutputStream s = new ByteArrayOutputStream();
						Files.copy(fileToExtract, s);
						// String xml = s.toString("UTF-8");
						// assertThat(xml, );
					} catch (Exception e) {
						fail(e);
					}
				});

		}
	}

	@Test
	void testExtensionlessHttp() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/sub/one"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("\n" +
						"public class one {" +
						"public static void main(String... args) {" +
						"System.out.println(new one());" +
						"}" +
						"}")));

		wms.start();

		String url = "http://localhost:" + wms.port() + "/sub/one";
		Project.builder().build(url).codeBuilder().build();
	}

	@Test
	void testDefaultApp(@TempDir File dir) throws IOException {

		String base = "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n" +
				"import static java.lang.System.*;\n" +
				"\n" +
				"public class main {\n" +
				"\n" +
				"    public static void main(String... args) {\n" +
				"        out.println(\"Default app\");\n" +
				"    }\n" +
				"}\n";

		File f = new File(dir, "main.java");

		Util.writeString(f.toPath(), base);

		Project.builder().build(dir.toPath().toString()).codeBuilder().build();
	}

	@Test
	void testNoDefaultApp(@TempDir File dir) throws IOException {

		ExitException e = assertThrows(ExitException.class,
				() -> Project.builder().build(dir.toPath().toString()));

		assertThat(e.getMessage(), containsString("is a directory and no default application"));

	}

	@Test
	void testDefaultHttpApp() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/sub/one/main.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("\n" +
						"public class main {" +
						"public static void main(String... args) {" +
						"System.out.println(new main());" +
						"}" +
						"}")));

		wms.start();

		String url = "http://localhost:" + wms.port() + "/sub/one/";
		Project.builder().build(url).codeBuilder().build();
	}

	@Test
	void testNoDefaultHttpApp() throws IOException {

		wms.stubFor(WireMock.get(urlEqualTo("/sub/one/other.java"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("\n" +
						"public class main {" +
						"public static void main(String... args) {" +
						"System.out.println(new main());" +
						"}" +
						"}")));

		wms.start();
		assertThrows(ResourceNotFoundException.class,
				() -> Project.builder().build("http://localhost:" + wms.port() + "/sub/one/"));

	}

	@Test
	void testJFRPresent() throws IOException {
		String arg = new File(examplesTestFolder.toFile(), "helloworld.java").getAbsolutePath();
		Run run = JBang.parseCommand("run", "--jfr", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("helloworld.jfr"));
		// testing it does not go to cache by accident
		assertThat(line.split("helloworld.jfr")[0], not(containsString(Settings.getCacheDir().toString())));

	}

	@Test
	void testJVMOpts() throws IOException {
		String arg = new File(examplesTestFolder.toFile(), "helloworld.java").getAbsolutePath();
		Run run = JBang.parseCommand("run", "--runtime-option=--show-version", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString(" --show-version "));
	}

	@Test
	void testJVMOptsShortAttached() throws IOException {
		String arg = new File(examplesTestFolder.toFile(), "helloworld.java").getAbsolutePath();
		Run run = JBang.parseCommand("run", "-R-Xmx4G", "-R-Xms2G", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("-Xmx4G"));
		assertThat(line, containsString("-Xms2G"));
	}

	@Test
	void testJVMOptsShortSpace() throws IOException {
		String arg = new File(examplesTestFolder.toFile(), "helloworld.java").getAbsolutePath();
		Run run = JBang.parseCommand("run", "-R", "-Xmx4G", "-R", "-Xms2G", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("-Xmx4G"));
		assertThat(line, containsString("-Xms2G"));
	}

	@Test
	void testJVMOptsShortEquals() throws IOException {
		String arg = new File(examplesTestFolder.toFile(), "helloworld.java").getAbsolutePath();
		Run run = JBang.parseCommand("run", "-R=-Xmx4G", "-R=-Xms2G", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(arg);
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("-Xmx4G"));
		assertThat(line, containsString("-Xms2G"));
	}

	@Test
	void testJavaFXViaFileDeps() throws IOException {
		Path fileref = examplesTestFolder.resolve("SankeyPlotTestWithDeps.java").toAbsolutePath();

		// todo fix so --deps can use system properties
		Run run = JBang.parseCommand("run",
				fileref.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(fileref.toString());
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("org/openjfx".replace("/", File.separator)));
	}

	@Test
	void testJavaFXViaCommandLineDeps() throws IOException {
		Path fileref = examplesTestFolder.resolve("SankeyPlotTest.java").toAbsolutePath();

		// todo fix so --deps can use system properties
		Run run = JBang.parseCommand("run",
				"--deps", "org.openjfx:javafx-graphics:17:mac",
				"--deps", "org.openjfx:javafx-controls:17:mac",
				"--deps", "eu.hansolo.fx:charts:RELEASE",
				fileref.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(fileref.toString());
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("org/openjfx".replace("/", File.separator)));
	}

	@Test
	void testJavaFXViaCommandLineDepsUsingCommas() throws IOException {
		Path fileref = examplesTestFolder.resolve("SankeyPlotTest.java").toAbsolutePath();

		// todo fix so --deps can use system properties
		Run run = JBang.parseCommand("run",
				"--deps",
				"org.openjfx:javafx-graphics:17:mac,org.openjfx:javafx-controls:17:mac,eu.hansolo.fx:charts:RELEASE",
				fileref.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(fileref.toString());
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString("org/openjfx".replace("/", File.separator)));
	}

	@Test
	void testJavaFXMagicPropertyViaCommandline() throws IOException {
		Path fileref = examplesTestFolder.resolve("SankeyPlotTest.java").toAbsolutePath();

		// todo fix so --deps can use system properties
		Run run = JBang.parseCommand("run",
				// use the running JDK so we don't trigger a JDK download
				"--java", String.valueOf(JavaUtil.getCurrentMajorJavaVersion()),
				"--deps", "org.openjfx:javafx-graphics:17:${os.detected.jfxname}",
				"--deps", "org.openjfx:javafx-controls:17:${os.detected.jfxname}",
				"--deps", "eu.hansolo.fx:charts:RELEASE",
				fileref.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		pb.mainClass("fakemain");

		Project prj = pb.build(fileref.toString());
		String line = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(line, containsString(" --module-path "));

	}

	@Test
	void testScriptCliReposAndDeps(@TempDir File output) throws IOException {
		String base = "" +
				"public class test {\n" +
				"    public static void main(String... args) {\n" +
				"        System.out.println(\"Hello World\"));\n" +
				"    }\n" +
				"}\n";

		File f = new File(output, "test.java");
		Util.writeString(f.toPath(), base);

		String arg = f.getAbsolutePath();
		Run run = JBang.parseCommand("run", "--repos", "https://dummyrepo", "--deps",
				"dummygroup:dummyart:0.1", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);

		try {
			prj.codeBuilder().build();
			fail("Should have thrown exception");
		} catch (ExitException ex) {
			StringWriter sw = new StringWriter();
			ex.printStackTrace(new PrintWriter(sw));
			assertThat(sw.toString(), containsString(
					"Could not transfer artifact dummygroup:dummyart:pom:0.1 from/to https://dummyrepo"));
		}
	}

	@Test
	void testGAVCliReposAndDepsSingleRepo(@TempDir File output) throws IOException {
		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", "--repos", "https://dummyrepo", "--deps",
				"dummygroup:dummyart:0.1", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();

		try {
			pb.build(jar);
			fail("Should have thrown exception");
		} catch (ExitException ex) {
			StringWriter sw = new StringWriter();
			ex.printStackTrace(new PrintWriter(sw));
			assertThat(sw.toString(), containsString(
					"Could not transfer artifact info.picocli:picocli-codegen:pom:4.6.3 from/to https://dummyrepo"));
		}
	}

	@Test
	void testGAVCliReposAndDepsTwoRepos(@TempDir File output) throws IOException {
		String jar = "info.picocli:picocli-codegen:4.6.3";

		Run run = JBang.parseCommand("run", "--repos", "mavencentral", "--repos",
				"https://dummyrepo", "--deps",
				"dummygroup:dummyart:0.1", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();

		try {
			pb.build(jar);
			fail("Should have thrown exception");
		} catch (ExitException ex) {
			StringWriter sw = new StringWriter();
			ex.printStackTrace(new PrintWriter(sw));
			assertThat(sw.toString(), containsString(
					"Could not transfer artifact dummygroup:dummyart:pom:0.1 from/to https://dummyrepo"));
		}
	}

	@Test
	void testMissingSource() throws IOException {
		Run run = JBang.parseCommand("run", "-s", "missing.jsh", "-i");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		try {
			pb.build(LiteralScriptResourceResolver.stringToResourceRef(null, "", null));
			fail("Should have thrown exception");
		} catch (ExitException ex) {
			StringWriter sw = new StringWriter();
			ex.printStackTrace(new PrintWriter(sw));
			assertThat(sw.toString(), containsString(
					"Script or alias could not be found or read: 'missing.jsh'"));
		}
	}

	@Test
	void testBuildTwiceWithCliDeps(@TempDir Path output) throws IOException {
		String script = "" +
				"//REPOS acme=https://repo1.maven.org/maven2/\n" +
				"public class script { public static void main(String... args) {} }";
		Path p = output.resolve("script.java");
		writeString(p, script);

		Build build = JBang.parseCommand("build", p.toFile().getAbsolutePath());
		build.doCall();

		Run run = JBang.parseCommand("run", "--deps", "org.example:dummy:1", p.toFile().getAbsolutePath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(p.toString());

		try {
			run.updateGeneratorForRun(code.codeBuilder().build()).build().generate();
			fail("Should have thrown exception");
		} catch (ExitException e) {
			// Walk the full cause chain for the repo name — the message may
			// appear at different nesting levels depending on the resolver
			String fullMessage = collectMessages(e);
			assertThat(fullMessage, containsString("acme"));
			assertThat(fullMessage, not(containsString("mavencentral=")));
		}
	}

	@Test
	void testBuildMissingScript() throws Exception {
		CaptureResult<Integer> result = captureOutput(() -> JBang.execute("build"));
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Missing required parameter"));
		assertThat(result.err, containsString("Usage:"));
	}

	@Test
	void testRunMissingScript() throws Exception {
		CaptureResult<Integer> result = captureOutput(() -> JBang.execute("run"));
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Missing required parameter"));
		assertThat(result.err, containsString("Usage:"));
	}

	@Test
	void testReposWorksWithFresh() throws IOException {
		File f = Util.getCwd().resolve("classpath_example.java").toFile();

		String content = ""
				+ "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?\n"
				+ "\n"
				+ "//DEPS log4j:log4j:1.2.17\n"
				+ "\n"
				+ "import org.apache.log4j.Logger;\n"
				+ "import org.apache.log4j.BasicConfigurator;\n"
				+ "\n"
				+ "import java.util.Arrays;\n"
				+ "\n"
				+ "class classpath_example {\n"
				+ "\n"
				+ "	static final Logger logger = Logger.getLogger(classpath_example.class);\n"
				+ "\n"
				+ "	public static void main(String[] args) {\n"
				+ "		BasicConfigurator.configure();\n"
				+ "		logger.info(\"Welcome to jbang\");\n"
				+ "	}\n"
				+ "}";
		Util.writeString(f.toPath(), content);

		Run run = JBang.parseCommand("run", "--fresh", "--repos", "central", f.getPath());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(f.getPath());
		String result = run.updateGeneratorForRun(code.codeBuilder().build()).build().generate();

		assertThat(result, containsString("log4j-1.2.17.jar"));
	}

	@Test
	void testForceJavaVersion() throws IOException {
		int v = defaultJdkManager().getJdk(null).majorVersion();
		String arg = examplesTestFolder.resolve("java4321.java").toAbsolutePath().toString();
		Run run = JBang.parseCommand("run", "--java", "" + v, arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(arg);
		assertThat(code.getJavaVersion(), equalTo("" + v));
	}

	@Test
	void testBuildJbangProject() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.resolve("build.jbang").toAbsolutePath().toString();
		Run run = JBang.parseCommand("--preview", "run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);
		BuildContext ctx = BuildContext.forProject(prj);

		new JavaSource.JavaAppBuilder(ctx) {
			@Override
			protected Builder<Project> getCompileBuildStep() {
				return new JavaCompileBuildStep() {
					@Override
					protected void runCompiler(List<String> optionList) throws IOException {
						// Make sure the file "build.jbang" isn't passed to the compiler
						assertThat(optionList.stream().filter(o -> o.contains("build.jbang")).count(), equalTo(1L));
						super.runCompiler(optionList);
					}
				};
			}
		}.setFresh(true).build();

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, endsWith("quote_notags"));
		assertThat(result, containsString("classpath"));
		assertThat(result, matchesRegex(".*build\\.jbang\\.[a-z0-9]+.build.jbang.jar.*"));
		assertThat(result, containsString("picocli-4.6.3.jar"));
		assertThat(result, containsString("-Dfoo=bar"));
		assertThat(result, containsString(CommandBuffer.escapeShellArgument("-Dbar=aap noot mies", Util.getShell())));
		// Make sure the opts only appear once
		assertThat(result.replaceFirst(Pattern.quote("-Dfoo=bar"), ""),
				not(containsString("-Dfoo=bar")));
		assertThat(result.replaceFirst(Pattern.quote("-Dbar=aap noot mies"), ""),
				not(containsString("-Dbar=aap noot mies")));
		// Make sure the opts only appear unquoted
		assertThat(result,
				not(containsString(
						CommandBuffer.escapeShellArgument("-Dfoo=bar -Dbar=aap noot mies", Util.getShell()))));
		// assertThat(result, containsString("--source 11"));
	}

	@Test
	void testBuildJbangProjectFolder() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String arg = examplesTestFolder.toAbsolutePath().toString();
		Run run = JBang.parseCommand("--preview", "run", arg);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(arg);
		BuildContext ctx = BuildContext.forProject(prj);

		new JavaSource.JavaAppBuilder(ctx) {
			@Override
			protected Builder<Project> getCompileBuildStep() {
				return new JavaCompileBuildStep() {
					@Override
					protected void runCompiler(List<String> optionList) throws IOException {
						// Make sure the file "build.jbang" isn't passed to the compiler
						assertThat(optionList.stream().filter(o -> o.contains("build.jbang")).count(), equalTo(1L));
						super.runCompiler(optionList);
					}
				};
			}
		}.setFresh(true).build();

		String result = run.updateGeneratorForRun(CmdGenerator.builder(prj)).build().generate();

		assertThat(result, matchesPattern("^.*java(.exe(\\^\")?)? .*$"));
		assertThat(result, endsWith("quote_notags"));
		assertThat(result, containsString("classpath"));
		assertThat(result, matchesRegex(".*build\\.jbang\\.[a-z0-9]+.build.jbang.jar.*"));
		assertThat(result, containsString("picocli-4.6.3.jar"));
		assertThat(result, containsString("-Dfoo=bar"));
		assertThat(result, containsString(CommandBuffer.escapeShellArgument("-Dbar=aap noot mies", Util.getShell())));
		// Make sure the opts only appear once
		assertThat(result.replaceFirst(Pattern.quote("-Dfoo=bar"), ""),
				not(containsString("-Dfoo=bar")));
		assertThat(result.replaceFirst(Pattern.quote("-Dbar=aap noot mies"), ""),
				not(containsString("-Dbar=aap noot mies")));
		// Make sure the opts only appear unquoted
		assertThat(result,
				not(containsString(
						CommandBuffer.escapeShellArgument("-Dfoo=bar -Dbar=aap noot mies", Util.getShell()))));
		// assertThat(result, containsString("--source 11"));
	}

	@Test
	void testRemoteFileArgSimple() throws Exception {

		wms.stubFor(WireMock.get(urlEqualTo("/readme.md"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBodyFile("readme.md")
				.withBody(
						Util.readString(
								examplesTestFolder.resolve("readme.md")))));

		wms.start();
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String arg = "http://localhost:" + wms.port() + "/readme.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script, "%" + arg);
		assertThat(result.err, containsString("Requesting HTTP GET " + arg));
		Path file = NetUtil.downloadAndCacheFile(arg);
		assertThat(result.err, containsString(file.toString()));
	}

	@Test

	void testRemoteFileArgBraced() throws Exception {

		wms.stubFor(WireMock.get(urlEqualTo("/readme.md"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBodyFile("readme.md")
				.withBody(
						Util.readString(
								examplesTestFolder.resolve("readme.md")))));

		wms.start();
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String arg = "http://localhost:" + wms.port() + "/readme.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script, "%{" + arg + "}");
		assertThat(result.err, containsString("Requesting HTTP GET " + arg));
		Path file = NetUtil.downloadAndCacheFile(arg);
		assertThat(result.err, containsString(file.toString()));
	}

	@Test

	void testRemoteFileArgComplex() throws Exception {

		wms.stubFor(
				WireMock.get(urlEqualTo("/readme1.md"))
					.willReturn(aResponse()
						.withHeader("Content-Type", "text/plain")
						.withBodyFile("readme1.md")
						.withBody(
								Util.readString(
										examplesTestFolder.resolve("readme.md")))));
		wms.stubFor(
				WireMock.get(urlEqualTo("/readme2.md"))
					.willReturn(aResponse()
						.withHeader("Content-Type", "text/plain")
						.withBodyFile("readme2.md")
						.withBody(
								Util.readString(
										examplesTestFolder.resolve("readme.md")))));

		wms.start();
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String arg1 = "http://localhost:" + wms.port() + "/readme1.md";
		String arg2 = "http://localhost:" + wms.port() + "/readme2.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script,
				"foo%{" + arg1 + "}bar%{" + arg2 + "}baz");
		assertThat(result.err, containsString("Requesting HTTP GET " + arg1));
		assertThat(result.err, containsString("Requesting HTTP GET " + arg2));
		Path file1 = NetUtil.downloadAndCacheFile(arg1);
		Path file2 = NetUtil.downloadAndCacheFile(arg2);
		assertThat(result.err, containsString("foo" + file1 + "bar" + file2 + "baz"));
	}

	@Test

	void testRemoteFileJavaagentComplex() throws Exception {

		wms.stubFor(
				WireMock.get(urlEqualTo("/readme.md"))
					.willReturn(aResponse()
						.withHeader("Content-Type", "text/plain")
						.withBodyFile("readme.md")
						.withBody(
								Util.readString(
										examplesTestFolder.resolve("readme.md")))));

		wms.start();
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String agent = examplesTestFolder.resolve("JULAgent.java").toString();
		String arg = "http://localhost:" + wms.port() + "/readme.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose",
				"--javaagent=" + agent + "=test:%{" + arg + "}",
				script);
		assertThat(result.err, containsString("Requesting HTTP GET " + arg));
		Path file = NetUtil.downloadAndCacheFile(arg);
		Project aprj = Project.builder().build(agent);
		BuildContext actx = BuildContext.forProject(aprj);
		Path jar = actx.getJarFile();
		assertThat(result.err, containsString("-javaagent:" + jar + "=test:" + file));
	}

	@Test
	void testRemoteFileRuntimeOptions(@TempDir Path dir) throws Exception {
		wms.stubFor(WireMock.get(urlEqualTo("/flags.json")).willReturn(aResponse().withBody("[]")));
		wms.start();
		String url = "http://localhost:" + wms.port() + "/flags.json";
		Files.writeString(dir.resolve("Hello.java"),
				"//RUNTIME_OPTIONS -Dsource=%{" + url + "}\n"
						+ "class Hello { public static void main(String[] args) {} }");
		Path catalog = dir.resolve("jbang-catalog.json");
		Files.writeString(catalog, "{\"aliases\":{\"demo\":{\"script-ref\":\"Hello.java\","
				+ "\"runtime-options\":[\"-Dalias=%{" + url + "}\"]}}}");

		CaptureResult<Integer> result = checkedRun(null, "run", "--verbose", "--catalog", catalog.toString(),
				"-R=-XX:+UnlockDiagnosticVMOptions", "-R=-XX:CompilerDirectivesFile=%{" + url + "}", "demo");
		assertThat(result.err, containsString("Requesting HTTP GET " + url));
		Path file = NetUtil.downloadAndCacheFile(url);
		assertThat(result.out, containsString("-Dsource=" + file));
		assertThat(result.out, containsString("-Dalias=" + file));
		assertThat(result.out, containsString("-XX:CompilerDirectivesFile=" + file));
	}

	@Test
	void testRemoteFileJShellRuntimeOption() throws Exception {
		wms.stubFor(WireMock.get(urlEqualTo("/config.txt")).willReturn(aResponse().withBody("config")));
		wms.start();
		String url = "http://localhost:" + wms.port() + "/config.txt";
		CaptureResult<Integer> result = checkedRun(null, "run", "-R=-Dconfig=%{" + url + "}",
				examplesTestFolder.resolve("helloworld.jsh").toString());
		assertThat(result.out, containsString("-J-Dconfig=" + NetUtil.downloadAndCacheFile(url)));
	}

	@Test
	void testRemoteFileRuntimeOptionEscaped() throws Exception {
		wms.start();
		String url = "http://localhost:" + wms.port() + "/literal";
		CaptureResult<Integer> result = checkedRun(null, "run", "--verbose", "-R=-Dliteral=%%{" + url + "}",
				examplesTestFolder.resolve("helloworld.java").toString());
		assertThat(result.err, not(containsString("Requesting HTTP GET " + url)));
		assertThat(result.out, containsString("-Dliteral=%{" + url + "}"));
	}

	@Test
	void testRemoteFileJavaagentSimple() throws Exception {
		wms.stubFor(WireMock.get(urlEqualTo("/config.txt")).willReturn(aResponse().withBody("config")));
		wms.start();
		String url = "http://localhost:" + wms.port() + "/config.txt";
		CaptureResult<Integer> result = checkedRun(null, "run", "--verbose",
				"--javaagent=" + examplesTestFolder.resolve("JULAgent.java") + "=%" + url,
				examplesTestFolder.resolve("helloworld.java").toString());
		assertThat(result.err, containsString("Requesting HTTP GET " + url));
		assertThat(result.out, containsString(".jar=" + NetUtil.downloadAndCacheFile(url)));
	}

	@Test
	void testRemoteFileArgSimpleEscaped() throws Exception {
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String arg = "http://localhost:1234/readme.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script, "%%" + arg);
		assertThat(result.err, not(containsString("Requesting HTTP GET " + arg)));
		assertThat(result.err, containsString("%" + arg));
		assertThat(result.err, not(containsString("%%" + arg)));
	}

	@Test

	void testRemoteFileArgComplexEscaped() throws Exception {
		if (Util.isWindows()) {
			environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");
		}
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		String arg = "http://localhost:1234/readme.md";
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script, "foo%%{" + arg + "}bar");
		assertThat(result.err, not(containsString("Requesting HTTP GET " + arg)));
		assertThat(result.err, containsString("foo%{" + arg + "}bar"));
		assertThat(result.err, not(containsString("foo%%{" + arg + "}bar")));
	}

	@Test

	void testDepsSubstituteArg() throws Exception {
		if (Util.isWindows()) {
			environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");
		}
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("run", "--verbose", script,
				"%{deps:info.picocli:picocli:4.6.3,log4j:log4j:1.2.17}");
		assertThat(result.err, containsString("Resolving dependencies..."));
		assertThat(result.err,
				containsString("info/picocli/picocli/4.6.3/picocli-4.6.3.jar".replace("/", File.separator)));
		assertThat(result.err, containsString("log4j/log4j/1.2.17/log4j-1.2.17.jar".replace("/", File.separator)));
	}

	@Test

	void testUnknownSubstituteArg() throws Exception {
		if (Util.isWindows()) {
			environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");
		}
		String script = examplesTestFolder.resolve("helloworld.java").toString();
		Assertions.assertThrows(ExitException.class,
				() -> checkedRun("run", "--verbose", script, "%{foo:bar}"));
	}

	@Test
	void testHelloWorldGAVWithModulesButNoManifest() throws IOException {
		environmentVariables.clear("JAVA_HOME");
		String jar = "org.graalvm.python:python-launcher:23.1.0";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		// assertThat(code.getResourceRef().getFile().toString(),
		// matchesPattern(".*" + Pattern.quote(mavenTempDir.getFileName().toString()) +
		// ".*codegen-4.6.3.jar"));

		ExitException e = Assertions.assertThrows(ExitException.class,
				() -> run.updateGeneratorForRun(CmdGenerator.builder(code)).build().generate());

		assertThat(e.getMessage(), startsWith("No main class"));
		assertThat(e.getMessage(), containsString("- com.oracle.graal.python.shell.GraalPythonMain"));
	}

	@Test
	void testAliasArguments() throws IOException {
		File f = examplesTestFolder.resolve("echo.java").toFile();
		List<String> args = Arrays.asList("foo", "bar");
		Alias alias = new Alias(f.toString(), null, args, null, null, null, null, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		CatalogUtil.addNearestAlias("echo", alias);

		Run run = JBang.parseCommand("run", "echo", "baz");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build("echo");

		BuildContext ctx = BuildContext.forProject(prj, null);
		CmdGeneratorBuilder genb = Project.codeBuilder(ctx).build();

		String cmdline = run.updateGeneratorForRun(genb).build().generate();

		assertThat(cmdline, endsWith("echo foo bar baz"));
	}

	@Test
	void testCatalogAliasArguments() throws IOException {
		File f = examplesTestFolder.resolve("jbang-catalog.json").toFile();
		Run run = JBang.parseCommand("run", "--catalog", f.getAbsolutePath(), "echo", "baz");

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build("echo");

		BuildContext ctx = BuildContext.forProject(prj, null);
		CmdGeneratorBuilder genb = Project.codeBuilder(ctx).build();

		String cmdline = run.updateGeneratorForRun(genb).build().generate();

		assertThat(cmdline, endsWith("echo baz"));
	}

	@Test
	void testNativeOptsVerbose() {
		String arg = examplesTestFolder.resolve("helloworld.java").toAbsolutePath().toString();
		JBang.parseCommand("build", "-n", "-N=--verbose", arg);
	}

	@Test
	void testReadingAddExports() throws IOException {
		String jar = "com.google.googlejavaformat:google-java-format:1.25.2";

		Run run = JBang.parseCommand("run", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		BuildContext ctx = BuildContext.forProject(code);

		String cmd = CmdGenerator.builder(ctx).build().generate();

		assertThat(cmd,
				containsString(
						"--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED"));
	}

	@Test
	void testReadingAddOpens(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 9, "requires Java 9+");
		String opens = "java.base/java.lang  java.base/java.nio";
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ADD_OPENS, opens));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		assertThat(code.getManifestAttributes(), hasEntry(Project.ATTR_ADD_OPENS, opens));
		assertThat(cmd, containsString("--add-opens=java.base/java.lang=ALL-UNNAMED"));
		assertThat(cmd, containsString("--add-opens=java.base/java.nio=ALL-UNNAMED"));
	}

	@Test
	void testReadingEnableNativeAccess(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 22, "requires Java 22+");
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ENABLE_NATIVE_ACCESS, "ALL-UNNAMED"));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());

		assertThat(code.getManifestAttributes(), hasEntry(Project.ATTR_ENABLE_NATIVE_ACCESS, "ALL-UNNAMED"));
		assertThat(CmdGenerator.builder(code).build().generate(),
				containsString("--enable-native-access=ALL-UNNAMED"));
	}

	@Test
	void testPassesThroughEnableNativeAccessModuleName(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 22, "requires Java 22+");
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ENABLE_NATIVE_ACCESS, "com.example.module"));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		assertThat(code.getManifestAttributes(), hasEntry(Project.ATTR_ENABLE_NATIVE_ACCESS, "com.example.module"));
		assertThat(cmd, containsString("--enable-native-access=com.example.module"));
	}

	@Test
	void testReadingAddExportsWithHelper(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 9, "requires Java 9+");
		String exports = "jdk.compiler/com.sun.tools.javac.api jdk.compiler/com.sun.tools.javac.tree";
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ADD_EXPORTS, exports));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		assertThat(code.getManifestAttributes(), hasEntry(Project.ATTR_ADD_EXPORTS, exports));
		assertThat(cmd, containsString("--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED"));
		assertThat(cmd, containsString("--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED"));
	}

	@Test
	void testEmptyManifestAttributeIgnored(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 9, "requires Java 9+");
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ADD_OPENS, "   "));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		// Should not add any --add-opens flags for empty/whitespace-only values
		assertThat(cmd, not(containsString("--add-opens=")));
	}

	@Test
	void testMultipleSpacesBetweenValues(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 9, "requires Java 9+");
		String opens = "java.base/java.lang    java.base/java.nio";
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ADD_OPENS, opens));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		// Should handle multiple spaces correctly
		assertThat(cmd, containsString("--add-opens=java.base/java.lang=ALL-UNNAMED"));
		assertThat(cmd, containsString("--add-opens=java.base/java.nio=ALL-UNNAMED"));
	}

	@Test
	void testMultipleModulesForEnableNativeAccess(@TempDir Path output) throws IOException {
		assumeTrue(Runtime.version().feature() >= 22, "requires Java 22+");
		Path jar = createJar(output, Integer.toString(Runtime.version().feature()),
				Collections.singletonMap(Project.ATTR_ENABLE_NATIVE_ACCESS, "module1 module2"));

		Run run = JBang.parseCommand("run", jar.toString());

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar.toString());
		String cmd = CmdGenerator.builder(code).build().generate();

		assertThat(cmd, containsString("--enable-native-access=module1"));
		assertThat(cmd, containsString("--enable-native-access=module2"));
	}

	@Test
	@Disabled("java 8 is not installing reliably on github action")
	void testReadingNoAddExportsOnJava8() throws IOException {
		String jar = "com.google.googlejavaformat:google-java-format:1.25.2";

		Run run = JBang.parseCommand("run", "--java=8", jar);

		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project code = pb.build(jar);

		BuildContext ctx = BuildContext.forProject(code);

		String cmd = CmdGenerator.builder(ctx).build().generate();

		assertThat(cmd,
				not(containsString(
						"--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED")));
	}

	@Test
	void testStdinHonoursForcedSourceType() throws Exception {
		// Capture original System.in to restore it later
		InputStream originalIn = System.in;
		try {
			// Feed some trivial Java code via stdin
			System.setIn(new ByteArrayInputStream("class Test { public static void main(String...a) { } }".getBytes()));

			CaptureResult<Integer> res = checkedRun(null,
					"run", "--source-type=java", "--enable-preview", "--verbose", "-");

			// expect the JShell pipeline NOT to be used
			assertThat(res.err, not(containsString(".jsh")));
		} finally {
			// Always restore original System.in
			System.setIn(originalIn);
		}
	}

	@Test
	void testForceJavaSourceTypeOnJshFile() throws Exception {
		// create a .jsh file with unique name
		Path p = cwdDir.resolve("sourceTypeTest.jsh");
		try {
			writeString(p, "class Test { public static void main(String...a) { } }");

			CaptureResult<Integer> res = checkedRun(null,
					"run", "--source-type=java", "--verbose", p.toString());

			// current (broken) behaviour emits "test.jsh.jar".
			// Once fixed, that message must disappear and the run should succeed.
			assertThat(res.err, not(containsString("sourceTypeTest.jsh.jar")));
			assertThat(res.result, equalTo(EXIT_EXECUTE));
		} finally {
			// Clean up the test file
			if (Files.exists(p)) {
				Files.delete(p);
			}
		}
	}

	@Test
	void testRunLocalWarFile() throws IOException {
		environmentVariables.clear("JAVA_HOME");

		Path warPath = jbangTempDir.resolve("test-app.war");
		try {
			// Create executable WAR file
			WarTestFixtures.createExecutableWar(warPath, "TestMain");
			String war = warPath.toAbsolutePath().toString();

			// Verify the WAR file can be run
			Run run = JBang.parseCommand("run", war);

			ProjectBuilder pb = run.createProjectBuilderForRun();
			Project code = pb.build(war);

			// The WAR file should be recognized as a JAR/executable
			assertThat(code.getResourceRef().getFile().toString(), equalTo(war));
			assertThat(code.isExecutableArchive(), equalTo(true));

			// Main class should be set from WAR manifest
			assertThat(code.getMainClass(), equalTo("TestMain"));
		} finally {
			Files.deleteIfExists(warPath);
		}
	}

	@Test
	void testNativeWarningShowsOnlyTheFlagOfAnOption() {
		assertThat(NativeCmdGenerator.redactOption("-Dapi.token=secret"), equalTo("-Dapi.token"));
		assertThat(NativeCmdGenerator.redactOption("-javaagent:/home/me/agent.jar"), equalTo("-javaagent"));
		assertThat(NativeCmdGenerator.redactOption("-javaagent:/home/me/agent.jar=key=secret"),
				equalTo("-javaagent"));
		assertThat(NativeCmdGenerator.redactOption("-agentlib:jdwp=transport=dt_socket,address=4004"),
				equalTo("-agentlib"));
		assertThat(NativeCmdGenerator.redactOption("-Xbootclasspath/a:/secret/path.jar"),
				equalTo("-Xbootclasspath/a"));
		assertThat(NativeCmdGenerator.redactOption("-Xlog:gc*:file=/tmp/gc.log"), equalTo("-Xlog"));
		assertThat(NativeCmdGenerator.redactOption("--add-opens=java.base/java.lang=ALL-UNNAMED"),
				equalTo("--add-opens"));
		// the ':' after -XX is part of the flag
		assertThat(NativeCmdGenerator.redactOption("-XX:+UseG1GC"), equalTo("-XX:+UseG1GC"));
		assertThat(NativeCmdGenerator.redactOption("-XX:HeapDumpPath=/secret/dir"), equalTo("-XX:HeapDumpPath"));
		assertThat(NativeCmdGenerator.redactOption("-XX:OnError=sh:/secret.sh"), equalTo("-XX:OnError"));
		// no separator: nothing to remove
		assertThat(NativeCmdGenerator.redactOption("-Xmx256m"), equalTo("-Xmx256m"));
		assertThat(NativeCmdGenerator.redactOption("--enable-preview"), equalTo("--enable-preview"));
		// a separate value, as in "-cp /secret/path"
		assertThat(NativeCmdGenerator.redactOption("/secret/path"), equalTo("<arg>"));
	}

	@Test
	void testNativeWarnsOnIgnoredPropertiesAndRuntimeOptions() throws Exception {
		Path src = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Run run = JBang.parseCommand("run", "--native", "-Dapi.token=secretValue", "--runtime-option=-Xmx256m",
				"--runtime-option=-Druntime.token=runtimeSecret",
				"--runtime-option=-javaagent:/secret/agent.jar", src.toString());
		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(src.toString());
		BuildContext ctx = BuildContext.forProject(prj);
		Path nativeImage = ctx.getNativeImageFile();
		Files.createDirectories(nativeImage.getParent());
		Files.write(nativeImage, new byte[0]);
		try {
			CaptureResult<String> cap = captureOutput(
					() -> run.updateGeneratorForRun(CmdGenerator.builder(ctx)).build().generate());
			assertThat(cap.result, containsString(nativeImage.toString()));
			assertThat(cap.err,
					containsString("Properties are not passed when running in native mode; ignoring: -Dapi.token"));
			assertThat(cap.err, not(containsString("secretValue")));
			assertThat(cap.err,
					containsString("Runtime options are not passed when running in native mode; ignoring:"));
			assertThat(cap.err, containsString("-Xmx256m"));
			assertThat(cap.err, containsString("-Dfoo"));
			assertThat(cap.err, containsString("-Dbar"));
			assertThat(cap.err, containsString("-Druntime.token"));
			assertThat(cap.err, not(containsString("runtimeSecret")));
			assertThat(cap.err, containsString("-javaagent"));
			assertThat(cap.err, not(containsString("/secret/agent.jar")));
			assertThat(cap.err, not(containsString("=bar")));
			assertThat(cap.err, not(containsString("aap noot mies")));
		} finally {
			Files.deleteIfExists(nativeImage);
		}
	}

	@Test
	void testNativeWithoutOptionsProducesNoIgnoredOptionsWarning() throws Exception {
		Path src = examplesTestFolder.resolve("foo.java").toAbsolutePath();
		Run run = JBang.parseCommand("run", "--native", src.toString());
		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(src.toString());
		BuildContext ctx = BuildContext.forProject(prj);
		Path nativeImage = ctx.getNativeImageFile();
		Files.createDirectories(nativeImage.getParent());
		Files.write(nativeImage, new byte[0]);
		try {
			CaptureResult<String> cap = captureOutput(
					() -> run.updateGeneratorForRun(CmdGenerator.builder(ctx)).build().generate());
			assertThat(cap.result, containsString(nativeImage.toString()));
			assertThat(cap.err, not(containsString("Properties are not passed when running in native mode")));
			assertThat(cap.err, not(containsString("Runtime options are not passed when running in native mode")));
		} finally {
			Files.deleteIfExists(nativeImage);
		}
	}

	@Test
	void testNativeFallbackToJavaDoesNotWarnAboutIgnoredOptions() throws Exception {
		Path src = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Run run = JBang.parseCommand("run", "--native", "-Dbaz=qux", "--runtime-option=-Xmx256m", src.toString());
		ProjectBuilder pb = run.createProjectBuilderForRun();
		Project prj = pb.build(src.toString());
		BuildContext ctx = BuildContext.forProject(prj);
		Files.deleteIfExists(ctx.getNativeImageFile());

		CaptureResult<String> cap = captureOutput(
				() -> run.updateGeneratorForRun(CmdGenerator.builder(ctx)).mainClass("helloworld").build().generate());
		assertThat(cap.result, containsString("-Dbaz=qux"));
		assertThat(cap.result, containsString("-Xmx256m"));
		assertThat(cap.err, containsString("native built image not found - running in java mode."));
		assertThat(cap.err, not(containsString("Properties are not passed when running in native mode")));
		assertThat(cap.err, not(containsString("Runtime options are not passed when running in native mode")));
	}

	private Path createJar(Path outputDir, String buildJdk, Map<String, String> manifestAttributes) throws IOException {
		Path jar = outputDir.resolve("manifest-test.jar");
		Manifest manifest = new Manifest();
		Attributes attrs = manifest.getMainAttributes();
		attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
		attrs.put(Attributes.Name.MAIN_CLASS, "test.Main");
		attrs.putValue(JarBuildStep.ATTR_BUILD_JDK, buildJdk);
		manifestAttributes.forEach(attrs::putValue);
		try (JarOutputStream ignored = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
			// Manifest-only JAR is enough for command generation tests.
		}
		return jar;
	}

	private static String collectMessages(Throwable t) {
		StringBuilder sb = new StringBuilder();
		while (t != null) {
			if (t.getMessage() != null) {
				sb.append(t.getMessage()).append('\n');
			}
			t = t.getCause();
		}
		return sb.toString();
	}
}
