package dev.jbang.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Properties;

import org.junit.jupiter.api.Test;

class TestPropertiesValueResolver {
	private final Properties properties = new Properties();

	@Test
	void rejectsUnclosedPropertyAfterSuccessfulReplacement() {
		properties.setProperty("major", "2");
		assertThrows(IllegalStateException.class,
				() -> PropertiesValueResolver.replaceProperties("org.demo:lib:${major}${suffix", properties));
	}

	@Test
	void rejectsUnclosedDefaultForMissingProperty() {
		assertThrows(IllegalStateException.class,
				() -> PropertiesValueResolver.replaceProperties("v${missing:42", properties));
	}

	@Test
	void rejectsUnclosedDefaultForResolvedProperty() {
		properties.setProperty("major", "2");
		assertThrows(IllegalStateException.class,
				() -> PropertiesValueResolver.replaceProperties("v${major:42", properties));
	}

	@Test
	void acceptsClosedExpressionsAndTrailingDollar() {
		properties.setProperty("major", "2");
		assertEquals("2.42$", PropertiesValueResolver.replaceProperties("${major:1}.${minor:42}$", properties));
	}
}
