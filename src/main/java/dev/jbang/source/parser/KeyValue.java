package dev.jbang.source.parser;

import dev.jbang.util.Util;

public class KeyValue {
	private final String key;
	private final String value;

	public KeyValue(String key, String value) {
		this.key = key;
		this.value = value;
	}

	public String getKey() {
		return key;
	}

	public String getValue() {
		return value;
	}

	public static KeyValue of(String line) {
		if (Util.isURL(line)) {
			// a bare URL has no key: an '=' in it is part of its query
			return new KeyValue(line, null);
		}
		// only the first '=' separates key and value: the value may hold more of them
		// (e.g. a URL with a query string)
		String[] split = line.split("=", 2);
		String key = split[0];
		String value = null;

		if (split.length == 2 && !split[1].isEmpty()) {
			value = split[1];
		}

		return new KeyValue(key, value);
	}

	public String toManifestString() {
		return getKey() + ": " + value;
	}

	@Override
	public String toString() {
		return getKey() + "=" + getValue() == null ? "" : getValue();
	}
}
