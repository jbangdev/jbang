package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static java.lang.System.lineSeparator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.WINDOWS)
public class QuotingWinIT extends BaseIT {

	// Scenario: check quotes are kept when wrapped with quotes
	// When command('jbang echo.java "foo *"')
	// Then match out == "0:foo *\n"
	@Test
	public void shouldKeepQuotesWhenWrappedWithQuotes() {
		assertThat(shell("jbang echo.java \"foo *\"")).outIsExactly("0:foo *" + lineSeparator());
	}

	// Scenario: check expansion does happen
	// When command('jbang echo.java foo *')
	// Then match out contains "0:foo\n1:"
	@Test
	public void shouldExpand() {
		assertThat(shell("jbang echo.java foo *")).outContains("0:foo" + lineSeparator() + "1:");
	}

	// Scenario: check special characters on command line work
	// When command('jbang echo.java " ~!@#$%^&*()-+\\:;\'`<>?/,.{}[]""')
	// Then match out == "0: ~!@#$%^&*()-+\\:;'`<>?/,.{}[]\"\n"
	@Test
	public void shouldHandleSpecialCharacters() {
		assertThat(shell("jbang echo.java \" ~!@#$%^&*()-+\\:;\'`<>?/,.{}[]\"")).outIsExactly(
				"0: ~!@#$%^&*()-+\\:;'`<>?/,.{}[]" + lineSeparator());
	}

	// Scenario: check spaces in JBANG_DIR path work (Issue #171)
	// When command('jbang echo.java "foo *"', { JBANG_DIR: scratch + '\\jbang dir
	// test' })
	// Then match out == "0:foo *\n"
	@Test
	public void shouldHandleSpacesInJBANG_DIRPath() {
		assertThat(shell(
				Collections.singletonMap("JBANG_DIR", scratch().resolve("jbang dir test").toString()),
				"jbang echo.java \"foo *\""))
			.outIsExactly("0:foo *" + lineSeparator());
	}

	// An empty argument must reach the script as an argument of its own. The
	// generated command is run by jbang.cmd, which dropped an unquoted empty
	// string.
	@Test
	public void shouldKeepEmptyArguments() {
		assertThat(shell("jbang echo.java \"\" x")).outIsExactly("0:" + lineSeparator() + "1:x" + lineSeparator());
		assertThat(shell("jbang echo.java a \"\" \"\" b")).outIsExactly(
				"0:a" + lineSeparator() + "1:" + lineSeparator() + "2:" + lineSeparator() + "3:b" + lineSeparator());
	}

	// The same through jbang.ps1. BaseIT runs "powershell", which is Windows
	// PowerShell 5.1: it drops '' when it calls a native program, so jbang.ps1
	// must pass the empty argument in another way.
	@Test
	public void shouldKeepEmptyArgumentsWithPowershell() {
		System.setProperty("jbang.it.usePowershell", "true");
		try {
			assertThat(shell("jbang echo.java '' x")).outIsExactly("0:" + lineSeparator() + "1:x" + lineSeparator());
			assertThat(shell("jbang echo.java a '' '' b")).outIsExactly(
					"0:a" + lineSeparator() + "1:" + lineSeparator() + "2:" + lineSeparator() + "3:b"
							+ lineSeparator());
		} finally {
			System.clearProperty("jbang.it.usePowershell");
		}
	}

	// Scenario: check a ')' in JBANG_DIR paths works (Issue #2761)
	@Test
	public void shouldHandleParenthesesInJBANG_DIRPath() {
		assertThat(shell(
				Collections.singletonMap("JBANG_DIR", scratch().resolve("jbang (dir) test").toString()),
				"jbang echo.java \"foo *\""))
			.outIsExactly("0:foo *" + lineSeparator());
	}

	// without a space, the paths in the java command jbang generates aren't quoted
	@Test
	public void shouldHandleParenthesesWithoutSpacesInJBANG_DIRPath() {
		assertThat(shell(
				Collections.singletonMap("JBANG_DIR", scratch().resolve("jbang(dir)").toString()),
				"jbang echo.java \"foo *\""))
			.outIsExactly("0:foo *" + lineSeparator());
	}

	@Test
	public void shouldHandleParenthesesInJBANG_CACHE_DIRPath() {
		assertThat(shell(
				Collections.singletonMap("JBANG_CACHE_DIR", scratch().resolve("jbang (cache) test").toString()),
				"jbang echo.java \"foo *\""))
			.outIsExactly("0:foo *" + lineSeparator());
	}

	// Scenario: check a ')' in the folder jbang is installed in works (Issue #2761)
	@Test
	public void shouldHandleParenthesesInInstallPath() throws IOException {
		Path bin = copyInstall(scratch().resolve("jbang (x86)"));
		assertThat(shell("call \"" + bin.resolve("jbang.cmd") + "\" echo.java \"foo *\""))
			.outIsExactly("0:foo *" + lineSeparator());
	}

	// the warning about a missing native binary names the install folder
	@Test
	public void shouldHandleParenthesesInInstallPathWithoutNativeBinary() throws IOException {
		Path bin = copyInstall(scratch().resolve("jbang native (x86)"));
		// a native build puts the native binary in the install folder
		try (Stream<Path> files = Files.list(bin)) {
			for (Path file : (Iterable<Path>) files
				.filter(f -> f.getFileName().toString().startsWith("jbang.bin"))::iterator) {
				Files.delete(file);
			}
		}
		Map<String, String> env = new HashMap<>();
		env.put("JBANG_USE_NATIVE", "true");
		assertThat(shell(env, "call \"" + bin.resolve("jbang.cmd") + "\" echo.java \"foo *\""))
			.errContains("not found in " + bin)
			.outIsExactly("0:foo *" + lineSeparator());
	}

	private static Path copyInstall(Path dir) throws IOException {
		Path from = Paths.get("build/install/jbang/bin").toAbsolutePath();
		Path to = dir.resolve("bin");
		Files.createDirectories(to);
		try (Stream<Path> files = Files.list(from)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				Files.copy(file, to.resolve(file.getFileName()));
			}
		}
		return to;
	}
}
