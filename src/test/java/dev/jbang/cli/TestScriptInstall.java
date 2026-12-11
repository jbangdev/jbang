package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional tests verifying that the startup scripts install the downloaded
 * JBang bundle.
 */
class TestScriptInstall extends AbstractScriptTest {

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
