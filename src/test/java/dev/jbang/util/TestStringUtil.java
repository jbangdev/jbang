package dev.jbang.util;

import static dev.jbang.util.StringUtil.containsIgnoreCase;
import static dev.jbang.util.StringUtil.endsWithIgnoreCase;
import static dev.jbang.util.StringUtil.normalizeKey;
import static dev.jbang.util.StringUtil.startsWithIgnoreCase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TestStringUtil {
	@Test
	void normalizeKeyPreservesWhitespaceAndPunctuation() {
		assertEquals(" repo-id ", normalizeKey(" REPO-ID "));
	}

	@Test
	void prefixAndSuffixMatchOnlyAtTheirRespectiveEnds() {
		assertTrue(startsWithIgnoreCase("Init.java", "inIT"));
		assertFalse(startsWithIgnoreCase("Init.java", "java"));
		assertTrue(endsWithIgnoreCase("Init.JAVA", ".java"));
		assertFalse(endsWithIgnoreCase("Init.JAVA", "init"));
	}

	@Test
	void containsChecksEveryPositionIncludingTheLast() {
		assertTrue(containsIgnoreCase("# JBang setup", "jbang"));
		assertTrue(containsIgnoreCase("İJBANG", "jbang"));
		assertTrue(containsIgnoreCase("INIT", "init"));
		assertFalse(containsIgnoreCase("j-bang", "jbang"));
	}

	@Test
	void emptyAndLongerSearchesFollowStringSemantics() {
		assertTrue(startsWithIgnoreCase("", ""));
		assertTrue(endsWithIgnoreCase("abc", ""));
		assertTrue(containsIgnoreCase("", ""));
		assertFalse(startsWithIgnoreCase("a", "ab"));
		assertFalse(endsWithIgnoreCase("a", "ba"));
		assertFalse(containsIgnoreCase("a", "aa"));
	}
}
