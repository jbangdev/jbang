package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import dev.jbang.ai.AIProviderFactory;
import dev.jbang.dependencies.DependencyUtil;
import dev.jbang.util.NetUtil;

@Isolated
class TestLocaleIndependence {
	private final Locale original = Locale.getDefault();
	private final Locale originalFormat = Locale.getDefault(Locale.Category.FORMAT);
	private final Locale originalDisplay = Locale.getDefault(Locale.Category.DISPLAY);

	@BeforeEach
	void useTurkishLocale() {
		Locale.setDefault(Locale.forLanguageTag("tr-TR"));
	}

	@AfterEach
	void restoreLocale() {
		Locale.setDefault(original);
		Locale.setDefault(Locale.Category.FORMAT, originalFormat);
		Locale.setDefault(Locale.Category.DISPLAY, originalDisplay);
	}

	@Test
	void repositoryAlias() {
		assertEquals(DependencyUtil.REPO_JITPACK, DependencyUtil.toRepoUrl("JITPACK"));
	}

	@Test
	void providerName() {
		assertNotNull(new AIProviderFactory("OPENAI", "", "", "").createProvider());
	}

	@Test
	void jdkTags() {
		Jdk.JdkOut jdk = new Jdk.JdkOut("21", "21", "default", null, null, false, Set.of("GA", "JDK", "INSTALLED"));
		assertEquals(Set.of("installed"), jdk.tags);
	}

	@Test
	void dispositionFilename() {
		// Lowercasing the entire header with Locale.ROOT would expand İ and shift the
		// filename offsets.
		String prefix = "attachment; x=\"İ\"; ";
		assertEquals("Test.java", NetUtil.getDispositionFilename(prefix + "FILENAME=\"Test.java\""));
		assertEquals("Test.java", NetUtil.getDispositionFilename(prefix + "FILENAME*=UTF-8''Test%2Ejava"));
	}
}
