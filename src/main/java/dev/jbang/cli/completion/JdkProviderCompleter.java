package dev.jbang.cli.completion;

import java.lang.reflect.Field;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.aesh.command.Command;
import org.aesh.command.completer.CompleterInvocation;
import org.aesh.command.completer.OptionCompleter;

import dev.jbang.cli.JdkProvidersMixin;
import dev.jbang.devkitman.JdkDiscovery;
import dev.jbang.devkitman.JdkProvider;
import dev.jbang.devkitman.JdkProviders;

/**
 * Provides tab-completion for the {@code --jdk-providers} option.
 * <p>
 * Offers the statically-known provider names from
 * {@link JdkProviders#allNames()} plus the special {@code all} token, each with
 * a short description sourced from {@link JdkProvider#description()} so the
 * text never drifts. Descriptions are shown by shells that support them (zsh,
 * fish); the generated bash script discards them. Because the option is a
 * comma-separated list, only the segment after the last comma is completed,
 * keeping any already-typed prefix intact. Values already present earlier in
 * the list are not offered again (aesh populates the command's field with every
 * typed segment during completion).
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

		// Values already committed earlier in the comma-separated list; the
		// segment currently being typed is not "used" yet.
		Set<String> used = enteredProviders(inv.getCommand());
		used.remove(segment);

		List<String> matches = new ArrayList<>();
		List<String> described = new ArrayList<>();
		for (Map.Entry<String, String> e : providers().entrySet()) {
			if (e.getKey().startsWith(segment) && !used.contains(e.getKey())) {
				String candidate = prefix + e.getKey();
				matches.add(candidate);
				described.add(e.getValue().isEmpty() ? candidate : candidate + "\t" + e.getValue());
			}
		}

		// With a single candidate aesh escapes the whole string for direct
		// insertion, which mangles the tab-separated description. Emit the bare
		// value so the inserted text is clean.
		if (matches.size() == 1) {
			inv.addCompleterValue(matches.get(0));
		} else {
			inv.addAllCompleterValues(described);
		}
	}

	/**
	 * Ordered map of provider name to description, including the {@code all} token.
	 */
	private static Map<String, String> providers() {
		Map<String, String> byName = new LinkedHashMap<>();
		Map<String, String> descByName = new LinkedHashMap<>();
		try {
			JdkDiscovery.Config cfg = new JdkDiscovery.Config(Paths.get(""));
			for (JdkProvider p : JdkProviders.instance().all(cfg)) {
				descByName.put(p.name(), p.description());
			}
		} catch (Exception e) {
			// best-effort — fall back to names without descriptions
		}
		for (String name : JdkProviders.instance().allNames()) {
			byName.put(name, descByName.getOrDefault(name, ""));
		}
		byName.put("all", "Use all available providers");
		return byName;
	}

	/**
	 * Returns the provider values already typed into the {@code --jdk-providers}
	 * list of the command being completed. During completion aesh populates the
	 * {@link JdkProvidersMixin} field (including the segment currently being
	 * typed), so we read it reflectively from whichever command owns the mixin.
	 */
	private static Set<String> enteredProviders(Command command) {
		Set<String> entered = new HashSet<>();
		if (command == null) {
			return entered;
		}
		for (Class<?> c = command.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (!JdkProvidersMixin.class.isAssignableFrom(f.getType())) {
					continue;
				}
				try {
					f.setAccessible(true);
					Object mixin = f.get(command);
					if (mixin instanceof JdkProvidersMixin) {
						List<String> list = ((JdkProvidersMixin) mixin).getJdkProviders();
						if (list != null) {
							entered.addAll(list);
						}
					}
				} catch (Exception ignore) {
					// best-effort — no dedup if the field can't be read
				}
			}
		}
		return entered;
	}
}
