package dev.jbang.cli;

import static dev.jbang.Settings.CP_SEPARATOR;
import static java.lang.System.out;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Mixin;
import org.aesh.command.option.Option;
import org.eclipse.aether.graph.DependencyNode;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import dev.jbang.ExitException;
import dev.jbang.dependencies.ArtifactInfo;
import dev.jbang.dependencies.MavenRepo;
import dev.jbang.devkitman.Jdk;
import dev.jbang.devkitman.JdkManager;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.BuildContext;
import dev.jbang.source.DocRef;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.source.RefTarget;
import dev.jbang.source.SourceSet;
import dev.jbang.util.ConsoleOutput;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.ModuleUtil;
import dev.jbang.util.Util;

@CommandDefinition(name = "info", description = "Provides info about the script for tools (and humans who are tools).", groupCommands = {
		Info.Tools.class, Info.ClassPath.class, Info.Jar.class,
		Info.Docs.class, Info.Dependencies.class })
public class Info extends BaseCommand {

	@Override
	public Integer doCall() throws IOException {
		return missingSubcommand();
	}

	@Override
	public String prose() {
		return "Prints details about a script or application for use by IDEs and other tools:\n"
				+ "resolved dependencies, class path, jar location and documentation.";
	}

	@Override
	public List<String> examples() {
		return Arrays.asList(
				"${COMMAND-FULL-NAME} tools hello.java",
				"${COMMAND-FULL-NAME} classpath hello.java",
				"${COMMAND-FULL-NAME} jar hello.java",
				"${COMMAND-FULL-NAME} docs --open hello.java",
				"${COMMAND-FULL-NAME} dependencies hello.java");
	}

	static abstract class BaseInfoCommand extends BaseCommand {

		@Mixin
		ScriptMixin scriptMixin;

		@Mixin
		DependencyInfoMixin dependencyInfoMixin;

		@Option(name = "build-dir", description = "Use given directory for build results")
		String buildDir;

		@Option(name = "module", fallbackValue = "", description = "Treat resource as a module. Optionally with the given module name")
		String module;

		@Override
		public void afterParse() {
			super.afterParse();
			dependencyInfoMixin.applyIgnoreTransitiveRepositories();
		}

		static class ProjectFile {
			String originalResource;
			String backingResource;
			String target;
			String error;

			ProjectFile(ResourceRef ref) {
				originalResource = ref.getOriginalResource();
				backingResource = ref.exists() ? ref.getFile().toString() : null;
				error = ref instanceof ResourceRef.UnresolvableResourceRef
						? ((ResourceRef.UnresolvableResourceRef) ref).getReason()
						: null;
			}

			ProjectFile(RefTarget ref) {
				this(ref.getSource());
				target = Objects.toString(ref.getTarget(), null);
			}
		}

		static class Repo {
			String id;
			String url;

			Repo(MavenRepo repo) {
				id = repo.getId();
				url = repo.getUrl();
			}
		}

		static class ScriptInfo {
			String originalResource;
			String backingResource;
			String applicationJar;
			String applicationJsa;
			String nativeImage;
			String mainClass;
			List<String> dependencies;
			List<Repo> repositories;
			List<String> resolvedDependencies;
			String javaVersion;
			String requestedJavaVersion;
			String availableJdkPath;
			List<String> compileOptions;
			List<String> runtimeOptions;
			List<ProjectFile> files;
			List<ProjectFile> sources;
			String description;
			String gav;
			String module;
			Map<String, List<ProjectFile>> docs;

			public ScriptInfo(Project prj, Path buildDir, boolean assureJdkInstalled) {
				originalResource = prj.getResourceRef().getOriginalResource();

				if (scripts.add(originalResource)) {
					backingResource = prj.getResourceRef().getFile().toString();

					init(prj);

					try {
						BuildContext ctx = BuildContext.forProject(prj, buildDir);
						init(ctx);
					} catch (Exception e) {
						Util.warnMsg("Unable to obtain full information, the script probably contains errors", e);
					}

					try {
						JdkManager jdkMan = JavaUtil.defaultJdkManager();
						Jdk jdk = assureJdkInstalled ? jdkMan.getOrInstallJdk(requestedJavaVersion)
								: jdkMan.getJdk(requestedJavaVersion);
						if (jdk != null && jdk.isInstalled()) {
							availableJdkPath = ((Jdk.InstalledJdk) jdk).home().toString();
						}
					} catch (ExitException e) {
						// Ignore
					}
				}
			}

			private void init(Project prj) {
				if (prj.getMainSource() != null) {
					init(prj.getMainSourceSet());
				}
				if (!prj.getRepositories().isEmpty()) {
					repositories = prj.getRepositories()
						.stream()
						.map(Repo::new)
						.collect(Collectors.toList());
				}
				gav = prj.getGav().orElse(null);
				description = prj.getDescription().orElse(null);
				docs = getDocsMap(prj.getDocs());

				module = prj.getModuleName().orElse(null);

				mainClass = prj.getMainClass();
				module = ModuleUtil.getModuleName(prj);
				requestedJavaVersion = prj.getJavaVersion();

				if (prj.getJavaVersion() != null) {
					javaVersion = Integer.toString(JavaUtil.parseJavaVersion(prj.getJavaVersion()));
				}

				List<String> opts = prj.getRuntimeOptions();
				if (!opts.isEmpty()) {
					runtimeOptions = opts;
				}
			}

			private void init(SourceSet ss) {
				List<String> deps = ss.getDependencies();
				if (!deps.isEmpty()) {
					dependencies = deps;
				}
				List<RefTarget> refs = ss.getResources();
				if (!refs.isEmpty()) {
					files = refs.stream()
						.map(ProjectFile::new)
						.collect(Collectors.toList());
				}
				List<ResourceRef> srcs = ss.getSources();
				if (!srcs.isEmpty()) {
					sources = srcs.stream()
						.map(ProjectFile::new)
						.collect(Collectors.toList());
				}
				if (!ss.getCompileOptions().isEmpty()) {
					compileOptions = ss.getCompileOptions();
				}
			}

			private void init(BuildContext ctx) {
				applicationJar = ctx.getJarFile() == null ? null
						: ctx.getJarFile().toAbsolutePath().toString();
				applicationJsa = ctx.getJsaFile() != null && Files.isRegularFile(ctx.getJsaFile())
						? ctx.getJsaFile().toAbsolutePath().toString()
						: null;
				nativeImage = ctx.getNativeImageFile() != null && Files.exists(ctx.getNativeImageFile())
						? ctx.getNativeImageFile().toAbsolutePath().toString()
						: null;

				List<ArtifactInfo> artifacts = ctx.resolveClassPath().getArtifacts();
				if (artifacts.isEmpty()) {
					resolvedDependencies = Collections.emptyList();
				} else {
					resolvedDependencies = artifacts
						.stream()
						.map(a -> a.getFile().toString())
						.collect(Collectors.toList());
				}

				if (ctx.getJarFile() != null && Files.exists(ctx.getJarFile())) {
					Project jarProject = Project.builder().build(ctx.getJarFile());
					mainClass = jarProject.getMainClass();
					gav = jarProject.getGav().orElse(gav);
					module = ModuleUtil.getModuleName(jarProject);
				}
			}

			/**
			 * Returns a map of documentation ids to lists of documentation references. Refs
			 * that has no id are grouped under "main".
			 *
			 * @param docs the list of documentation references
			 * @return a map where the key is the documentation id and the value is a list
			 *         of ProjectFile pointing to the documentation files or links
			 */
			Map<String, List<ProjectFile>> getDocsMap(List<DocRef> docs) {
				Map<String, List<ProjectFile>> docsMap = new LinkedHashMap<>();
				if (docs != null) {
					for (DocRef doc : docs) {
						String key = doc.getId() == null ? "main" : doc.getId();
						List<ProjectFile> pfs = docsMap.computeIfAbsent(key, k -> new ArrayList<>());
						pfs.add(new ProjectFile(doc.getRef()));
					}
				}
				return docsMap;
			}

		}

		private static Set<String> scripts;

		@Override
		protected void validateArguments() {
			requireScriptArgument(scriptMixin.scriptOrFile);
		}

		ScriptInfo getInfo(boolean assureJdkInstalled) {
			ProjectBuilder pb = createProjectBuilder();
			Project prj = pb.build(scriptMixin.scriptOrFile);

			scripts = new HashSet<>();

			Path bd = buildDir != null ? Paths.get(buildDir) : null;
			return new ScriptInfo(prj, bd, assureJdkInstalled);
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
				.forceType(scriptMixin.getForceType())
				.moduleName(module)
				.catalog(scriptMixin.catalog);
		}

	}

	@CommandDefinition(name = "tools", description = "Prints a json description usable for tools/IDE's to get classpath and more info for a jbang script/application.")
	public static class Tools extends BaseInfoCommand {

		@Option(name = "select", description = "Indicate the name of the field to select and return from the full info result")
		String select;

		@Override
		public Integer doCall() throws IOException {

			Gson parser = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
			ScriptInfo info = getInfo(true);
			if (select != null) {
				try {
					Field f = info.getClass().getDeclaredField(select);
					Object v = f.get(info);
					if (v != null) {
						if (v instanceof String || v instanceof Number) {
							out.println(v);
						} else {
							parser.toJson(v, out);
						}
					} else {
						// We'll return an error code for `null` so
						// any calling scripts can easily detect that
						// situation instead of having to ambiguously
						// compare against the string "null"
						return ExitException.EXIT_GENERIC_ERROR;
					}
				} catch (NoSuchFieldException | IllegalAccessException e) {
					throw new ExitException(ExitException.EXIT_INVALID_INPUT,
							"Cannot return value of unknown field: " + select, e);
				}
			} else {
				parser.toJson(info, out);
			}

			return ExitException.EXIT_OK;
		}

		@Override
		public String prose() {
			return "Prints a JSON description of a script (sources, dependencies, class path, Java\n"
					+ "version and more) for IDEs and tools. Use --select to print just one field.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} --select=resolvedDependencies hello.java");
		}
	}

	@CommandDefinition(name = "classpath", description = "Prints class-path used for this application using operating system specific path separation.")
	public static class ClassPath extends BaseInfoCommand {

		@Option(name = "deps-only", hasValue = false, description = "Only include the dependencies in the output, not the application jar itself")
		boolean dependenciesOnly;

		@Override
		public Integer doCall() throws IOException {

			ScriptInfo info = getInfo(false);
			List<String> deps = info.resolvedDependencies != null ? info.resolvedDependencies
					: Collections.emptyList();
			List<String> cp = new ArrayList<>(deps.size() + 1);
			if (!dependenciesOnly && info.applicationJar != null
					&& !deps.contains(info.applicationJar)) {
				cp.add(info.applicationJar);
			}
			cp.addAll(deps);
			out.println(String.join(CP_SEPARATOR, cp));

			return ExitException.EXIT_OK;
		}
	}

	@CommandDefinition(name = "jar", description = "Prints the path to this application's JAR file.")
	public static class Jar extends BaseInfoCommand {

		@Override
		public Integer doCall() throws IOException {
			ScriptInfo info = getInfo(false);
			out.println(info.applicationJar);
			return ExitException.EXIT_OK;
		}
	}

	@CommandDefinition(name = "docs", description = "Open the documentation file in the default browser.")
	public static class Docs extends BaseInfoCommand {

		@Option(name = "open", hasValue = false, negatable = true, description = "Open the (first) documentation file/link in the default browser")
		public boolean open;

		@Override
		public Integer doCall() throws IOException {

			ScriptInfo info = getInfo(false);

			ProjectFile[] toOpen = new ProjectFile[1];

			if (info.description != null) {
				out.println(info.description);
			}

			info.docs.forEach((String id, List<ProjectFile> docs) -> {
				out.println(ConsoleOutput.yellow(id + ":"));
				docs.forEach(doc -> {

					String uripart = doc.backingResource == null || Util.isURL(doc.originalResource)
							? doc.originalResource
							: Paths.get(doc.backingResource).toUri().toString();
					String suffix = doc.backingResource != null ? "" : " (not found)";

					if (toOpen[0] == null && "main".equals(id) && doc.backingResource != null) {
						toOpen[0] = doc;
					}

					out.printf("  %s%s%n", uripart, suffix);

				});
			});

			if (toOpen[0] == null) {
				Util.infoMsg("No documentation files found");
				return ExitException.EXIT_OK;
			}
			if (!open) {
				Util.infoMsg("Use --open to open the documentation file in the default browser.");
				return ExitException.EXIT_OK;
			}
			if (GraphicsEnvironment.isHeadless()) {
				Util.infoMsg("Cannot open documentation file in browser in headless mode");
				return ExitException.EXIT_OK;
			}
			try {
				Desktop.getDesktop().browse(getDocsUri(toOpen[0]));
			} catch (IOException e) {
				Util.infoMsg("Documentation file to open not found: " + toOpen[0]);
			}

			return ExitException.EXIT_OK;
		}

		URI getDocsUri(ProjectFile doc) {
			if (Util.isURL(doc.originalResource)) {
				return URI.create(doc.originalResource);
			}
			return Paths.get(doc.backingResource).toUri();
		}

	}

	@CommandDefinition(name = "dependencies", description = "Prints the dependency tree for this script.")
	public static class Dependencies extends BaseInfoCommand {

		@Option(name = "list", shortName = 'l', hasValue = false, description = "Print a flat list of GAV coordinates instead of a tree")
		boolean list;

		@Option(name = "json", hasValue = false, description = "Output as JSON")
		boolean json;

		@Override
		public Integer doCall() throws IOException {
			ProjectBuilder pb = createProjectBuilder();
			Project prj = pb.build(scriptMixin.scriptOrFile);
			BuildContext ctx = BuildContext.forProject(prj);
			DependencyNode root = ctx.resolveClassPathTree();

			if (json) {
				Gson parser = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
				List<DependencyNodeJson> nodes = root.getChildren()
					.stream()
					.map(DependencyNodeJson::new)
					.collect(Collectors.toList());
				parser.toJson(nodes, out);
				out.flush();
				out.println();
			} else if (list) {
				collectGavs(root).forEach(out::println);
			} else {
				printTree(root.getChildren(), "");
			}

			return ExitException.EXIT_OK;
		}

		private void printTree(List<DependencyNode> nodes, String indent) {
			for (int i = 0; i < nodes.size(); i++) {
				DependencyNode node = nodes.get(i);
				if (node.getArtifact() == null) {
					continue;
				}
				boolean last = (i == nodes.size() - 1);
				String connector = last ? "\\--- " : "+--- ";
				out.println(indent + connector + toGav(node));
				String childIndent = indent + (last ? "     " : "|    ");
				printTree(node.getChildren(), childIndent);
			}
		}

		private List<String> collectGavs(DependencyNode root) {
			Set<String> seen = new LinkedHashSet<>();
			collectGavsRecursive(root.getChildren(), seen);
			return new ArrayList<>(seen);
		}

		private void collectGavsRecursive(List<DependencyNode> nodes, Set<String> seen) {
			for (DependencyNode node : nodes) {
				if (node.getArtifact() == null) {
					continue;
				}
				String gav = toGav(node);
				if (seen.add(gav)) {
					collectGavsRecursive(node.getChildren(), seen);
				}
			}
		}

		private static String toGav(DependencyNode node) {
			org.eclipse.aether.artifact.Artifact a = node.getArtifact();
			return a.getGroupId() + ":" + a.getArtifactId() + ":" + a.getVersion();
		}

		private static class DependencyNodeJson {
			String gav;
			List<DependencyNodeJson> children;

			DependencyNodeJson(DependencyNode node) {
				this.gav = toGav(node);
				List<DependencyNode> ch = node.getChildren();
				if (!ch.isEmpty()) {
					this.children = ch.stream()
						.filter(n -> n.getArtifact() != null)
						.map(DependencyNodeJson::new)
						.collect(Collectors.toList());
					if (this.children.isEmpty()) {
						this.children = null;
					}
				}
			}
		}

		@Override
		public String prose() {
			return "Prints the dependency tree for a script. Use --list for a flat GAV list\n"
					+ "and --json for machine-readable output.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} --list hello.java",
					"${COMMAND-FULL-NAME} --json hello.java");
		}
	}
}
