package dev.jbang.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TestStringUtil {
	@Test
	void normalizeKeyPreservesWhitespaceAndPunctuation() {
		assertEquals(" repo-id ", StringUtil.normalizeKey(" REPO-ID "));
	}

	@Test
	void prefixAndSuffixMatchOnlyAtTheirRespectiveEnds() {
		assertTrue(StringUtil.startsWithIgnoreCase("Init.java", "inIT"));
		assertFalse(StringUtil.startsWithIgnoreCase("Init.java", "java"));
		assertTrue(StringUtil.endsWithIgnoreCase("Init.JAVA", ".java"));
		assertFalse(StringUtil.endsWithIgnoreCase("Init.JAVA", "init"));
	}

	@Test
	void containsChecksEveryPositionIncludingTheLast() {
		assertTrue(StringUtil.containsIgnoreCase("# JBang setup", "jbang"));
		assertTrue(StringUtil.containsIgnoreCase("İJBANG", "jbang"));
		assertTrue(StringUtil.containsIgnoreCase("INIT", "init"));
		assertFalse(StringUtil.containsIgnoreCase("j-bang", "jbang"));
	}

	@Test
	void emptyAndLongerSearchesFollowStringSemantics() {
		assertTrue(StringUtil.startsWithIgnoreCase("", ""));
		assertTrue(StringUtil.endsWithIgnoreCase("abc", ""));
		assertTrue(StringUtil.containsIgnoreCase("", ""));
		assertFalse(StringUtil.startsWithIgnoreCase("a", "ab"));
		assertFalse(StringUtil.endsWithIgnoreCase("a", "ba"));
		assertFalse(StringUtil.containsIgnoreCase("a", "aa"));
	}
}
