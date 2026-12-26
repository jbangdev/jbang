package dev.jbang.util;

import java.util.Locale;

/**
 * Locale-independent string operations. Comparisons use the same case rules as
 * {@link String#equalsIgnoreCase(String)}, not ASCII-only protocol matching.
 */
public final class StringUtil {
	private StringUtil() {
	}

	/**
	 * Normalize identifiers for storage and lookup, not for display or indexing
	 * into the original string.
	 */
	public static String normalizeKey(String value) {
		return value.toLowerCase(Locale.ROOT);
	}

	public static boolean startsWithIgnoreCase(String value, String prefix) {
		return value.regionMatches(true, 0, prefix, 0, prefix.length());
	}

	public static boolean endsWithIgnoreCase(String value, String suffix) {
		return value.regionMatches(true, value.length() - suffix.length(), suffix, 0, suffix.length());
	}

	public static boolean containsIgnoreCase(String value, String search) {
		int last = value.length() - search.length();
		for (int i = 0; i <= last; i++) {
			if (value.regionMatches(true, i, search, 0, search.length())) {
				return true;
			}
		}
		return false;
	}
}
