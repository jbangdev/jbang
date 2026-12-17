package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class TestAppSetupPath {
	private final Path bin = Path.of("JBang Tools", "bin").toAbsolutePath();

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
