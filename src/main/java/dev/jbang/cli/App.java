package dev.jbang.cli;

import static dev.jbang.util.JavaUtil.defaultJdkManager;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Argument;
import org.aesh.command.option.Arguments;
import org.aesh.command.option.Mixin;
import org.aesh.command.option.Option;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import dev.jbang.Cache;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.catalog.CatalogUtil;
import dev.jbang.dependencies.DependencyUtil;
import dev.jbang.devkitman.Jdk;
import dev.jbang.devkitman.util.OsUtils.Arch;
import dev.jbang.devkitman.util.OsUtils.OS;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.util.CommandBuffer;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.NetUtil;
import dev.jbang.util.UnpackUtil;
import dev.jbang.util.Util;

@CommandDefinition(name = "app", description = "Manage scripts installed on the user's PATH as commands.", groupCommands = {
		App.AppInstall.class, App.AppList.class, App.AppUninstall.class,
		App.AppSetup.class }, helpGroup = "Configuration")
public class App extends BaseCommand {

	@Override
	public Integer doCall() throws IOException {
		return missingSubcommand();
	}

	@Override
	public String prose() {
		return "Installs scripts, jars, GAVs or aliases as commands on your PATH, so you can run\n"
				+ "them without typing ${ROOT-COMMAND-NAME}. Run `${ROOT-COMMAND-NAME} app setup` once to put the install folder\n"
				+ "on your PATH.";
	}

	@Override
	public List<String> examples() {
		return Arrays.asList(
				"${COMMAND-FULL-NAME} install --name hello hello.java",
				"${COMMAND-FULL-NAME} list",
				"${COMMAND-FULL-NAME} uninstall hello",
				"${COMMAND-FULL-NAME} setup");
	}

	private static int emitShellCommand(String command) {
		if (command.isEmpty()) {
			return ExitException.EXIT_OK;
		}
		System.out.println(command);
		return ExitException.EXIT_EXECUTE;
	}

	public static void deleteCommandFiles(String name) {
		try (Stream<Path> files = Files.list(Settings.getConfigBinDir())) {
			files.filter(f -> f.getFileName().toString().equals(name)
					|| f.getFileName().toString().startsWith(name + "."))
				.forEach(f -> Util.deletePath(f, true));
		} catch (IOException e) {
			// Ignore
		}
	}

	@CommandDefinition(name = "install", description = "Install a script as a command.")
	public static class AppInstall extends BaseBuildCommand {

		@Mixin
		RunMixin runMixin;

		@Option(name = "force", hasValue = false, description = "Force re-installation")
		boolean force;

		@Option(name = "no-build", hasValue = false, description = "Don't pre-build the code before installation")
		boolean noBuild;

		@Option(name = "name", description = "A name for the command")
		String name;

		@Arguments(paramLabel = "params", index = "1..*", arity = "0..*", description = "Parameters to pass on to the script")
		public List<String> userParams = new ArrayList<>();

		@Override
		public Integer doCall() throws IOException {
			boolean installed;
			boolean installingJBang = "jbang".equals(scriptMixin.scriptOrFile);
			try {
				if (installingJBang) {
					if (name != null && !"jbang".equals(name)) {
						throw new ExitException(ExitException.EXIT_INVALID_INPUT,
								"It's not possible to install jbang with a different name");
					}
					installed = installJBang(force);
				} else {
					if ("jbang".equals(name)) {
						throw new ExitException(ExitException.EXIT_INVALID_INPUT, "jbang is a reserved name.");
					}
					if (name != null && !CatalogUtil.isValidName(name)) {
						throw new ExitException(ExitException.EXIT_INVALID_INPUT,
								"Not a valid command name: '" + name + "'");
					}
					installed = install();
				}
			} catch (IOException e) {
				throw new ExitException(ExitException.EXIT_INTERNAL_ERROR, "Could not install command", e);
			}
			if (!installed) {
				return ExitException.EXIT_OK;
			}

			String cmd = AppSetup.needsSetup() ? AppSetup.setupCommand(AppSetup.guessWithJava(), false, false) : "";
			String update = installingJBang ? cmdLauncherUpdateCommand() : null;
			if (update != null) {
				// CMD executes one line. The swap exits the batch, so it must run last.
				cmd = cmd.isEmpty() ? update : cmd + " & " + update;
			}
			return emitShellCommand(cmd);
		}

		private List<String> collectRunOptions() {
			List<String> opts = new ArrayList<>();
			opts.addAll(scriptMixin.opts());
			opts.addAll(buildMixin.opts());
			opts.addAll(dependencyInfoMixin.opts());
			opts.addAll(nativeMixin.opts());
			opts.addAll(runMixin.opts());
			if (Boolean.TRUE.equals(enablePreviewRequested)) {
				opts.add("--enable-preview");
			}
			return opts;
		}

		public boolean install() throws IOException {
			Path binDir = Settings.getConfigBinDir();
			if (!force && name != null && existScripts(binDir, name)) {
				Util.infoMsg("A script with name '" + name + "' already exists, use '--force' to install anyway.");
				return false;
			}
			String scriptRef = scriptMixin.scriptOrFile;
			ProjectBuilder pb = createBaseProjectBuilder();
			Project prj = pb.build(scriptRef);
			if (name == null) {
				name = CatalogUtil.nameFromRef(scriptRef);
				if (!force && existScripts(binDir, name)) {
					Util.infoMsg("A script with name '" + name + "' already exists, use '--force' to install anyway.");
					return false;
				}
			}
			if (!ProjectBuilder.isAlias(prj.getResourceRef()) && !DependencyUtil.looksLikeAGav(scriptRef)
					&& !prj.getResourceRef().isURL()) {
				scriptRef = prj.getResourceRef().getFile().toAbsolutePath().toString();
			}
			if (!noBuild) {
				prj.codeBuilder().build();
			}
			installScripts(name, scriptRef, collectRunOptions(), userParams);
			Util.infoMsg("Command installed: " + name);
			return true;
		}

		private static boolean existScripts(Path binDir, String name) {
			return Files.exists(binDir.resolve(name)) || Files.exists(binDir.resolve(name + ".cmd"))
					|| Files.exists(binDir.resolve(name + ".ps1"));
		}

		private static void installScripts(String name, String scriptRef, List<String> runOpts, List<String> runArgs)
				throws IOException {
			Path binDir = Settings.getConfigBinDir();
			binDir.toFile().mkdirs();
			if (Util.isWindows()) {
				installCmdScript(binDir.resolve(name + ".cmd"), scriptRef, runOpts, runArgs);
				installPSScript(binDir.resolve(name + ".ps1"), scriptRef, runOpts, runArgs);
				// Script references on Linux/Mac should never contain backslashes
				String nixRef = scriptRef.replace('\\', '/');
				installShellScript(binDir.resolve(name), nixRef, runOpts, runArgs);
			} else {
				installShellScript(binDir.resolve(name), scriptRef, runOpts, runArgs);
			}
		}

		private static void installShellScript(Path file, String scriptRef, List<String> runOpts, List<String> runArgs)
				throws IOException {
			List<String> cmd = new ArrayList<>();
			cmd.addAll(Arrays.asList("exec", "jbang", "run"));
			cmd.addAll(runOpts);
			cmd.add(scriptRef);
			cmd.addAll(runArgs);
			CommandBuffer cb = CommandBuffer.of(cmd);
			List<String> lines = Arrays.asList("#!/bin/sh", cb.shell(Util.Shell.bash).asCommandLine() + " \"$@\"");
			Files.write(file, lines, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE);
			if (!Util.isWindows()) {
				Util.setExecutable(file);
			}
		}

		private static void installCmdScript(Path file, String scriptRef, List<String> runOpts, List<String> runArgs)
				throws IOException {
			List<String> cmd = new ArrayList<>();
			cmd.addAll(Arrays.asList("jbang", "run"));
			cmd.addAll(runOpts);
			cmd.add(scriptRef);
			cmd.addAll(runArgs);
			CommandBuffer cb = CommandBuffer.of(cmd);
			List<String> lines = Arrays.asList("@echo off", cb.shell(Util.Shell.cmd).asCommandLine() + " %*");
			Files.write(file, lines, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE);
		}

		private static void installPSScript(Path file, String scriptRef, List<String> runOpts, List<String> runArgs)
				throws IOException {
			List<String> cmd = new ArrayList<>();
			cmd.addAll(Arrays.asList("jbang", "run"));
			cmd.addAll(runOpts);
			cmd.add(scriptRef);
			cmd.addAll(runArgs);
			CommandBuffer cb = CommandBuffer.of(cmd);
			List<String> lines = Collections.singletonList(cb.shell(Util.Shell.powershell).asCommandLine() + " @args");
			Files.write(file, lines, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.CREATE);
		}

		public static boolean installJBang(boolean force) throws IOException {
			Path binDir = Settings.getConfigBinDir();
			boolean managedJBang = Files.exists(binDir.resolve("jbang.jar"));
			boolean useNative = shouldUseNative();

			if (!force && (managedJBang || Util.searchPath("jbang") != null)) {
				Util.infoMsg("jbang is already available, re-run with --force to install anyway.");
				return false;
			}

			if (force || !managedJBang) {
				if (!Util.isOffline()) {
					Util.withCacheEvict(() -> {
						// Download JBang and unzip to ~/.jbang/bin/
						Util.infoMsg("Downloading and installing jbang...");
						Path zipFile = downloadJBang(useNative);
						Path urlsDir = Settings.getCacheDir(Cache.CacheClass.urls);
						Util.deletePath(urlsDir.resolve("jbang"), true);
						UnpackUtil.unpack(zipFile, urlsDir);
						// Keep the running files in place so copyJBangFiles can stage Windows updates.
						Path fromDir = urlsDir.resolve("jbang").resolve("bin");
						// the jar-only bundle we might have fallen back to has no native binary
						copyLocalJBangFiles(fromDir, binDir, useNative);
						return 0;
					});
				} else {
					Path jar = Util.getJarLocation();
					// TODO: this is duplicated in Wrapper.java - should be more shared.
					String jarName = jar.getFileName().toString();
					if (!jarName.endsWith(".jar") && !jarName.contains("jbang.bin")) {
						throw new ExitException(ExitException.EXIT_GENERIC_ERROR,
								"Could not determine jbang location from " + jar);
					}
					Path fromDir = jar.getParent();
					if (fromDir.endsWith(".jbang")) {
						fromDir = fromDir.getParent();
					}
					copyLocalJBangFiles(fromDir, binDir, useNative);
				}
			} else {
				Util.infoMsg("jbang is already installed.");
			}
			return true;
		}

		static boolean shouldUseNative() {
			return JavaUtil.inNativeImage() || Boolean.parseBoolean(System.getenv(Settings.ENV_USE_NATIVE));
		}

		static String getJBangUrl(boolean useNative) {
			return Settings.getDownloadBaseUrl() + "/latest/download/"
					+ (useNative ? "jbang-" + getNativePlatform() + ".zip" : "jbang.zip");
		}

		// Not every platform has a native bundle, in which case we fall back to the
		// jar-only one, like the startup scripts do
		static Path downloadJBang(boolean useNative) throws IOException {
			if (useNative) {
				try {
					return NetUtil.downloadAndCacheFile(getJBangUrl(true));
				} catch (IOException e) {
					Util.warnMsg("No native JBang bundle available for " + getNativePlatform()
							+ ", falling back to the jar");
					Util.verboseMsg("Native bundle download failed", e);
				}
			}
			return NetUtil.downloadAndCacheFile(getJBangUrl(false));
		}

		static String getNativeBinaryName() {
			String name = "jbang.bin-" + getNativePlatform();
			return Util.isWindows() ? name + ".exe" : name;
		}

		private static String nativePlatform;

		private static String getNativePlatform() {
			if (nativePlatform == null) {
				nativePlatform = getNativePlatform(Util.getOS(), Util.getArch(), AppInstall::isMacArm64Hardware);
			}
			return nativePlatform;
		}

		/**
		 * The platform of the native binary to install. It must match what the startup
		 * scripts look for, which go by the OS rather than the JVM (often an x64 JDK
		 * runs emulated on ARM64):
		 * <ul>
		 * <li>Windows only has an x64 native build (GraalVM can't build for Windows
		 * ARM64), and ARM64 Windows runs it under emulation.</li>
		 * <li>macOS uses the hardware arch, so an Intel JDK on Apple Silicon still gets
		 * the arm64 binary.</li>
		 * </ul>
		 */
		static String getNativePlatform(OS os, Arch jvmArch, BooleanSupplier macArm64Hardware) {
			String osName = os == OS.alpine_linux ? "linux" : os.name();
			String arch = jvmArch == Arch.arm64 ? "aarch64" : jvmArch.name();
			if (os == OS.windows) {
				arch = "x64";
			} else if (os == OS.mac && jvmArch == Arch.x64 && macArm64Hardware.getAsBoolean()) {
				arch = "aarch64";
			}
			return osName + "-" + arch;
		}

		private static boolean isMacArm64Hardware() {
			String out = Util.runCommandQuietly(null, null, 5, "sysctl", "-n", "hw.optional.arm64");
			return out != null && out.trim().equals("1");
		}

		// A local jbang distribution (or the jar-only bundle we fell back to) might not
		// include the native binary, in which case we install the jar like before
		// instead of failing
		static void copyLocalJBangFiles(Path from, Path to, boolean useNative) throws IOException {
			if (useNative && !Files.isRegularFile(from.resolve(getNativeBinaryName()))) {
				Util.warnMsg("Native binary " + getNativeBinaryName() + " not found in " + from
						+ ", installing the jar only");
				useNative = false;
			}
			copyJBangFiles(from, to, useNative);
		}

		// A stale native binary would take precedence over the new jar.
		private static void removeOldNative(Path oldNative) {
			try {
				Files.deleteIfExists(oldNative.resolveSibling(oldNative.getFileName() + ".new"));
				Files.deleteIfExists(oldNative);
			} catch (IOException e) {
				Util.warnMsg("Could not remove the older native binary " + oldNative
						+ ", it will keep being used while JBANG_USE_NATIVE=true. Remove it or update again once no other jbang is running.");
			}
		}

		static void copyJBangFiles(Path from, Path to, boolean useNative) throws IOException {
			to.toFile().mkdirs();
			Stream<String> files = Stream.of("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar");
			if (useNative) {
				files = Stream.concat(files, Stream.of(getNativeBinaryName()));
			}
			files.forEach(file -> {
				try {
					Path source = from.resolve(file);
					Path target = to.resolve(file);
					if (file.equals("jbang.jar") && !Files.isReadable(source)) {
						source = from.resolve(".jbang/jbang.jar");
					}

					Path orphan = null;
					if (Util.isWindows() && (file.equals("jbang.cmd") || file.equals("jbang.jar")
							|| file.equals(getNativeBinaryName()))) {
						Path staged = to.resolve(file + ".new");
						if (Files.isRegularFile(target)) {
							target = staged;
							Util.verboseMsg("Staging Windows update: " + staged);
						} else {
							orphan = staged;
						}
					}
					Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
					// An old pending update would replace the fresh copy on the next launch.
					if (orphan != null) {
						Files.deleteIfExists(orphan);
					}
				} catch (IOException e) {
					throw new ExitException(ExitException.EXIT_GENERIC_ERROR, "Could not copy " + file, e);
				}
			});
			if (Util.isWindows() && Util.getShell() != Util.Shell.cmd) {
				replaceStagedCmdLauncher(to);
			}
			// An offline reinstall can use the installation itself as its source.
			if (!Files.isSameFile(from, to)) {
				if (!useNative) {
					removeOldNative(to.resolve(getNativeBinaryName()));
				}
				removeOldNative(to.resolve(Util.isWindows() ? "jbang.bin.exe" : "jbang.bin"));
			}
		}

		static String cmdLauncherUpdateCommand() {
			if (!Util.isWindows() || Util.getShell() != Util.Shell.cmd) {
				return null;
			}
			Path launcher = Settings.getConfigBinDir().resolve("jbang.cmd");
			Path launcherUpdate = launcher.resolveSibling(launcher.getFileName() + ".new");
			if (!Files.isRegularFile(launcherUpdate)) {
				return null;
			}
			String moveCommand = CommandBuffer.of("move", "/y", launcherUpdate.toString(), launcher.toString())
				.shell(Util.Shell.cmd)
				.asCommandLine();
			return moveCommand + " > nul 2>&1 && exit /b 0 || exit /b 1";
		}

		private static void replaceStagedCmdLauncher(Path binDir) throws IOException {
			Path launcher = binDir.resolve("jbang.cmd");
			Path launcherUpdate = launcher.resolveSibling(launcher.getFileName() + ".new");
			if (Files.isRegularFile(launcherUpdate)) {
				Files.move(launcherUpdate, launcher, StandardCopyOption.REPLACE_EXISTING);
			}
		}

		@Override
		public String prose() {
			return "Creates a command that runs the given script, jar, GAV or alias, keeping any run\n"
					+ "options you pass. It is built up front unless you use --no-build.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} --name search gavsearch@jbangdev",
					"${COMMAND-FULL-NAME} --name blaze com.fizzed:blaze-lite:RELEASE",
					"${COMMAND-FULL-NAME} --native --name mytool mytool.java");
		}
	}

	@CommandDefinition(name = "list", description = "Lists installed commands.")
	public static class AppList extends BaseCommand {

		@Option(name = "format", description = "Specify output format ('text' or 'json')")
		OutputFormat format;

		@Override
		public Integer doCall() throws IOException {
			if (format == OutputFormat.json) {
				Gson parser = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
				parser.toJson(listCommandFiles(), System.out);
			} else {
				listCommandFiles().forEach(app -> System.out.println(app.name));
			}
			return ExitException.EXIT_OK;
		}

		static class AppOut {
			String name;

			public String getName() {
				return name;
			}

			public AppOut(Path file) {
				name = Util.base(file.getFileName().toString());
			}
		}

		private static List<AppOut> listCommandFiles() {
			try (Stream<Path> files = Files.list(Settings.getConfigBinDir())) {
				return files
					.filter(Files::isExecutable)
					.sorted()
					.map(AppOut::new)
					.filter(distinctByKey(AppOut::getName))
					.collect(Collectors.toList());
			} catch (IOException e) {
				return Collections.emptyList();
			}
		}

		private static <T> Predicate<T> distinctByKey(Function<? super T, ?> keyExtractor) {
			Set<Object> seen = ConcurrentHashMap.newKeySet();
			return t -> seen.add(keyExtractor.apply(t));
		}
	}

	@CommandDefinition(name = "uninstall", description = "Removes a previously installed command.")
	public static class AppUninstall extends BaseCommand {

		@Argument(paramLabel = "name", index = "0", arity = "1", description = "The name of the command", required = true)
		String name;

		@Override
		public Integer doCall() throws IOException {
			if (commandFilesExist(name)) {
				App.deleteCommandFiles(name);
				Util.infoMsg("Command removed: " + name);
				return ExitException.EXIT_OK;
			} else {
				Util.infoMsg("Command not found: " + name);
				return ExitException.EXIT_INVALID_INPUT;
			}
		}

		private static boolean commandFilesExist(String name) {
			try (Stream<Path> files = Files.list(Settings.getConfigBinDir())) {
				return files.anyMatch(f -> f.getFileName().toString().equals(name)
						|| f.getFileName().toString().startsWith(name + "."));
			} catch (IOException e) {
				return false;
			}
		}
	}

	@CommandDefinition(name = "setup", description = "Make jbang commands available for the user.")
	public static class AppSetup extends BaseCommand {

		@Option(name = "java", hasValue = false, negatable = true, description = "Add JBang's Java to the user's environment as well")
		Boolean java;

		@Option(name = "force", hasValue = false, description = "Force setup to be performed even when existing configuration has been detected")
		boolean force;

		@Override
		public Integer doCall() throws IOException {
			boolean withJava;
			if (java == null) {
				withJava = guessWithJava();
			} else {
				withJava = java;
			}
			return setup(withJava, force, true);
		}

		public static boolean needsSetup() {
			return needsSetup(System.getenv("PATH"), Settings.getConfigBinDir());
		}

		static boolean needsSetup(String envPath, Path binDir) {
			if (envPath == null || envPath.isEmpty()) {
				return true;
			}
			for (String entry : envPath.split(File.pathSeparator)) {
				if (Util.isWindows() && entry.length() >= 2 && entry.startsWith("\"") && entry.endsWith("\"")) {
					entry = entry.substring(1, entry.length() - 1);
				}
				if (Util.isValidPath(entry) && binDir.equals(Paths.get(entry))) {
					return false;
				}
			}
			return true;
		}

		/**
		 * Makes a best guess if JAVA_HOME should be set by us or not. Returns true if
		 * no JAVA_HOME is set and javac wasn't found on the PATH and we have at least
		 * one managed JDK installed by us. Otherwise it returns false.
		 */
		public static boolean guessWithJava() {
			boolean withJava;
			Jdk defJdk = defaultJdkManager().getJdk(null);
			String javaHome = System.getenv("JAVA_HOME");
			Path javacCmd = Util.searchPath("javac");
			withJava = defJdk != null
					&& (javaHome == null
							|| javaHome.isEmpty()
							|| javaHome.toLowerCase().startsWith(Settings.getConfigDir().toString().toLowerCase()))
					&& (javacCmd == null || javacCmd.startsWith(Settings.getConfigBinDir()));
			return withJava;
		}

		// The saved $userPath may differ from the current process PATH.
		static String powerShellPathCheck(Path binDir) {
			// [char]34 avoids a literal double quote inside CMD's -Command "...".
			return " ; $binDir = '" + binDir.toString().replace("'", "''") + "'"
					+ " ; $entries = $userPath -split ';' | ForEach-Object {"
					+ " $_.Trim([char]34).Replace('/', '\\').TrimEnd('\\') }"
					+ " ; $addBin = $entries -notcontains $binDir";
		}

		public static int setup(boolean withJava, boolean force, boolean chatty) {
			return emitShellCommand(setupCommand(withJava, force, chatty));
		}

		private static String setupCommand(boolean withJava, boolean force, boolean chatty) {
			Path jdkHome = null;
			if (withJava) {
				Jdk defJdk = defaultJdkManager().getDefaultJdk();
				if (defJdk == null) {
					Util.infoMsg("No default JDK set, use 'jbang jdk default <version>' to set one.");
					throw new ExitException(ExitException.EXIT_UNEXPECTED_STATE);
				}
				jdkHome = Settings.getDefaultJdkDir();
			}

			Path binDir = Settings.getConfigBinDir();
			binDir.toFile().mkdirs();

			boolean changed = false;
			String cmd = "";
			// Permanently add JBang's bin folder to the user's PATH
			if (Util.isWindows()) {
				String env = "";
				if (withJava) {
					String newPath = jdkHome.resolve("bin") + ";";
					env += " ; [Environment]::SetEnvironmentVariable('Path', '" + newPath + "' + " +
							"[Environment]::GetEnvironmentVariable('Path', [EnvironmentVariableTarget]::User), " +
							"[EnvironmentVariableTarget]::User)";
					env += " ; [Environment]::SetEnvironmentVariable('JAVA_HOME', '" + jdkHome + "', " +
							"[EnvironmentVariableTarget]::User)";
				}
				if (force || needsSetup()) {
					// Only add to PATH if not already present in permanent user PATH
					env += " ; $userPath = [Environment]::GetEnvironmentVariable('Path', [EnvironmentVariableTarget]::User)";
					env += powerShellPathCheck(binDir);
					env += " ; if ($addBin) {";
					env += " [Environment]::SetEnvironmentVariable('Path', $binDir + ';' + $userPath, "
							+ "[EnvironmentVariableTarget]::User)";
					env += " }";
				}
				if (!env.isEmpty()) {
					if (Util.getShell() == Util.Shell.powershell) {
						cmd = "{ " + env + " }";
					} else {
						cmd = "powershell -NoProfile -ExecutionPolicy Bypass -NonInteractive -Command \"" + env
								+ "\"";
					}
					changed = true;
				}
			} else {
				if (force || needsSetup() || withJava) {
					// Update shell startup scripts
					if (Util.isMac()) {
						Path bashFile = getHome().resolve(".bash_profile");
						changed = changeBashOrZshRcScript(binDir, jdkHome, bashFile) || changed;
					}
					if (!changed) {
						Path bashFile = getHome().resolve(".bashrc");
						changed = changeBashOrZshRcScript(binDir, jdkHome, bashFile) || changed;
					}
					Path zshRcFile = getHome().resolve(".zshrc");
					changed = changeBashOrZshRcScript(binDir, jdkHome, zshRcFile) || changed;

					Path fishRcFile = getHome().resolve(".config/fish/conf.d/jbang.fish");
					changed = changeFishRc(binDir, jdkHome, fishRcFile) || changed;
				}
			}

			if (changed) {
				Util.infoMsg("JBang environment setup completed...");
			} else if (chatty) {
				Util.infoMsg("JBang is already available in PATH.");
				Util.infoMsg("You can use --force to update your shell environment files anyway.");
				Util.infoMsg("To update JBang itself, run: jbang version --update");
			}
			if (Util.getShell() == Util.Shell.bash) {
				if (changed) {
					System.err.println("Please start a new Shell for changes to take effect");
				}
			} else {
				if (changed) {
					if (Util.getShell() == Util.Shell.powershell) {
						System.err.println("Please start a new PowerShell for changes to take effect");
					} else {
						System.err.println("Please open a new CMD window for changes to take effect");
					}
				}
			}
			return cmd;
		}

		private static boolean changeFishRc(Path binDir, Path jdkHome, Path fishRcFile) {
			boolean jbangFound = Files.exists(fishRcFile);
			if (jbangFound) {
				Util.verboseMsg("JBang setup lines already present in " + fishRcFile);
				return false;
			}

			try {
				Files.createDirectories(fishRcFile.getParent());
				List<String> lines = new ArrayList<String>();
				lines.add("# Add JBang to environment\n");
				lines.add("abbr --add j! jbang\n");
				lines.add("fish_add_path " + binDir + "\n");
				if (jdkHome != null) {
					lines.add("set -gx JAVA_HOME " + jdkHome + "\n");
					lines.add("fish_add_path " + jdkHome.resolve("bin") + "\n");
				}
				Files.write(fishRcFile, lines, StandardOpenOption.CREATE_NEW);
				Util.verboseMsg("Added JBang setup lines " + fishRcFile);
			} catch (IOException e) {
				Util.verboseMsg("Couldn't change script: " + fishRcFile, e);
				return false;
			}
			return true;
		}

		private static boolean changeBashOrZshRcScript(Path binDir, Path javaHome, Path rcFile) {
			try {
				// Detect if JBang has already been set up before
				boolean jbangFound = hasJBangSetup(rcFile);
				if (!jbangFound) {
					// Add lines to add JBang to PATH
					String lines = "\n# Add JBang to environment\n" +
							"alias j!=jbang\n";
					if (javaHome != null) {
						lines += "export PATH=\"" + toHomePath(binDir) + ":" + toHomePath(javaHome.resolve("bin"))
								+ ":$PATH\"\n" +
								"export JAVA_HOME=" + toHomePath(javaHome) + "\n";
					} else {
						lines += "export PATH=\"" + toHomePath(binDir) + ":$PATH\"\n";
					}
					Files.write(rcFile, lines.getBytes(), StandardOpenOption.APPEND, StandardOpenOption.CREATE);
					Util.verboseMsg("Added JBang setup lines " + rcFile);
					return true;
				} else {
					Util.verboseMsg("JBang setup lines already present in " + rcFile);
				}
			} catch (IOException e) {
				Util.verboseMsg("Couldn't change script: " + rcFile, e);
			}
			return false;
		}

		static boolean hasJBangSetup(Path rcFile) throws IOException {
			if (!Files.exists(rcFile)) {
				return false;
			}
			try (Stream<String> lines = Files.lines(rcFile)) {
				return lines.anyMatch(ln -> ln.trim().startsWith("#") && ln.toLowerCase().contains("jbang"));
			}
		}

		private static Path getHome() {
			return Paths.get(System.getProperty("user.home"));
		}

		private static String toHomePath(Path path) {
			Path home = getHome();
			if (path.startsWith(home)) {
				if (Util.isWindows()) {
					return "%userprofile%\\" + home.relativize(path);
				} else {
					return "$HOME/" + home.relativize(path);
				}
			} else {
				return path.toString();
			}
		}

		@Override
		public String prose() {
			return "Adds the folder holding installed commands to your PATH (and optionally jbang's\n"
					+ "Java) by updating your shell setup. Open a new shell afterwards.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME}",
					"${COMMAND-FULL-NAME} --java");
		}
	}
}
