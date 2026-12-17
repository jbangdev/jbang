package dev.jbang.source.generators;

import java.io.IOException;
import java.util.*;

import dev.jbang.source.*;
import dev.jbang.util.CommandBuffer;
import dev.jbang.util.Util;

public abstract class BaseCmdGenerator<T extends CmdGenerator> implements CmdGenerator {
	protected final BuildContext ctx;

	protected List<String> arguments = Collections.emptyList();
	protected List<String> runtimeOptions = Collections.emptyList();
	protected Map<String, String> debugString;
	protected String flightRecorderString;

	protected Util.Shell shell = Util.getShell();

	@SuppressWarnings("unchecked")
	public T arguments(List<String> arguments) {
		this.arguments = arguments != null ? arguments : Collections.emptyList();
		return (T) this;
	}

	@SuppressWarnings("unchecked")
	public T runtimeOptions(List<String> runtimeOptions) {
		this.runtimeOptions = runtimeOptions != null ? runtimeOptions : Collections.emptyList();
		return (T) this;
	}

	@SuppressWarnings("unchecked")
	public T shell(Util.Shell shell) {
		this.shell = shell;
		return (T) this;
	}

	@SuppressWarnings("unchecked")
	public T debugString(Map<String, String> debugString) {
		this.debugString = debugString != null && !debugString.isEmpty() ? debugString : null;
		return (T) this;
	}

	@SuppressWarnings("unchecked")
	public T flightRecorderString(String flightRecorderString) {
		this.flightRecorderString = flightRecorderString != null && !flightRecorderString.isEmpty()
				? flightRecorderString
				: null;
		return (T) this;
	}

	public BaseCmdGenerator(BuildContext ctx) {
		this.ctx = ctx;
	}

	@Override
	public String generate() throws IOException {
		List<String> fullArgs = generateCommandLineList();
		return generateCommandLineString(fullArgs);
	}

	protected List<String> resolvedRuntimeOptions() {
		List<String> options = new ArrayList<>(ctx.getProject().getRuntimeOptions());
		options.addAll(runtimeOptions);
		options.replaceAll(option -> {
			// A bare %URL can start the agent options after the jar path.
			if (option.startsWith("-javaagent:")) {
				int start = option.indexOf('=') + 1;
				if (start > 0 && option.startsWith("%", start)) {
					return option.substring(0, start) + Util.substituteRemote(option.substring(start));
				}
			}
			return Util.substituteRemote(option);
		});
		return options;
	}

	protected abstract List<String> generateCommandLineList() throws IOException;

	protected String generateCommandLineString(List<String> fullArgs) throws IOException {
		CommandBuffer cb = CommandBuffer.of(fullArgs);
		return cb.shell(shell).runByStartupScript().asCommandLine();
	}
}
