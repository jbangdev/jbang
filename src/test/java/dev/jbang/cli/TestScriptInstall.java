package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional tests verifying that the startup scripts install the downloaded
 * JBang bundle.
 */
class TestScriptInstall extends AbstractScriptTest {

	@Test
	void bashUsesSeparateUrlCache() throws Exception {
		requireBash();
		checkUrlCache(bashCmd("version"), baseBashEnv("urls"), "jbang.tar", createJbangTar());
	}

	@Test
	void powerShellUsesSeparateUrlCache() throws Exception {
		requirePowerShell();
		checkUrlCache(psCmd("version"), basePsEnv("urls"), "jbang.zip", createJbangZip());
	}

	private void checkUrlCache(List<String> cmd, Map<String, String> env, String archive, byte[] bundle)
			throws Exception {
		Path urls = tempSubDir("[shared] downloads");
		env.put("JBANG_CACHE_DIR_URLS", urls.toString());
		env.put("JBANG_DOWNLOAD_URL", wm.url("/" + archive));
		wm.stubFor(WireMock.get(WireMock.urlEqualTo("/" + archive))
			.willReturn(WireMock.aResponse().withBody(bundle)));

		RunResult result = runProcess(cmd, env);

		assertTrue(Files.isRegularFile(urls.resolve(archive)), result.stderr);
		assertTrue(Files.isRegularFile(Paths.get(env.get("JBANG_DIR"), "bin", "jbang.jar")), result.stderr);
		assertFalse(Files.exists(Paths.get(env.get("JBANG_CACHE_DIR"), "urls")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "cmd", "bin", "mingw64/bin" })
	void findsGitBashBehindAShim(String gitDir) throws IOException {
		Path shim = Files.createDirectories(tempDir.resolve("shims"));
		Files.createFile(shim.resolve("git.exe"));
		Files.createFile(shim.resolve("bash.exe"));
		Path root = tempDir.resolve("Git for Windows");
		Path dir = Files.createDirectories(root.resolve(gitDir));
		Files.createFile(dir.resolve("git.exe"));
		Path bash = Files.createFile(Files.createDirectories(root.resolve("bin")).resolve("bash.exe"));

		assertNull(findGitBash(shim.toString()));
		assertEquals(bash, findGitBash(shim + File.pathSeparator + dir));
		assertEquals(bash, findGitBash("\"" + dir + "\""));
	}

	/**
	 * JBANG_DIR and JBANG_CACHE_DIR are given in the platform's own format, so on
	 * Windows they start with a drive letter, which GNU tar takes for a remote host
	 * when it is part of the archive name.
	 */
	@Test
	void bashInstallsIntoPlatformPaths() throws Exception {
		requireBash();
		wm.stubFor(WireMock.get(WireMock.urlEqualTo("/jbang.tar"))
			.willReturn(WireMock.aResponse().withStatus(200).withBody(createJbangTar())));
		Map<String, String> env = baseBashEnv("install");
		env.put("JBANG_DOWNLOAD_URL", wm.url("/jbang.tar"));

		RunResult result = runProcess(bashCmd("version"), env);

		assertFalse(result.stderr.contains("tar:"), result.stderr);
		assertTrue(Files.exists(Paths.get(env.get("JBANG_DIR"), "bin", "jbang.jar")), result.stderr);
	}
}
