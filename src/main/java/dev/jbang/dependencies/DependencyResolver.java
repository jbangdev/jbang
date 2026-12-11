package dev.jbang.dependencies;

import java.io.File;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.jbang.util.Util;

public class DependencyResolver {
	private final Set<MavenRepo> repositories;
	private final Set<String> dependencies;
	private final Set<String> classPaths;

	public DependencyResolver() {
		repositories = new LinkedHashSet<>();
		dependencies = new LinkedHashSet<>();
		classPaths = new LinkedHashSet<>();
	}

	public DependencyResolver addRepository(MavenRepo repository) {
		MavenRepo repo = repositories.stream()
			.filter(r -> r.getId().equals(repository.getId()))
			.findFirst()
			.orElse(null);
		if (repo != null && !repo.getUrl().equals(repository.getUrl())) {
			throw new IllegalArgumentException("Repository with duplicate id and different url: "
					+ repository + " vs " + repo);
		}
		if (repo == null) {
			repositories.add(repository);
		}
		return this;
	}

	public DependencyResolver addRepositories(List<MavenRepo> repositories) {
		for (MavenRepo repo : repositories) {
			addRepository(repo);
		}
		return this;
	}

	public DependencyResolver addDependency(String dependency) {
		dependencies.add(dependency);
		return this;
	}

	public DependencyResolver addDependencies(List<String> dependencies) {
		this.dependencies.addAll(dependencies);
		return this;
	}

	public DependencyResolver addClassPath(String classPath) {
		classPaths.add(classPath);
		return this;
	}

	public DependencyResolver addClassPaths(List<String> classPaths) {
		for (String cp : classPaths) {
			addClassPath(cp);
		}
		return this;
	}

	public ModularClassPath resolve() {
		ModularClassPath mcp = DependencyUtil.resolveDependencies(
				new ArrayList<>(dependencies), new ArrayList<>(repositories),
				Util.isOffline(), Util.isIgnoreTransitiveRepositories(), Util.isFresh(), !Util.isQuiet(),
				Util.downloadSources());
		if (classPaths.isEmpty()) {
			return mcp;
		} else {
			// WARN need File here because it's more lenient about paths than Path!
			Stream<ArtifactInfo> cpas = classPaths
				.stream()
				.flatMap(DependencyResolver::expandClassPath)
				.map(p -> new ArtifactInfo(null, p));
			List<ArtifactInfo> arts = Stream.concat(mcp.getArtifacts().stream(), cpas)
				.collect(Collectors.toList());
			return new ModularClassPath(arts);
		}
	}

	/**
	 * Turns a class path entry into paths. An entry ending in "*" is a wildcard
	 * that stands for every jar file in that folder, as it does for the java
	 * launcher; it cannot be turned into a Path on Windows, so it is expanded here.
	 */
	static Stream<Path> expandClassPath(String entry) {
		if (entry.equals("*") || entry.endsWith("/*") || entry.endsWith(File.separator + "*")) {
			File dir = new File(entry.substring(0, entry.length() - 1));
			if (entry.equals("*")) {
				dir = new File(".");
			}
			File[] jars = dir.listFiles(f -> f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".jar"));
			if (jars == null) {
				return Stream.empty();
			}
			Arrays.sort(jars);
			return Arrays.stream(jars).map(File::toPath);
		}
		// WARN need File here because it's more lenient about paths than Path!
		return Stream.of(new File(entry).toPath());
	}
}
