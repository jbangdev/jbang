package dev.jbang.spi;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TestIntegrationManager {

	@Test
	void runsEmbeddedWhenNoJavaVersionRequested() {
		assertTrue(IntegrationManager.runEmbedded(null, 17, false, false));
	}

	@Test
	void runsEmbeddedWhenJavaVersionSatisfied() {
		assertTrue(IntegrationManager.runEmbedded("11+", 17, false, false));
	}

	@Test
	void runsExternalWhenJavaVersionNotSatisfied() {
		assertFalse(IntegrationManager.runEmbedded("21+", 17, false, false));
	}

	@Test
	void runsExternalInNativeImageWithoutJavaVersion() {
		assertFalse(IntegrationManager.runEmbedded(null, 17, true, false));
	}

	@Test
	void runsExternalInNativeImageWithSatisfiedJavaVersion() {
		assertFalse(IntegrationManager.runEmbedded("11+", 17, true, false));
	}

	@Test
	void runsExternalWhenForced() {
		assertFalse(IntegrationManager.runEmbedded(null, 17, false, true));
	}
}
