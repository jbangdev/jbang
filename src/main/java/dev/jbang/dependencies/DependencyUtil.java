package dev.jbang.dependencies;

import static dev.jbang.Settings.CP_SEPARATOR;
import static dev.jbang.Settings.getJBangLocalMavenRepoOverride;
import static dev.jbang.Settings.getMavenSettingsXmlOverride;
import static dev.jbang.Settings.getReposMirrors;
import static dev.jbang.util.Util.errorMsg;
import static dev.jbang.util.Util.infoMsg;
import static dev.jbang.util.Util.isWindows;
import static dev.jbang.util.Util.verboseMsg;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.jbang.ExitException;

public class DependencyUtil {

	public static final String ALIAS_JITPACK = "jitpack";
	public static final String REPO_JITPACK = "https://jitpack.io/";

	private static final Map<String, String> aliasToRepos;

	static {
		aliasToRepos = new HashMap<>();
		aliasToRepos.put("mavencentral", "https://repo.maven.apache.org/maven2/"); // deprecated; kept for backwards
																					// compatability
		aliasToRepos.put("central", "https://repo.maven.apache.org/maven2/"); // deprecated; kept for backwards
																				// compatability
		aliasToRepos.put("jbossorg", "https://repository.jboss.org/nexus/content/groups/public/");
		aliasToRepos.put("redhat", "https://maven.repository.redhat.com/ga/");
		aliasToRepos.put("jcenter", "https://jcenter.bintray.com/");
		aliasToRepos.put("google", "https://maven.google.com/");
		aliasToRepos.put("google-central", "https://maven-central.storage-download.googleapis.com/maven2/");
		aliasToRepos.put(ALIAS_JITPACK, REPO_JITPACK);
		aliasToRepos.put("sponge", "https://repo.spongepowered.org/maven");
		aliasToRepos.put("central-portal-snapshots", "https://central.sonatype.com/repository/maven-snapshots/");

		aliasToRepos.put("sonatype-snapshots", "https://oss.sonatype.org/content/repositories/snapshots");
		aliasToRepos.put("s01sonatype-snapshots", "https://s01.oss.sonatype.org/content/repositories/snapshots");
		aliasToRepos.put("spring-snapshot", "https://repo.spring.io/snapshot");
		aliasToRepos.put("spring-milestone", "https://repo.spring.io/milestone");
		aliasToRepos.put("jogamp", "https://jogamp.org/deployment/maven");
		aliasToRepos.put("mvnpm", "https://repo.mvnpm.org/maven2");
	}

	public static final Pattern fullGavPattern = Pattern.compile(
			"^(?<groupid>[a-zA-Z0-9_.-]*):(?<artifactid>[a-zA-Z0-9_.-]*):(?<version>[^:@]*)(:(?<classifier>[^@]*))?(@(?<type>.*))?$");

	public static final Pattern lenientGavPattern = Pattern.compile(
			"^(?<groupid>[a-zA-Z0-9_.-]*):(?<artifactid>[a-zA-Z0-9_.-]*)(:(?<version>[^:@]*)(:(?<classifier>[^@]*))?)?(@(?<type>.*))?$");

	private DependencyUtil() {
	}

	public static ModularClassPath resolveDependencies(List<String> deps, List<MavenRepo> repos,
			boolean offline, boolean ignoreTransitiveRepositories, boolean updateCache, boolean loggingEnabled,
			boolean downloadSources) {

		// if no dependencies were provided we stop here
		if (deps.isEmpty()) {
			return new ModularClassPath(Collections.emptyList());
		}

		verboseMsg(String.format("Resolving artifact(s): %s", String.join(", ", deps)));

		if (repos.isEmpty()) {
			repos = new ArrayList<>();
			repos.add(toMavenRepo("central"));
		}

		// Turn any URL dependencies into regular GAV coordinates
		List<String> depIds = deps
			.stream()
			.map(JitPackUtil::ensureGAV)
			.collect(Collectors.toList());
		// And if we encountered URLs let's make sure the JitPack repo is available
		if (!depIds.equals(deps) && repos.stream().noneMatch(r -> REPO_JITPACK.equals(r.getUrl()))) {
			repos.add(toMavenRepo(ALIAS_JITPACK));
		}

		verboseMsg(String.format("Repositories: %s",
				repos.stream().map(MavenRepo::toString).collect(Collectors.joining(", "))));

		String depsHash = String.join(CP_SEPARATOR, depIds);

		List<ArtifactInfo> cachedDeps = null;
		if (!updateCache) {
			cachedDeps = DependencyCache.findDependenciesByHash(depsHash);
			if (cachedDeps != null) {
				ModularClassPath mcp = new ModularClassPath(cachedDeps);
				verboseMsg(String.format("Resolved artifact(s) from cache: %s", mcp));
				return mcp;
			}
		}

		if (loggingEnabled) {
			infoMsg("Resolving dependencies...");
		}

		try (ArtifactResolver resolver = ArtifactResolver.Builder
			.create()
			.repositories(repos)
			.withUserSettings(true)
			.settingsXml(getMavenSettingsXmlOverride())
			.mirrors(getReposMirrors())
			.localFolder(getJBangLocalMavenRepoOverride())
			.offline(offline)
			.ignoreTransitiveRepositories(
					ignoreTransitiveRepositories)
			.forceCacheUpdate(updateCache)
			.logging(loggingEnabled)
			.downloadSources(downloadSources)
			.build()) {
			List<ArtifactInfo> artifacts = resolver.resolve(depIds);

			ModularClassPath mcp = new ModularClassPath(artifacts);

			if (loggingEnabled) {
				infoMsg("Dependencies resolved");
			}

			DependencyCache.cache(depsHash, mcp.getArtifacts());

			verboseMsg(String.format("Resolved artifact(s): %s", mcp));

			return mcp;
		} catch (DependencyException e) { // Probably a wrapped Nullpointer from
											// 'DefaultRepositorySystem.resolveDependencies()', this however is probably
											// a connection problem.
			errorMsg("Exception: " + e.getMessage());
			throw new ExitException(0,
					"Failed while connecting to the server. Check the connection (http/https, port, proxy, credentials, etc.) of your maven dependency locators.",
					e);
		}
	}

	public static String decodeEnv(String value) {
		if (value.startsWith("{{") && value.endsWith("}}")) {
			String envKey = value.substring(2, value.length() - 2);
			String envValue = System.getenv(envKey);
			if (null == envValue) {
				throw new IllegalStateException(String.format(
						"Could not resolve environment variable {{%s}} in maven repository credentials", envKey));
			}
			return envValue;
		} else {
			return value;
		}
	}

	public static boolean looksLikeAGav(String candidate) {
		Matcher gav = fullGavPattern.matcher(candidate);
		gav.find();
		return (gav.matches());
	}

	public static boolean looksLikeAPossibleGav(String candidate) {
		Matcher gav = lenientGavPattern.matcher(candidate);
		gav.find();
		return (gav.matches());
	}

	public static String formatVersion(String version) {
		if (version == null) {
			return null;
		}
		// Detect a split Maven range: version starts with '[' or '(' but has no closing
		// bracket. This means the user wrote an unquoted range like g:a:[1.0,2.0) and
		// the comma split it into two tokens. The second token (e.g. '2.0)') will not
		// reach here, but the first (e.g. '[1.0') will.
		if ((version.startsWith("[") || version.startsWith("("))
				&& !version.endsWith("]") && !version.endsWith(")")) {
			throw new ExitException(1,
					"Version '" + version + "' looks like a Maven range split by a comma separator. "
							+ "Quote the dependency to protect the comma: //DEPS \"g:a:[1.0,2.0)\".");
		}
		// Gradle-style prefix range: "1.+" or "10.4.+" → bounded Maven range
		// [prefix-alpha,nextPrefix-alpha) which correctly excludes pre-release builds
		// of nextPrefix while including pre-release builds of prefix.
		if (version.endsWith(".+")) {
			String prefix = version.substring(0, version.length() - 2);
			String next = incrementLastSegment(prefix);
			if (next == null) {
				throw new ExitException(1,
						"Version prefix '" + prefix + "' in '" + version + "' ends with a non-numeric segment. "
								+ "Supported forms: '1.0.+', '10.4.+'. "
								+ "For pre-release prefixes use a quoted Maven range: \"g:a:[1.0-beta,1.1-beta)\".");
			}
			return "[" + prefix + "-alpha," + next + "-alpha)";
		}
		// bare "+" means latest available (open range, no upper bound)
		if ("+".equals(version)) {
			return "[,)";
		}
		// legacy: "1.0+" (no dot before +) → open range [1.0,)
		// differs from "1.0.+" (Gradle prefix) which uses a bounded range
		if (version.endsWith("+")) {
			return "[" + removeLastCharOptional(version) + ",)";
		}
		return version;
	}

	static String incrementLastSegment(String version) {
		int lastDot = version.lastIndexOf('.');
		if (lastDot == -1) {
			try {
				return String.valueOf(Integer.parseInt(version) + 1);
			} catch (NumberFormatException e) {
				return null;
			}
		}
		String head = version.substring(0, lastDot + 1);
		String tail = version.substring(lastDot + 1);
		try {
			return head + (Integer.parseInt(tail) + 1);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/**
	 * Converts a dependency GAV string to Gradle format: - RELEASE → latest.release
	 * - LATEST → latest.integration - [X-alpha,Y-alpha) (from Gradle .+ prefix) →
	 * X.+ (Gradle understands this natively) Any other dependency is returned
	 * unchanged.
	 */
	public static String toGradleGav(String gav) {
		Matcher m = lenientGavPattern.matcher(gav);
		if (!m.matches() || m.group("version") == null) {
			return gav;
		}
		String version = m.group("version");
		String gradleVersion;
		if ("RELEASE".equals(version)) {
			gradleVersion = "latest.release";
		} else if ("LATEST".equals(version)) {
			gradleVersion = "latest.integration";
		} else {
			String gradlePrefix = extractGradlePrefixRange(version);
			if (gradlePrefix != null) {
				gradleVersion = gradlePrefix + ".+";
			} else {
				return gav;
			}
		}
		return gav.substring(0, m.start("version")) + gradleVersion + gav.substring(m.end("version"));
	}

	/**
	 * Returns the prefix if version matches the [prefix-alpha,nextPrefix-alpha)
	 * pattern produced by formatVersion for Gradle .+ ranges, otherwise null.
	 */
	static String extractGradlePrefixRange(String version) {
		if (version == null || !version.startsWith("[") || !version.endsWith(")")) {
			return null;
		}
		String inner = version.substring(1, version.length() - 1);
		int comma = inner.indexOf(',');
		if (comma == -1) {
			return null;
		}
		String lower = inner.substring(0, comma);
		String upper = inner.substring(comma + 1);
		if (!lower.endsWith("-alpha") || !upper.endsWith("-alpha")) {
			return null;
		}
		String prefix = lower.substring(0, lower.length() - 6);
		String nextPrefix = upper.substring(0, upper.length() - 6);
		if (nextPrefix.equals(incrementLastSegment(prefix))) {
			return prefix;
		}
		return null;
	}

	public static String removeLastCharOptional(String s) {
		return Optional.ofNullable(s)
			.filter(str -> str.length() != 0)
			.map(str -> str.substring(0, str.length() - 1))
			.orElse(s);
	}

	public static MavenRepo toMavenRepo(String repoReference) {
		String[] split = { repoReference };
		int equalsIndex = repoReference.indexOf("=");
		int protocolIndex = repoReference.indexOf("://");

		if (equalsIndex != -1 && (protocolIndex == -1 || equalsIndex < protocolIndex)) {
			split = repoReference.split("=", 2);
		}

		String reporef = null;
		String repoid = null;

		if (split.length == 1) {
			reporef = split[0];
			repoid = reporef.toLowerCase();
		} else if (split.length == 2) {
			repoid = split[0];
			reporef = split[1];
		}
		if (repoid.isEmpty() || reporef.isEmpty()) {
			throw ExitException.invalidInput(
					"Invalid Maven repository reference: " + repoReference);
		}

		return new MavenRepo(repoid, toRepoUrl(reporef));
	}

	/**
	 * Turns a repository alias or relative path into its URL, anything else is
	 * returned as is.
	 */
	public static String toRepoUrl(String reporef) {
		String repo = aliasToRepos.get(reporef.toLowerCase());
		if (repo != null) {
			return repo;
		} else if (isRelativePathRepoReference(reporef)) {
			Path base = Paths.get(".").toAbsolutePath().normalize();
			Path resolved = base.resolve(reporef).normalize();
			String resolvedUrl = resolved.toUri().toString();
			verboseMsg("Maven local path resolved: " + reporef + " -> " + resolvedUrl);
			// TODO: should we throw an error if the resolved path is not a child of the
			// base path?
			return resolvedUrl;
		} else {
			return reporef;
		}
	}

	private static boolean isRelativePathRepoReference(String reporef) {
		if (reporef.startsWith("./") || reporef.startsWith("../")) {
			return true;
		}
		// On Windows, relative paths can use \ but on linux that will fail.
		// to be nice to windows we accept it but if users want to be portable best to
		// use /
		return isWindows() && (reporef.startsWith(".\\") || reporef.startsWith("..\\"));
	}
}
