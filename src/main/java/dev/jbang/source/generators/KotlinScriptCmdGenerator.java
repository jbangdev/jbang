package dev.jbang.source.generators;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.jbang.net.KotlinManager;
import dev.jbang.source.BuildContext;
import dev.jbang.source.Project;
import dev.jbang.source.sources.KotlinSource;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.Util;

/**
 * Runs a Kotlin script (.kts) with Kotlin's script runner, on the project's JDK
 * and with the project's dependencies on the classpath.
 */
public class KotlinScriptCmdGenerator extends BaseCmdGenerator<KotlinScriptCmdGenerator> {
	private List<String> runtimeOptions = Collections.emptyList();

	public KotlinScriptCmdGenerator runtimeOptions(List<String> runtimeOptions) {
		this.runtimeOptions = runtimeOptions != null ? runtimeOptions : Collections.emptyList();
		return this;
	}

	public KotlinScriptCmdGenerator(BuildContext ctx) {
		super(ctx);
	}

	@Override
	protected List<String> generateCommandLineList() throws IOException {
		Project project = ctx.getProject();
		List<String> fullArgs = new ArrayList<>();

		fullArgs.add(resolveRunner(((KotlinSource) project.getMainSource()).getKotlinVersion()));

		String classpath = ctx.resolveClassPath().getClassPath();
		if (!Util.isBlankString(classpath)) {
			fullArgs.add("-classpath");
			fullArgs.add(classpath);
		}
		project.getProperties().forEach((key, value) -> fullArgs.add("-D" + key + "=" + value));
		project.getRuntimeOptions().forEach(option -> fullArgs.add("-J" + option));
		runtimeOptions.forEach(option -> fullArgs.add("-J" + option));

		if (debugString != null) {
			Util.warnMsg("debug not possible when running a Kotlin script.");
		}
		if (flightRecorderString != null) {
			Util.warnMsg("Java Flight Recording not possible when running a Kotlin script.");
		}

		// everything after the script is passed to it as is, also when it starts with
		// a dash
		fullArgs.add(project.getResourceRef().getFile().toString());
		fullArgs.addAll(arguments);
		return fullArgs;
	}

	// Kotlin 2.4 introduced 'kotlinr' and 2.5 deprecates 'kotlin' in its favour
	protected String resolveRunner(String kotlinVersion) {
		Path bin = KotlinManager.getKotlin(kotlinVersion).toAbsolutePath().resolve("bin");
		String runner = Files.exists(bin.resolve("kotlinr")) ? "kotlinr" : "kotlin";
		return KotlinManager.resolveInKotlinHome(runner, kotlinVersion);
	}

	@Override
	protected String generateCommandLineString(List<String> fullArgs) throws IOException {
		// the runner is a launcher script that takes its Java from the environment
		return JavaUtil.withJdkEnvironment(ctx.getProject().projectJdk().home(),
				super.generateCommandLineString(fullArgs), shell);
	}
}
