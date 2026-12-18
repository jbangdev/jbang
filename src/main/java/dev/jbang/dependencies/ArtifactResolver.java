package dev.jbang.dependencies;

import static dev.jbang.util.Util.infoMsg;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

import org.eclipse.aether.AbstractRepositoryListener;
import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositoryEvent;
import org.eclipse.aether.RepositoryListener;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.ArtifactType;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.artifact.DefaultArtifactType;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.metadata.Metadata;
import org.eclipse.aether.repository.MirrorSelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.resolution.ArtifactDescriptorException;
import org.eclipse.aether.resolution.ArtifactDescriptorRequest;
import org.eclipse.aether.resolution.ArtifactDescriptorResult;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.DependencyRequest;
import org.eclipse.aether.resolution.DependencyResolutionException;
import org.eclipse.aether.resolution.DependencyResult;
import org.eclipse.aether.resolution.VersionRangeRequest;
import org.eclipse.aether.resolution.VersionRangeResolutionException;
import org.eclipse.aether.resolution.VersionRangeResult;
import org.eclipse.aether.transfer.ArtifactNotFoundException;
import org.eclipse.aether.transfer.ArtifactTransferException;
import org.eclipse.aether.transfer.MetadataTransferException;
import org.eclipse.aether.util.artifact.JavaScopes;
import org.eclipse.aether.util.artifact.SubArtifact;
import org.eclipse.aether.util.repository.DefaultMirrorSelector;
import org.eclipse.aether.util.repository.SimpleArtifactDescriptorPolicy;
import org.jspecify.annotations.Nullable;

import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.util.Util;

import eu.maveniverse.domtrip.Document;
import eu.maveniverse.domtrip.DomTripException;
import eu.maveniverse.maven.mima.context.Context;
import eu.maveniverse.maven.mima.context.ContextOverrides;
import eu.maveniverse.maven.mima.context.Runtimes;

public class ArtifactResolver implements Closeable {
	private final Context context;
	private final boolean downloadSources;

	public static class Builder {
		private List<MavenRepo> repositories;
		private int timeout;
		private boolean offline;
		private boolean ignoreTransitiveRepositories;
		private boolean withUserSettings;
		private Path localFolder;
		private Path settingsXml;
		private Path settingsSecurityXml;
		private Map<String, String> mirrors = Collections.emptyMap();
		private boolean updateCache;
		private boolean loggingEnabled;

		private boolean downloadSources = false;

		public static Builder create() {
			return new Builder();
		}

		private Builder() {
		}

		public Builder repositories(List<MavenRepo> repositories) {
			this.repositories = repositories;
			return this;
		}

		public Builder timeout(int timeout) {
			this.timeout = timeout;
			return this;
		}

		public Builder withUserSettings(boolean withUserSettings) {
			this.withUserSettings = withUserSettings;
			return this;
		}

		public Builder localFolder(Path localFolder) {
			this.localFolder = localFolder;
			return this;
		}

		public Builder settingsXml(Path settingsXml) {
			this.settingsXml = settingsXml;
			return this;
		}

		/**
		 * Overrides MIMA's default {@code ~/.m2/settings-security.xml}. MIMA captures
		 * {@code user.home} once per JVM, so tests that switch it must pass the file
		 * explicitly.
		 */
		Builder settingsSecurityXml(Path settingsSecurityXml) {
			this.settingsSecurityXml = settingsSecurityXml;
			return this;
		}

		/**
		 * Mirrors as id to {@code [<mirrorOf>=]<url>}, tried in the given order and
		 * taking precedence over the mirrors in settings.xml. Without
		 * {@code <mirrorOf>} a mirror mirrors {@code external:*}.
		 */
		public Builder mirrors(Map<String, String> mirrors) {
			this.mirrors = mirrors;
			return this;
		}

		public Builder forceCacheUpdate(boolean updateCache) {
			this.updateCache = updateCache;
			return this;
		}

		public Builder offline(boolean offline) {
			this.offline = offline;
			return this;
		}

		public Builder ignoreTransitiveRepositories(boolean ignoreTransitiveRepositories) {
			this.ignoreTransitiveRepositories = ignoreTransitiveRepositories;
			return this;
		}

		public Builder logging(boolean logging) {
			this.loggingEnabled = logging;
			return this;
		}

		public Builder downloadSources(boolean downloadSources) {
			this.downloadSources = downloadSources;
			return this;
		}

		public ArtifactResolver build() {
			return new ArtifactResolver(this);
		}
	}

	private ArtifactResolver(Builder builder) {
		HashMap<String, String> userProperties = new HashMap<>();
		if (builder.timeout > 0) {
			userProperties.put(ConfigurationProperties.CONNECT_TIMEOUT, String.valueOf(builder.timeout));
		}

		// this is to avoid being blocked by some websites
		// because of the word "Java" in the User-Agent
		userProperties.put("aether.connector.userAgent", Util.getAgentString());

		// the "path" conflict resolver is faster than the classic one and fixes long
		// standing issues with version ranges (apache/maven-resolver#2325)
		userProperties.put("aether.conflictResolver.impl", "path");

		final List<RemoteRepository> partialRepos; // always have reposes, at least Central if no user defined ones
		if (builder.repositories != null) {
			partialRepos = builder.repositories.stream()
				.map(r -> new RemoteRepository.Builder(r.getId(), "default", r.getUrl()).build())
				.collect(Collectors.toList());
		} else {
			partialRepos = Collections.singletonList(ContextOverrides.CENTRAL);
		}

		this.downloadSources = builder.downloadSources;
		final RepositoryListener listener = builder.loggingEnabled ? setupSessionLogging() : null;

		ContextOverrides.Builder overridesBuilder = ContextOverrides.create()
			.userProperties(userProperties)
			.offline(builder.offline)
			.ignoreArtifactDescriptorRepositories(
					builder.ignoreTransitiveRepositories)
			.withUserSettings(builder.withUserSettings)
			.withUserSettingsXmlOverride(builder.settingsXml)
			.withUserSettingsSecurityXmlOverride(builder.settingsSecurityXml)
			.withLocalRepositoryOverride(builder.localFolder)
			.repositories(partialRepos) // set reposes
										// explicitly, jbang
										// drives
			.addRepositoriesOp(
					ContextOverrides.AddRepositoriesOp.REPLACE) // ignore
																// settings.xml
																// reposes
			// layer the JBang credential chain and repos-mirror on top of what
			// settings.xml gives (<server> by id, <mirrors>)
			.authenticationSelectorCustomizer(settings -> new RepositoryAuthenticationSelector(settings, partialRepos))
			.mirrorSelectorCustomizer(settings -> mirrorSelector(
					builder.mirrors.isEmpty() ? null : toMirrorSelector(builder.mirrors), settings))
			.artifactUpdatePolicy(builder.updateCache
					? ContextOverrides.UpdatePolicy.ALWAYS
					: null)
			.metadataUpdatePolicy(builder.updateCache
					? ContextOverrides.UpdatePolicy.ALWAYS
					: null)
			.repositoryListener(listener);

		overridesBuilder.extraArtifactTypes(
				Collections.singletonList(new DefaultArtifactType("fatjar", "jar", null, "java", true, true)));

		this.context = Runtimes.INSTANCE.getRuntime().create(overridesBuilder.build());
		for (RemoteRepository repo : context.remoteRepositories()) {
			if (!repo.getMirroredRepositories().isEmpty()) {
				Util.verboseMsg(
						String.format("Using mirror %s (%s) for %s", repo.getId(), withoutUserInfo(repo.getUrl()),
								repo.getMirroredRepositories()
									.stream()
									.map(RemoteRepository::getId)
									.collect(Collectors.joining(", "))));
			}
		}
	}

	@Override
	public void close() {
		context.close();
	}

	public void downloadSources(Artifact artifact) {
		try {
			context.repositorySystem()
				.resolveArtifact(context.repositorySystemSession(), new ArtifactRequest()
					.setArtifact(
							new SubArtifact(
									artifact,
									"sources",
									"jar"))
					.setRepositories(
							context.remoteRepositories()));
		} catch (ArtifactResolutionException e) {
			Util.verboseMsg("Could not resolve sources for " + artifact);
		}
	}

	public List<ArtifactInfo> resolve(List<String> depIds) {
		context.repositorySystemSession().getData().set("depIds", depIds);
		// Maven is by default "forgiving" for dependency POM loading: here we want to
		// ensure that all enlisted deps exists for sure
		DefaultRepositorySystemSession strictSession = new DefaultRepositorySystemSession(
				context.repositorySystemSession());

		strictSession.setArtifactDescriptorPolicy(new SimpleArtifactDescriptorPolicy(false, false));
		Map<String, List<Dependency>> scopeDeps = depIds.stream()
			.map(coord -> toDependency(toArtifact(coord)))
			.collect(Collectors.groupingBy(Dependency::getScope));

		List<Dependency> deps = scopeDeps.getOrDefault(JavaScopes.COMPILE, Collections.emptyList());
		List<Dependency> managedDeps = deps.stream()
			.flatMap(d -> getManagedDependencies(strictSession, d).stream())
			.collect(Collectors.toList());

		if (scopeDeps.containsKey("import")) {
			// If there are any @pom artifacts we'll apply their
			// managed dependencies to the given dependencies BEFORE ordinary deps
			List<Dependency> boms = scopeDeps.getOrDefault("import", Collections.emptyList());
			List<Dependency> mdeps = boms.stream()
				.flatMap(d -> getManagedDependencies(strictSession, d).stream())
				.collect(Collectors.toList());
			deps = deps.stream().map(d -> applyManagedDependencies(d, mdeps)).collect(Collectors.toList());
			managedDeps.addAll(0, mdeps);
			// A @pom artifact is also a dependency of type pom, as in Maven: the
			// dependencies that its POM declares go on the classpath (#1683). A pure BOM
			// declares none, so for a BOM this adds nothing.
			deps = new ArrayList<>(deps);
			for (Dependency bom : boms) {
				if (!bom.getArtifact().getVersion().trim().isEmpty()) {
					deps.add(new Dependency(bom.getArtifact(), JavaScopes.COMPILE));
				}
			}
		}

		List<ArtifactResult> artifacts;
		try {
			artifacts = resolveDependencies(deps, managedDeps);
		} catch (DependencyResolutionException ex) {
			// A dependency without @pom can point to an artifact that has only a POM
			// (<packaging>pom</packaging>, no jar), e.g.
			// org.graalvm.polyglot:js-community (#1938). Resolve it as a dependency of
			// type pom instead, as Gradle does.
			List<Dependency> retryDeps = pomOnlyAsPomType(deps, ex);
			if (retryDeps == null) {
				throw new ExitException(1, "Could not resolve dependencies: " + ex.getMessage(), ex);
			}
			try {
				artifacts = resolveDependencies(retryDeps, managedDeps);
			} catch (DependencyResolutionException ex2) {
				throw new ExitException(1, "Could not resolve dependencies: " + ex2.getMessage(), ex2);
			}
		}

		if (downloadSources) {
			Util.infoMsg("Resolving sources for dependencies...");
		}

		return artifacts.stream()
			.map(ArtifactResult::getArtifact)
			// A POM file is not a classpath entry. It is in the result when a
			// dependency has type pom.
			.filter(a -> !"pom".equalsIgnoreCase(a.getExtension()))
			.map(a -> {
				if (downloadSources) {
					downloadSources(a);
				}
				return a;
			})
			.map(ArtifactResolver::toArtifactInfo)
			.collect(Collectors.toList());
	}

	private List<ArtifactResult> resolveDependencies(List<Dependency> deps, List<Dependency> managedDeps)
			throws DependencyResolutionException {
		CollectRequest collectRequest = new CollectRequest()
			.setManagedDependencies(managedDeps)
			.setDependencies(deps)
			.setRepositories(context.remoteRepositories());

		DependencyRequest dependencyRequest = new DependencyRequest(collectRequest, null);
		DependencyResult dependencyResult = context.repositorySystem()
			.resolveDependencies(context.repositorySystemSession(),
					dependencyRequest);
		return dependencyResult.getArtifactResults();
	}

	/**
	 * Returns the given dependencies with the POM-only ones declared as type pom,
	 * or null when the resolution failure has another cause.
	 * <p>
	 * This applies only when every artifact that failed to resolve is a jar that
	 * does not exist, of a directly declared dependency whose POM has
	 * {@code <packaging>pom</packaging>}.
	 */
	private @Nullable List<Dependency> pomOnlyAsPomType(List<Dependency> deps, DependencyResolutionException ex) {
		DependencyResult result = ex.getResult();
		if (result == null) {
			return null;
		}
		List<Artifact> missing = new ArrayList<>();
		for (ArtifactResult ar : result.getArtifactResults()) {
			if (ar.isResolved()) {
				continue;
			}
			Artifact a = ar.getArtifact() != null ? ar.getArtifact() : ar.getRequest().getArtifact();
			boolean absent = ar.getExceptions().stream().anyMatch(e -> e instanceof ArtifactNotFoundException);
			if (a == null || !absent) {
				return null;
			}
			missing.add(a);
		}
		if (missing.isEmpty()) {
			return null;
		}
		List<Dependency> retryDeps = new ArrayList<>(deps);
		for (Artifact m : missing) {
			int idx = -1;
			for (int i = 0; i < retryDeps.size(); i++) {
				Artifact d = retryDeps.get(i).getArtifact();
				if (d.getGroupId().equals(m.getGroupId()) && d.getArtifactId().equals(m.getArtifactId())
						&& "jar".equals(d.getExtension()) && d.getClassifier().isEmpty()) {
					idx = i;
					break;
				}
			}
			if (idx < 0 || !"jar".equals(m.getExtension()) || !isPomPackaged(m)) {
				return null;
			}
			Dependency d = retryDeps.get(idx);
			Artifact pom = new DefaultArtifact(m.getGroupId(), m.getArtifactId(), "", "pom", m.getVersion());
			retryDeps.set(idx, new Dependency(pom, d.getScope(), d.getOptional(), d.getExclusions()));
			Util.verboseMsg(m.getGroupId() + ":" + m.getArtifactId() + ":" + m.getVersion()
					+ " has only a POM (packaging pom). Using the dependencies of its POM.");
		}
		return retryDeps;
	}

	/**
	 * Checks whether the POM of this artifact declares
	 * {@code <packaging>pom</packaging>}. The POM is already in the local
	 * repository, because the resolver reads it before it tries the jar.
	 */
	private boolean isPomPackaged(Artifact artifact) {
		try {
			Artifact pomArtifact = new DefaultArtifact(artifact.getGroupId(), artifact.getArtifactId(), "", "pom",
					artifact.getVersion());
			ArtifactResult pomResult = context.repositorySystem()
				.resolveArtifact(context.repositorySystemSession(), new ArtifactRequest()
					.setArtifact(pomArtifact)
					.setRepositories(context.remoteRepositories()));
			Path pomFile = pomResult.getArtifact().getPath();
			try (InputStream is = Files.newInputStream(pomFile)) {
				// packaging is not inherited from a parent POM, so the file itself is enough
				return "pom".equals(Document.of(is).root().childTextOr("packaging", "jar").trim());
			}
		} catch (ArtifactResolutionException | IOException | DomTripException | NullPointerException e) {
			return false;
		}
	}

	private AbstractRepositoryListener setupSessionLogging() {
		return new AbstractRepositoryListener() {

			@Override
			public void metadataResolving(RepositoryEvent event) {
				Metadata md = event.getMetadata();
				printEvent(md.getGroupId(), md.getArtifactId(), md.getVersion(), md.getType(), null);
			}

			@Override
			public void metadataDownloading(RepositoryEvent event) {
				Metadata md = event.getMetadata();
				printEvent(md.getGroupId(), md.getArtifactId(), md.getVersion(), md.getType(), null);
			}

			@Override
			public void artifactResolving(RepositoryEvent event) {
				Artifact art = event.getArtifact();
				printEvent(art.getGroupId(), art.getArtifactId(), art.getVersion(), art.getExtension(),
						art.getClassifier());
			}

			@Override
			public void artifactResolved(RepositoryEvent event) {
				Artifact art = event.getArtifact();
				printEvent(art.getGroupId(), art.getArtifactId(), art.getVersion(), art.getExtension(),
						art.getClassifier());
			}

			@Override
			public void artifactDownloading(RepositoryEvent event) {
				Artifact art = event.getArtifact();
				printEvent(art.getGroupId(), art.getArtifactId(), art.getVersion(), art.getExtension(),
						art.getClassifier());
			}

			@SuppressWarnings("unchecked")
			private void printEvent(String groupId, String artId, String version, String type, String classifier) {
				RepositorySystemSession session = context.repositorySystemSession();
				List<String> depIds = (List<String>) session.getData().get("depIds");
				if (depIds == null) {
					return;
				}
				Set<String> ids = (Set<String>) session.getData()
					.computeIfAbsent("ids", () -> new HashSet<>(depIds));
				Set<String> printed = (Set<String>) session.getData()
					.computeIfAbsent("printed", HashSet::new);

				String id = coord(groupId, artId, null, null, classifier);
				if (!printed.contains(id)) {
					String coord = coord(groupId, artId, version, null, classifier);
					String pomcoord = coord(groupId, artId, version, "pom", null);
					if (ids.contains(id) || ids.contains(coord) || ids.contains(pomcoord) || Util.isVerbose()) {
						if (ids.contains(pomcoord)) {
							infoMsg("   " + pomcoord);
						} else {
							infoMsg("   " + coord);
						}
						printed.add(id);
					}
				}
			}

			private String coord(String groupId, String artId, String version, String type, String classifier) {
				String res = groupId + ":" + artId;
				if (version != null && !version.isEmpty()) {
					res += ":" + version;
				}
				if (classifier != null && !classifier.isEmpty()) {
					res += "-" + classifier;
				}
				if ("pom".equals(type)) {
					res += "@" + type;
				}

				return res;
			}
		};
	}

	private Dependency applyManagedDependencies(Dependency d, List<Dependency> managedDeps) {
		Artifact art = d.getArtifact();
		if (art.getVersion().isEmpty()) {
			Optional<Artifact> ma = managedDeps.stream()
				.map(Dependency::getArtifact)
				.filter(a -> a.getGroupId().equals(art.getGroupId())
						&& a.getArtifactId().equals(art.getArtifactId()))
				.findFirst();
			if (ma.isPresent()) {
				return new Dependency(ma.get(), d.getScope(), d.getOptional(), d.getExclusions());
			}
		}
		return d;
	}

	private List<Dependency> getManagedDependencies(RepositorySystemSession session, Dependency dependency) {
		return resolveDescriptor(session, dependency.getArtifact()).getManagedDependencies();
	}

	private ArtifactDescriptorResult resolveDescriptor(RepositorySystemSession session, Artifact artifact) {
		try {
			if (artifact.getVersion().trim().isEmpty()) {
				return new ArtifactDescriptorResult(
						new ArtifactDescriptorRequest(artifact, context.remoteRepositories(), ""));
			}
			// one must resolve version, as it may be range; reading descriptor is possible
			// only from exact versions
			VersionRangeRequest versionRangeRequest = new VersionRangeRequest().setArtifact(artifact)
				.setRepositories(
						context.remoteRepositories());
			VersionRangeResult versionRangeResult = context.repositorySystem()
				.resolveVersionRange(session, versionRangeRequest);
			if (versionRangeResult.getVersions().isEmpty()) {
				List<Exception> errors = versionRangeResult.getExceptions();
				String why = errors.stream()
					.map(ArtifactResolver::transferFailure)
					.filter(Objects::nonNull)
					.findFirst()
					.orElse(errors.isEmpty() ? null : errors.get(0).getMessage());
				why = why != null ? ": " + why : "";
				throw new ExitException(1, "Could not resolve version range: " + artifact + why);
			}
			String version = versionRangeResult.getVersions()
				.get(versionRangeResult.getVersions().size() - 1)
				.toString();
			ArtifactDescriptorRequest descriptorRequest = new ArtifactDescriptorRequest()
				.setArtifact(
						artifact.setVersion(
								version))
				.setRepositories(
						context.remoteRepositories());
			return context.repositorySystem()
				.readArtifactDescriptor(session, descriptorRequest);
		} catch (VersionRangeResolutionException | ArtifactDescriptorException ex) {
			throw new ExitException(1,
					"Could not read artifact descriptor for " + artifact + ": " + describeFailure(ex),
					ex);
		}
	}

	/**
	 * The JBang mirrors win over the settings.xml mirrors.
	 */
	static MirrorSelector mirrorSelector(@Nullable MirrorSelector jbangMirror, MirrorSelector settingsMirrors) {
		return repo -> {
			RemoteRepository mirror = jbangMirror != null ? jbangMirror.getMirror(repo) : null;
			return mirror != null ? mirror : settingsMirrors.getMirror(repo);
		};
	}

	/**
	 * Builds a selector for mirrors given as id to {@code [<mirrorOf>=]<url>}. Like
	 * Maven it first looks for a mirror whose {@code <mirrorOf>} is exactly the
	 * repository id, then takes the first matching mirror in the given order.
	 */
	static DefaultMirrorSelector toMirrorSelector(Map<String, String> mirrors) {
		DefaultMirrorSelector selector = new DefaultMirrorSelector();
		mirrors.forEach((id, spec) -> addMirror(selector, id, spec));
		return selector;
	}

	/**
	 * Parses {@code [<mirrorOf>=]<url>}, where the URL can also be a repository
	 * alias or relative path like for {@code --repos}. {@code <mirrorOf>} uses
	 * Maven's syntax and can't contain '=', so the first '=' separates it from the
	 * URL unless it is part of the URL itself (no scope given).
	 */
	private static void addMirror(DefaultMirrorSelector selector, String id, String spec) {
		String key = Settings.REPOS_MIRROR_ID.equals(id) ? Settings.CONFIG_REPOS_MIRROR
				: Settings.CONFIG_REPOS_MIRROR + "." + id;
		// same rules as Maven applies to mirror ids in settings.xml
		if (id.isEmpty() || id.equals("local") || id.matches(".*[\\\\/:\"<>|?*].*")) {
			throw ExitException.invalidInput("Invalid mirror id '" + id + "' in '" + key
					+ "', it must not be empty or 'local' and must not contain any of \\/:\"<>|?*");
		}
		String mirrorOf = "external:*";
		String url = spec.trim();
		int eq = url.indexOf('=');
		if (eq >= 0 && !url.substring(0, eq).contains("://")) {
			// unlike Maven, ignore whitespace around the comma separated tokens
			mirrorOf = Arrays.stream(url.substring(0, eq).split(","))
				.map(String::trim)
				.filter(t -> !t.isEmpty())
				.collect(Collectors.joining(","));
			url = url.substring(eq + 1).trim();
		}
		if (!url.isEmpty() && !url.contains("://")) {
			// a repository alias or relative path, like for --repos
			url = DependencyUtil.toRepoUrl(url);
		}
		if (mirrorOf.isEmpty() || !url.contains("://")) {
			throw ExitException.invalidInput(
					"Invalid " + key + " '" + spec + "', expected [<mirrorOf>=]<url, repository alias or path>");
		}
		selector.add(id, url, "default", false, false, mirrorOf, null);
	}

	/**
	 * The resolver's top-level messages don't say which repository (or mirror)
	 * failed and why, the underlying transfer error does.
	 */
	private static String describeFailure(Exception ex) {
		String failure = transferFailure(ex);
		return failure != null ? failure : ex.getMessage();
	}

	/**
	 * The message of the first failed transfer from a remote repository, which
	 * names the repository (or mirror) and why it failed.
	 */
	private static @Nullable String transferFailure(Throwable ex) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if ((t instanceof ArtifactTransferException && ((ArtifactTransferException) t).getRepository() != null)
					|| (t instanceof MetadataTransferException
							&& ((MetadataTransferException) t).getRepository() != null)) {
				return t.getMessage();
			}
		}
		return null;
	}

	/**
	 * Drops {@code user:password@} from a URL, so it can be logged.
	 */
	static String withoutUserInfo(String url) {
		return url.replaceFirst("(?<=://)[^/@]+@", "");
	}

	private static Dependency toDependency(Artifact artifact) {
		return new Dependency(artifact,
				"pom".equalsIgnoreCase(artifact.getExtension()) ? "import" : JavaScopes.COMPILE);
	}

	private Artifact toArtifact(String coord) {
		return toArtifact(MavenCoordinate.fromString(coord));
	}

	private Artifact toArtifact(MavenCoordinate coord) {
		String cls = coord.getClassifier();
		String ext = coord.getType();
		if (coord.getType() != null) {
			ArtifactType type = context.repositorySystemSession().getArtifactTypeRegistry().get(coord.getType());
			if (type != null) {
				ext = type.getExtension();
				cls = Optional.ofNullable(cls).orElse(type.getClassifier());
				return new DefaultArtifact(coord.getGroupId(), coord.getArtifactId(), cls, ext, coord.getVersion(),
						type);
			}
		}
		return new DefaultArtifact(coord.getGroupId(), coord.getArtifactId(), cls, ext, coord.getVersion());
	}

	private static ArtifactInfo toArtifactInfo(Artifact artifact) {
		MavenCoordinate coord = new MavenCoordinate(artifact.getGroupId(), artifact.getArtifactId(),
				artifact.getVersion(), artifact.getClassifier(), artifact.getExtension());
		return new ArtifactInfo(coord, artifact.getPath());
	}

	public static Path getLocalMavenRepo() {
		try (ArtifactResolver ar = Builder.create()
			.withUserSettings(true)
			.settingsXml(Settings.getMavenSettingsXmlOverride())
			.localFolder(Settings.getJBangLocalMavenRepoOverride())
			.build()) {
			return ar.context
				.repositorySystemSession()
				.getLocalRepository()
				.getBasePath();
		}
	}
}
