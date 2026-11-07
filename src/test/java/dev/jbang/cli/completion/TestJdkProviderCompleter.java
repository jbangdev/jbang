package dev.jbang.cli.completion;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

import java.util.List;
import java.util.stream.Collectors;

import org.aesh.command.option.OptionList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.jbang.devkitman.JdkProviders;

public class TestJdkProviderCompleter {

	private JdkProviderCompleter completer;

	@BeforeEach
	void setUp() {
		completer = new JdkProviderCompleter();
	}

	@Test
	void testEmptyPrefixReturnsAllProvidersAndAll() {
		List<String> values = valuesOnly(complete(""));

		for (String name : JdkProviders.instance().allNames()) {
			assertThat(values, hasItem(name));
		}
		assertThat(values, hasItem("all"));
	}

	@Test
	void testPrefixFilters() {
		List<String> values = valuesOnly(complete("ja"));

		assertThat(values, hasItem("javahome"));
		assertThat(values, not(hasItem("sdkman")));
		assertThat(values, not(hasItem("all")));
	}

	@Test
	void testAllIsOffered() {
		assertThat(valuesOnly(complete("al")), hasItem("all"));
	}

	@Test
	void testCandidatesCarryDescriptions() {
		// zsh/fish render the tab-separated description; names come from
		// devkitman so the text never drifts. Use a multi-match prefix because a
		// single candidate has its description stripped (aesh escaping).
		List<String> candidates = complete("");

		assertThat(candidates, hasItem(startsWith("javahome\t")));
	}

	@Test
	void testCommaSeparatedMidValueCompletion() {
		// The segment after the last comma is completed, prefix kept intact.
		List<String> values = valuesOnly(complete("jbang,ja"));

		assertThat(values, hasItem("jbang,javahome"));
		assertThat(values, not(hasItem("javahome")));
		assertThat(values, not(hasItem("jbang,sdkman")));
	}

	@Test
	void testCommaSeparatedTrailingCommaReturnsAll() {
		List<String> values = valuesOnly(complete("jbang,"));

		assertThat(values, hasItem("jbang,all"));
		assertThat(values, hasItem("jbang,sdkman"));
	}

	@Test
	void testNullPrefixTreatedAsEmpty() {
		StubCompleterInvocation inv = new StubCompleterInvocation(null);
		completer.complete(inv);
		assertThat(valuesOnly(inv.getValues()), hasItem("all"));
	}

	@Test
	void testHelpDescriptionCoversAllProviders() throws NoSuchFieldException {
		// Drift guard: the static description must mention every provider name
		// plus the special "all" token (annotation strings can't call allNames()).
		String description = JdkProvidersMixin.class
			.getDeclaredField("jdkProviders")
			.getAnnotation(OptionList.class)
			.description();
		for (String name : JdkProviders.instance().allNames()) {
			assertThat(description, containsString(name));
		}
		assertThat(description, containsString("all"));
	}

	private static List<String> valuesOnly(List<String> candidates) {
		return candidates.stream()
			.map(c -> {
				int t = c.indexOf('\t');
				return t >= 0 ? c.substring(0, t) : c;
			})
			.collect(Collectors.toList());
	}

	private List<String> complete(String partial) {
		StubCompleterInvocation inv = new StubCompleterInvocation(partial);
		completer.complete(inv);
		return inv.getValues();
	}
}
