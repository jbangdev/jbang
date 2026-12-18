package dev.jbang.util;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

/**
 * Expands wildcard //SOURCES patterns for scripts fetched from GitHub URLs.
 * Uses the GitHub Trees API to list repo contents and matches paths with glob.
 */
public final class GitHubSourceExpander {

	private static final Gson GSON = new Gson();

	private static final Pattern RAW_URL_PATTERN = Pattern.compile(
			"^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$");

	private static final Pattern BLOB_URL_PATTERN = Pattern.compile(
			"^https://github\\.com/([^/]+)/([^/]+)/blob/([^/]+)/(.+)$");

	private GitHubSourceExpander() {
	}

	static final class GitHubRef {
		final String owner;
		final String repo;
		final String branch;
		final String scriptDirPath;

		GitHubRef(String owner, String repo, String branch, String scriptDirPath) {
			this.owner = owner;
			this.repo = repo;
			this.branch = branch;
			this.scriptDirPath = scriptDirPath;
		}
	}

	public static boolean isGitHubSourceUrl(String url) {
		return parseGitHubRef(url) != null;
	}

	static @Nullable GitHubRef parseGitHubRef(String url) {
		Matcher m = RAW_URL_PATTERN.matcher(url);
		if (m.matches()) {
			return refFromPathAndCaptures(m.group(1), m.group(2), m.group(3), m.group(4));
		}
		m = BLOB_URL_PATTERN.matcher(url);
		if (m.matches()) {
			return refFromPathAndCaptures(m.group(1), m.group(2), m.group(3), m.group(4));
		}
		return null;
	}

	private static GitHubRef refFromPathAndCaptures(String owner, String repo, String branch, String filePath) {
		Path parent = Paths.get(filePath).getParent();
		String scriptDir = parent != null ? parent.toString().replace('\\', '/') : "";
		return new GitHubRef(owner, repo, branch, scriptDir);
	}

	/**
	 * Expands a wildcard filePattern against the GitHub repo that contains
	 * sourceUrl. filePattern is relative to the script's directory within the repo.
	 */
	public static List<String> expand(String sourceUrl, String filePattern) {
		GitHubRef ref = parseGitHubRef(sourceUrl);
		if (ref == null) {
			Util.warnMsg("Pattern " + filePattern
					+ " cannot be expanded: unsupported URL host. Only GitHub URLs are supported.");
			return Collections.emptyList();
		}

		String effectivePattern = buildEffectivePattern(ref.scriptDirPath, filePattern);

		List<Map<String, Object>> tree = fetchGitHubTree(ref.owner, ref.repo, ref.branch);
		if (tree == null) {
			return Collections.emptyList();
		}

		PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + effectivePattern);
		String rawBase = "https://raw.githubusercontent.com/" + ref.owner + "/" + ref.repo + "/" + ref.branch + "/";

		List<String> results = new ArrayList<>();
		for (Map<String, Object> entry : tree) {
			String path = (String) entry.get("path");
			String type = (String) entry.get("type");
			if (path != null && "blob".equals(type) && matcher.matches(Paths.get(path))) {
				results.add(rawBase + path);
			}
		}
		return results;
	}

	/**
	 * Combines the script's directory path in the repo with a glob filePattern to
	 * produce a pattern rooted at the repo root.
	 */
	static String buildEffectivePattern(String scriptDirPath, String filePattern) {
		// Split filePattern into static prefix and glob suffix
		int pp = filePattern.indexOf('*');
		int pq = filePattern.indexOf('?');
		int firstGlob = pp < 0 ? pq : (pq < 0 ? pp : Math.min(pp, pq));

		if (firstGlob < 0) {
			// No glob chars — just combine paths
			if (scriptDirPath.isEmpty()) {
				return filePattern;
			}
			return Paths.get(scriptDirPath, filePattern).normalize().toString().replace('\\', '/');
		}

		int lastSlashBeforeGlob = filePattern.lastIndexOf('/', firstGlob);
		String baseStr = lastSlashBeforeGlob >= 0 ? filePattern.substring(0, lastSlashBeforeGlob) : "";
		String subPattern = lastSlashBeforeGlob >= 0 ? filePattern.substring(lastSlashBeforeGlob + 1) : filePattern;

		String effectiveBase;
		if (scriptDirPath.isEmpty()) {
			effectiveBase = baseStr;
		} else if (baseStr.isEmpty()) {
			effectiveBase = scriptDirPath;
		} else {
			effectiveBase = Paths.get(scriptDirPath, baseStr).normalize().toString().replace('\\', '/');
		}

		return effectiveBase.isEmpty() ? subPattern : effectiveBase + "/" + subPattern;
	}

	private static @Nullable List<Map<String, Object>> fetchGitHubTree(String owner, String repo, String branch) {
		String encodedBranch;
		try {
			encodedBranch = URLEncoder.encode(branch, StandardCharsets.UTF_8.name()).replace("+", "%20");
		} catch (UnsupportedEncodingException e) {
			encodedBranch = branch;
		}
		String apiUrl = "https://api.github.com/repos/" + owner + "/" + repo + "/git/trees/" + encodedBranch
				+ "?recursive=1";

		try {
			URL url = new URL(apiUrl);
			HttpURLConnection conn = (HttpURLConnection) url.openConnection();
			conn.setConnectTimeout(10000);
			conn.setReadTimeout(30000);
			conn.setRequestProperty("Accept", "application/vnd.github.v3+json");
			conn.setRequestProperty("User-Agent", Util.getAgentString());

			String[] creds = NetUtil.getCredentialsForHost("api.github.com");
			if (creds != null) {
				if (creds[0].isEmpty()) {
					conn.setRequestProperty("Authorization", "Bearer " + creds[1]);
				} else {
					String encoded = Base64.getEncoder()
						.encodeToString(
								(creds[0] + ":" + creds[1]).getBytes(StandardCharsets.UTF_8));
					conn.setRequestProperty("Authorization", "Basic " + encoded);
				}
			}

			int status = conn.getResponseCode();
			if (status != 200) {
				Util.warnMsg("Failed to list GitHub sources: HTTP " + status + " from " + apiUrl);
				conn.disconnect();
				return null;
			}

			String body;
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
				body = reader.lines().collect(Collectors.joining("\n"));
			}
			conn.disconnect();

			Map<String, Object> response = GSON.fromJson(body, new TypeToken<Map<String, Object>>() {
			}.getType());
			if (response == null) {
				return null;
			}

			Boolean truncated = (Boolean) response.get("truncated");
			if (Boolean.TRUE.equals(truncated)) {
				Util.warnMsg("GitHub tree for " + owner + "/" + repo
						+ " is too large to list completely. Some source files may be missing.");
			}

			@SuppressWarnings("unchecked")
			List<Map<String, Object>> tree = (List<Map<String, Object>>) response.get("tree");
			return tree;

		} catch (IOException e) {
			Util.warnMsg("Failed to list GitHub sources for " + owner + "/" + repo + ": " + e.getMessage());
			return null;
		}
	}
}
