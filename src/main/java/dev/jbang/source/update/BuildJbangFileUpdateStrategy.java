package dev.jbang.source.update;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

class BuildJbangFileUpdateStrategy implements FileUpdateStrategy {

	@Override
	public boolean canHandle(Path file) {
		String fileName = file.getFileName().toString();
		return fileName.endsWith(".jbang");
	}

	@Override
	public void updateFile(Path file, List<String> newDeps)
			throws IOException {
		FileUpdateStrategy.requireAscii(newDeps);
		String content = FileUpdateStrategy.read(file);
		List<String> lines = new ArrayList<>();
		boolean depsAdded = false;

		for (String line : content.split("\n", -1)) {
			lines.add(line);
		}

		// Add new dependencies at the end
		for (String dep : newDeps) {
			if (!DependencyHelper.isDependencyPresent(content, dep)) {
				// Remove any existing dependency with same groupId:artifactId but different
				// version
				DependencyHelper.removeExistingDependencyWithSameGroupArtifact(lines, dep);
				// add before the empty last element that a trailing newline produces
				boolean trailingNewline = lines.size() > 1 && lines.get(lines.size() - 1).isEmpty();
				lines.add(trailingNewline ? lines.size() - 1 : lines.size(), "DEPS " + dep);
				content += "\nDEPS " + dep; // Update content for subsequent checks
				depsAdded = true;
			}
		}

		if (depsAdded) {
			String newContent = String.join("\n", lines);
			FileUpdateStrategy.write(file, newContent);
		}
	}
}
