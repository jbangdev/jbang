package dev.jbang.cli;

import static dev.jbang.Settings.CP_SEPARATOR;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.stream.Collectors;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Arguments;
import org.aesh.command.option.Option;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import dev.jbang.ExitException;
import dev.jbang.catalog.Alias;
import dev.jbang.catalog.CatalogUtil;
import dev.jbang.dependencies.*;
import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.resolvers.AliasResourceResolver;
import dev.jbang.source.*;
import dev.jbang.source.sources.KotlinSource;
import dev.jbang.util.JarUtil;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.ModuleUtil;
import dev.jbang.util.TemplateEngine;
import dev.jbang.util.UnpackUtil;
import dev.jbang.util.Util;

import io.quarkus.qute.Template;

@CommandDefinition(name = "export", description = "Export the result of a build or the set of the sources to a project.", groupCommands = {
		Export.ExportPortable.class, Export.ExportLocal.class, Export.ExportMavenPublish.class,
		Export.ExportNative.class, Export.ExportFatjar.class, Export.ExportJlink.class,
		Export.ExportGradleProject.class,
		Export.ExportMavenProject.class }, helpGroup = "Caching")
public class Export extends BaseCommand {

	@Override
	public Integer doCall() throws IOException {
		return missingSubcommand();
	}

	@Override
	public String prose() {
		return "Builds a script, jar or GAV and exports the result in a form you can ship or\n"
				+ "keep working on: a runnable jar (local, portable or fat), a native executable, a\n"
				+ "minimized JDK image, a Maven repository layout, or a full Gradle/Maven project.";
	}

	@Override
	public List<String> examples() {
		return Arrays.asList(
				"${COMMAND-FULL-NAME} fatjar hello.java",
				"${COMMAND-FULL-NAME} portable -O dist/app.jar hello.java",
				"${COMMAND-FULL-NAME} native hello.java",
				"${COMMAND-FULL-NAME} maven -g org.acme hello.java");
	}

	static abstract class BaseExportCommand extends BaseBuildCommand {

		@Option(shortName = 'O', name = "output", description = "The name or path to use for the exported file.")
		Path outputFile;

		@Option(name = "force", hasValue = false, description = "Force export, i.e. overwrite exported file if already exists")
		boolean force;

		// Create a Manifest with a Class-Path option
		protected Manifest createManifest(String newPath) {
			Manifest mf = new Manifest();
			// without MANIFEST_VERSION nothing is saved.
			mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
			mf.getMainAttributes().putValue(Attributes.Name.CLASS_PATH.toString(), newPath);
			return mf;
		}

		Path getOutputPath(String postFix) {
			Path cwd = Util.getCwd();
			Path outPath;
			if (outputFile != null) {
				outPath = outputFile;
			} else {
				String outName = CatalogUtil.nameFromRef(scriptMixin.scriptOrFile);
				outPath = Paths.get(outName + postFix);
			}
			outPath = cwd.resolve(outPath);
			return outPath;
		}

		/**
		 * Collects the dependencies of the project and of its source dependencies,
		 * which JBang builds as sub-projects, so an exported project compiles the way
		 * JBang does.
		 */
		static List<String> exportDependencies(Project prj) {
			List<String> dependencies = new ArrayList<>();
			collectDependencies(prj, dependencies);
			return dependencies.stream().distinct().collect(Collectors.toList());
		}

		private static void collectDependencies(Project prj, List<String> dependencies) {
			dependencies.addAll(prj.getMainSourceSet().getDependencies());
			for (Project sub : prj.getSubProjects()) {
				collectDependencies(sub, dependencies);
			}
		}

		/**
		 * Names the source dependencies of the project and its sub-projects, i.e. the
		 * scripts declared with <code>//DEPS Other.java</code>.
		 */
		static List<String> sourceDependencyNames(Project prj) {
			List<String> names = new ArrayList<>();
			collectSourceDependencyNames(prj, names);
			return names;
		}

		private static void collectSourceDependencyNames(Project prj, List<String> names) {
			for (Project sub : prj.getSubProjects()) {
				ResourceRef ref = sub.getResourceRef();
				if (ref.getOriginalResource() != null) {
					names.add(ref.getOriginalResource());
				}
				collectSourceDependencyNames(sub, names);
			}
		}

		@Override
		public Integer doCall() throws IOException {
			ProjectBuilder pb = createExportProjectBuilder();
			Project prj = pb.build(scriptMixin.scriptOrFile);
			BuildContext ctx = BuildContext.forProject(prj);
			Project.codeBuilder(ctx).build();
			if (prj.getResourceRef() instanceof AliasResourceResolver.AliasedResourceRef) {
				Alias alias = ((AliasResourceResolver.AliasedResourceRef) prj.getResourceRef()).getAlias();
				if (prj.getMainClass() == null) {
					prj.setMainClass(alias.mainClass());
				}
			}
			return apply(ctx);
		}

		abstract int apply(BuildContext ctx) throws IOException;

		protected ProjectBuilder createExportProjectBuilder() {
			return createBaseProjectBuilder().mainClass(buildMixin.main);
		}

		Path getJarOutputPath() {
			Path outPath = getOutputPath("");
			// Ensure the file ends in `.jar`
			if (!outPath.toString().endsWith(".jar")) {
				outPath = Paths.get(outPath + ".jar");
			}
			return outPath;
		}
	}

	/**
	 * Collects the Maven repositories of the project and of its source
	 * dependencies, so an exported project can resolve a dependency a sub-project
	 * declares with <code>//REPOS</code>.
	 */
	static List<MavenRepo> exportRepositories(Project prj) {
		List<MavenRepo> repositories = new ArrayList<>();
		collectRepositories(prj, repositories);
		return repositories.stream().distinct().collect(Collectors.toList());
	}

	private static void collectRepositories(Project prj, List<MavenRepo> repositories) {
		repositories.addAll(prj.getRepositories());
		for (Project sub : prj.getSubProjects()) {
			collectRepositories(sub, repositories);
		}
	}

	@CommandDefinition(name = "local", description = "Exports jar with classpath referring to local machine dependent locations")
	public static class ExportLocal extends BaseExportCommand {

		@Override
		int apply(BuildContext ctx) throws IOException {
			// Copy the JAR
			Path source = ctx.getJarFile();
			Path outputPath = getJarOutputPath();
			if (outputPath.toFile().exists()) {
				if (force) {
					Util.deletePath(outputPath, false);
				} else {
					Util.errorMsg("Cannot export as " + outputPath + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			} else {
				Util.mkdirs(outputPath.getParent());
			}
			Files.copy(source, outputPath);

			// Update the JAR's MANIFEST.MF Class-Path to point to
			// its dependencies
			Project prj = ctx.getProject();
			String newPath = ctx.resolveClassPath().getManifestPath();
			if (!newPath.isEmpty()) {
				Util.infoMsg("Updating jar...");
				JarUtil.updateJar(outputPath, createManifest(newPath), prj.getMainClass(),
						getProjectJdk(prj));
			}

			Util.infoMsg("Exported to " + outputPath);
			return ExitException.EXIT_OK;
		}

		@Override
		public String prose() {
			return "Exports a jar whose manifest Class-Path points at the dependencies in your local\n"
					+ "jbang/Maven cache. Quick and small, but it only runs on this machine.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -O hello.jar hello.java");
		}
	}

	@CommandDefinition(name = "portable", description = "Exports jar together with dependencies in way that makes it portable")
	public static class ExportPortable extends BaseExportCommand {

		public static final String LIB = "lib";

		@Override
		int apply(BuildContext ctx) throws IOException {
			// Copy the JAR
			Path source = ctx.getJarFile();
			Path outputPath = getJarOutputPath();
			if (outputPath.toFile().exists()) {
				if (force) {
					Util.deletePath(outputPath, false);
				} else {
					Util.errorMsg("Cannot export as " + outputPath + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			} else {
				Util.mkdirs(outputPath.getParent());
			}

			Files.copy(source, outputPath);
			Project prj = ctx.getProject();
			List<ArtifactInfo> deps = ctx.resolveClassPath().getArtifacts();
			if (!deps.isEmpty()) {
				// Copy dependencies to "./lib" dir
				Path libDir = outputPath.getParent().resolve(LIB);
				Util.mkdirs(libDir);
				StringBuilder newPath = new StringBuilder();
				for (ArtifactInfo dep : deps) {
					if (force) {
						Files.copy(dep.getFile(), libDir.resolve(dep.getFile().getFileName()),
								StandardCopyOption.REPLACE_EXISTING);
					} else {
						Files.copy(dep.getFile(), libDir.resolve(dep.getFile().getFileName()));
					}
					newPath.append(" " + LIB + "/" + dep.getFile().getFileName());
				}

				Util.infoMsg("Updating jar...");
				JarUtil.updateJar(outputPath, createManifest(newPath.toString()), prj.getMainClass(),
						getProjectJdk(prj));
			}
			Util.infoMsg("Exported to " + outputPath);
			return ExitException.EXIT_OK;
		}

		@Override
		public String prose() {
			return "Exports a jar plus a lib/ folder holding its dependencies. Copy both together\n"
					+ "and run it anywhere with `java -jar`.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -O dist/hello.jar hello.java");
		}
	}

	@CommandDefinition(name = "mavenrepo", description = "Exports directory that can be used to publish as a maven repository")
	public static class ExportMavenPublish extends BaseExportCommand {

		@Option(shortName = 'g', name = "group", description = "The group ID to use for the generated POM.")
		String group;

		@Option(shortName = 'a', name = "artifact", description = "The artifact ID to use for the generated POM.")
		String artifact;

		@Option(shortName = 'v', name = "version", description = "The version to use for the generated POM.")
		String version;

		@Override
		int apply(BuildContext ctx) throws IOException {
			Path outPath = outputFile;

			if (outPath == null) {
				outPath = ArtifactResolver.getLocalMavenRepo();
			}
			Path source = ctx.getJarFile();

			if (!outPath.toFile().isDirectory()) {
				if (outPath.toFile().exists()) {
					Util.errorMsg("Cannot export as maven repository as " + outPath + " is not a directory.");
					return ExitException.EXIT_INVALID_INPUT;
				}
				if (force) {
					Util.mkdirs(outPath);
				} else {
					Util.errorMsg("Cannot export as " + outPath + " does not exist. Use --force to create.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			}

			Project prj = ctx.getProject();
			List<String> sourceDeps = sourceDependencyNames(prj);
			if (!sourceDeps.isEmpty()) {
				Util.warnMsg("Source dependencies are not exported: " + String.join(", ", sourceDeps)
						+ ". Their classes are not in the exported artifact.");
			}
			if (prj.getGav().isPresent()) {
				MavenCoordinate coord = MavenCoordinate.fromString(prj.getGav().get()).withVersion();
				if (group == null) {
					group = coord.getGroupId();
				}
				if (artifact == null) {
					artifact = coord.getArtifactId();
				}
				if (version == null) {
					version = coord.getVersion();
				}
			}

			if (group == null) {
				Util.errorMsg(
						"Cannot export as maven repository as no group specified. Add --group=<group id> and run again.");
				return ExitException.EXIT_INVALID_INPUT;
			}
			Path groupdir = outPath.resolve(Paths.get(group.replace(".", "/")));

			artifact = artifact != null ? artifact
					: Util.getBaseName(prj.getResourceRef().getFile().getFileName().toString());
			Path artifactDir = groupdir.resolve(artifact);

			version = version != null ? version : MavenCoordinate.DEFAULT_VERSION;
			Path versionDir = artifactDir.resolve(version);

			String suffix = source.getFileName()
				.toString()
				.substring(source.getFileName().toString().lastIndexOf("."));
			Path artifactFile = versionDir.resolve(artifact + "-" + version + suffix);

			artifactFile.getParent().toFile().mkdirs();

			if (artifactFile.toFile().exists()) {
				if (force) {
					artifactFile.toFile().delete();
				} else {
					Util.errorMsg("Cannot export as " + artifactFile + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			}
			Util.infoMsg("Writing " + artifactFile);
			Files.copy(source, artifactFile);

			// generate pom.xml ... if jar could technically just copy from the jar ...but
			// not possible when native thus for now just regenerate it
			Template pomTemplate = TemplateEngine.instance()
				.getTemplate(ResourceRef.forResource("classpath:/pom.qute.xml"));

			Path pomPath = versionDir.resolve(artifact + "-" + version + ".pom");
			if (pomTemplate == null) {
				Util.warnMsg("Could not locate pom.xml template");
			} else {
				String pomfile = pomTemplate
					.data("baseName",
							Util.getBaseName(
									prj.getResourceRef().getFile().getFileName().toString()))
					.data("group", group)
					.data("artifact", artifact)
					.data("version", version)
					.data("description", prj.getDescription().orElse(""))
					.data("dependencies", ctx.resolveClassPath().getArtifacts())
					.render();
				Util.infoMsg("Writing " + pomPath);
				Util.writeString(pomPath, pomfile);
			}

			Util.infoMsg("Exported to " + outPath);
			return ExitException.EXIT_OK;
		}

		@Override
		public String prose() {
			return "Writes the built jar and a generated POM in Maven repository layout, by default\n"
					+ "into your local ~/.m2 repository. Needs a group ID (--group) unless the script\n"
					+ "declares its GAV.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} -g org.acme hello.java",
					"${COMMAND-FULL-NAME} -g org.acme -a hello -v 1.0 -O build/repo --force hello.java");
		}
	}

	@CommandDefinition(name = "native", description = "Exports native executable")
	public static class ExportNative extends BaseExportCommand {

		@Override
		int apply(BuildContext ctx) throws IOException {
			// Copy the native binary
			Path source = ctx.getNativeImageFile();
			Path outputPath = getNativeOutputPath();
			if (outputPath.toFile().exists()) {
				if (force) {
					Util.deletePath(outputPath, false);
				} else {
					Util.errorMsg("Cannot export as " + outputPath + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			} else {
				Util.mkdirs(outputPath.getParent());
			}
			Files.copy(source, outputPath);

			Util.infoMsg("Exported to " + outputPath);
			return ExitException.EXIT_OK;
		}

		@Override
		protected ProjectBuilder createExportProjectBuilder() {
			ProjectBuilder pb = super.createExportProjectBuilder();
			pb.nativeImage(true);
			return pb;
		}

		Path getNativeOutputPath() {
			Path outputPath = getOutputPath("");
			// Ensure that on Windows the file ends in `.exe`
			if (Util.isWindows() && !outputPath.toString().endsWith(".exe")) {
				outputPath = Paths.get(outputPath + ".exe");
			}
			return outputPath;
		}

		@Override
		public String prose() {
			return "Builds a native executable using GraalVM native-image, so it starts fast and\n"
					+ "needs no JVM to run. Requires native-image to be available.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -O hello hello.java");
		}
	}

	@CommandDefinition(name = "fatjar", description = "Exports an executable jar with all necessary dependencies included inside")
	public static class ExportFatjar extends BaseExportCommand {

		@Override
		int apply(BuildContext ctx) throws IOException {
			Path source = ctx.getJarFile();
			Path outputPath = getFatjarOutputPath();
			if (outputPath.toFile().exists()) {
				if (force) {
					Util.deletePath(outputPath, false);
				} else {
					Util.errorMsg("Cannot export as " + outputPath + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			} else {
				Util.mkdirs(outputPath.getParent());
			}

			Project prj = ctx.getProject();
			List<ArtifactInfo> deps = ctx.resolveClassPath().getArtifacts();
			if (!deps.isEmpty()) {
				// Extract main jar and all dependencies to a temp dir
				Path tmpDir = Files.createTempDirectory("fatjar");
				try {
					Util.verboseMsg("Unpacking main jar: " + source);
					UnpackUtil.unzip(source, tmpDir, false, null, ExportFatjar::handleZipFile);
					for (ArtifactInfo dep : deps) {
						Util.verboseMsg("Unpacking artifact: " + dep);
						UnpackUtil.unzip(dep.getFile(), tmpDir, false, null, ExportFatjar::handleZipFile);
					}
					// Remove all signature files
					Path metaInf = tmpDir.resolve("META-INF");
					if (Files.exists(metaInf) && Files.isDirectory(metaInf)) {
						try (DirectoryStream<Path> stream = Files.newDirectoryStream(metaInf, "*.{SF,DSA,RSA}")) {
							for (Path entry : stream) {
								Util.verboseMsg("Removing signature file: " + entry);
								Files.delete(entry);
							}
						}
					}
					Util.verboseMsg("Creating jar: " + outputPath);
					JarUtil.createJar(outputPath, tmpDir, null, prj.getMainClass(),
							getProjectJdk(prj));
				} finally {
					Util.deletePath(tmpDir, true);
				}
			} else {
				// No dependencies so we simply copy the main jar
				Files.copy(source, outputPath);
			}

			Util.infoMsg("Exported to " + outputPath);
			Util.infoMsg("This is an experimental feature and might not to work for certain applications!");
			Util.infoMsg("Help us improve by reporting any issue you find at https://github.com/jbangdev/jbang/issues");
			return ExitException.EXIT_OK;
		}

		public static void handleZipFile(ZipFile zipFile, ZipArchiveEntry zipEntry, Path outFile, Exception ex)
				throws IOException {
			if (!zipEntry.isDirectory() && outFile.getFileName().toString().equals("module-info.class")) {
				Util.verboseMsg("Skipping module-info.class");
				return;
			}
			if (!Files.exists(outFile) && !(ex instanceof FileAlreadyExistsException)) {
				UnpackUtil.defaultZipEntryCopy(zipFile, zipEntry, outFile, ex);
				return;
			}
			if (Files.isDirectory(outFile) != zipEntry.isDirectory()) {
				Util.warnMsg("Skipping conflicting duplicate file vs directory: " + zipEntry.getName());
				return;
			}
			if (zipEntry.getName().startsWith("META-INF/services/")) {
				Util.verboseMsg("Merging service files: " + zipEntry.getName());
				try (InputStream is = zipFile.getInputStream(zipEntry);
						FileOutputStream fos = new FileOutputStream(outFile.toFile(), true)) {
					// Service files may not end with a newline; blank lines are allowed.
					fos.write('\n');
					byte[] buf = new byte[8192];
					int n;
					while ((n = is.read(buf)) != -1) {
						fos.write(buf, 0, n);
					}
				}
			} else {
				Util.verboseMsg("Skipping duplicate file: " + zipEntry.getName());
			}
		}

		private Path getFatjarOutputPath() {
			Path outputPath = getOutputPath("-fatjar");
			// Ensure the file ends in `.jar`
			if (!outputPath.toString().endsWith(".jar")) {
				outputPath = Paths.get(outputPath + ".jar");
			}
			return outputPath;
		}

		@Override
		public String prose() {
			return "Exports a single executable jar with all dependencies merged in (service files\n"
					+ "are merged, duplicates skipped). Run it with `java -jar`.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -O app.jar hello.java");
		}
	}

	@CommandDefinition(name = "jlink", description = "Exports a minimized JDK distribution")
	public static class ExportJlink extends BaseExportCommand {

		@Arguments(paramLabel = "jlinkParams", index = "1..*", arity = "0..*", description = "Parameters to pass on to the jlink command")
		public List<String> params;

		@Override
		protected ProjectBuilder createExportProjectBuilder() {
			ProjectBuilder pb = super.createExportProjectBuilder();
			pb.moduleName("");
			return pb;
		}

		@Override
		int apply(BuildContext ctx) throws IOException {
			Project prj = ctx.getProject();
			List<ArtifactInfo> artifacts = ctx.resolveClassPath().getArtifacts();
			List<ArtifactInfo> nonMods = artifacts
				.stream()
				.filter(a -> !ModuleUtil.isModule(a.getFile()))
				.collect(Collectors.toList());
			if (!nonMods.isEmpty()) {
				String lst = nonMods
					.stream()
					.map(a -> a.getCoordinate().toCanonicalForm())
					.collect(Collectors.joining(", "));
				Util.warnMsg("Export might fail because some dependencies are not full modules: " + lst);
			}

			Path outputPath = getJlinkOutputPath();
			String relativeOP;
			if (Util.getCwd().relativize(outputPath).isAbsolute()) {
				relativeOP = outputPath.toString();
			} else {
				relativeOP = "." + File.separator + Util.getCwd().relativize(outputPath);
			}
			if (outputPath.toFile().exists()) {
				if (force) {
					Util.deletePath(outputPath, false);
				} else {
					Util.errorMsg("Cannot export as " + relativeOP + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			}

			String jlinkCmd = JavaUtil.resolveInJavaHome("jlink", prj.projectJdk());
			String modMain = ModuleUtil.getModuleMain(prj);
			List<String> cps = artifacts.stream().map(a -> a.getFile().toString()).collect(Collectors.toList());
			List<String> cp = new ArrayList<>(artifacts.size() + 1);
			if (ctx.getJarFile() != null && !cps.contains(ctx.getJarFile().toString())) {
				cp.add(ctx.getJarFile().toString());
			}
			cp.addAll(cps);

			List<String> args = new ArrayList<>();
			args.add(jlinkCmd);
			args.add("--output");
			args.add(outputPath.toString());
			args.add("-p");
			args.add(String.join(CP_SEPARATOR, cp));
			args.add("--add-modules");
			args.add(ModuleUtil.getModuleName(prj));
			String launcherName = null;
			if (modMain != null) {
				launcherName = CatalogUtil.nameFromRef(scriptMixin.scriptOrFile);
				args.add("--launcher");
				args.add(launcherName + "=" + modMain);
			} else {
				Util.warnMsg(
						"No launcher will be generated because no main class is defined. Use '--main' to set a main class");
			}
			if (params != null) {
				args.addAll(params);
			}

			Util.verboseMsg("Run: " + String.join(" ", args));
			String out = Util.runCommand(args.toArray(new String[] {}));
			if (out == null) {
				Util.errorMsg("Unable to export Jdk distribution.");
				return ExitException.EXIT_GENERIC_ERROR;
			}

			Util.infoMsg("Exported to " + relativeOP);
			if (modMain != null) {
				Util.infoMsg(
						"A launcher has been created which you can run using: " + relativeOP + "/bin/" + launcherName);
			}
			return ExitException.EXIT_OK;
		}

		private Path getJlinkOutputPath() {
			return getOutputPath("-jlink");
		}

		@Override
		public String prose() {
			return "Creates a minimized JDK image with only the modules your app needs, plus a\n"
					+ "launcher when a main class is known. jlink builds a module, so the script\n"
					+ "must declare a `package` (the default package is not allowed). Works best when\n"
					+ "the code and its dependencies are modules. Pass extra jlink options after --.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} hello.java -- --strip-debug");
		}
	}

	static abstract class BaseExportProject extends BaseExportCommand {

		@Option(shortName = 'g', name = "group", description = "The group ID to use for the exported project.")
		String group;

		@Option(shortName = 'a', name = "artifact", description = "The artifact ID to use for the exported project.")
		String artifact;

		@Option(shortName = 'v', name = "version", description = "The version to use for the exported project.")
		String version;

		protected EnumSet<Source.Type> supportedSourceTypes = EnumSet.of(Source.Type.java, Source.Type.groovy,
				Source.Type.kotlin);

		@Override
		int apply(BuildContext ctx) throws IOException {
			Path projectDir = getOutputPath("");
			if (projectDir.toFile().exists()) {
				if (force) {
					Util.deletePath(projectDir, false);
				} else {
					Util.errorMsg("Cannot export as " + projectDir + " already exists. Use --force to overwrite.");
					return ExitException.EXIT_INVALID_INPUT;
				}
			}

			Project prj = ctx.getProject();
			if (prj.isExecutableArchive() || prj.getMainSourceSet().getSources().isEmpty()) {
				Util.errorMsg("You can only export source files");
				return ExitException.EXIT_INVALID_INPUT;
			}

			if (prj.getGav().isPresent()) {
				MavenCoordinate coord = MavenCoordinate.fromString(prj.getGav().get()).withVersion();
				if (group == null) {
					group = coord.getGroupId();
				}
				if (artifact == null) {
					artifact = coord.getArtifactId();
				}
				if (version == null) {
					version = coord.getVersion();
				}
			}

			if (group == null) {
				group = "org.example.project";
				info("No explicit group found, using " + group + " as fallback.");
			}
			artifact = artifact != null ? artifact
					: Util.getBaseName(Objects.requireNonNull(prj.getResourceRef().getFile()).getFileName().toString());
			version = version != null ? version : MavenCoordinate.DEFAULT_VERSION;

			createProjectForExport(ctx, projectDir);

			info("Exported as " + getType() + " project to " + projectDir);
			info("Export to " + getType() + " is a best-effort to try match JBang build.");
			info("If something can be improved please open issue at open an issue at https://github.com/jbangdev/jbang/issues with reproducer.");
			return ExitException.EXIT_OK;
		}

		private void createProjectForExport(BuildContext ctx, Path projectDir) throws IOException {
			Project prj = ctx.getProject();
			Util.mkdirs(projectDir);

			String srcFolder = ctx.getProject().getMainSource().getType().sourceFolder;
			Path srcJavaDir = projectDir.resolve("src/main/" + srcFolder);
			List<Source.Type> otherLanguages = new ArrayList<>();
			collectOtherLanguageSources(prj, prj.getMainSource().getType(), otherLanguages);
			if (!otherLanguages.isEmpty()) {
				Util.warnMsg(
						"Source dependencies in another language are copied but not compiled by the exported project: "
								+ otherLanguages.stream().map(Enum::name).distinct().collect(Collectors.joining(", ")));
			}
			Set<Path> copiedSources = new HashSet<>();
			for (ResourceRef sourceRef : prj.getMainSourceSet().getSources()) {
				copySource(sourceRef, srcJavaDir, copiedSources);
			}

			for (Project sub : prj.getSubProjects()) {
				copyProjectSources(sub, srcJavaDir, copiedSources);
			}

			Path srcResourcesDir = projectDir.resolve("src/main/resources");
			copyProjectResources(prj, srcResourcesDir);

			renderBuildFile(ctx, projectDir);
			installWrapperFiles(ctx, projectDir);
		}

		private void copyProjectSources(Project prj, Path srcJavaDir, Set<Path> copiedSources) throws IOException {
			for (ResourceRef sourceRef : prj.getMainSourceSet().getSources()) {
				copySource(sourceRef, srcJavaDir, copiedSources);
			}
			for (Project sub : prj.getSubProjects()) {
				copyProjectSources(sub, srcJavaDir, copiedSources);
			}
		}

		private void copyProjectResources(Project prj, Path srcResourcesDir) throws IOException {
			for (RefTarget ref : prj.getMainSourceSet().getResources()) {
				Path destFile = ref.to(srcResourcesDir);
				Util.mkdirs(destFile.getParent());
				Files.copy(Objects.requireNonNull(ref.getSource().getFile()).toAbsolutePath(), destFile,
						StandardCopyOption.REPLACE_EXISTING);
			}
			for (Project sub : prj.getSubProjects()) {
				copyProjectResources(sub, srcResourcesDir);
			}
		}

		private void collectOtherLanguageSources(Project prj, Source.Type rootType, List<Source.Type> types) {
			for (Project sub : prj.getSubProjects()) {
				Source.Type subType = sub.getMainSource().getType();
				if (subType != rootType) {
					types.add(subType);
				}
				collectOtherLanguageSources(sub, rootType, types);
			}
		}

		private Path copySource(ResourceRef sourceRef, Path srcJavaDir, Set<Path> copiedSources) throws IOException {
			Path srcFile = Objects.requireNonNull(sourceRef.getFile()).toAbsolutePath().normalize();
			if (!copiedSources.add(srcFile)) {
				// the same source can be reached through two source dependencies, so copy it
				// once
				return null;
			}
			Source src = Source.forResourceRef(sourceRef, Function.identity());
			String fileName = Util.unkebabify(srcFile.getFileName().toString());
			Path destFile;
			if (src.getJavaPackage().isPresent()) {
				Path packageDir = srcJavaDir.resolve(src.getJavaPackage().get().replace(".", File.separator));
				Util.mkdirs(packageDir);
				destFile = packageDir.resolve(fileName);
				Files.copy(srcFile, destFile);
			} else {
				destFile = srcJavaDir.resolve(fileName);
				Files.createDirectories(destFile.getParent());
				Files.copy(srcFile, destFile);
			}
			return destFile;
		}

		abstract String getType();

		abstract void renderBuildFile(BuildContext ctx, Path projectDir) throws IOException;

		abstract void installWrapperFiles(BuildContext ctx, Path projectDir) throws IOException;

		String getJavaVersion(Project prj, boolean minorVersionFor8) {
			if (prj.getJavaVersion() == null) {
				return null;
			}
			int javaVersion = JavaUtil.minRequestedVersion(prj.getJavaVersion());
			if (!minorVersionFor8) {
				return Integer.toString(javaVersion);
			}
			return javaVersion >= 9 ? Integer.toString(javaVersion) : "1." + javaVersion;
		}

		void copyWrapperFile(String srcPath, String dstPath, boolean execFlag) throws IOException {
			File dstFile = new File(dstPath);
			File dstDir = new File(dstFile.getParent());

			dstDir.mkdirs();
			InputStream ifs = this.getClass().getResourceAsStream(srcPath);
			Files.copy(ifs, Paths.get(dstPath), StandardCopyOption.REPLACE_EXISTING);

			if (Util.isWindows())
				return;

			if (execFlag) {
				Util.setExecutable(dstFile.toPath());
			}
		}
	}

	@CommandDefinition(name = "gradle", description = "Exports a Gradle project")
	public static class ExportGradleProject extends BaseExportProject {

		@Override
		String getType() {
			return "gradle";
		}

		@Override
		void renderBuildFile(BuildContext ctx, Path projectDir) throws IOException {
			Project prj = ctx.getProject();
			ResourceRef templateRef = ResourceRef.forResource("classpath:/export-build.qute.gradle");
			Path destination = projectDir.resolve("build.gradle");

			List<MavenRepo> repositories = new ArrayList<>(exportRepositories(prj));
			List<String> dependencies = exportDependencies(prj);
			List<String> depIds = dependencies.stream()
				.map(JitPackUtil::ensureGAV)
				.collect(Collectors.toList());
			if (!depIds.equals(dependencies)
					&& repositories.stream().noneMatch(r -> DependencyUtil.REPO_JITPACK.equals(r.getUrl()))) {
				MavenRepo jitpackRepo = DependencyUtil.toMavenRepo(DependencyUtil.ALIAS_JITPACK);
				prj.addRepository(jitpackRepo);
				repositories.add(jitpackRepo);
			}

			TemplateEngine engine = TemplateEngine.instance();
			Template template = engine.getTemplate(templateRef);
			if (template == null)
				throw new ExitException(ExitException.EXIT_INVALID_INPUT,
						"Could not locate template named: '" + templateRef + "'");
			Source.Type srcType = prj.getMainSource().getType();
			if (!supportedSourceTypes.contains(srcType)) {
				throw new ExitException(ExitException.EXIT_INVALID_INPUT, "Unsupported source type: " + srcType.name());
			}
			String kotlinVersion = srcType == Source.Type.kotlin
					? ((KotlinSource) prj.getMainSource()).getKotlinVersion()
					: "";
			String javaVersion = getJavaVersion(prj, false);
			String jvmArgs = gradleArgs(prj.getRuntimeOptions());
			String compilerArgs = gradleArgs(prj.getMainSourceSet().getCompileOptions());
			String result = template
				.data("group", group)
				.data("artifact", artifact)
				.data("version", version)
				.data("language", srcType.name())
				.data("javaVersion", javaVersion)
				.data("kotlinVersion", kotlinVersion)
				.data("description", prj.getDescription().orElse(""))
				.data("repositories", repositories.stream()
					.map(MavenRepo::getUrl)
					.filter(s -> !"".equals(s))
					.collect(Collectors.toList()))
				.data("gradledependencies", gradleify(depIds))
				.data("fullClassName", prj.getMainClass())
				.data("jvmArgs", jvmArgs)
				.data("enablePreview", prj.enablePreview() ? (javaVersion != null ? "true" : "") : "")
				.data("compilerArgs", compilerArgs)
				.render();
			Util.writeString(destination, result);
			Util.writeString(projectDir.resolve("settings.gradle"), "");
			Util.writeString(projectDir.resolve("gradle.properties"), "org.gradle.configuration-cache=true\n");
		}

		@Override
		void installWrapperFiles(BuildContext ctx, Path projectDir) throws IOException {
			copyWrapperFile("/dist/gradle/gradlew", projectDir.resolve("gradlew").toString(), true);
			copyWrapperFile("/dist/gradle/gradlew.bat", projectDir.resolve("gradlew.bat").toString(), false);
			copyWrapperFile("/dist/gradle/gradle/wrapper/gradle-wrapper.properties",
					projectDir.resolve("gradle/wrapper/gradle-wrapper.properties").toString(), false);
			copyWrapperFile("/dist/gradle/gradle/wrapper/gradle-wrapper-jar",
					projectDir.resolve("gradle/wrapper/gradle-wrapper.jar").toString(), false);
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

		private String gradleArgs(List<String> options) {
			StringBuilder args = new StringBuilder();
			for (String arg : options) {
				if (args.length() > 0) {
					args.append(", ");
				}
				args.append(String.format("'%s'", arg));
			}
			return args.toString();
		}

		@Override
		public String prose() {
			return "Generates a standalone Gradle project (sources plus build.gradle with your\n"
					+ "dependencies) from a script, for when you outgrow jbang. Source files only.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -g org.acme -a hello -v 1.0 hello.java");
		}
	}

	@CommandDefinition(name = "maven", description = "Exports a Maven project")
	public static class ExportMavenProject extends BaseExportProject {

		@Override
		String getType() {
			return "maven";
		}

		@Override
		void renderBuildFile(BuildContext ctx, Path projectDir) throws IOException {
			Project prj = ctx.getProject();
			ResourceRef templateRef = ResourceRef.forResource("classpath:/export-pom.qute.xml");
			Path destination = projectDir.resolve("pom.xml");

			List<MavenRepo> repositories = new ArrayList<>(exportRepositories(prj));
			List<String> dependencies = exportDependencies(prj);
			List<String> depIds = dependencies.stream()
				.map(JitPackUtil::ensureGAV)
				.collect(Collectors.toList());
			if (!depIds.equals(dependencies)
					&& repositories.stream().noneMatch(r -> DependencyUtil.REPO_JITPACK.equals(r.getUrl()))) {
				MavenRepo jitpackRepo = DependencyUtil.toMavenRepo(DependencyUtil.ALIAS_JITPACK);
				prj.addRepository(jitpackRepo);
				repositories.add(jitpackRepo);
			}

			List<String> boms = depIds.stream().filter(d -> d.endsWith("@pom")).collect(Collectors.toList());
			depIds = depIds.stream().filter(d -> !d.endsWith("@pom")).collect(Collectors.toList());

			TemplateEngine engine = TemplateEngine.instance();
			Template template = engine.getTemplate(templateRef);
			if (template == null)
				throw new ExitException(ExitException.EXIT_INVALID_INPUT,
						"Could not locate template named: '" + templateRef + "'");
			Source.Type srcType = prj.getMainSource().getType();
			if (!supportedSourceTypes.contains(srcType)) {
				throw new ExitException(ExitException.EXIT_INVALID_INPUT, "Unsupported source type: " + srcType.name());
			}
			String kotlinVersion = srcType == Source.Type.kotlin
					? ((KotlinSource) prj.getMainSource()).getKotlinVersion()
					: "";
			Map<String, String> properties = new HashMap<>();
			if (srcType == Source.Type.kotlin) {
				properties.put("kotlin.version", kotlinVersion);
			}
			String javaVersion = getJavaVersion(prj, false);
			String result = template
				.data("group", group)
				.data("artifact", artifact)
				.data("version", version)
				.data("language", srcType.name())
				.data("javaVersion", javaVersion)
				.data("kotlinVersion", kotlinVersion)
				.data("description", prj.getDescription().orElse(""))
				.data("properties", properties)
				.data("repositories", repositories.stream()
					.filter(r -> !r.getUrl().isEmpty())
					.collect(Collectors.toList()))
				.data("boms", boms.stream()
					.map(MavenCoordinate::fromString)
					.collect(Collectors.toList()))
				.data("dependencies", depIds.stream()
					.map(MavenCoordinate::fromString)
					.collect(Collectors.toList()))
				.data("fullClassName", prj.getMainClass())
				.data("compilerArgs", prj.getMainSourceSet().getCompileOptions())
				.render();
			Util.writeString(destination, result);
		}

		@Override
		void installWrapperFiles(BuildContext ctx, Path projectDir) throws IOException {
			copyWrapperFile("/dist/maven/mvnw", projectDir.resolve("mvnw").toString(), true);
			copyWrapperFile("/dist/maven/mvnw.cmd", projectDir.resolve("mvnw.cmd").toString(), false);
			copyWrapperFile("/dist/maven/.mvn/wrapper/maven-wrapper.properties",
					projectDir.resolve(".mvn/wrapper/maven-wrapper.properties").toString(), false);
		}

		@Override
		public String prose() {
			return "Generates a standalone Maven project (sources plus pom.xml with your\n"
					+ "dependencies) from a script, for when you outgrow jbang. Source files only.";
		}

		@Override
		public List<String> examples() {
			return Arrays.asList(
					"${COMMAND-FULL-NAME} hello.java",
					"${COMMAND-FULL-NAME} -g org.acme -a hello -v 1.0 hello.java");
		}
	}
}
