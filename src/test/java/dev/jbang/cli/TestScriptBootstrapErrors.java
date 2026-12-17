package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional tests ensuring JBang startup scripts exit non-zero with a clear
 * error message when bootstrap extraction fails (e.g. downloaded archive is not
 * a valid zip/tar).
 *
 * See https://github.com/jbangdev/jbang/issues/2825
 */
class TestScriptBootstrapErrors extends AbstractScriptTest {

	@Nested
	class PowerShellBootstrapErrors {

		@BeforeEach
		void checkPowerShell() {
			requirePowerShell();
		}

		@Test
		void badZipArchiveExitsNonZero() throws Exception {
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/jbang.zip"))
				.willReturn(WireMock.aResponse()
					.withStatus(200)
					.withHeader("Content-Type", "text/html")
					.withBody("<html>not a zip archive</html>")));

			Map<String, String> env = basePsEnv("bad-zip");
			env.put("JBANG_DOWNLOAD_URL", wm.url("/jbang.zip"));
			env.put("JBANG_DOWNLOAD_RETRY", "0");

			RunResult result = runProcess(psCmd("version"), env);

			assertNotEquals(0, result.exitCode,
					"jbang.ps1 should exit non-zero when unzip fails, stderr: " + result.stderr);
			assertTrue(result.stderr.contains("Error unzipping JBang"),
					"stderr should report unzip error, was: " + result.stderr);
		}
	}

	@Nested
	class BashBootstrapErrors {

		@BeforeEach
		void checkBash() {
			requireBash();
		}

		@Test
		void badTarArchiveExitsNonZero() throws Exception {
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/jbang.tar"))
				.willReturn(WireMock.aResponse()
					.withStatus(200)
					.withHeader("Content-Type", "text/html")
					.withBody("<html>not a tar archive</html>")));

			Map<String, String> env = baseBashEnv("bad-tar");
			env.put("JBANG_DOWNLOAD_URL", wm.url("/jbang.tar"));
			env.put("JBANG_DOWNLOAD_RETRY", "0");

			RunResult result = runProcess(bashCmd("version"), env);

			assertNotEquals(0, result.exitCode,
					"jbang should exit non-zero when tar extraction fails, stderr: " + result.stderr);
			assertTrue(result.stderr.contains("Error installing JBang"),
					"stderr should report install error, was: " + result.stderr);
		}
	}
}
