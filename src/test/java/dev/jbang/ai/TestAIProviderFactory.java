package dev.jbang.ai;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import org.junit.jupiter.api.Test;

public class TestAIProviderFactory {

	@Test
	void testBlankOptionsFallBackToProviderDefaults() {
		// AIOptions defaults to empty strings when JBANG_AI_* env vars are unset
		AIProvider provider = new AIProviderFactory("openai", "", "", "").createProvider();

		assertThat(provider.getName(), equalTo("openai"));
		assertThat(provider.getModel(), equalTo("gpt-5.1"));
	}
}
