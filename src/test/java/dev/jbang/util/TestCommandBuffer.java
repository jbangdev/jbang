package dev.jbang.util;

import static dev.jbang.util.Util.JBANG_RUNTIME_SHELL;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import dev.jbang.BaseTest;

public class TestCommandBuffer extends BaseTest {

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testRunWinBat() {
		String out = Util.runCommand(examplesTestFolder.resolve("echo.bat").toString(), "abc def", "abc;def",
				"abc=def", "abc,def");
		assertThat(out, containsString("ARG = abc def"));
		assertThat(out, containsString("ARG = abc;def"));
		assertThat(out, containsString("ARG = abc=def"));
		assertThat(out, containsString("ARG = abc,def"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testRunWinBatFromBash() {
		environmentVariables.set(JBANG_RUNTIME_SHELL, "bash");
		String out = Util.runCommand(examplesTestFolder.resolve("echo.bat").toString(), "abc def", "abc;def",
				"abc=def", "abc,def");
		assertThat(out, containsString("ARG = abc def"));
		assertThat(out, containsString("ARG = abc;def"));
		assertThat(out, containsString("ARG = abc=def"));
		assertThat(out, containsString("ARG = abc,def"));
	}

	@Test
	void testWindowsWildcardArguments() {
		assertThat(CommandBuffer.escapeShellArgument("x*.txt", Util.Shell.cmd), equalTo("^\"x*.txt^\""));
		assertThat(CommandBuffer.escapeShellArgument("x?.txt", Util.Shell.cmd), equalTo("^\"x?.txt^\""));
		assertThat(CommandBuffer.escapePowershellArgument("a'b*\\", true), equalTo("'\"a''b*\\\\\"'"));
		assertThat(CommandBuffer.escapePowershellArgument("x?.txt", false), equalTo("'x?.txt'"));
	}

	@Test
	void testPowershellBatchAndNativeQuoting() {
		CommandBuffer batch = CommandBuffer.of("build.cmd", "C:\\data*\\", "C:\\my dir\\", "", "tail");
		assertThat(batch.asPowershellBatchCommandLine(),
				equalTo("'build.cmd' 'C:\\data*\\' '\"C:\\my dir\\\"' '\"\"' tail"));
		assertThat(CommandBuffer.escapePowershellArgument("C:\\my dir\\", true), equalTo("'\"C:\\my dir\\\\\"'"));
		assertThat(CommandBuffer.escapePowershellArgument("C:\\my dir\\", false), equalTo("'C:\\my dir\\'"));
	}

	@Test
	void testCmdDoublesTrailingBackslashesOnlyForQuotedJavaArguments() {
		assertThat(CommandBuffer.of("java", "x*\\", "x?\\\\", "C:\\data\\").shell(Util.Shell.cmd).asCommandLine(),
				equalTo("java ^\"x*\\\\^\" ^\"x?\\\\\\\\^\" C:\\data\\"));
		assertThat(CommandBuffer.of("C:\\jdk\\bin\\java.exe", "C:\\my dir\\").shell(Util.Shell.cmd).asCommandLine(),
				equalTo("C:\\jdk\\bin\\java.exe ^\"C:\\my^ dir\\\\^\""));
		assertThat(CommandBuffer.of("editor.cmd", "C:\\my dir\\").shell(Util.Shell.cmd).asCommandLine(),
				equalTo("editor.cmd ^\"C:\\my^ dir\\^\""));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testCmdBatchFileKeepsTrailingBackslash() {
		String command = CommandBuffer.of(examplesTestFolder.resolve("echo.bat").toString(), "C:\\my dir\\", "tail")
			.shell(Util.Shell.cmd)
			.asCommandLine();
		assertThat(Util.runCommand("cmd", "/c", command), containsString("ARG = C:\\my dir\\\nARG = tail"));
	}

	@Test
	void testCmdDoesNotEscapeDotAndComma() {
		assertThat(CommandBuffer.escapeShellArgument("-Djavafx.preview=true", Util.Shell.cmd),
				equalTo("-Djavafx.preview=true"));
		assertThat(CommandBuffer.escapeShellArgument("abc,def", Util.Shell.cmd),
				equalTo("abc,def"));
	}

	// PowerShell 5.1 splits -Dfoo.bar=baz at the dot and passes the rest on as a
	// class name, so dotted system property names must be quoted. See #1849.
	@Test
	void testPowershellQuotesDottedDashD() {
		assertThat(CommandBuffer.escapeShellArgument("-Dgroovy.grape.enable=false", Util.Shell.powershell),
				equalTo("'-Dgroovy.grape.enable=false'"));
		assertThat(CommandBuffer.escapeShellArgument("-Dfoo.bar=baz", Util.Shell.powershell),
				equalTo("'-Dfoo.bar=baz'"));
	}

	@Test
	void testPowershellQuotesDashDWithSpecialValues() {
		assertThat(CommandBuffer.escapeShellArgument("-Dfoo=a b", Util.Shell.powershell),
				equalTo("'-Dfoo=a b'"));
		assertThat(CommandBuffer.escapeShellArgument("-Dfoo=a'b", Util.Shell.powershell),
				equalTo("'-Dfoo=a''b'"));
	}

	@Test
	void testPowershellEscapesUnsafeChars() {
		assertThat(CommandBuffer.escapeShellArgument("-Djavafx.preview=true", Util.Shell.powershell),
				equalTo("'-Djavafx.preview=true'"));
		assertThat(CommandBuffer.escapeShellArgument("abc,def", Util.Shell.powershell),
				equalTo("'abc,def'"));
		assertThat(CommandBuffer.escapeShellArgument("foo:bar", Util.Shell.powershell),
				equalTo("'foo:bar'"));
		assertThat(CommandBuffer.escapeShellArgument("foo;bar", Util.Shell.powershell),
				equalTo("'foo;bar'"));
		assertThat(CommandBuffer.escapeShellArgument("foo(bar)", Util.Shell.powershell),
				equalTo("'foo(bar)'"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testRunWinPS1() {
		String out = CommandBuffer.of("abc def", "abc;def").shell(Util.Shell.powershell).asCommandLine();
		assertThat(out, equalTo("'abc def' 'abc;def'"));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitExe1() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.exe", 1000))
			.shell(Util.Shell.cmd)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), greaterThan(2));
		assertThat(pb.command().get(1), not(anyOf(startsWith("@"), startsWith("\"@"))));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitExe2() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.exe", 4000))
			.shell(Util.Shell.cmd)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testApplyOthersMaxProcessLimit() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo", 4000))
			.shell(Util.Shell.bash)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), greaterThan(2));
		assertThat(pb.command().get(1), not(anyOf(startsWith("@"), startsWith("\"@"))));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitBat() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.bat", 1000))
			.shell(Util.Shell.cmd)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitBatFromBash() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.bat", 1000))
			.shell(Util.Shell.bash)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitCmd() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.cmd", 1000))
			.shell(Util.Shell.cmd)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testApplyWindowsMaxProcessLimitCmdFromBash() throws IOException {
		ProcessBuilder pb = CommandBuffer.of(argsTooLong("foo.cmd", 1000))
			.shell(Util.Shell.bash)
			.applyWindowsMaxProcessLimit()
			.asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	void testUsingArgsFileWith1Arg() throws IOException {
		ProcessBuilder pb = CommandBuffer.of("abc").usingArgsFile().asProcessBuilder();
		assertThat(pb.command().size(), equalTo(1));
	}

	@Test
	void testUsingArgsFileWith3Args() throws IOException {
		ProcessBuilder pb = CommandBuffer.of("abc", "def", "ghi").usingArgsFile().asProcessBuilder();
		assertThat(pb.command().size(), equalTo(2));
		assertThat(pb.command().get(1), anyOf(startsWith("@"), startsWith("\"@")));
	}

	@Test
	void testEmptyArgumentIsKept() {
		assertThat(CommandBuffer.of("java", "", "x").shell(Util.Shell.bash).asCommandLine(), equalTo("java '' x"));
		assertThat(CommandBuffer.of("java", "", "x").shell(Util.Shell.cmd).asCommandLine(), equalTo("java ^\"^\" x"));
		assertThat(CommandBuffer.of("java", "", "x").shell(Util.Shell.powershell).asCommandLine(),
				equalTo("java '' x"));
	}

	@Test
	void testEmptyArgumentForLegacyPowershell() {
		environmentVariables.set(Util.JBANG_PS_LEGACY_ARGUMENT_PASSING, "true");

		// the start script runs this command right away, in the same PowerShell
		assertThat(CommandBuffer.of("java", "", "x").shell(Util.Shell.powershell).runByStartupScript().asCommandLine(),
				equalTo("java '\"\"' x"));
		// a stored command, such as an installed launcher, can run in another
		// PowerShell later, so it does not depend on the current one
		assertThat(CommandBuffer.of("jbang", "", "x").shell(Util.Shell.powershell).asCommandLine(),
				equalTo("jbang '' x"));
		// PowerShell already quotes arguments with spaces.
		assertThat(
				CommandBuffer.of("java", "a b", "x").shell(Util.Shell.powershell).runByStartupScript().asCommandLine(),
				equalTo("java 'a b' x"));
	}

	@Test
	void testEmptyArgumentForPowershell() {
		environmentVariables.set(Util.JBANG_PS_LEGACY_ARGUMENT_PASSING, "false");
		assertThat(CommandBuffer.of("java", "", "x").shell(Util.Shell.powershell).runByStartupScript().asCommandLine(),
				equalTo("java '' x"));
	}

	@Test
	void testUsingArgsFileKeepsEmptyArgument() throws IOException {
		ProcessBuilder pb = CommandBuffer.of("java", "", "x").usingArgsFile().asProcessBuilder();
		Path argsFile = Paths.get(pb.command().get(1).replace("\"", "").substring(1));
		assertThat(Files.readAllLines(argsFile), contains("\"\"", "x"));
	}

	@Test
	void testUsingArgsFileNoDup() throws IOException {
		CommandBuffer cmd = CommandBuffer.of("abc", "def", "ghi").usingArgsFile();
		CommandBuffer cmd2 = cmd.usingArgsFile();
		assertThat(cmd, is(cmd2));
	}

	private String[] argsTooLong(String cmd, int cnt) {
		String[] args = new String[cnt];
		args[0] = cmd;
		for (int i = 1; i < args.length; i++) {
			args[i] = "argument " + i;
		}
		return args;
	}
}
