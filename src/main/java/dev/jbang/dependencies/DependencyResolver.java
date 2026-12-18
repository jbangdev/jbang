package dev.jbang.dependencies;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.jbang.ExitException;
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
			throw ExitException.invalidInput("Two repositories share the same ID '" + repository.getId()
					+ "'.\nUse explicit IDs to distinguish them, e.g.: 'myid=" + repo.getUrl() + "' and 'otherid="
					+ repository.getUrl() + "'.");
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
			Stream<ArtifactInfo> cpas = classPaths
				.stream()
				.flatMap(cp -> expandClassPath(cp, true).stream())
				.map(p -> new ArtifactInfo(null, p));
			List<ArtifactInfo> arts = Stream.concat(mcp.getArtifacts().stream(), cpas)
				.collect(Collectors.toList());
			return new ModularClassPath(arts);
		}
	}

	/**
	 * Turns a class path entry (from <code>--cp</code> or an alias) into the files
	 * it stands for.
	 * <ul>
	 * <li>An entry can have more than one path, joined with the path separator
	 * (<code>:</code>, or <code>;</code> on Windows), as for <code>java -cp</code>.
	 * An empty part is the current folder, as for <code>java -cp</code>.
	 * <li>A path with <code>*</code> or <code>?</code> is a glob, relative to the
	 * current folder, as for <code>//SOURCES</code>: <code>lib/*.jar</code> is the
	 * jar files in <code>lib</code>, <code>lib/**.jar</code> also the jar files in
	 * its subfolders, and <code>lib/*</code> all files in <code>lib</code>. A glob
	 * matches files, not folders. The result is sorted.
	 * <li>Other paths stay as they are.
	 * </ul>
	 * JBang does the expansion itself, and does not leave it to <code>java</code>:
	 * export, the jar manifest and <code>javac</code> argument files need the real
	 * files.
	 *
	 * @param entry the class path entry
	 * @param warn  true to warn when a glob matches no files
	 * @return the files, in order
	 */
	public static List<Path> expandClassPath(String entry, boolean warn) {
		List<Path> result = new ArrayList<>();
		// -1: keep empty parts, also at the end ("a.jar:")
		for (String part : entry.split(Pattern.quote(File.pathSeparator), -1)) {
			if (part.isEmpty()) {
				// as for java, an empty part is the current folder
				result.add(Paths.get(""));
				continue;
			}
			if (Util.isPattern(part)) {
				List<Path> files = expandGlob(part);
				if (files.isEmpty() && warn) {
					Util.warnMsg("Class path entry '" + part + "' matches no files");
				}
				result.addAll(files);
			} else {
				try {
					result.add(Paths.get(part));
				} catch (InvalidPathException e) {
					throw new ExitException(ExitException.EXIT_INVALID_INPUT,
							"Class path entry '" + part + "' is not a valid path: " + e.getMessage(), e);
				}
			}
		}
		return result;
	}

	private static List<Path> expandGlob(String pattern) {
		Path cwd = Util.getCwd();
		Path base;
		try {
			base = cwd.resolve(Util.basePathWithoutPattern(pattern));
		} catch (InvalidPathException e) {
			throw new ExitException(ExitException.EXIT_INVALID_INPUT,
					"Class path entry '" + pattern + "' is not a valid path: " + e.getMessage(), e);
		}
		if (!Files.isDirectory(base)) {
			// java ignores a class path entry that does not exist, so do not fail
			// here (Util.explode fails for a folder that does not exist)
			return Collections.emptyList();
		}
		return Util.explode(null, cwd, pattern)
			.stream()
			// no normalize(): "link/../lib" must go through the link, as the file system
			// does
			.map(cwd::resolve)
			.sorted()
			.collect(Collectors.toList());
	}
}
