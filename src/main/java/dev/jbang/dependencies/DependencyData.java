package dev.jbang.dependencies;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import dev.jbang.source.Project;

/**
 * The dependency information of a project that a generated POM needs: the BOM
 * imports (//DEPS g:a:v@pom) and the directly declared dependencies.
 */
public class DependencyData {

	private final List<MavenCoordinate> boms;
	private final List<ArtifactInfo> directArtifacts;

	private DependencyData(List<MavenCoordinate> boms, List<ArtifactInfo> directArtifacts) {
		this.boms = boms;
		this.directArtifacts = directArtifacts;
	}

	public List<MavenCoordinate> getBoms() {
		return boms;
	}

	public List<ArtifactInfo> getDirectArtifacts() {
		return directArtifacts;
	}

	public static List<MavenCoordinate> extractBoms(Project project) {
		return project.getMainSourceSet()
			.getDependencies()
			.stream()
			.filter(d -> d.endsWith("@pom"))
			.map(MavenCoordinate::fromString)
			.filter(c -> c.getVersion() != null && !c.getVersion().isEmpty())
			.collect(Collectors.toList());
	}

	public static List<ArtifactInfo> filterDirectArtifacts(Project project, List<ArtifactInfo> allArtifacts) {
		List<String> deps = project.getMainSourceSet().getDependencies();
		Set<String> directDepKeys = deps.stream()
			.filter(d -> !d.endsWith("@pom"))
			.map(d -> MavenCoordinate.fromString(d).getManagementKey())
			.collect(Collectors.toSet());
		return allArtifacts.stream()
			.filter(a -> directDepKeys.contains(a.getCoordinate().getManagementKey()))
			.collect(Collectors.toList());
	}

	public static DependencyData forProject(Project project, List<ArtifactInfo> allArtifacts) {
		return new DependencyData(
				extractBoms(project),
				filterDirectArtifacts(project, allArtifacts));
	}
}
