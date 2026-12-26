package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional test for a startup script whose download stopped early.
 * <code>curl -Ls https://sh.jbang.dev | bash -s - app setup</code> hands the
 * script to bash while it downloads, and bash runs a script as it reads it. An
 * incomplete script must fail without running the part that arrived.
 */
class TestScriptIncompleteDownload extends AbstractScriptTest {

	@Test
	void bashRunsNothingOfAnIncompleteScript() throws Exception {
		requireBash();
		wm.stubFor(WireMock.get(WireMock.urlEqualTo("/jbang.tar"))
			.willReturn(WireMock.aResponse().withStatus(200).withBody(createJbangTar())));
		Map<String, String> env = baseBashEnv("incomplete");
		env.put("JBANG_DOWNLOAD_URL", wm.url("/jbang.tar"));
		env.put("JBANG_DOWNLOAD_RETRY", "0");

		String[] lines = new String(Files.readAllBytes(BASH_SCRIPT), StandardCharsets.UTF_8).split("\n");
		Path incomplete = tempDir.resolve("jbang-incomplete");
		StringBuilder arrived = new StringBuilder();
		boolean hasCommand = false;
		// the script cut after each of its lines, except the last one
		for (int i = 0; i < lines.length - 1; i++) {
			arrived.append(lines[i]).append('\n');
			String line = lines[i].trim();
			hasCommand = hasCommand || !(line.isEmpty() || line.startsWith("#"));
			if (!hasCommand) {
				// only the shebang, comments and empty lines: nothing to run
				continue;
			}
			Files.write(incomplete, arrived.toString().getBytes(StandardCharsets.UTF_8));

			RunResult result = runProcess(bashCmd(incomplete, "version"), env);

			assertNotEquals(0, result.exitCode,
					"the first " + (i + 1) + " lines of the script should not run, stderr: " + result.stderr);
		}
		assertTrue(wm.getAllServeEvents().isEmpty(), "an incomplete script should not download anything");
		assertFalse(Files.exists(Paths.get(env.get("JBANG_DIR"))), "an incomplete script should not install anything");
	}
}
