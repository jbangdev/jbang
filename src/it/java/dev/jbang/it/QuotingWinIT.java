package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static java.lang.System.lineSeparator;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.jbang.util.Util;

@EnabledOnOs(OS.WINDOWS)
public class QuotingWinIT extends BaseIT {

	@Test
	void shouldKeepQuotedWildcards() {
		// Both patterns match echo.java in the working directory.
		String expected = "0:e*.java" + lineSeparator() + "1:ech?.java" + lineSeparator();
		assertThat(shell("jbang echo.java \"e*.java\" \"ech?.java\"")).succeeded().outIsExactly(expected);
		System.setProperty("jbang.it.usePowershell", "true");
		try {
			assertThat(shell("jbang echo.java 'e*.java' 'ech?.java'")).succeeded().outIsExactly(expected);
		} finally {
			System.clearProperty("jbang.it.usePowershell");
		}
	}

	private CommandResult powershell(String shell, String command) {
		if ("pwsh".equals(shell)) {
			assumeTrue(Util.searchPath("pwsh") != null, "PowerShell Core is not installed");
		}
		return run(baseDir(), baseEnv, Arrays.asList(shell, "-NoProfile", "-NonInteractive", "-Command",
				command + "; exit $LASTEXITCODE"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "powershell", "pwsh" })
	void shouldKeepPowershellArgumentsInJdkExec(String shell) {
		String exec = "jbang jdk exec --jdk-providers javahome ";
		assertThat(powershell(shell, exec + "echo '*'")).succeeded().outIsExactly("*" + lineSeparator());
		String scriptOutput = "ARG = e*.java" + lineSeparator() + "ARG = " + lineSeparator() + "ARG = x?"
				+ lineSeparator();
		assertThat(powershell(shell, exec + ".\\echo.ps1 'e*.java' '' 'x?'")).succeeded().outIsExactly(scriptOutput);
		// Without a wildcard, pwsh uses its default native argument passing mode.
		assertThat(powershell(shell, exec + "java echo.java '' tail")).succeeded()
			.outIsExactly("0:" + lineSeparator() + "1:tail" + lineSeparator());
		assertThat(powershell(shell, exec + "java echo.java 'e*.java' ''")).succeeded()
			.outIsExactly("0:e*.java" + lineSeparator() + "1:" + lineSeparator());
		assertThat(powershell(shell, exec + "java echo.java 'C:\\my dir\\' tail")).succeeded()
			.outIsExactly("0:C:\\my dir\\" + lineSeparator() + "1:tail" + lineSeparator());
	}

	@ParameterizedTest
	@ValueSource(strings = { "powershell", "pwsh" })
	void shouldKeepBatchArgumentsInJdkExec(String shell) {
		String exec = "jbang jdk exec --jdk-providers javahome .\\echo.bat ";
		assertThat(powershell(shell, exec + "'C:\\data*\\' 'C:\\data*' 'C:\\my dir?\\' tail")).succeeded()
			.outContains("ARG = C:\\data*\\" + lineSeparator() + "ARG = C:\\data*" + lineSeparator()
					+ "ARG = C:\\my dir?\\" + lineSeparator() + "ARG = tail" + lineSeparator());
		assertThat(powershell(shell, exec + "'x*' '' tail")).succeeded().outContains("\"\" tail");
		assertThat(powershell(shell, exec + "'C:\\my dir\\' tail")).succeeded()
			.outContains("ARG = C:\\my dir\\" + lineSeparator() + "ARG = tail" + lineSeparator());
		assertThat(powershell(shell, exec + "x '' tail")).succeeded().outContains("\"\" tail");
	}

	@ParameterizedTest
	@ValueSource(strings = { "powershell", "pwsh" })
	void shouldKeepExitCodesInJdkExec(String shell) {
		String exec = "jbang jdk exec --jdk-providers javahome ";
		assertThat(powershell(shell, exec + "Write-Error 'failed'")).exitedWith(1);
		assertThat(powershell(shell, exec + "cmd.exe /d /c exit 255")).exitedWith(255);
		String delegated = "function delegated { cmd.exe /d /c exit $args[0] }; " + exec + "delegated ";
		assertThat(powershell(shell, delegated + "37")).exitedWith(37);
		assertThat(powershell(shell, delegated + "255")).exitedWith(255);
		assertThat(powershell(shell, delegated + "255 '*'")).exitedWith(255);
	}

	@Test
	void shouldKeepArgumentsSeparateAfterTrailingBackslash() {
		String expected = "0:C:\\data[\\" + lineSeparator() + "1:tail" + lineSeparator();
		assertThat(shell("jbang echo.java C:\\data[\\ tail")).succeeded().outIsExactly(expected);
	}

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
}
