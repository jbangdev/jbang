package dev.jbang;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.jbang.catalog.Catalog;
import dev.jbang.devkitman.util.OsUtils;
import dev.jbang.util.Util;

public class Settings {
	public static final String JBANG_REPO = "JBANG_REPO";
	public static final String JBANG_MAVEN_SETTINGS = "JBANG_MAVEN_SETTINGS";
	public static final String JBANG_DIR = "JBANG_DIR";
	public static final String JBANG_CACHE_DIR = "JBANG_CACHE_DIR";
	public static final String JBANG_LOCAL_ROOT = "JBANG_LOCAL_ROOT";

	public static final String TRUSTED_SOURCES_JSON = "trusted-sources.json";
	public static final String DEPENDENCY_CACHE_JSON = "dependency_cache.json";
	public static final String DEFAULT_JDK = "currentjdk";
	public static final String JBANG_DOT_DIR = ".jbang";
	public static final String BIN_DIR = "bin";
	public static final String EDITOR_DIR = "editor";

	public static final String ENV_DEFAULT_JAVA_VERSION = "JBANG_DEFAULT_JAVA_VERSION";
	public static final String ENV_NO_VERSION_CHECK = "JBANG_NO_VERSION_CHECK";
	public static final String ENV_USE_NATIVE = "JBANG_USE_NATIVE";
	public static final String ENV_DOWNLOAD_BASEURL = "JBANG_DOWNLOAD_BASEURL";

	public static final String DEFAULT_DOWNLOAD_BASEURL = "https://www.jbang.dev/releases";

	public static final int DEFAULT_JAVA_VERSION = 17;
	public static final int DEFAULT_ALPINE_JAVA_VERSION = 16;

	final public static String CP_SEPARATOR = File.pathSeparator;

	final public static String CONFIG_CONNECTION_TIMEOUT = "connection-timeout";
	final public static String CONFIG_REPOS_MIRROR = "repos-mirror";
	final public static String REPOS_MIRROR_ID = "jbang-repos-mirror";
	final public static String CONFIG_MAVEN_SETTINGS = "maven-settings";
	final public static int DEFAULT_CONNECTION_TIMEOUT = -1;

	final public static String CONFIG_CACHE_EVICT = "cache-evict";
	final public static String DEFAULT_CACHE_EVICT = "PT12H";

	/**
	 * The base URL JBang releases are downloaded from, without a trailing slash.
	 * Can be overridden with {@value #ENV_DOWNLOAD_BASEURL}, like in the startup
	 * scripts.
	 */
	public static String getDownloadBaseUrl() {
		String baseUrl = System.getenv(ENV_DOWNLOAD_BASEURL);
		if (baseUrl == null || baseUrl.trim().isEmpty()) {
			baseUrl = DEFAULT_DOWNLOAD_BASEURL;
		}
		return baseUrl.trim().replaceAll("/+$", "");
	}

	public static Path getMavenSettingsXmlOverride() {
		String settingsXml = System.getenv().get(JBANG_MAVEN_SETTINGS);
		if (settingsXml == null || settingsXml.trim().isEmpty()) {
			settingsXml = Configuration.instance().get(CONFIG_MAVEN_SETTINGS);
		}
		if (settingsXml != null && !settingsXml.trim().isEmpty()) {
			return Paths.get(settingsXml.trim());
		} else {
			return null;
		}
	}

	/**
	 * The mirrors configured with {@code repos-mirror.<id>} (sorted by id) followed
	 * by the one configured with plain {@code repos-mirror} (id
	 * {@value #REPOS_MIRROR_ID}), as mirror id to {@code [<mirrorOf>=]<url>}.
	 */
	public static Map<String, String> getReposMirrors() {
		Configuration cfg = Configuration.instance();
		String prefix = CONFIG_REPOS_MIRROR + ".";
		Map<String, String> mirrors = new LinkedHashMap<>();
		cfg.flatten()
			.keySet()
			.stream()
			.filter(k -> k.startsWith(prefix))
			.sorted()
			.forEach(k -> {
				String id = k.substring(prefix.length());
				if (REPOS_MIRROR_ID.equals(id)) {
					throw ExitException.invalidInput("Mirror id '" + id + "' is reserved for '" + CONFIG_REPOS_MIRROR
							+ "', use another id for '" + k + "'");
				}
				putIfNotBlank(mirrors, id, cfg.get(k));
			});
		putIfNotBlank(mirrors, REPOS_MIRROR_ID, cfg.get(CONFIG_REPOS_MIRROR));
		return mirrors;
	}

	private static void putIfNotBlank(Map<String, String> map, String key, String value) {
		if (value != null && !value.trim().isEmpty()) {
			map.put(key, value.trim());
		}
	}

	public static Path getJBangLocalMavenRepoOverride() {
		String jbangRepo = System.getenv().get(JBANG_REPO);
		if (jbangRepo != null) {
			return Paths.get(jbangRepo);
		} else {
			return null;
		}
	}

	public static Path getCacheDependencyFile() {
		return getCacheDir(true).resolve(DEPENDENCY_CACHE_JSON);
	}

	public static Path getConfigDir(boolean init) {
		Path dir;
		String jd = System.getenv(JBANG_DIR);
		if (jd != null) {
			dir = Paths.get(jd);
		} else {
			dir = Paths.get(System.getProperty("user.home")).resolve(".jbang");
		}

		if (init)
			setupJBangDir(dir);

		return dir;
	}

	public static Path getConfigDir() {
		return getConfigDir(true);
	}

	public static Path getDefaultJdkDir() {
		return getConfigDir(true).resolve(DEFAULT_JDK);
	}

	public static Path getConfigBinDir() {
		return getConfigDir(true).resolve(BIN_DIR);
	}

	public static Path getConfigEditorDir() {
		return getConfigDir(true).resolve(EDITOR_DIR);
	}

	/**
	 * This returns the directory where the lookup of "local" files should stop.
	 * Local files are files like `jbang-catalog.json` that are read from the
	 * current directory and then recursively upwards until the root of the file
	 * system has been reached or until the folder returned by this method was
	 * encountered.
	 * 
	 * @return The directory where local lookup should be stopped
	 */
	public static Path getLocalRootDir() {
		Path dir;
		String jlr = System.getenv(JBANG_LOCAL_ROOT);
		if (jlr != null) {
			dir = Paths.get(jlr);
		} else {
			dir = Paths.get(System.getProperty("user.home"));
		}
		return dir;
	}

	public static void setupJBangDir(Path dir) {
		// create JBang configuration dir if it does not yet exist
		dir.toFile().mkdirs();
	}

	public static Path getCacheDir(boolean init) {
		Path dir;
		String v = System.getenv(JBANG_CACHE_DIR);
		if (v != null) {
			dir = Paths.get(v);
		} else {
			dir = getConfigDir().resolve("cache");
		}

		if (init)
			Cache.setupCache(dir);

		return dir;
	}

	public static Path getCacheDir() {
		return getCacheDir(true);
	}

	public static Path getCacheDir(Cache.CacheClass cclass) {
		Path dir;
		String v = System.getenv(JBANG_CACHE_DIR + "_" + cclass.name().toUpperCase());
		if (v != null) {
			dir = Paths.get(v);
			Cache.setupCache(dir);
		} else {
			dir = getCacheDir().resolve(cclass.name());
		}
		return dir;
	}

	public static int getDefaultJavaVersion() {
		String v = System.getenv(ENV_DEFAULT_JAVA_VERSION);
		if (v != null) {
			return Integer.parseInt(v);
		}
		if (Util.getOS() == OsUtils.OS.alpine_linux) {
			return DEFAULT_ALPINE_JAVA_VERSION;
		} else {
			return DEFAULT_JAVA_VERSION;
		}
	}

	public static Path getTrustedSourcesFile() {
		return getConfigDir().resolve(TRUSTED_SOURCES_JSON);
	}

	public static Path getUserCatalogFile() {
		return getConfigDir().resolve(Catalog.JBANG_CATALOG_JSON);
	}

	public static Path getUserImplicitCatalogFile() {
		return getConfigDir().resolve(Catalog.JBANG_IMPLICIT_CATALOG_JSON);
	}

	public static Path getUserConfigFile() {
		return getConfigDir().resolve(Configuration.JBANG_CONFIG_PROPS);
	}

	public static int getConnectionTimeout() {
		return (int) Configuration.instance().getNumber(CONFIG_CONNECTION_TIMEOUT, DEFAULT_CONNECTION_TIMEOUT);
	}

	public static long getCacheEvict() {
		String val = Configuration.instance().get(CONFIG_CACHE_EVICT, DEFAULT_CACHE_EVICT);
		if ("never".equalsIgnoreCase(val)) {
			return -1L;
		} else {
			try {
				// First try to parse as a simple number
				return Long.parseLong(val);
			} catch (NumberFormatException ex) {
				try {
					// If that failed try again using ISO8601 Duration format
					return Duration.parse(val).getSeconds();
				} catch (DateTimeParseException ex2) {
					Util.warnMsg("Invalid duration in config: " + val);
					return 0;
				}
			}
		}
	}

}
