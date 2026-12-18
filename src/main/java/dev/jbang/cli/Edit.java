package dev.jbang.cli;

import static dev.jbang.Settings.CP_SEPARATOR;
import static dev.jbang.util.Util.freshly;
import static dev.jbang.util.Util.pathToString;
import static dev.jbang.util.Util.verboseMsg;
import static java.lang.System.out;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.*;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Arguments;
import org.aesh.command.option.Mixin;
import org.aesh.command.option.Option;

import dev.jbang.Cache;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.dependencies.DependencyUtil;
import dev.jbang.dependencies.JitPackUtil;
import dev.jbang.dependencies.MavenRepo;
import dev.jbang.net.EditorManager;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.*;
import dev.jbang.util.CommandBuffer;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.TemplateEngine;
import dev.jbang.util.Util;
import dev.jbang.util.Util.Shell;

import io.quarkus.qute.Template;

@CommandDefinition(name = "edit", description = "Edit a script in an IDE.", helpGroup = "Editing")
public class Edit extends BaseCommand {

	static String[] knownEditors = { "codium", "code", "cursor", "eclipse", "idea", "netbeans" };

	@Mixin
	ScriptMixin scriptMixin;

	@Mixin
	DependencyInfoMixin dependencyInfoMixin;

	@Arguments(index = "1..*", arity = "0..*", description = "Additional files")
	List<String> additionalFiles;

	@Override
	public void afterParse() {
		super.afterParse();
		dependencyInfoMixin.applyIgnoreTransitiveRepositories();
	}

	@Option(name = "live", hasValue = false, description = "Open directory in IDE's that support JBang or generate temporary project with option to regenerate project on dependency changes.")
	public boolean live;

	@Option(name = "open", defaultValue = "${env:JBANG_EDITOR:-}", fallbackValue = "${env:JBANG_EDITOR:-}", description = "Opens editor/IDE on the temporary project.")
	public String editor;

	@Option(name = "no-open", hasValue = false, description = "Explicitly prevent JBang from opening an editor/IDE")
	public boolean noOpen;

	@Option(shortName = 'b', name = "sandbox", hasValue = false, description = "Edit in sandbox mode. Useful when the editor/IDE used has no JBang support")
	boolean sandbox;

	/**
	 * Returns a parent path if one of the targetFileNames exist in such parent.
	 *
	 * @param filePath
	 * @param targetFileNames list of markers to search for
	 * @return if found returns the marker path, if none found return null.
	 */
	static Path findNearestRoot(Path filePath, List<String> targetFileNames) {
		Path file = filePath.toAbsolutePath().normalize();
		Path parent = file.getParent();

		// stop/skip local root dir (user.home)
		while (parent != null && !Settings.getLocalRootDir().equals(parent)) {
			for (String targetFileName : targetFileNames) {
				Path targetFile = parent.resolve(targetFileName);
				if (Files.exists(targetFile)) {
					return targetFile;
				}
			}
			parent = parent.getParent();
		}
		return null;
	}

	static List<String> buildRootMarkers = Arrays.asList("jbang.build", "pom.xml", "build.gradle", ".jbang",
			".project");
	static List<String> editorRootMarkers = Arrays.asList(".vscode", ".idea", ".eclipse");

	static Path safeParent(Path p) {
		if (!p.isAbsolute()) {
			p = p.toAbsolutePath();
		}
		return p.getParent();
	}

	static public Path locateProjectDir(Path location) {
		if (!Files.isDirectory(location)) {
			// peek into file and find package statement - then start searching from that
			// root instead.
			try {
				String pkg = Util.getSourcePackage(Util.readString(location)).orElse("");
				if (!"".equals(pkg)) { // if package found try resolve matching parent dirs
					String parentPath = pkg.replace(".", "/");
					if (safeParent(location).endsWith(parentPath)) {
						String relativeParent = String.join("/", Collections.nCopies(pkg.indexOf(".") + 1, ".."));
						location = safeParent(location).resolve(relativeParent);
					} else {
						location = safeParent(location);
					}
				} else {
					location = safeParent(location);
				}
			} catch (IOException e) {
				Util.verboseMsg("Could not read package from " + location, e);
				// ignore
			}
		}
		// once we have a initial root dir to search from based on package or dir.
		// Look for first level project markers by finding editor metadata
		Path nearestRoot = findNearestRoot(location, editorRootMarkers);
		if (nearestRoot == null) {
			// if no edit location found try build projects
			nearestRoot = findNearestRoot(location, buildRootMarkers);
		}
		if (nearestRoot != null) {
			Util.verboseMsg("Found project root for edit: " + nearestRoot);
			location = safeParent(nearestRoot);
		}
		return location.normalize();
	}

	@Override
	protected void validateArguments() {
		// Normal edit without a script opens the current directory in the editor
		// (same as `jbang edit .`). Sandbox mode needs an actual script to build
		// the temporary IDE project around, so require one there.
		if (scriptMixin.scriptOrFile == null && sandbox) {
			requireScriptArgument(null);
		}
	}

	@Override
	public Integer doCall() throws IOException {
		// force download sources when editing
		Util.setDownloadSources(true);

		if (additionalFiles == null) {
			additionalFiles = new ArrayList<>();
		}

		if (!sandbox) {
			File location;
			if (scriptMixin.scriptOrFile != null) {
				location = new File(scriptMixin.scriptOrFile);
			} else {
				location = null;
			}
			info("Assuming your editor have JBang support installed. See https://jbang.dev/ide");
			info("If you prefer to open in a sandbox run with `jbang edit -b` instead.");
			Path path = null;
			if (location == null) {
				path = locateProjectDir(Util.getCwd().toAbsolutePath());
			} else {
				path = locateProjectDir(location.toPath());
			}
			if (path != null && ((location != null) && !path.equals(location.toPath()))) {
				additionalFiles.add(0, pathToString(location.toPath()));
			}

			if (!noOpen) {
				openEditor(pathToString(path), additionalFiles);
			}
			System.out.println(path);
		} else {
			scriptMixin.validate(false);
			File location = new File(scriptMixin.scriptOrFile);
			info("Creating sandbox for script editing " + location);
			ProjectBuilder pb = createProjectBuilder();
			final Project prj = pb.build(scriptMixin.scriptOrFile);

			if (prj.isExecutableArchive() || prj.getMainSourceSet().getSources().isEmpty()) {
				throw new ExitException(ExitException.EXIT_INVALID_INPUT, "You can only edit source files");
			}

			warnIfShebangConflict(prj);

			Path project = createProjectForLinkedEdit(prj, Collections.emptyList(), false);
			String projectPathString = pathToString(project.toAbsolutePath());

			if (!noOpen) {
				openEditor(projectPathString, additionalFiles);
			}

			if (!live) {
				out.println(projectPathString);
			} else {
				Path orginalFile = resolveEditableTarget(prj.getResourceRef());
				if (!Files.exists(orginalFile)) {
					throw new ExitException(ExitException.EXIT_UNEXPECTED_STATE,
							"Cannot live edit " + prj.getResourceRef().getOriginalResource());
				}
				watchForChanges(orginalFile, () -> {
					// TODO only regenerate when dependencies or file/resource refs changes.
					info("Regenerating project.");
					try {
						ProjectBuilder pblive = createProjectBuilder();
						Project prjlive = pblive.build(scriptMixin.scriptOrFile);
						createProjectForLinkedEdit(prjlive, Collections.emptyList(), true);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
					return null;
				});
			}
		}
		return ExitException.EXIT_OK;
	}

	private void watchForChanges(Path orginalFile, Callable<Object> action) throws IOException {
		try (final WatchService watchService = FileSystems.getDefault().newWatchService()) {
			Path watched = orginalFile.toAbsolutePath().getParent();
			watched.register(watchService,
					StandardWatchEventKinds.ENTRY_MODIFY);
			info("Watching for changes in " + watched);
			while (true) {
				final WatchKey wk = watchService.take();
				for (WatchEvent<?> event : wk.pollEvents()) {
					// we only register "ENTRY_MODIFY" so the context is always a Path.
					// but relative to the watched directory
					final Path changed = watched.resolve((Path) event.context());
					verboseMsg("Changed file: " + changed.toString());
					if (Files.isSameFile(orginalFile, changed)) {
						try {
							freshly(action);
						} catch (RuntimeException ee) {
							warn("Error when re-generating project. Ignoring it, but state might be undefined: "
									+ ee.getMessage());
						} catch (Exception e) {
							throw new ExitException(ExitException.EXIT_GENERIC_ERROR,
									"Exception when re-generating project. Exiting",
									e);
						}
					}
				}
				// reset the key
				boolean valid = wk.reset();
				if (!valid) {
					warn("edit-live file watch key no longer valid!");
				}
			}
		} catch (InterruptedException e) {
			warn("edit-live interrupted");
		}
	}

	// try open editor if possible and install if needed, returns true if editor
	// started, false if not possible (i.e. editor not available)
	private boolean openEditor(String projectPathString, List<String> additionalFiles) throws IOException {
		if (editor == null || editor.isEmpty()) {
			Optional<String> ed = askEditor();
			if (!ed.isPresent()) {
				return false;
			}
			editor = ed.get();
		} else {
			showStartingMsg(editor, true);
		}
		if ("gitpod".equals(editor) && System.getenv("GITPOD_WORKSPACE_URL") != null) {
			info("Open this url to edit the project in your gitpod session:\n\n"
					+ System.getenv("GITPOD_WORKSPACE_URL") + "#" + projectPathString + "\n\n");
		} else {
			List<String> optionList = new ArrayList<>();
			optionList.add(resolveEditorCommand(editor));
			optionList.add(projectPathString);
			optionList.addAll(additionalFiles);

			String[] cmd;
			if (Util.getShell() == Shell.bash) {
				final String editorCommand = CommandBuffer.of(optionList).shell(Shell.bash).asCommandLine();
				cmd = new String[] { "sh", "-c", editorCommand };
			} else {
				final String editorCommand = CommandBuffer.of(optionList).shell(Shell.cmd).asCommandLine();
				cmd = new String[] { "cmd", "/c", editorCommand };
			}
			verboseMsg("Running `" + String.join(" ", cmd) + "`");
			new ProcessBuilder(cmd).start();
		}
		return true;
	}

	void warnIfShebangConflict(Project prj) {
		// Only a local file can be a copy of something the user edits. Remote,
		// classpath and stdin resources have no original file to write back to.
		ResourceRef ref = prj.getResourceRef();
		if (ref.getOriginalResource() == null || ref.isURL() || ref.isClasspath() || ref.isStdin()) {
			return;
		}
		try {
			Path originalPath = Util.getCwd().resolve(ref.getOriginalResource()).normalize();
			if (!Files.isRegularFile(originalPath)) {
				return;
			}
			Path resolvedFile = prj.getResourceRef().getFile();
			if (resolvedFile == null || Files.isSameFile(originalPath, resolvedFile)) {
				return;
			}
			// JBang copies a script without a known extension to the cache (and strips
			// a '#!' line). The IDE then edits that copy, not the original file.
			String msg = "JBang edits a copy of this script, because the file has no known extension.\n"
					+ "  Edits in the IDE will NOT reach the original file.\n"
					+ "  To edit the original, give it a known extension (for example '.java').";
			if (Util.readString(originalPath).startsWith("#!")) {
				msg += "\n  To keep it executable, replace '#!' with: ///usr/bin/env jbang \"$0\" \"$@\" ; exit $?"
						+ "\n  If the file must stay without an extension (e.g. a Git/kubectl plugin), edit the original file directly.";
			}
			warn(msg);
		} catch (IOException | InvalidPathException e) {
			Util.verboseMsg("Could not check whether the edited script is a copy: " + e.getMessage());
		}
	}

	ProjectBuilder createProjectBuilder() {
		return Project
			.builder()
			.setProperties(dependencyInfoMixin.getProperties())
			.additionalDependencies(dependencyInfoMixin.getDependencies())
			.additionalRepositories(dependencyInfoMixin.getRepositories())
			.additionalClasspaths(dependencyInfoMixin.getClasspaths())
			.additionalSources(scriptMixin.sources)
			.additionalResources(scriptMixin.resources)
			.forceType(scriptMixin.getForceType());
	}

	private static Optional<String> askEditor() throws IOException {
		Path editorBinPath = EditorManager.getVSCodiumBinPath();
		Path dataPath = EditorManager.getVSCodiumDataPath();

		if (!Files.exists(editorBinPath)) {
			String question = "You requested to open default editor but no default editor configured.\n" +
					"\n" +
					"jbang can download and configure a visual studio code (VSCodium) with Java support to use\n" +
					"See https://vscodium.com for details\n" +
					"\n" +
					"Do you want to";

			List<String> options = new ArrayList<>();
			options.add("Download and run VSCodium");

			List<String> pathEditors = findEditorsOnPath();
			for (String ed : pathEditors) {
				options.add("Use '" + ed + "'");
			}

			int result = Util.askInput(question, Util.getAskInputTimeout(), 0, options.toArray(new String[] {}));
			if (result == 0) {
				return Optional.empty();
			} else if (result == 1) {
				setupEditor(editorBinPath, dataPath);
			} else if (result > 1) {
				String ed = pathEditors.get(result - 2);
				showStartingMsg(ed, true);
				return Optional.of(ed);
			} else {
				throw new ExitException(ExitException.EXIT_GENERIC_ERROR,
						"No default editor configured and no other option accepted.\n Please try again making a correct choice or use an explicit editor, i.e. `jbang edit --open=eclipse xyz.java`");
			}
		}

		return Optional.of(editorBinPath.toAbsolutePath().toString());
	}

	private static void setupEditor(Path editorBinPath, Path dataPath) throws IOException {
		EditorManager.downloadAndInstallEditor();

		if (!Files.exists(dataPath)) {
			verboseMsg("Making portable data path " + dataPath.toString());
			Files.createDirectories(dataPath);
		}

		Path settingsjson = dataPath.resolve("user-data/User/settings.json");

		if (!Files.exists(settingsjson)) {
			verboseMsg("Setting up some good default settings at " + settingsjson);
			Files.createDirectories(settingsjson.getParent());

			String vscodeSettings = "{\n" +
			// better than breadcrumbs
					"    \"editor.experimental.stickyScroll.enabled\": true,\n" +
					// autosave because vscode has it default and it just makes things work smoother
					"    \"files.autoSave\": \"onFocusChange\",\n" +
					// use modern java
					"    \"java.codeGeneration.hashCodeEquals.useJava7Objects\": true,\n" +
					// instead of `out.println(x);` you get
					// `out.println(argClosestWithMatchingType)`
					"    \"java.completion.guessMethodArguments\": true,\n" +
					// when editing html/xml editing tags updates the matching pair
					"    \"editor.linkedEditing\": true,\n" +
					// looks cooler - doesn't hurt
					"    \"editor.cursorBlinking\": \"phase\",\n" +
					// making easy to zoom for presentations
					"    \"editor.mouseWheelZoom\": true\n" +
					"}";
			Util.writeString(settingsjson, vscodeSettings);
		}

		verboseMsg("Installing Java extensions...");
		ProcessBuilder pb = new ProcessBuilder(editorBinPath.toAbsolutePath().toString(),
				"--install-extension", "redhat.java",
				"--install-extension", "vscjava.vscode-java-debug",
				"--install-extension", "vscjava.vscode-java-test",
				"--install-extension", "vscjava.vscode-java-dependency",
				"--install-extension", "jbangdev.jbang-vscode");
		pb.inheritIO();
		Process process = pb.start();
		try {
			int exit = process.waitFor();
			if (exit > 0) {
				throw new ExitException(ExitException.EXIT_INTERNAL_ERROR,
						"Could not install and setup extensions into VSCodium. Aborting.");
			}
		} catch (InterruptedException e) {
			Util.errorMsg("Problems installing VSCodium extensions", e);
		}
	}

	private static List<String> findEditorsOnPath() {
		return Arrays.stream(knownEditors)
			.map(Util::searchPath)
			.filter(Objects::nonNull)
			.map(p -> p.getFileName().toString())
			.collect(Collectors.toList());
	}

	/**
	 * Resolves a bare editor command name (e.g. "idea") to the actual executable
	 * filename (e.g. "idea.bat") so that shells like Git Bash on Windows can
	 * execute it. If the command is already a path or can't be found, returns it
	 * unchanged.
	 */
	private static String resolveEditorCommand(String editor) {
		if (editor.contains(File.separator) || editor.contains("/")) {
			return editor;
		}
		Path resolved = Util.searchPath(editor);
		return resolved != null ? resolved.getFileName().toString() : editor;
	}

	private static void showStartingMsg(String ed, boolean showConfig) {
		String msg = "Starting '" + ed + "'.";
		if (showConfig) {
			msg += " If you want to make this the default, run 'jbang config set edit.open " + ed + "'";
		}
		Util.infoMsg(msg);
	}

	/**
	 * When a local script without a recognized source extension was copied to the
	 * script cache by {@code RenamingScriptResourceResolver}, prefer linking the
	 * original file on disk so edits made in the IDE reach the user's file. Scripts
	 * starting with {@code #!} stay pointed at the shebang-stripped cache copy.
	 */
	static Path resolveEditableTarget(ResourceRef ref) {
		Path resolved = ref.getFile().toAbsolutePath();
		String originalResource = ref.getOriginalResource();
		if (originalResource == null || ref.isURL() || ref.isClasspath() || ref.isStdin()) {
			return resolved;
		}
		Path scriptsCacheDir = Settings.getCacheDir(Cache.CacheClass.scripts).toAbsolutePath().normalize();
		if (!resolved.normalize().startsWith(scriptsCacheDir)) {
			return resolved;
		}
		try {
			Path candidate = Util.getCwd().resolve(originalResource).normalize().toAbsolutePath();
			if (Files.isRegularFile(candidate) && !Files.isSameFile(candidate, resolved)
					&& !Util.readString(candidate).startsWith("#!")) {
				return candidate;
			}
		} catch (InvalidPathException | IOException e) {
			verboseMsg("Could not resolve original file for " + originalResource + ": " + e.getMessage());
		}
		return resolved;
	}

	/** Create Project to use for editing **/
	Path createProjectForLinkedEdit(Project prj, List<String> arguments, boolean reload) throws IOException {
		Path originalFile = resolveEditableTarget(prj.getResourceRef());

		List<String> dependencies = prj.getMainSourceSet().getDependencies();
		String cp = BuildContext.forProject(prj).resolveClassPath().getClassPath();
		List<String> resolvedDependencies = Arrays.asList(cp.split(CP_SEPARATOR));

		Path baseDir = Settings.getCacheDir(Cache.CacheClass.projects);

		String name = originalFile.getFileName().toString();
		name = Util.unkebabify(name);

		Path tmpProjectDir = baseDir.resolve(name + "_jbang_" +
				Util.getStableID(originalFile.toAbsolutePath().toString()));
		Util.mkdirs(tmpProjectDir);
		tmpProjectDir = tmpProjectDir.resolve(stripPrefix(name));
		Util.mkdirs(tmpProjectDir);

		Path srcDir = tmpProjectDir.resolve("src");
		Util.mkdirs(srcDir);

		// Read the package once; used to decide the root link and to generate
		// build.gradle.
		Optional<String> packageName = Util.getSourcePackage(
				new String(Files.readAllBytes(originalFile), Charset.defaultCharset()));

		// No-package scripts get a root-level link (src/<name>) so the class is
		// visible when `src` is on the compile path. Package scripts must NOT get
		// this root link — the loop below already places them under the package dir,
		// and a duplicate root link causes a duplicate-class compile error.
		// When a reused sandbox has a stale root link (script previously had no
		// package), remove it now so there is no duplicate-class error.
		Path rootLink = srcDir.resolve(name);
		if (packageName.isPresent()) {
			if (Files.isSymbolicLink(rootLink) || Files.exists(rootLink)) {
				Files.delete(rootLink);
			}
		} else {
			Util.createLink(rootLink, originalFile);
		}

		for (ResourceRef sourceRef : prj.getMainSourceSet().getSources()) {
			Path linkFile;
			Source src = Source.forResourceRef(sourceRef, Function.identity());
			if (src.getJavaPackage().isPresent()) {
				Path packageDir = srcDir.resolve(src.getJavaPackage().get().replace(".", File.separator));
				Util.mkdirs(packageDir);
				linkFile = packageDir.resolve(sourceRef.getFile().getFileName());
			} else {
				linkFile = srcDir.resolve(sourceRef.getFile().getFileName());
			}
			Path destFile = resolveEditableTarget(sourceRef);
			Util.createLink(linkFile, destFile);
		}

		for (RefTarget ref : prj.getMainSourceSet().getResources()) {
			Path linkFile = ref.to(srcDir);
			Util.mkdirs(linkFile.getParent());
			Util.createLink(linkFile, ref.getSource().getFile().toAbsolutePath());
		}

		// create build gradle
		String baseName = Util.getBaseName(name);
		String fullClassName;
		fullClassName = packageName.map(s -> s + "." + baseName).orElse(baseName);
		ResourceRef templateRef = ResourceRef.forResource("classpath:/build.qute.gradle");
		Path destination = tmpProjectDir.resolve("build.gradle");
		TemplateEngine engine = TemplateEngine.instance();

		// both collectDependencies and repositories are manipulated by
		// resolveDependencies
		List<MavenRepo> repositories = prj.getRepositories();
		if (repositories.isEmpty()) {
			prj.addRepository(DependencyUtil.toMavenRepo("central"));
		}

		// Turn any URL dependencies into regular GAV coordinates
		List<String> depIds = dependencies
			.stream()
			.map(JitPackUtil::ensureGAV)
			.collect(Collectors.toList());
		// And if we encountered URLs let's make sure the JitPack repo is available
		if (!depIds.equals(dependencies)
				&& repositories.stream().noneMatch(r -> DependencyUtil.REPO_JITPACK.equals(r.getUrl()))) {
			prj.addRepository(DependencyUtil.toMavenRepo(DependencyUtil.ALIAS_JITPACK));
		}

		String javaVersion = getJavaVersion(prj);

		renderTemplate(engine, depIds, fullClassName, baseName, resolvedDependencies, repositories,
				javaVersion,
				templateRef,
				arguments,
				destination);

		// setup eclipse
		templateRef = ResourceRef.forResource("classpath:/.qute.classpath");
		destination = tmpProjectDir.resolve(".classpath");
		renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
				javaVersion,
				templateRef,
				arguments,
				destination);

		templateRef = ResourceRef.forResource("classpath:/.qute.project");
		destination = tmpProjectDir.resolve(".project");
		renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
				javaVersion,
				templateRef,
				arguments,
				destination);

		templateRef = ResourceRef.forResource("classpath:/main.qute.launch");
		destination = tmpProjectDir.resolve(".eclipse/" + baseName + ".launch");
		destination.toFile().getParentFile().mkdirs();
		renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
				javaVersion,
				templateRef,
				arguments,
				destination);

		templateRef = ResourceRef.forResource("classpath:/main-port-4004.qute.launch");
		destination = tmpProjectDir.resolve(".eclipse/" + baseName + "-port-4004.launch");
		renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
				javaVersion,
				templateRef,
				arguments,
				destination);

		// setup vscode
		templateRef = ResourceRef.forResource("classpath:/launch.qute.json");
		destination = tmpProjectDir.resolve(".vscode/launch.json");
		if (isNeeded(reload, destination)) {
			destination.toFile().getParentFile().mkdirs();
			renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
					javaVersion,
					templateRef,
					arguments,
					destination);
		}

		// setup vscode
		templateRef = ResourceRef.forResource("classpath:/README.qute.md");
		destination = tmpProjectDir.resolve("README.md");
		if (isNeeded(reload, destination)) {
			destination.toFile().getParentFile().mkdirs();
			renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
					javaVersion,
					templateRef,
					arguments,
					destination);
		}

		templateRef = ResourceRef.forResource("classpath:/settings.qute.json");
		destination = tmpProjectDir.resolve(".vscode/settings.json");
		if (isNeeded(reload, destination)) {
			destination.toFile().getParentFile().mkdirs();
			renderTemplate(engine, dependencies, fullClassName, baseName, resolvedDependencies, repositories,
					javaVersion,
					templateRef,
					arguments,
					destination);
		}

		return tmpProjectDir;
	}

	private boolean isNeeded(boolean reload, Path file) {
		return !file.toFile().exists() && !reload;
	}

	/**
	 * Numeric Java major version for Gradle toolchain languageVersion, matching
	 * export gradle behavior (//JAVA 21 / 21+ → "21").
	 */
	private String getJavaVersion(Project prj) {
		if (prj.getJavaVersion() == null) {
			return null;
		}
		return Integer.toString(JavaUtil.minRequestedVersion(prj.getJavaVersion()));
	}

	private void renderTemplate(TemplateEngine engine, List<String> collectDependencies, String fullclassName,
			String baseName, List<String> resolvedDependencies, List<MavenRepo> repositories, String javaVersion,
			ResourceRef templateRef, List<String> userParams, Path destination)
			throws IOException {
		Template template = engine.getTemplate(templateRef);
		if (template == null)
			throw new ExitException(ExitException.EXIT_INVALID_INPUT,
					"Could not locate template named: '" + templateRef + "'");
		String result = template
			.data("repositories",
					repositories.stream()
						.map(MavenRepo::getUrl)
						.filter(s -> !"".equals(s)))
			.data("dependencies", collectDependencies)
			.data("gradledependencies", gradleify(collectDependencies))
			.data("baseName", baseName)
			.data("fullClassName", fullclassName)
			.data("javaVersion", javaVersion)
			.data("classpath",
					resolvedDependencies.stream()
						.filter(t -> !t.isEmpty())
						.collect(Collectors.toList()))
			.data("userParams", String.join(" ", userParams))
			.data("cwd", System.getProperty("user.dir"))
			.render();

		Util.writeString(destination, result);
	}

	private List<String> gradleify(List<String> collectDependencies) {
		return collectDependencies.stream().map(DependencyUtil::toGradleGav).map(item -> {
			if (item.endsWith("@pom")) {
				return "implementation platform ('" + item.substring(0, item.lastIndexOf("@pom")) + "')";
			} else {
				return "implementation '" + item + "'";
			}
		}).collect(Collectors.toList());
	}

	static String stripPrefix(String fileName) {
		if (fileName.indexOf(".") > 0) {
			return fileName.substring(0, fileName.lastIndexOf("."));
		} else {
			return fileName;
		}
	}

	@Override
	public String prose() {
		return "Opens your script for editing in an IDE. By default it opens the script's\n"
				+ "existing location and assumes the editor has JBang support (see\n"
				+ "https://jbang.dev/ide). With --sandbox (-b) it instead creates a temporary\n"
				+ "IDE project linking your script and its dependencies, so you get code\n"
				+ "completion without a build file - handy for editors without JBang support.\n"
				+ "Choose the editor with --open (or $JBANG_EDITOR); --no-open only prints the\n"
				+ "path, and --live (sandbox only) regenerates the project when dependencies\n"
				+ "change.";
	}

	@Override
	public List<String> examples() {
		return Arrays.asList(
				"${COMMAND-FULL-NAME} hello.java",
				"${COMMAND-FULL-NAME} --open=code hello.java",
				"${COMMAND-FULL-NAME} --no-open hello.java",
				"${COMMAND-FULL-NAME} --sandbox hello.java",
				"${COMMAND-FULL-NAME} --sandbox --live --open=idea hello.java");
	}
}
