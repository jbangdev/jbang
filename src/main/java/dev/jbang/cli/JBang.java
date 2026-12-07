package dev.jbang.cli;

import java.io.IOException;
import java.util.EnumSet;

import org.aesh.AeshRuntimeRunner;
import org.aesh.command.AeshCommandRuntimeBuilder;
import org.aesh.command.ArgumentsSection;
import org.aesh.command.Command;
import org.aesh.command.CommandDefinition;
import org.aesh.command.CommandResult;
import org.aesh.command.CommandRuntime;
import org.aesh.command.Execution;
import org.aesh.command.Executor;
import org.aesh.command.HelpFeature;
import org.aesh.command.impl.parser.CommandLineParser;
import org.aesh.command.impl.registry.AeshCommandRegistryBuilder;
import org.aesh.command.option.Option;
import org.aesh.command.registry.CommandRegistry;

import dev.jbang.ExitException;
import dev.jbang.Main;
import dev.jbang.util.Util;

@CommandDefinition(name = "jbang", description = "jbang is a tool for building and running .java/.jsh scripts and jar packages.", groupCommands = {
		Run.class, Build.class, Init.class, Edit.class, Deps.class,
		Cache.class, Export.class, Jdk.class,
		Config.class, Trust.class, Alias.class, Template.class, Catalog.class, App.class,
		Skill.class, Completion.class, Info.class, Version.class,
		Wrapper.class }, helpSectionProvider = ExternalCommandsProvider.class)
public class JBang extends BaseCommand {

	/**
	 * Fleet-wide help formatting applied to every (sub)command: collapse the long
	 * option list in the synopsis, and print a command's own options before
	 * inherited global options. Set once here instead of repeating the toggles on
	 * every {@code @CommandDefinition}.
	 */
	public static final EnumSet<HelpFeature> HELP_DEFAULTS = EnumSet.of(
			HelpFeature.COLLAPSE_SYNOPSIS, HelpFeature.DEFAULT_OPTIONS_FIRST,
			HelpFeature.HEADER_BEFORE_SYNOPSIS);

	/**
	 * Render positional arguments in their own "Arguments:" section. In aesh 3.19
	 * this moved out of {@link HelpFeature} into a separate placement enum.
	 */
	public static final ArgumentsSection ARGUMENTS_SECTION = ArgumentsSection.FIRST;

	@Option(shortName = 'V', name = "version", hasValue = false, helpGroup = "Global options", description = "Display version info (use `${ROOT-COMMAND-NAME} --verbose version` for more details)")
	boolean versionRequested;

	@Override
	public void beforeParse() {
		Util.setVerbose(false);
		Util.setQuiet(false);
		Util.setOffline(false);
		Util.setFresh(false);
		Util.setPreview(false);
		Util.setPrintExceptions(false);
		Util.setKeepBuild(false);
	}

	public Integer doCall() throws IOException {
		if (versionRequested) {
			System.out.println(Util.getJBangVersion());
			return ExitException.EXIT_OK;
		}
		if (commandInvocation != null) {
			System.err.println(commandInvocation.getHelpInfo());
		}
		return ExitException.EXIT_OK;
	}

	public static int execute(String... args) {
		try {
			String[] newArgs = Main.handleDefaultRun(args);
			CommandResult result = AeshRuntimeRunner.builder()
				.helpDefaults(HELP_DEFAULTS)
				.argumentsSectionDefault(ARGUMENTS_SECTION)
				.command(JBang.class)
				.args(newArgs)
				.defaultValueProvider(new JBangDefaultValueProvider())
				.execute();
			return result != null ? result.getResultValue() : ExitException.EXIT_OK;
		} catch (ExitException e) {
			return e.getStatus();
		} catch (RuntimeException e) {
			Throwable cause = e.getCause();
			Throwable deepest = e;
			while (cause != null) {
				if (cause instanceof ExitException) {
					return ((ExitException) cause).getStatus();
				}
				deepest = cause;
				cause = cause.getCause();
			}
			if (deepest instanceof RuntimeException) {
				throw (RuntimeException) deepest;
			}
			throw e;
		}
	}

	/**
	 * Renders the help text for a (sub)command as it would appear with
	 * {@code --help}. Pass the command path, e.g. {@code renderHelp("run")} or
	 * {@code renderHelp("jdk", "install")}. With no arguments the root help is
	 * returned.
	 */
	public static String renderHelp(String... commandPath) {
		try {
			CommandRegistry registry = AeshCommandRegistryBuilder.builder()
				.helpDefaults(HELP_DEFAULTS)
				.argumentsSectionDefault(ARGUMENTS_SECTION)
				.command(JBang.class)
				.create();
			String rootName = (String) registry.getAllCommandNames().iterator().next();
			CommandLineParser<?> parser = registry.getCommand(rootName, rootName)
				.getParser();
			for (String name : commandPath) {
				parser = parser.getChildParser(name);
				if (parser == null) {
					throw new IllegalArgumentException("Unknown command: " + name);
				}
			}
			return parser.printHelp();
		} catch (Exception e) {
			throw new RuntimeException("Failed to render help", e);
		}
	}

	@SuppressWarnings("unchecked")
	public static <T extends Command> T parseCommand(String... args) {
		try {
			String[] newArgs = Main.handleDefaultRun(args);
			CommandRegistry registry = AeshCommandRegistryBuilder.builder()
				.helpDefaults(HELP_DEFAULTS)
				.argumentsSectionDefault(ARGUMENTS_SECTION)
				.command(JBang.class)
				.create();
			CommandRuntime runtime = AeshCommandRuntimeBuilder.builder()
				.commandRegistry(registry)
				.defaultValueProvider(new JBangDefaultValueProvider())
				.build();
			String commandName = (String) registry.getAllCommandNames().iterator().next();
			Executor<?> executor = runtime.buildExecutor(commandName, newArgs);
			Execution<?> execution = executor.getExecutions().get(executor.getExecutions().size() - 1);
			execution.populateCommand();
			T cmd = (T) execution.getCommand();
			return cmd;
		} catch (Exception e) {
			throw new RuntimeException("Failed to parse command", e);
		}
	}

}
