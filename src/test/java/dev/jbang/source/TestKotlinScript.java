package dev.jbang.source;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.jbang.BaseTest;
import dev.jbang.cli.TestJdk;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.generators.JshCmdGenerator;
import dev.jbang.source.generators.KotlinScriptCmdGenerator;
import dev.jbang.source.sources.KotlinScriptSource;
import dev.jbang.source.sources.KotlinSource;
import dev.jbang.util.Util;

/**
 * Kotlin scripts (.kts, .main.kts) are not built by jbang: they are run with
 * Kotlin's script runner on the project's JDK (#1117).
 */
public class TestKotlinScript extends BaseTest {

	private static Path script(Path dir, String name, String... lines) throws IOException {
		Path file = dir.resolve(name);
		Files.write(file, Arrays.asList(lines));
		return file;
	}

	@ParameterizedTest
	@ValueSource(strings = { "hello.kts", "hello.main.kts" })
	void ktsFilesAreKotlinScripts(String name, @TempDir Path dir) throws IOException {
		Path file = script(dir, name, "println(\"hi\")");

		Project prj = Project.builder().build(file.toString());

		assertThat(prj.getMainSource(), instanceOf(KotlinScriptSource.class));
		assertThat(prj.getMainSource().getType(), is(Source.Type.kotlinscript));
		assertThat(prj.isKotlinScript(), is(true));
		assertThat(prj.runsFromSource(), is(true));
		// nothing is built, so there is no jar
		assertThat(BuildContext.forProject(prj).getJarFile(), nullValue());
		assertThat(CmdGenerator.builder(prj).build(), instanceOf(KotlinScriptCmdGenerator.class));
	}

	@Test
	void ktFilesAreStillCompiled(@TempDir Path dir) throws IOException {
		Path file = script(dir, "hello.kt", "fun main() {}");

		Project prj = Project.builder().build(file.toString());

		assertThat(prj.getMainSource().getClass(), equalTo(KotlinSource.class));
		assertThat(prj.runsFromSource(), is(false));
	}

	@Test
	void theScriptRunnerProvidesTheStandardLibrary() {
		Source kts = new KotlinScriptSource(ResourceRef.forLiteral("println(1)"), null);
		Source kt = new KotlinSource(ResourceRef.forLiteral("fun main() {}"), null);

		assertThat(kts.collectBinaryDependencies(), everyItem(not(containsString("kotlin-stdlib"))));
		assertThat(kt.collectBinaryDependencies().toString(), containsString("kotlin-stdlib"));
	}

	@Test
	void interactiveStillUsesJShell(@TempDir Path dir) throws IOException {
		Path file = script(dir, "hello.kts", "println(\"hi\")");
		Project prj = Project.builder().build(file.toString());

		assertThat(CmdGenerator.builder(prj).interactive(true).build(), instanceOf(JshCmdGenerator.class));
	}

	@Test
	void runsTheScriptOnTheProjectJdkAndPassesEverythingThrough(@TempDir Path dir) throws IOException {
		TestJdk.createMockJdk(12);
		Path file = script(dir, "hello.kts", "//RUNTIME_OPTIONS -Xmx1g", "println(args.toList())");
		Project prj = Project.builder()
			.javaVersion("12")
			.setProperties(Collections.singletonMap("foo", "bar"))
			.build(file.toString());
		String jdkHome = Util.pathToString(prj.projectJdk().home());

		String cmd = new KotlinScriptCmdGenerator(BuildContext.forProject(prj)) {
			@Override
			protected String resolveRunner(String kotlinVersion) {
				// the real one downloads Kotlin
				return "kotlin-" + kotlinVersion;
			}
		}.arguments(Arrays.asList("a", "-x", "b c")).shell(Util.Shell.bash).generate();

		assertThat(cmd, startsWith("env PATH=\"" + jdkHome + "/bin:$PATH\" JAVA_HOME='"));
		assertThat(cmd, containsString("' kotlin-" + ((KotlinSource) prj.getMainSource()).getKotlinVersion()
				+ " -Dfoo=bar -J-Xmx1g "));
		// the script comes last, followed by its arguments untouched
		assertThat(cmd, endsWith("hello.kts a -x 'b c'"));
	}
}
