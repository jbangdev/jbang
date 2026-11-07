package dev.jbang.cli.completion;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

import java.util.List;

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
		List<String> candidates = complete("");

		for (String name : JdkProviders.instance().allNames()) {
			assertThat(candidates, hasItem(name));
		}
		assertThat(candidates, hasItem("all"));
	}

	@Test
	void testPrefixFilters() {
		List<String> candidates = complete("ja");

		assertThat(candidates, hasItem("javahome"));
		assertThat(candidates, not(hasItem("sdkman")));
		assertThat(candidates, not(hasItem("all")));
	}

	@Test
	void testAllIsOffered() {
		assertThat(complete("al"), hasItem("all"));
	}

	@Test
	void testCommaSeparatedMidValueCompletion() {
		// The segment after the last comma is completed, prefix kept intact.
		List<String> candidates = complete("jbang,ja");

		assertThat(candidates, hasItem("jbang,javahome"));
		assertThat(candidates, not(hasItem("javahome")));
		assertThat(candidates, not(hasItem("jbang,sdkman")));
	}

	@Test
	void testCommaSeparatedTrailingCommaReturnsAll() {
		List<String> candidates = complete("jbang,");

		assertThat(candidates, hasItem("jbang,all"));
		assertThat(candidates, hasItem("jbang,sdkman"));
	}

	@Test
	void testNullPrefixTreatedAsEmpty() {
		StubCompleterInvocation inv = new StubCompleterInvocation(null);
		completer.complete(inv);
		assertThat(inv.getValues(), hasItem("all"));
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

	private List<String> complete(String partial) {
		StubCompleterInvocation inv = new StubCompleterInvocation(partial);
		completer.complete(inv);
		return inv.getValues();
	}
}
