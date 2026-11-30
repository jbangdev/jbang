package dev.jbang.dependencies;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.aether.repository.Authentication;
import org.eclipse.aether.repository.AuthenticationSelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.jspecify.annotations.Nullable;

import dev.jbang.util.NetUtil;
import dev.jbang.util.Util;

/**
 * Picks the credentials for a repository the resolver is about to use.
 * settings.xml {@code <server>} entries (matched by repository id) win, then
 * the shared JBang credential chain for the repository's own host. The chain is
 * only consulted for repositories the user configured and for mirrors (which
 * come from settings.xml), never for repositories declared in a remote POM. A
 * mirror is looked up by the mirror's host, so credentials of the repository it
 * replaces are never sent to it.
 */
class RepositoryAuthenticationSelector implements AuthenticationSelector {
	private final AuthenticationSelector settingsSelector;
	private final List<RemoteRepository> configuredRepos;
	private final Map<String, Optional<Authentication>> hostAuth = new ConcurrentHashMap<>();

	RepositoryAuthenticationSelector(AuthenticationSelector settingsSelector, List<RemoteRepository> configuredRepos) {
		this.settingsSelector = settingsSelector;
		this.configuredRepos = configuredRepos;
	}

	@Override
	public @Nullable Authentication getAuthentication(RemoteRepository repository) {
		Authentication auth = settingsSelector.getAuthentication(repository);
		if (auth != null) {
			return auth;
		}
		if (repository.getMirroredRepositories().isEmpty() && !isConfigured(repository)) {
			return null;
		}
		String host = getHost(repository.getUrl());
		if (host == null) {
			return null;
		}
		return hostAuth.computeIfAbsent(host, h -> Optional.ofNullable(lookup(h))).orElse(null);
	}

	private boolean isConfigured(RemoteRepository repository) {
		return configuredRepos.stream()
			.anyMatch(r -> r.getId().equals(repository.getId()) && r.getUrl().equals(repository.getUrl()));
	}

	private static @Nullable Authentication lookup(String host) {
		String[] creds = NetUtil.getCredentialsForHost(host);
		if (creds == null) {
			return null;
		}
		return new AuthenticationBuilder().addUsername(creds[0]).addPassword(creds[1]).build();
	}

	private static @Nullable String getHost(String url) {
		try {
			String host = new URI(url).getHost();
			return host == null || host.isEmpty() ? null : host;
		} catch (URISyntaxException e) {
			Util.verboseMsg("Could not parse repository URL for auth lookup: " + url);
			return null;
		}
	}
}
