package dev.jbang.cli;

import static dev.jbang.util.Util.entry;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

import javax.lang.model.SourceVersion;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Argument;
import org.aesh.command.option.Arguments;
import org.aesh.command.option.Mixin;
import org.aesh.command.option.Option;
import org.aesh.command.option.OptionGroup;
import org.aesh.command.option.OptionList;

import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.ai.AIProvider;
import dev.jbang.ai.AIProviderFactory;
import dev.jbang.catalog.TemplateProperty;
import dev.jbang.devkitman.Jdk;
import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.ResourceResolver;
import dev.jbang.source.RefTarget;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.TemplateEngine;
import dev.jbang.util.Util;

import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;

@CommandDefinition(name = "init", description = "Initialize a script.", helpGroup = "Editing")
public class Init extends BaseCommand {

	@Option(shortName = 'j', name = "java", validator = JavaVersionValidator.class, description = "JDK version to use for running the script.")
	String javaVersion;

	@Mixin
	AIOptions aiOptions;

	@Option(shortName = 't', name = "template", description = "Init script with a java class useful for scripting")
	public String initTemplate;

	@Option(name = "force", hasValue = false, description = "Force overwrite of existing files")
	public boolean force;

	@Option(name = "edit", hasValue = false, description = "Open editor on the generated file(s)")
	public boolean edit;

	@OptionGroup(shortName = 'D', description = "set a system property")
	public Map<String, String> properties;

	@OptionList(name = "deps", valueSeparator = ',', description = "Add additional dependencies (Use commas to separate them).")
	List<String> dependencies;

	@Argument(paramLabel = "scriptOrFile", index = "0", arity = "1", description = "A file or URL to a Java code file", required = true)
	String scriptOrFile;

	@Arguments(paramLabel = "params", index = "1..*", arity = "0..*", description = "Parameters to pass on to the generation")
	List<String> params;

	@Override
	protected void validateArguments() {
		requireScriptArgument(scriptOrFile);
	}

	List<String> params() {
		if (params != null && !params.isEmpty()) {
			return params;
		}
		return Collections.emptyList();
	}

	@Override
	public Integer doCall() throws IOException {
		if (initTemplate == null) {
			String extensionTemplate = "hello." + Util.extension(scriptOrFile);
			initTemplate = dev.jbang.catalog.Template.get(extensionTemplate) != null ? extensionTemplate : "hello";
		}

		Map<String, Object> propsMap = new HashMap<>();
		if (properties != null) {
			propsMap.putAll(properties);
		}

		dev.jbang.catalog.Template tpl = dev.jbang.catalog.Template.get(initTemplate);
		if (tpl == null) {
			throw new ExitException(ExitException.EXIT_INVALID_INPUT,
					"Could not find init template named: " + initTemplate
							+ ". Try run with --fresh to get latest catalog updates.");
		}

		boolean absolute = new File(scriptOrFile).isAbsolute();
		Path outFile = Util.getCwd().resolve(scriptOrFile);
		Path outDir = outFile.getParent();
		String outName = outFile.getFileName().toString();

		String baseName = Util.getBaseName(Paths.get(scriptOrFile).getFileName().toString());
		String extension = Util.extension(scriptOrFile);

		propsMap.put("scriptref", scriptOrFile);
		propsMap.put("baseName", baseName);
		propsMap.put("dependencies", dependencies);

		int reqVersion;
		if (javaVersion != null) {
			reqVersion = JavaUtil.minRequestedVersion(javaVersion);
		} else {
			// Use the default JDK without installing one just to render a template.
			Jdk jdk = JavaUtil.defaultJdkManager().getInstalledJdk(null);
			reqVersion = jdk != null ? jdk.majorVersion() : Settings.getDefaultJavaVersion();
		}

		propsMap.put("requestedJavaVersion", javaVersion);
		propsMap.put("javaVersion", reqVersion);
		propsMap.put("compactSourceFiles", reqVersion >= 25);

		validateOutputExtension(tpl.fileRefs(), outName);

		List<RefTarget> refTargets = tpl.fileRefs()
			.entrySet()
			.stream()
			.map(e -> entry(
					resolveBaseName(e.getKey(), e.getValue(), outName),
					tpl.resolve(e.getValue())))
			.map(e -> RefTarget.create(
					e.getValue(),
					e.getKey(),
					ResourceResolver.combined(tpl.catalog.catalogRef, ResourceResolver.forResources())))
			.collect(Collectors.toList());

		if (!force) {
			for (RefTarget refTarget : refTargets) {
				Path target = refTarget.to(outDir);
				if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
					warn("File " + target + " already exists. Will not initialize.");
					return ExitException.EXIT_GENERIC_ERROR;
				}
			}
		}

		for (RefTarget refTarget : refTargets) {
			Path target = refTarget.to(outDir);
			Path notADir = findNonDirectoryAncestor(target.getParent());
			if (notADir != null) {
				warn("Cannot create " + target + " because " + notADir + " is not a directory. Will not initialize.");
				return ExitException.EXIT_GENERIC_ERROR;
			}
		}

		if (!params().isEmpty()) {
			AIProvider provider = new AIProviderFactory(aiOptions.provider, aiOptions.apiKey,
					aiOptions.endpoint, aiOptions.model)
				.createProvider();
			if (provider != null) {
				try {
					Util.infoMsg("JBang AI activated, using " + provider.getName() + ":" + provider.getModel()
							+ " for init. Have a bit of patience - Ctrl+C to abort.");
					String response = provider.generateCode(baseName, extension, String.join(" ", params()),
							"" + reqVersion);
					response = response.replaceAll("(?m)^```.*(?:\r?\n|$)", "");
					propsMap.put("magiccontent", response);
				} catch (IllegalStateException | IOException e) {
					Util.errorMsg(
							"Failed to generate code with " + provider.getName(), e);
					return ExitException.EXIT_INTERNAL_ERROR;
				}
			} else {
				Util.warnMsg(
						"JBang AI activated, but no AI provider or API key found. Will use normal jbang init.");
			}
		}

		applyTemplateProperties(tpl, propsMap);

		writeFiles(refTargets, outDir, propsMap);

		String renderedScriptOrFile = getRenderedScriptOrFile(tpl.fileRefs(), refTargets, outDir, absolute);
		if (edit) {
			info("File initialized. Opening editor for you. You can also now run it with 'jbang "
					+ renderedScriptOrFile);
			JBang.execute("edit", renderedScriptOrFile);
		} else {
			info("File initialized. You can now run it with 'jbang " + renderedScriptOrFile
					+ "' or edit it using 'jbang edit --open=[editor] "
					+ renderedScriptOrFile + "' where [editor] is your editor or IDE, e.g. '"
					+ Edit.knownEditors[new Random().nextInt(Edit.knownEditors.length)]
					+ "'. If your IDE supports JBang, you can edit the directory instead: 'jbang edit . "
					+ renderedScriptOrFile + "'. See https://jbang.dev/ide");
		}
		return ExitException.EXIT_OK;
	}

	private void applyTemplateProperties(dev.jbang.catalog.Template tpl, Map<String, Object> propsMap) {
		if (tpl.properties() != null) {
			for (Map.Entry<String, TemplateProperty> entry : tpl.properties().entrySet()) {
				if (entry.getValue().getDefaultValue() != null) {
					propsMap.putIfAbsent(entry.getKey(), entry.getValue().getDefaultValue());
				}
			}
		}
	}

	static void validateOutputExtension(Map<String, String> fileRefs, String outName) {
		String outExt = Util.extension(outName);
		if (outExt.isEmpty() || fileRefs.keySet()
			.stream()
			.anyMatch(target -> dev.jbang.cli.Template.TPL_FILENAME_PATTERN.matcher(target).find())) {
			return;
		}
		fileRefs.entrySet()
			.stream()
			.filter(entry -> dev.jbang.cli.Template.TPL_BASENAME_PATTERN.matcher(entry.getKey()).find())
			.findFirst()
			.ifPresent(entry -> {
				String targetExt = Util.extension(entry.getKey());
				if (targetExt.isEmpty()) {
					targetExt = entry.getValue().endsWith(".qute") ? Util.extension(Util.base(entry.getValue()))
							: Util.extension(entry.getValue());
				}
				if (!outExt.equals(targetExt)) {
					throw new ExitException(ExitException.EXIT_INVALID_INPUT,
							"Template expects " + targetExt + " extension, not " + outExt);
				}
			});
	}

	static Path resolveBaseName(String refTarget, String refSource, String outName) {
		String result = refTarget;
		if (dev.jbang.cli.Template.TPL_FILENAME_PATTERN.matcher(refTarget).find()) {
			String outExt = Util.extension(outName);
			String targetExt = Util.extension(refTarget);
			if (targetExt.isEmpty()) {
				targetExt = refSource.endsWith(".qute") ? Util.extension(Util.base(refSource))
						: Util.extension(refSource);
			}
			if (!outExt.isEmpty() && !outExt.equals(targetExt)) {
				throw new ExitException(ExitException.EXIT_INVALID_INPUT,
						"Template expects " + targetExt + " extension, not " + outExt);
			}
			result = dev.jbang.cli.Template.TPL_FILENAME_PATTERN.matcher(result).replaceAll(outName);
		}
		if (dev.jbang.cli.Template.TPL_BASENAME_PATTERN.matcher(refTarget).find()) {
			String baseName = Util.base(outName);
			result = dev.jbang.cli.Template.TPL_BASENAME_PATTERN.matcher(result).replaceAll(baseName);
		}
		return Paths.get(result);
	}

	/**
	 * Writes the template's files. If that fails, the files this call created are
	 * removed again. Ownership is recorded right before each file is written, not
	 * inferred afterwards, so a file that existed before (--force) or that appeared
	 * in the meantime (e.g. while waiting for the AI) is never removed. Without
	 * --force such a file is not overwritten either.
	 */
	void writeFiles(List<RefTarget> refTargets, Path outDir, Map<String, Object> propsMap) {
		List<Path> created = new ArrayList<>();
		boolean written = false;
		try {
			for (RefTarget refTarget : refTargets) {
				Path out = refTarget.to(outDir);
				if (!Files.exists(out, LinkOption.NOFOLLOW_LINKS)) {
					// recorded before writing, so a file that fails half-way is removed too
					created.add(out);
				} else if (!force) {
					throw new ExitException(ExitException.EXIT_GENERIC_ERROR,
							"File " + out + " already exists. Will not initialize.");
				}
				if (refTarget.getSource().getOriginalResource().endsWith(".qute")) {
					renderQuteTemplate(out, refTarget.getSource(), propsMap);
				} else {
					refTarget.copy(outDir);
				}
			}
			written = true;
		} catch (IOException e) {
			throw new ExitException(ExitException.EXIT_GENERIC_ERROR,
					"Could not initialize " + scriptOrFile + ": " + e, e);
		} finally {
			if (!written) {
				cleanupPartialInit(created);
			}
		}
	}

	/**
	 * Removes the given files a failed init created, as far as they exist. With
	 * --verbose everything is kept for inspection, which helps when debugging a
	 * template.
	 */
	static void cleanupPartialInit(List<Path> createdTargets) {
		List<Path> created = createdTargets.stream()
			.filter(p -> Files.exists(p, LinkOption.NOFOLLOW_LINKS))
			.collect(Collectors.toList());
		if (created.isEmpty()) {
			return;
		}
		String files = created.stream().map(p -> "  " + p).collect(Collectors.joining(System.lineSeparator()));
		if (Util.isVerbose()) {
			Util.warnMsg(
					"Keeping partially initialized files for inspection (--verbose):" + System.lineSeparator() + files);
			return;
		}
		Util.infoMsg("Removing partially initialized files:" + System.lineSeparator() + files);
		for (Path target : created) {
			Util.deletePath(target, true);
		}
	}

	/**
	 * Returns the nearest existing ancestor of {@code dir} (or {@code dir} itself)
	 * if it is not a directory, otherwise null.
	 */
	static Path findNonDirectoryAncestor(Path dir) {
		for (Path p = dir; p != null; p = p.getParent()) {
			// a dangling symlink exists but isn't a directory; a link to a directory is
			// fine
			if (Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
				return Files.isDirectory(p) ? null : p;
			}
		}
		return null;
	}

	void renderQuteTemplate(Path outFile, ResourceRef templateRef, Map<String, Object> propsMap)
			throws IOException {
		Template template = TemplateEngine.instance().getTemplate(templateRef);
		if (template == null) {
			throw new ExitException(ExitException.EXIT_INVALID_INPUT,
					"Could not find or load template '" + templateRef.getOriginalResource() + "'"
							+ templateRef.getUnresolvedReason().map(r -> ": " + r).orElse(""));
		}

		if (outFile.toString().endsWith(".java")) {
			String basename = Util.getBaseName(outFile.getFileName().toString());
			if (!SourceVersion.isIdentifier(basename)) {
				throw new ExitException(ExitException.EXIT_INVALID_INPUT,
						"'" + basename + "' is not a valid class name in java. Remove the special characters");
			}
		}

		// render first so a template error leaves no empty or truncated file
		TemplateInstance templateWithData = template.instance();
		propsMap.forEach(templateWithData::data);
		Util.verboseMsg("Rendering template: " + templateRef + " with properties: " + propsMap);
		String result = templateWithData.render();

		Files.createDirectories(outFile.getParent());
		try (BufferedWriter writer = Files.newBufferedWriter(outFile)) {
			writer.write(result);
		}
		outFile.toFile().setExecutable(true);
	}

	String getRenderedScriptOrFile(Map<String, String> fileRefs, List<RefTarget> refTargets, Path outDir,
			boolean absolute) {
		Optional<Map.Entry<String, String>> optionalFileRefEntry = fileRefs.entrySet()
			.stream()
			.filter(fileRef -> dev.jbang.cli.Template.TPL_BASENAME_PATTERN.matcher(
					fileRef.getKey())
				.find())
			.findFirst();
		if (optionalFileRefEntry.isPresent()) {
			Optional<RefTarget> optionalRefTarget = refTargets.stream()
				.filter(refTarget -> refTarget.getSource()
					.getOriginalResource()
					.endsWith(
							optionalFileRefEntry.get()
								.getValue()))
				.findFirst();
			if (optionalRefTarget.isPresent()) {
				Path path = optionalRefTarget.get().to(outDir);
				if (absolute) {
					return path.toString();
				} else {
					return Util.getCwd().relativize(path).toString();
				}
			}
		}
		return scriptOrFile;
	}

	@Override
	public String prose() {
		return "Creates a new script from a template, ready to run with `jbang <file>`. The\n"
				+ "template is picked from the file extension unless you choose one with\n"
				+ "--template; `${ROOT-COMMAND-NAME} template list` shows what is available. Give a prompt after\n"
				+ "the file name to have an AI model write the code instead; this needs an AI\n"
				+ "provider and API key (via the --ai-* options or JBANG_AI_* env vars), otherwise\n"
				+ "the normal template is used.";
	}

	@Override
	public List<String> examples() {
		return Arrays.asList(
				"${COMMAND-FULL-NAME} hello.java",
				"${COMMAND-FULL-NAME} --template=cli mytool.java",
				"${COMMAND-FULL-NAME} hello.kt",
				"${COMMAND-FULL-NAME} weather.java \"a CLI that prints the weather for a city\"");
	}
}
