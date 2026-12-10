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
		// replace + with open version range for maven
		if (version != null && version.endsWith("+")) {
			return "[" + removeLastCharOptional(version) + ",)";
		} else {
			return version;
		}
	}

	/**
	 * Gradle doesn't know Maven's RELEASE and LATEST meta versions, it uses
	 * latest.release and latest.integration instead. This returns the given
	 * dependency with those versions replaced so it can be used in a build.gradle
	 * file. Any other dependency is returned unchanged.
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
			return gav;
		}
		return gav.substring(0, m.start("version")) + gradleVersion + gav.substring(m.end("version"));
	}

	public static String removeLastCharOptional(String s) {
		return Optional.ofNullable(s)
			.filter(str -> str.length() != 0)
			.map(str -> str.substring(0, str.length() - 1))
			.orElse(s);
	}

	/**
	 * Turns a repository reference string into a MavenRepo. Relative file paths are
	 * resolved against the current working directory.
	 */
	public static MavenRepo toMavenRepo(String repoReference) {
		return toMavenRepo(repoReference, Paths.get(".").toAbsolutePath().normalize());
	}

	/**
	 * Turns a repository alias or relative path into its URL, anything else is
	 * returned as is. Relative paths are resolved against the current working
	 * directory.
	 */
	public static String toRepoUrl(String reporef) {
		return toRepoUrl(reporef, Paths.get(".").toAbsolutePath().normalize());
	}

	/**
	 * Turns a repository alias or relative path into its URL, anything else is
	 * returned as is. Relative paths are resolved against <code>baseDir</code>.
	 */
	public static String toRepoUrl(String reporef, Path baseDir) {
		String repo = aliasToRepos.get(reporef.toLowerCase());
		if (repo != null) {
			return repo;
		} else if (isRelativePathRepoReference(reporef)) {
			Path resolved = baseDir.resolve(reporef).normalize();
			String resolvedUrl = resolved.toUri().toString();
			verboseMsg("Maven local path resolved: " + reporef + " -> " + resolvedUrl);
			return resolvedUrl;
		} else {
			return reporef;
		}
	}

	/**
	 * Turns a repository reference string into a MavenRepo. Relative file paths are
	 * resolved against <code>baseDir</code>.
	 */
	public static MavenRepo toMavenRepo(String repoReference, Path baseDir) {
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

		return new MavenRepo(repoid, toRepoUrl(reporef, baseDir));
	}

	static boolean isRelativePathRepoReference(String reporef) {
		if (reporef.startsWith("./") || reporef.startsWith("../")) {
			return true;
		}
		// On Windows, relative paths can use \ but on linux that will fail.
		// to be nice to windows we accept it but if users want to be portable best to
		// use /
		if (isWindows() && (reporef.startsWith(".\\") || reporef.startsWith("..\\")))
			return true;
		// bare relative path: contains / (or \ on Windows) but no protocol (://)
		// and is not absolute (doesn't start with / or contain :)
		if (reporef.contains("://") || reporef.startsWith("/"))
			return false;
		if (reporef.contains(":"))
			return false;
		return reporef.contains("/") || (isWindows() && reporef.contains("\\"));
	}
}
