package dev.jbang;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.logging.LogManager;
import java.util.stream.Collectors;

import org.aesh.AeshRuntimeRunner;
import org.aesh.command.CommandResult;
import org.aesh.command.validator.OptionValidatorException;

import dev.jbang.catalog.Alias;
import dev.jbang.catalog.Catalog;
import dev.jbang.cli.JBang;
import dev.jbang.cli.JBangDefaultValueProvider;
import dev.jbang.search.SearchScorer;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.Util;
import dev.jbang.util.VersionChecker;

public class Main {
	/**
	 * aesh built-in commands that {@link AeshRuntimeRunner} intercepts, but only
	 * when they are the first argument (completion script generation, dynamic
	 * completion, documentation generation). We must pass these through untouched
	 * so they stay at {@code args[0]} and are not rewritten into a default
	 * {@code run} invocation.
	 */
	private static final Set<String> AESH_BUILTIN_COMMANDS = new LinkedHashSet<>(Arrays.asList(
			"--aesh-complete", "--aesh-completion", "--aesh-completion-install", "--aesh-doc"));

	public static void main(String... args) {
		// In native-image mode the JVM never sees JBANG_JAVA_OPTIONS, so
		// we parse -Dkey=value entries from it here and set them as system
		// properties. On the JVM this is harmless (properties are already set).
		applyJavaOptionsFromEnv();

		// Set up JUL logging so the output looks like JBang output
		try {
			LogManager.getLogManager().readConfiguration(Main.class.getResourceAsStream("/logging.properties"));
		} catch (IOException e) {
			// Ignore
		}

		if (AeshRuntimeRunner.handleDynamicCompletion(args, JBang.class)) {
			return;
		}

		String[] newArgs = handleDefaultRun(args);

		Util.verboseMsg("jbang version " + Util.getJBangVersion());
		Future<String> versionCheckResult = VersionChecker.newerVersionAsync();
		int exitCode = 0;
		try {
			CommandResult result = AeshRuntimeRunner.builder()
				.helpDefaults(JBang.HELP_DEFAULTS)
				.argumentsSectionDefault(JBang.ARGUMENTS_SECTION)
				.command(JBang.class)
				.args(newArgs)
				.defaultValueProvider(new JBangDefaultValueProvider())
				.execute();
			if (result != null) {
				exitCode = result.getResultValue();
			}
		} catch (ExitException e) {
			if (e.getStatus() != 0) {
				Util.errorMsg(null, e);
			}
			exitCode = e.getStatus();
		} catch (Exception e) {
			// Unwrap to find the root cause
			Throwable cause = e;
			while (cause.getCause() != null) {
				cause = cause.getCause();
			}
			if (cause instanceof IllegalArgumentException
					|| cause instanceof OptionValidatorException) {
				// Converter/validation errors from aesh (e.g. invalid enum values,
				// option validator rejections)
				Util.errorMsg(cause.getMessage());
				exitCode = ExitException.EXIT_INVALID_INPUT;
			} else if (cause instanceof ExitException) {
				exitCode = ((ExitException) cause).getStatus();
				if (exitCode != 0) {
					Util.errorMsg(null, e);
				}
			} else {
				Util.errorMsg(null, e);
				if (Util.isVerbose()) {
					Util.infoMsg(
							"If you believe this a bug in jbang, open an issue at https://github.com/jbangdev/jbang/issues");
				}
				exitCode = ExitException.EXIT_INTERNAL_ERROR;
			}
		} finally {
			VersionChecker.informOrCancel(versionCheckResult);
		}
		if (exitCode != 0) {
			System.exit(exitCode);
		}
	}

	private static Set<String> subcommandNames;

	public static Set<String> getSubcommandNames() {
		if (subcommandNames == null) {
			Set<String> names = new LinkedHashSet<>();
			names.add("run");
			names.add("build");
			names.add("edit");
			names.add("init");
			names.add("alias");
			names.add("template");
			names.add("catalog");
			names.add("trust");
			names.add("cache");
			names.add("completion");
			names.add("jdk");
			names.add("version");
			names.add("wrapper");
			names.add("info");
			names.add("app");
			names.add("export");
			names.add("config");
			names.add("deps");
			names.add("skill");
			subcommandNames = names;
		}
		return subcommandNames;
	}

	/**
	 * Reads {@code JBANG_JAVA_OPTIONS} from the environment and applies any
	 * {@code -Dkey=value} entries as system properties. This makes proxy settings,
	 * trust stores, etc. work in native-image mode where the JVM launcher isn't
	 * there to process them.
	 */
	static void applyJavaOptionsFromEnv() {
		// Only needed in native-image mode — on JVM the launcher handles -D flags
		if (!JavaUtil.inNativeImage()) {
			return;
		}
		String opts = System.getenv("JBANG_JAVA_OPTIONS");
		if (opts == null || opts.isEmpty()) {
			return;
		}
		for (String token : opts.split("\\s+")) {
			if (token.startsWith("-D") && token.length() > 2) {
				String prop = token.substring(2);
				int eq = prop.indexOf('=');
				if (eq > 0) {
					System.setProperty(prop.substring(0, eq), prop.substring(eq + 1));
				} else {
					System.setProperty(prop, "");
				}
			}
		}
	}

	public static String[] handleDefaultRun(String[] args) {
		if (args == null) {
			return args;
		}
		// Filter out null entries that can appear when tests pass null in varargs
		boolean hasNulls = false;
		for (String a : args) {
			if (a == null) {
				hasNulls = true;
				break;
			}
		}
		if (hasNulls) {
			List<String> filtered = new ArrayList<>();
			for (String a : args) {
				if (a != null) {
					filtered.add(a);
				}
			}
			args = filtered.toArray(new String[0]);
		}
		// PowerShell 5.1 splits -Dfoo.bar=baz at the first dot into two tokens:
		// "-Dfoo" and ".bar=baz". Rejoin such pairs before aesh sees them.
		args = rejoinSplitDashDArgs(args);
		// Let aesh's built-in --aesh-* commands pass through untouched so they remain
		// at args[0] where AeshRuntimeRunner intercepts them (otherwise a trailing
		// value like `--aesh-doc markdown` would be rewritten into a default run).
		if (args.length > 0 && AESH_BUILTIN_COMMANDS.contains(args[0])) {
			return args;
		}
		List<String> leadingOpts = new ArrayList<>();
		List<String> remainingArgs = new ArrayList<>();
		boolean foundParam = false;
		for (String arg : args) {
			if (!arg.startsWith("-") || arg.equals("-") || arg.equals("--")) {
				foundParam = true;
			}
			if (foundParam) {
				remainingArgs.add(arg);
			} else {
				leadingOpts.add(arg);
			}
		}
		// Check for deprecated flags in leading options only
		for (String opt : leadingOpts) {
			String key = opt.contains("=") ? opt.substring(0, opt.indexOf("=")) : opt;
			String replacement = getDeprecatedFlagReplacement(key);
			if (replacement != null) {
				System.err.printf(
						"%s is a deprecated and now removed flag. See %s for more details on its replacement.%n",
						key, replacement);
				throw new ExitException(ExitException.EXIT_INVALID_INPUT,
						key + " is a deprecated and now removed flag");
			}
		}
		// Check if we have a parameter, and it's not the same as any of the subcommand
		// names
		if (!remainingArgs.isEmpty()) {
			String cmd = remainingArgs.get(0);
			if (hasRunOpts(leadingOpts)) {
				List<String> jbangOpts = stripNonInheritedJBangOpts(leadingOpts);
				List<String> result = new ArrayList<>(jbangOpts);
				result.add("run");
				result.addAll(leadingOpts);
				result.addAll(remainingArgs);
				args = result.toArray(args);
			} else if (!getSubcommandNames().contains(cmd)) {
				if (Catalog.isValidName("jbang-" + cmd) && Alias.get("jbang-" + cmd) != null) {
					// We found a matching "jbang-xxx" alias
					remainingArgs.set(0, "jbang-" + cmd);
				} else if (Catalog.isValidName(cmd) && Alias.get(cmd) != null) {
					// We found an exactly matching alias.
					// We do this test because we want aliases to have a higher
					// priority than the next case, which is to look up commands
					// in the user's PATH which might be slow-ish
				} else if (Catalog.isValidName(cmd) && Util.searchPath("jbang-" + cmd) != null) {
					// We found a matching "jbang-xxx" command on the user's PATH
					List<String> result = new ArrayList<>();
					result.add("jbang-" + cmd);
					result.addAll(leadingOpts);
					result.add("--");
					result.addAll(remainingArgs.subList(1, remainingArgs.size()));
					String cmdLine = String.join(" ", result);
					Util.verboseMsg("run plugin: " + cmdLine);
					System.out.println(cmdLine);
					throw new ExitException(ExitException.EXIT_EXECUTE, cmdLine);
				} else {
					// No alias or external command matched. Before falling through
					// to implicit "run", check for a typo of a known subcommand. Only
					// suggest if the input doesn't look like a file/script
					// reference (no path separators, no extensions, no URLs).
					String suggestion = findClosestSubcommand(cmd);
					if (suggestion != null && !looksLikeScriptRef(cmd)) {
						Util.warnMsg("'" + cmd + "' is not a jbang command. Did you mean '" + suggestion + "'?");
						Util.infoMsg("See 'jbang --help' for available commands.");
					}
				}
				// In all other cases assume it's an implicit "run"
				List<String> jbangOpts = stripNonInheritedJBangOpts(leadingOpts);
				List<String> result = new ArrayList<>(jbangOpts);
				result.add("run");
				result.addAll(leadingOpts);
				result.addAll(remainingArgs);
				args = result.toArray(args);
			}
		}
		return args;
	}

	private static boolean hasRunOpts(List<String> opts) {
		boolean res = opts.contains("-i") || opts.contains("--interactive")
				|| opts.contains("-c") || opts.contains("--code") || opts.contains("--build-dir");
		res = res || opts.stream()
			.anyMatch(o -> o.startsWith("-i=") || o.startsWith("--interactive=")
					|| o.startsWith("-c=") || o.startsWith("--code=") || o.startsWith("--build-dir="));
		return res;
	}

	private static String getDeprecatedFlagReplacement(String flag) {
		switch (flag) {
		case "--init":
			return "jbang init --help";
		case "--edit":
		case "--edit-live":
			return "jbang edit --help";
		case "--trust":
			return "jbang trust --help";
		case "--alias":
			return "jbang alias --help";
		default:
			return null;
		}
	}

	/**
	 * Finds the closest matching subcommand for a mistyped input using Levenshtein
	 * distance. Returns the suggestion if the edit distance is small enough (max 2
	 * for short commands, max 3 for longer ones), or null if no close match.
	 */
	public static String findClosestSubcommand(String input) {
		String bestMatch = null;
		int bestDistance = Integer.MAX_VALUE;
		for (String cmd : getSubcommandNames()) {
			int distance = SearchScorer.calculate(input.toLowerCase(), cmd.toLowerCase()).distance();
			if (distance < bestDistance) {
				bestDistance = distance;
				bestMatch = cmd;
			}
		}
		// Threshold: max distance 2 for short commands (<=5 chars), 3 for longer
		int maxDistance = input.length() <= 5 ? 2 : 3;
		if (bestDistance > 0 && bestDistance <= maxDistance) {
			return bestMatch;
		}
		return null;
	}

	/**
	 * Returns true if the input looks like a script/file reference rather than a
	 * mistyped command. Checks for path separators, file extensions, URLs, and GAV
	 * coordinates.
	 */
	private static boolean looksLikeScriptRef(String input) {
		return input.contains("/") || input.contains("\\")
				|| input.contains(".") || input.contains(":")
				|| input.startsWith("http") || input.startsWith("@");
	}

	private static List<String> stripNonInheritedJBangOpts(List<String> opts) {
		List<String> jbangOpts = opts.stream()
			.filter(o -> "--preview".equals(o) || o.startsWith("--preview="))
			.collect(Collectors.toList());
		opts.removeAll(jbangOpts);
		return jbangOpts;
	}

	/**
	 * PowerShell 5.1 splits {@code -Dfoo.bar=baz} at the first dot into two tokens
	 * ({@code -Dfoo} and {@code .bar=baz}). This method rejoins such pairs before
	 * aesh sees them. A token is treated as a split continuation when it starts
	 * with {@code .} followed by a letter, which cannot be a valid path prefix
	 * ({@code ./} or {@code .\}) or a bare standalone argument.
	 */
	static String[] rejoinSplitDashDArgs(String[] args) {
		if (args.length < 2) {
			return args;
		}
		List<String> result = new ArrayList<>(args.length);
		int i = 0;
		while (i < args.length) {
			String arg = args[i];
			if (arg.startsWith("-D") && i + 1 < args.length) {
				String next = args[i + 1];
				// A property continuation starts with .letter-or-digit and contains no
				// path separator (guards against dotfiles like .hidden/script.java).
				if (next.length() >= 2 && next.charAt(0) == '.' && Character.isLetterOrDigit(next.charAt(1))
						&& !next.contains("/") && !next.contains("\\")) {
					arg = arg + next;
					i++;
				}
			}
			result.add(arg);
			i++;
		}
		if (result.size() == args.length) {
			return args;
		}
		return result.toArray(new String[0]);
	}
}
