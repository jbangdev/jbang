package dev.jbang.util;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class CommandBuffer {
	private List<String> arguments;
	private Util.Shell shell = Util.getShell();
	private boolean powershellLegacyArgumentPassing;

	// 8192 character command line length limit imposed by CMD.EXE
	public static final int MAX_LENGTH_WINCLI = 8000;
	// Windows API has a limit of 32,768 characters for the lpCommandLine parameter
	public static final int MAX_LENGTH_WINPROCBUILDER = 32000;

	private static final Pattern JAVA_LAUNCHER = Pattern.compile("(?i)(?:.*[/\\\\])?javaw?(?:\\.exe)?");

	// NB: This might not be a definitive list of safe characters
	// cmdSafeChars = Pattern.compile("[^\\Q&()[]{}^=;!'+,`~<>|\\E]*");
	static Pattern cmdSafeChars = Pattern.compile("[a-zA-Z0-9.,_+=:;@()/\\\\-]*");
	// TODO: Figure out what the real list of safe characters is for PowerShell
	static Pattern pwrSafeChars = Pattern.compile("[a-zA-Z0-9_+=@\\\\-]*");
	static Pattern shellSafeChars = Pattern.compile("[a-zA-Z0-9._+=:@%/-]*");

	static Pattern cmdNeedQuotesChars = Pattern.compile("[\\Q&()[]{}^=;!'+,`~\\E]");

	public static CommandBuffer of() {
		return new CommandBuffer();
	}

	public static CommandBuffer of(Collection<String> arguments) {
		return new CommandBuffer(arguments);
	}

	public static CommandBuffer of(String... arguments) {
		return new CommandBuffer(arguments);
	}

	public CommandBuffer() {
		arguments = new ArrayList<>();
	}

	public CommandBuffer(Collection<String> arguments) {
		this.arguments = new ArrayList<>(arguments);
	}

	public CommandBuffer(String... arguments) {
		this.arguments = new ArrayList<>(Arrays.asList(arguments));
	}

	public CommandBuffer shell(Util.Shell shell) {
		this.shell = shell;
		return this;
	}

	/**
	 * Tells that the start script (jbang, jbang.cmd or jbang.ps1) runs this command
	 * right away. In a PowerShell that drops an empty argument when it calls a
	 * native program (see {@link Util#isPowershellLegacyArgumentPassing()}), an
	 * empty argument is then written as <code>'""'</code>. Do not use this for a
	 * command that is stored, such as an installed launcher: the PowerShell that
	 * runs it later can be another one.
	 */
	public CommandBuffer runByStartupScript() {
		this.powershellLegacyArgumentPassing = Util.isPowershellLegacyArgumentPassing();
		return this;
	}

	public ProcessBuilder asProcessBuilder() {
		List<String> args = arguments.stream()
			.map(a -> escapeProcessBuilderArgument(a, shell))
			.collect(Collectors.toList());
		return new ProcessBuilder(args);
	}

	public String asCommandLine() {
		return String.join(" ", escapeShellArguments(arguments, shell, powershellLegacyArgumentPassing));
	}

	/**
	 * Render a batch command for PowerShell's Legacy argument passing. Batch files
	 * keep backslashes literally. Supply quotes for empty arguments and paths where
	 * PowerShell would otherwise double trailing backslashes.
	 */
	public String asPowershellBatchCommandLine() {
		List<String> batch = new ArrayList<>(arguments);
		for (int i = 1; i < batch.size(); i++) {
			String arg = batch.get(i);
			if (arg.isEmpty() || needsPowershellPathQuotes(arg)) {
				batch.set(i, "\"" + arg + "\"");
			}
		}
		return String.join(" ", escapeShellArguments(batch, Util.Shell.powershell, false));
	}

	public CommandBuffer usingArgsFile() throws IOException {
		if (arguments.size() < 2 || arguments.get(1).startsWith("@")) {
			return this;
		}
		// @-files avoid problems on Windows with very long command lines
		final Path argsFile = Files.createTempFile("jbang", ".args");
		try (PrintWriter pw = new PrintWriter(argsFile.toFile())) {
			// write all arguments except the first to the file
			for (int i = 1; i < arguments.size(); ++i) {
				pw.println(escapeArgsFileArgument(arguments.get(i)));
			}
		}
		return CommandBuffer.of(arguments.get(0), "@" + argsFile);
	}

	/**
	 * Determines if it's necessary to switch to an args file depending on the OS
	 * and Shell being used and the command to run.
	 * 
	 * @return either this <code>CommandBuffer</code> or a new one using an args
	 *         file.
	 * @throws IOException throws an exception if the args file could not be
	 *                     created.
	 */
	public CommandBuffer applyWindowsMaxProcessLimit() throws IOException {
		String cmd = arguments.get(0).toLowerCase();
		if (cmd.endsWith(".bat") || cmd.endsWith(".cmd")) {
			return applyWindowsMaxCliLimit();
		}
		return applyWindowsMaxLengthLimit(MAX_LENGTH_WINPROCBUILDER);
	}

	/**
	 * Determines if it's necessary to switch to an args file depending on the OS
	 * being used. Use this when its known beforehand that on Windows the command
	 * can only use the more limited command size available to the command line
	 * (about 8Kb). This is normally the case when trying to run batch files for
	 * example. But in the case of JBang it's also used when returning the command
	 * that should be executed by the startup script.
	 * 
	 * @return either this <code>CommandBuffer</code> or a new one using an args
	 *         file.
	 * @throws IOException throws an exception if the args file could not be
	 *                     created.
	 */
	public CommandBuffer applyWindowsMaxCliLimit() throws IOException {
		return applyWindowsMaxLengthLimit(MAX_LENGTH_WINCLI);
	}

	private CommandBuffer applyWindowsMaxLengthLimit(int maxLength) throws IOException {
		String args = asCommandLine();
		// Check if we can and need to use @-files on Windows
		if (args.length() > maxLength && Util.isWindows()) {
			return usingArgsFile();
		} else {
			return this;
		}
	}

	/**
	 * Escapes list of arguments where necessary using the way of escaping that is
	 * appropriate for the shell we're running in
	 */
	private static List<String> escapeShellArguments(List<String> args, Util.Shell shell,
			boolean powershellLegacyArgumentPassing) {
		if (shell == Util.Shell.cmd && !args.isEmpty() && JAVA_LAUNCHER.matcher(args.get(0)).matches()) {
			return args.stream().map(arg -> escapeCmdArgument(arg, true)).collect(Collectors.toList());
		}
		return args.stream()
			.map(arg -> escapeShellArgument(arg, shell, powershellLegacyArgumentPassing))
			.collect(Collectors.toList());
	}

	public static String escapeShellArgument(String arg, Util.Shell shell) {
		return escapeShellArgument(arg, shell, false);
	}

	private static String escapeShellArgument(String arg, Util.Shell shell, boolean powershellLegacyArgumentPassing) {
		switch (shell) {
		case bash:
			return escapeBashArgument(arg);
		case cmd:
			return escapeCmdArgument(arg, false);
		case powershell:
			return escapePowershellArgument(arg, powershellLegacyArgumentPassing);
		}
		return arg;
	}

	private static String escapeBashArgument(String arg) {
		if (arg.isEmpty() || !shellSafeChars.matcher(arg).matches()) {
			// We need to use single quoting to prevent any form of expansion.
			// But to be able to use single quotes inside the argument we need
			// to escape them with a backslash. But if we are already using
			// single quotes then we can not use escapes. To fix that we use
			// a concatenation of single quoted strings with escaped single
			// quotes in between.
			arg = arg.replaceAll("(['])", "'\\\\''");
			arg = "'" + arg + "'";
		}
		return arg;
	}

	private static String escapeCmdArgument(String arg, boolean javaLauncher) {
		if (arg.isEmpty() || !cmdSafeChars.matcher(arg).matches()) {
			arg = arg.replaceAll("([()!^<>&|% ])", "^$1");
			arg = arg.replaceAll("([\"])", "\\\\^$1");
			// java.exe treats a backslash before the closing quote as an escape.
			// Batch files receive the backslashes literally.
			if (javaLauncher) {
				arg = arg.replaceFirst("(\\\\+)\\z", "$1$1");
			}
			arg = "^\"" + arg + "^\"";
		}
		return arg;
	}

	private static boolean needsPowershellPathQuotes(String arg) {
		return arg.endsWith("\\") && (arg.contains(" ") || arg.contains("\t"));
	}

	static String escapePowershellArgument(String arg, boolean legacyArgumentPassing) {
		// PowerShell's own quotes disappear before java.exe checks for wildcards.
		if (legacyArgumentPassing && (arg.indexOf('*') >= 0 || arg.indexOf('?') >= 0 || arg.indexOf('"') >= 0
				|| needsPowershellPathQuotes(arg))) {
			// Double backslashes before literal quotes and the closing quote.
			arg = "\"" + arg.replaceAll("(\\\\*)\"", "$1$1\\\\\"").replaceAll("(\\\\+)$", "$1$1") + "\"";
		}
		if (arg.isEmpty() && legacyArgumentPassing) {
			// Windows PowerShell 5.1 drops '' when it calls a native program,
			// but it passes '""' as an empty argument. PowerShell 7.3 and later
			// passes '""' as two quote characters, so use it only when needed.
			return "'\"\"'";
		}
		if (arg.isEmpty() || !pwrSafeChars.matcher(arg).matches()) {
			arg = arg.replaceAll("(['])", "''");
			arg = "'" + arg + "'";
		}
		return arg;
	}

	private static String escapeArgsFileArgument(String arg) {
		if (arg.isEmpty() || !shellSafeChars.matcher(arg).matches()) {
			arg = arg.replaceAll("([\"'\\\\])", "\\\\$1");
			arg = "\"" + arg + "\"";
		}
		return arg;
	}

	private static String escapeProcessBuilderArgument(String arg, Util.Shell shell) {
		// This code is meant to deal with special characters on Windows
		// that get treated as argument separators if left unquoted.
		// (For a list of those characters see the output of `CMD /?`)
		// The code is NOT able to handle double quotes as part of the
		// argument, this is close to impossible to handle on Windows.
		// (see
		// https://stackoverflow.com/questions/30157414/batch-argument-with-quotes-and-spaces)
		if (Util.isWindows() && cmdNeedQuotesChars.matcher(arg).find()) {
			arg = "\"" + arg + "\"";
		}
		return arg;
	}
}
