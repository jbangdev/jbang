package dev.jbang.dependencies;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.jbang.source.Project;

/**
 * The dependency information of a project that a generated POM needs: the BOM
 * imports (//DEPS g:a:v@pom) and the directly declared dependencies.
 */
public class DependencyData {

	private final List<MavenCoordinate> boms;
	private final List<MavenCoordinate> directDependencies;

	private DependencyData(List<MavenCoordinate> boms, List<MavenCoordinate> directDependencies) {
		this.boms = boms;
		this.directDependencies = directDependencies;
	}

	public List<MavenCoordinate> getBoms() {
		return boms;
	}

	public List<MavenCoordinate> getDirectDependencies() {
		return directDependencies;
	}

	public static List<MavenCoordinate> extractBoms(Project project) {
		return extractBoms(Stream.of(project));
	}

	public static List<MavenCoordinate> extractBoms(Project project, List<Project> subProjects) {
		return extractBoms(Stream.concat(Stream.of(project), subProjects.stream()));
	}

	private static List<MavenCoordinate> extractBoms(Stream<Project> projects) {
		Set<String> seen = new HashSet<>();
		return projects
			.flatMap(prj -> prj.getMainSourceSet().getDependencies().stream())
			.filter(d -> d.endsWith("@pom"))
			.map(MavenCoordinate::fromString)
			.filter(c -> c.getVersion() != null && !c.getVersion().isEmpty())
			// Keep two versions of one BOM: JBang applies both, and the first one wins
			// where they manage the same dependency. Maven does the same with two imports.
			.filter(c -> seen.add(c.getManagementKey() + ":" + c.getVersion()))
			.collect(Collectors.toList());
	}

	public static List<MavenCoordinate> directDependencies(Project project) {
		return project.getMainSourceSet()
			.getDependencies()
			.stream()
			.filter(d -> !d.endsWith("@pom"))
			.filter(d -> d.contains(":"))
			.map(JitPackUtil::ensureGAV)
			.map(MavenCoordinate::fromString)
			.collect(Collectors.toList());
	}

	/**
	 * The BOMs include those of the source dependencies (sub-projects): JBang
	 * applies them when it resolves the dependencies of the project, so a
	 * dependency without a version can depend on one of them.
	 */
	public static DependencyData forProject(Project project) {
		return new DependencyData(
				extractBoms(project, project.getSubProjects()),
				directDependencies(project));
	}

	/**
	 * Adds to the project the repositories of the source dependencies that declare
	 * a BOM. An exported build imports those BOMs, so it must be able to find them.
	 */
	public static void addSubProjectBomRepositories(Project project) {
		for (Project sub : project.getSubProjects()) {
			boolean hasBom = sub.getMainSourceSet().getDependencies().stream().anyMatch(d -> d.endsWith("@pom"));
			if (!hasBom) {
				continue;
			}
			for (MavenRepo repo : sub.getRepositories()) {
				if (!project.getRepositories().contains(repo)) {
					project.addRepository(repo);
				}
			}
		}
	}

	/**
	 * The dependencies of the project as declared, plus the BOMs (g:a:v@pom) that
	 * only its source dependencies declare.
	 */
	public static List<String> declaredWithSubProjectBoms(Project project) {
		List<String> deps = new ArrayList<>(project.getMainSourceSet().getDependencies());
		for (Project sub : project.getSubProjects()) {
			for (String dep : sub.getMainSourceSet().getDependencies()) {
				if (dep.endsWith("@pom") && !deps.contains(dep)) {
					deps.add(dep);
				}
			}
		}
		return deps;
	}
}
