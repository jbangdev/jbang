package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional tests ensuring jbang.cmd can call the jbang.ps1 next to it when
 * the folder it is installed in has a space or a quote in its path.
 *
 * See https://github.com/jbangdev/jbang/issues/2935
 */
@EnabledOnOs(OS.WINDOWS)
class TestCmdScriptInstallPath extends AbstractScriptTest {

	private static final Path CMD_SCRIPT = Paths.get("src/main/scripts/jbang.cmd").toAbsolutePath();

	@ParameterizedTest
	@ValueSource(strings = { "plain", "John Doe", "O'Brien", "O'Brien (Work)" })
	void downloadsJBangWhenJarIsMissing(String folder) throws Exception {
		wm.stubFor(WireMock.get(WireMock.urlEqualTo("/jbang.zip"))
			.willReturn(WireMock.aResponse().withStatus(200).withBody(createJbangZip())));
		Path bin = installCmdScript(folder);
		Files.copy(PS1_SCRIPT, bin.resolve("jbang.ps1"));

		Map<String, String> env = basePsEnv("download");
		env.put("JBANG_DOWNLOAD_URL", wm.url("/jbang.zip"));
		env.put("JBANG_DOWNLOAD_RETRY", "0");

		RunResult result = runProcess(cmdScriptCmd(bin, "version"), env);

		assertEquals(0, result.exitCode, "stderr: " + result.stderr);
		assertTrue(Files.exists(tempSubDir("jbdir-download").resolve("bin/jbang.jar")),
				"JBang should be installed, stderr: " + result.stderr);
	}

	@Test
	void stopsWhenDownloadedLauncherCannotRunTheJar() throws Exception {
		// The archive has the real PowerShell launcher, an empty JAR and a CMD
		// launcher that would return success if bootstrap continued.
		wm.stubFor(WireMock.get(WireMock.urlEqualTo("/broken.zip"))
			.willReturn(WireMock.aResponse().withBody(createJbangZip(Files.readAllBytes(PS1_SCRIPT)))));
		Path bin = installCmdScript("O'Brien (Work)");
		Files.copy(PS1_SCRIPT, bin.resolve("jbang.ps1"));
		Map<String, String> env = basePsEnv("broken");
		env.put("JAVA_HOME", System.getProperty("java.home"));
		env.put("JBANG_DOWNLOAD_URL", wm.url("/broken.zip"));
		env.put("JBANG_DOWNLOAD_RETRY", "0");

		RunResult result = runProcess(cmdScriptCmd(bin, "version"), env);

		assertTrue(Files.exists(tempSubDir("jbdir-broken").resolve("bin/jbang.jar")), result.stderr);
		assertEquals(1, result.exitCode, result.stderr);
	}

	@Test
	void returnsInstalledLauncherExitCode() throws Exception {
		Path bin = installCmdScript("O'Brien (Work)");
		Map<String, String> env = basePsEnv("delegate");
		Path installed = Files.createDirectories(Paths.get(env.get("JBANG_DIR"), "bin"));
		Files.createFile(installed.resolve("jbang.jar"));
		Files.writeString(installed.resolve("jbang.cmd"), "@exit /b 7\r\n");

		RunResult result = runProcess(cmdScriptCmd(bin, "version"), env);

		assertEquals(7, result.exitCode, result.stderr);
	}

	@Test
	void installsDefaultJdkWhenVersionIsUnset() throws Exception {
		Map<String, String> env = basePsEnv("jdk");
		env.keySet().removeIf("JBANG_DEFAULT_JAVA_VERSION"::equalsIgnoreCase);
		assertJdkInstall("O'Brien (Work)", env, "17");
	}

	/**
	 * The stand-in checks the exact arguments and exit code at the CMD to
	 * PowerShell boundary. TestScriptJdkBootstrap covers the JDK download.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "plain", "John Doe", "O'Brien", "O'Brien (Work)" })
	void installsJdkWhenNoneIsFound(String folder) throws Exception {
		Map<String, String> env = basePsEnv("jdk");
		env.put("JBANG_DEFAULT_JAVA_VERSION", "21");
		assertJdkInstall(folder, env, "21");
	}

	private void assertJdkInstall(String folder, Map<String, String> env, String version) throws Exception {
		Path bin = installCmdScript(folder);
		Files.createFile(bin.resolve("jbang.jar"));
		Files.writeString(bin.resolve("jbang.ps1"), "[Console]::Out.Write($args -join '|')\nexit 3\n");

		// hide the installed JDKs
		String system32 = Paths.get(System.getenv("SystemRoot"), "System32").toString();
		env.keySet().removeIf("PATH"::equalsIgnoreCase);
		env.put("PATH", system32 + ";" + system32 + "\\WindowsPowerShell\\v1.0");

		RunResult result = runProcess(cmdScriptCmd(bin, "version"), env);

		assertEquals("jdk|install|" + version, result.stdout.trim(), "stderr: " + result.stderr);
		assertEquals(3, result.exitCode, "jbang.cmd should pass on the exit code of jbang.ps1");
	}

	/**
	 * Uses "call", since "cmd /c" on its own loses the exit code of an "exit /b"
	 * inside a block.
	 */
	private static List<String> cmdScriptCmd(Path bin, String arg) {
		return Arrays.asList("cmd", "/c", "call", bin.resolve("jbang.cmd").toString(), arg);
	}

	private Path installCmdScript(String folder) throws Exception {
		Path bin = Files.createDirectories(tempSubDir(folder).resolve("bin"));
		Files.copy(CMD_SCRIPT, bin.resolve("jbang.cmd"));
		return bin;
	}
}
