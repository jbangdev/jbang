package dev.jbang.cli.completion;

import java.util.ArrayList;
import java.util.List;

import org.aesh.command.completer.CompleterInvocation;
import org.aesh.command.completer.OptionCompleter;

import dev.jbang.devkitman.JdkProviders;

/**
 * Provides tab-completion for the {@code --jdk-providers} option.
 * <p>
 * Offers the statically-known provider names from
 * {@link JdkProviders#allNames()} plus the special {@code all} token. Because
 * the option is a comma-separated list, only the segment after the last comma
 * is completed, keeping any already-typed prefix intact.
 */
public class JdkProviderCompleter implements OptionCompleter<CompleterInvocation> {

	@Override
	public void complete(CompleterInvocation inv) {
		String partial = inv.getGivenCompleteValue();
		if (partial == null) {
			partial = "";
		}

		// For comma-separated lists, keep everything up to and including the
		// last comma and only complete the trailing segment.
		int lastComma = partial.lastIndexOf(',');
		String prefix = lastComma >= 0 ? partial.substring(0, lastComma + 1) : "";
		String segment = partial.substring(lastComma + 1);

		List<String> names = new ArrayList<>(JdkProviders.instance().allNames());
		names.add("all");

		for (String name : names) {
			if (name.startsWith(segment)) {
				inv.addCompleterValue(prefix + name);
			}
		}
	}
}
