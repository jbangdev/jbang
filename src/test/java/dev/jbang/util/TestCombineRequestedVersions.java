package dev.jbang.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class TestCombineRequestedVersions {

	@ParameterizedTest
	@CsvSource({
			// open + open: the higher minimum
			"17+, 21+, 21+",
			"21+, 17+, 21+",
			// open + exact: the exact one, if it satisfies the minimum
			"17+, 21, 21",
			"21, 17+, 21",
			"17, 17+, 17",
			"17+, 17, 17",
			// exact + exact: only if equal
			"17, 17, 17",
			// null means no requirement yet
			", 17+, 17+",
			"17, , 17"
	})
	void testCombines(String current, String next, String expected) {
		assertEquals(expected, JavaUtil.combineRequestedVersions(current, next));
	}

	@ParameterizedTest
	@CsvSource({
			"17, 21",
			"21, 17",
			"21, 25+",
			"25+, 21",
			"17, 21+"
	})
	void testConflicts(String current, String next) {
		assertNull(JavaUtil.combineRequestedVersions(current, next));
	}
}
