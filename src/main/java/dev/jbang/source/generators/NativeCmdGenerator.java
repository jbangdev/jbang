package dev.jbang.source.generators;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.jbang.source.BuildContext;
import dev.jbang.source.CmdGenerator;
import dev.jbang.util.Util;

public class NativeCmdGenerator extends BaseCmdGenerator<NativeCmdGenerator> {
	private final CmdGenerator fallback;

	public NativeCmdGenerator(BuildContext ctx, CmdGenerator fallback) {
		super(ctx);
		this.fallback = fallback;
	}

	@Override
	public String generate() throws IOException {
		List<String> fullArgs = new ArrayList<>();

		if (ctx.getProject().enablePreview()) {
			fullArgs.add("--enable-preview");
		}

		Path image = ctx.getNativeImageFile();
		if (Files.exists(image)) {
			fullArgs.add(image.toString());
		} else {
			Util.warnMsg("native built image not found - running in java mode.");
			return fallback.generate();
		}

		warnIgnoredNativeOptions();

		fullArgs.addAll(arguments);

		return generateCommandLineString(fullArgs);
	}

	private void warnIgnoredNativeOptions() {
		Map<String, String> properties = ctx.getProject().getProperties();
		if (!properties.isEmpty()) {
			String ignoredProps = properties.keySet()
				.stream()
				.map(k -> "-D" + k)
				.collect(Collectors.joining(" "));
			Util.warnMsg("Properties are not passed when running in native mode; ignoring: " + ignoredProps);
		}

		List<String> ignoredRuntimeOptions = new ArrayList<>(ctx.getProject().getRuntimeOptions());
		ignoredRuntimeOptions.addAll(runtimeOptions);
		if (!ignoredRuntimeOptions.isEmpty()) {
			String sanitizedOptions = ignoredRuntimeOptions.stream()
				.map(NativeCmdGenerator::redactOption)
				.collect(Collectors.joining(" "));
			Util.warnMsg("Runtime options are not passed when running in native mode; ignoring: "
					+ sanitizedOptions);
		}

		if (debugString != null) {
			Util.warnMsg("debug not possible when running in native mode.");
		}
		if (flightRecorderString != null) {
			Util.warnMsg("Java Flight Recording not possible when running in native mode.");
		}
	}

	/**
	 * Returns only the flag of a runtime option, without its value, so that a
	 * warning does not print paths or secrets. The value starts at the first '=' or
	 * ':'. For -XX: options the ':' is part of the flag.
	 */
	public static String redactOption(String option) {
		if (!option.startsWith("-")) {
			return "<arg>";
		}
		int start = option.startsWith("-XX:") ? "-XX:".length() : 0;
		for (int i = start; i < option.length(); i++) {
			char c = option.charAt(i);
			if (c == '=' || c == ':') {
				return option.substring(0, i);
			}
		}
		return option;
	}

	@Override
	protected List<String> generateCommandLineList() throws IOException {
		return null;
	}
}
