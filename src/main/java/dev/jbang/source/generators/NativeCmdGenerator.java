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
			String ignoredProps = properties.entrySet()
				.stream()
				.map(e -> "-D" + e.getKey() + "=" + e.getValue())
				.collect(Collectors.joining(" "));
			Util.warnMsg("Properties are not passed when running in native mode; ignoring: " + ignoredProps);
		}

		List<String> ignoredRuntimeOptions = new ArrayList<>(ctx.getProject().getRuntimeOptions());
		ignoredRuntimeOptions.addAll(runtimeOptions);
		if (!ignoredRuntimeOptions.isEmpty()) {
			Util.warnMsg("Runtime options are not passed when running in native mode; ignoring: "
					+ String.join(" ", ignoredRuntimeOptions));
		}

		if (debugString != null) {
			Util.warnMsg("debug not possible when running in native mode.");
		}
		if (flightRecorderString != null) {
			Util.warnMsg("Java Flight Recording not possible when running in native mode.");
		}
	}

	@Override
	protected List<String> generateCommandLineList() throws IOException {
		return null;
	}
}
