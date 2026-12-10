package dev.jbang.source.update;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

class JavaFileUpdateStrategy implements FileUpdateStrategy {

	@Override
	public boolean canHandle(Path file) {
		String fileName = file.getFileName().toString();
		return fileName.endsWith(".java") || fileName.endsWith(".jbang");
	}

	@Override
	public void updateFile(Path file, List<String> newDeps)
			throws IOException {
		FileUpdateStrategy.requireAscii(newDeps);
		String content = FileUpdateStrategy.read(file);
		List<String> lines = new ArrayList<>();
		boolean depsAdded = false;
		int lastDepsIndex = -1;

		// Find the last existing DEPS line
		String[] contentLines = content.split("\n", -1);
		for (int i = 0; i < contentLines.length; i++) {
			String line = contentLines[i];
			lines.add(line);

			if (line.trim().startsWith("//DEPS ")) {
				lastDepsIndex = i;
			}
		}

		// Insert new dependencies after the last DEPS line, or after the /// line if no
		// DEPS exist
		int insertIndex;
		if (lastDepsIndex >= 0) {
			// Insert after the last existing DEPS line
			insertIndex = lastDepsIndex + 1;
		} else if (!lines.isEmpty() && lines.get(0).trim().startsWith("///")) {
			// Insert after the first line (/// env /bang line)
			insertIndex = 1;
		} else {
			// Insert at the beginning
			insertIndex = 0;
		}

		for (String dep : newDeps) {
			if (!DependencyHelper.isDependencyPresent(content, dep)) {
				// Remove any existing dependency with same groupId:artifactId but different
				// version
				DependencyHelper.removeExistingDependencyWithSameGroupArtifact(lines, dep);
				lines.add(insertIndex, "//DEPS " + dep);
				content += "\n//DEPS " + dep; // Update content for subsequent checks
				depsAdded = true;
				insertIndex++; // Move insertion point for next dependency
			}
		}

		if (depsAdded) {
			String newContent = String.join("\n", lines);
			FileUpdateStrategy.write(file, newContent);
		}
	}
}
