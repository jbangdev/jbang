package dev.jbang.source;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import dev.jbang.dependencies.DependencyResolver;
import dev.jbang.resources.ResourceRef;
import dev.jbang.util.NetUtil;
import dev.jbang.util.Util;

/**
 * This class combines source files, resources and dependencies that are
 * considered to be a single unit. Together with the information in a
 * <code>Project</code> and possibly other <code>SourceSets</code> it can be
 * turned into something that can be executed.
 */
public class SourceSet {
	private final List<ResourceRef> sources = new ArrayList<>();
	private final List<RefTarget> resources = new ArrayList<>();
	// the target in the jar of each //FILES entry, and the source that goes there
	// now
	private final Map<Path, String> sourceByTarget = new HashMap<>();
	// each folder in the jar that a //FILES entry goes into, and the first source
	// in it
	private final Map<Path, String> sourceByFolder = new HashMap<>();
	// the names in the jar that are a file and a folder, so that each one gives one
	// warning, also for a folder with many files
	private final Set<Path> fileAndFolder = new HashSet<>();
	private final List<String> dependencies = new ArrayList<>();
	private final List<String> classPaths = new ArrayList<>();
	private final List<String> compileOptions = new ArrayList<>();
	private final List<String> nativeOptions = new ArrayList<>();

	@NonNull
	public List<ResourceRef> getSources() {
		return Collections.unmodifiableList(sources);
	}

	@NonNull
	public SourceSet addSource(ResourceRef source) {
		sources.add(source);
		return this;
	}

	@NonNull
	public SourceSet addSources(Collection<ResourceRef> sources) {
		this.sources.addAll(sources);
		return this;
	}

	@NonNull
	public List<RefTarget> getResources() {
		return Collections.unmodifiableList(resources);
	}

	@NonNull
	public SourceSet addResource(RefTarget resource) {
		warnForSameTarget(resource);
		resources.add(resource);
		return this;
	}

	@NonNull
	public SourceSet addResources(Collection<RefTarget> newResources) {
		// one by one, so that each one is checked against the earlier ones, also
		// against the earlier ones in newResources
		newResources.forEach(this::addResource);
		return this;
	}

	/**
	 * Warns when a //FILES entry goes to the same place in the jar as an earlier
	 * entry with another source. The files are copied in order, so the last one is
	 * used, and the other one is lost. The same entry two times gives no warning.
	 * This compares the entries as written, so that it does not read (or download)
	 * the files.
	 */
	private void warnForSameTarget(RefTarget resource) {
		Path target = targetPath(resource);
		String source = resource.getSource().getOriginalResource();
		if (target == null || source == null) {
			return;
		}
		// a jar, as a file system, cannot have a file and a folder with the same name
		String inFolder = sourceByFolder.get(target);
		if (inFolder != null) {
			warnFileAndFolder(target, source, inFolder);
		}
		for (Path folder = target.getParent(); folder != null; folder = folder.getParent()) {
			String file = sourceByTarget.get(folder);
			if (file != null) {
				warnFileAndFolder(folder, file, source);
			}
			sourceByFolder.putIfAbsent(folder, source);
		}
		// one lookup for each entry, so that a glob with many files stays fast
		String earlierSource = sourceByTarget.put(target, source);
		if (earlierSource != null && !earlierSource.equals(source)) {
			Util.warnMsg("//FILES: '" + display(earlierSource) + "' and '" + display(source) + "' both go to '"
					+ target + "' in the jar. Only '" + display(source) + "' is used.");
		}
	}

	private void warnFileAndFolder(Path name, String fileSource, String folderSource) {
		if (fileAndFolder.add(name)) {
			Util.warnMsg("//FILES: '" + display(fileSource) + "' goes to the file '" + name + "', and '"
					+ display(folderSource) + "' goes into the folder '" + name
					+ "'. A jar cannot have a file and a folder with the same name.");
		}
	}

	// a path below the current folder is shown relative to it, other paths as they
	// are
	private static String display(String source) {
		try {
			Path p = Paths.get(source);
			Path cwd = Util.getCwd();
			if (p.isAbsolute() && p.startsWith(cwd)) {
				return cwd.relativize(p).toString();
			}
		} catch (InvalidPathException e) {
			// for example a URL on Windows
		}
		return source;
	}

	/**
	 * The path in the jar, as RefTarget.to() makes it, but without reading the
	 * file. It is a Path, so that the rules of the platform apply: on Windows a
	 * backslash and "/" are the same separator, on Linux and macOS a backslash is a
	 * character of a file name. Gives null when the name is not a valid path on
	 * this platform.
	 */
	@Nullable
	private static Path targetPath(RefTarget resource) {
		if (resource.getTarget() != null) {
			return resource.getTarget().normalize();
		}
		String source = resource.getSource().getOriginalResource();
		if (source == null) {
			return null;
		}
		try {
			if (Util.isURL(source)) {
				// the name that the download gets; a server can give another name
				// (Content-Disposition), which is only known after the download
				return Paths.get(NetUtil.downloadFileName(source));
			}
			return Paths.get(source).getFileName();
		} catch (InvalidPathException e) {
			return null;
		}
	}

	@NonNull
	public List<String> getDependencies() {
		return Collections.unmodifiableList(dependencies);
	}

	@NonNull
	public SourceSet addDependency(String dependency) {
		dependencies.add(dependency);
		return this;
	}

	@NonNull
	public SourceSet addDependencies(Collection<String> dependencies) {
		this.dependencies.addAll(dependencies);
		return this;
	}

	@NonNull
	public List<String> getClassPaths() {
		return Collections.unmodifiableList(classPaths);
	}

	@NonNull
	public SourceSet addClassPath(String classPath) {
		classPaths.add(classPath);
		return this;
	}

	@NonNull
	public SourceSet addClassPaths(Collection<String> classPaths) {
		this.classPaths.addAll(classPaths);
		return this;
	}

	@NonNull
	public List<String> getCompileOptions() {
		return Collections.unmodifiableList(compileOptions);
	}

	@NonNull
	public SourceSet addCompileOption(String option) {
		compileOptions.add(option);
		return this;
	}

	@NonNull
	public SourceSet addCompileOptions(Collection<String> options) {
		compileOptions.addAll(options);
		return this;
	}

	@NonNull
	public List<String> getNativeOptions() {
		return Collections.unmodifiableList(nativeOptions);
	}

	@NonNull
	public SourceSet addNativeOption(String option) {
		nativeOptions.add(option);
		return this;
	}

	@NonNull
	public SourceSet addNativeOptions(Collection<String> options) {
		nativeOptions.addAll(options);
		return this;
	}

	@NonNull
	public DependencyResolver updateDependencyResolver(DependencyResolver resolver) {
		return resolver.addDependencies(dependencies).addClassPaths(classPaths);
	}

	public void copyResourcesTo(Path dest) {
		for (RefTarget file : resources) {
			file.copy(dest);
		}
	}

	protected Stream<String> getStableIdInfo() {
		Stream<String> srcs = sources.stream().map(this::safeFileContents);
		Stream<String> ress = resources.stream().map(res -> safeFileContents(res.getSource()));
		return Stream.concat(srcs, ress);
	}

	private String safeFileContents(ResourceRef ref) {
		try {
			return Util.readFileContent(ref.getFile());
		} catch (Exception e) {
			return "";
		}
	}

}
