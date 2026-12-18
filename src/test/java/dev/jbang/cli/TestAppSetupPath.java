package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TestAppSetupPath {
	private final Path bin = Path.of("JBang Tools", "bin").toAbsolutePath();

	@ParameterizedTest
	@ValueSource(strings = { "pwsh", "powershell" })
	void checksPersistentPathInPowerShellWithoutWritingIt(String shell) throws Exception {
		assumeTrue(AbstractScriptTest.isCommandAvailable(shell, "-NoProfile", "-Command", "exit 0"));
		String check = App.AppSetup.powerShellPathCheck(Path.of("C:\\O'Brien Tools\\bin"));
		String script = "$ErrorActionPreference = 'Stop';"
				+ " $quoted = [char]34 + 'c:/o''brien tools/bin/' + [char]34;"
				+ " foreach ($userPath in @($null, 'C:\\O''Brien Tools\\bin-old', 'C:\\O''Brien Tools\\bin\\extra',"
				+ " $quoted, 'C:\\other;C:\\O''Brien Tools\\bin')) {"
				+ check + " ; $addBin }";
		AbstractScriptTest.RunResult result = AbstractScriptTest.runProcess(
				List.of(shell, "-NoProfile", "-NonInteractive", "-Command", script), System.getenv());
		assertEquals(0, result.exitCode, result.stderr);
		assertArrayEquals(new String[] { "True", "True", "True", "False", "False" }, result.stdout.split("\\R"));
	}

	@Test
	void siblingDirectoryDoesNotCount() {
		assertTrue(App.AppSetup.needsSetup(bin + "-old", bin));
	}

	@Test
	void childDirectoryDoesNotCount() {
		assertTrue(App.AppSetup.needsSetup(bin.resolve("extra").toString(), bin));
	}

	@Test
	void missingOrEmptyPathNeedsSetup() {
		assertTrue(App.AppSetup.needsSetup(null, bin));
		assertTrue(App.AppSetup.needsSetup("", bin));
	}

	@Test
	void matchesWholeEntryWithTrailingSeparator() {
		String path = "first" + File.pathSeparator + bin + File.separator + File.pathSeparator + "last";
		assertFalse(App.AppSetup.needsSetup(path, bin));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void matchesQuotedWindowsEntryIgnoringCaseAndSlashDirection() {
		String entry = bin.toString().replace("JBang Tools", "JBANG TOOLS").replace('\\', '/');
		assertFalse(App.AppSetup.needsSetup("\"" + entry + "\"", bin));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void skipsInvalidEntryBeforeMatch() {
		assertFalse(App.AppSetup.needsSetup("bad*entry;" + bin, bin));
	}
}
