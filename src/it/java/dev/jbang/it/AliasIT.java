package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class AliasIT extends AbstractHelpBaseIT {

	// Scenario: No properties should be displayed for an alias having none
	// When command('jbang alias add -f ' + scratch + ' echo.java')
	// * match exit == 0
	// Then command('jbang alias list -f ' + scratch)
	// * match exit == 0
	// * match out !contains "Properties"
	// Then command('jbang alias remove -f ' + scratch + ' echo')
	// * match exit == 0
	@Test
	public void shouldAddAlias() {
		assertThat(shell("jbang alias add -f " + scratch() + " echo.java")).succeeded();
		assertThat(shell("jbang alias list -f " + scratch())).succeeded().outNotContains("Properties");
		assertThat(shell("jbang alias remove -f " + scratch() + " echo")).succeeded();
	}

	private static void linkDirectory(Path link, Path project) {
		try {
			Files.createSymbolicLink(link, project);
		} catch (UnsupportedOperationException | IOException e) {
			assumeTrue(false, "symlinks not supported here: " + e);
		}
	}

	@Test
	void shouldDiscoverNewUserCatalogUnderTheSamePath(@TempDir Path root) throws IOException {
		Path project = Files.createDirectories(root.resolve("real/deep"));
		Path link = root.resolve("linked-project");
		linkDirectory(link, project);
		Files.copy(baseDir().resolve("echo.java"), project.getParent().resolve("echo.java"));
		Map<String, String> env = new HashMap<>(baseEnv);
		env.put("JBANG_LOCAL_ROOT", root.toRealPath().toString());
		env.put("JBANG_DIR", link.resolve(".jbang").toString());
		assertThat(run(project, env, prefixShellArgs(Collections.singletonList(
				"jbang alias add --name outside ../echo.java"))))
			.succeeded();
		assertTrue(Files.isRegularFile(project.resolve(".jbang/jbang-catalog.json")));
		assertThat(run(project, env, prefixShellArgs(Collections.singletonList(
				"jbang run --fresh outside rediscovered"))))
			.succeeded()
			.outContains("rediscovered");
	}

	@Test
	void shouldAddAndRunAliasWithBaseRef(@TempDir Path project) throws IOException {
		Path scripts = Files.createDirectory(project.resolve("scripts"));
		Files.copy(baseDir().resolve("echo.java"), scripts.resolve("echo.java"));
		Files.writeString(project.resolve("echo.java"), "not the script");
		Files.writeString(project.resolve("jbang-catalog.json"), "{\"base-ref\":\"scripts\"}");
		assertThat(run(project, baseEnv, prefixShellArgs(Collections.singletonList(
				"jbang alias add --name frombase ./scripts/echo.java"))))
			.succeeded();
		assertThat(run(project, baseEnv, prefixShellArgs(Collections.singletonList(
				"jbang run --fresh frombase resolved"))))
			.succeeded()
			.outContains("resolved");
	}

	@Test
	void shouldRunAliasAfterMovingProject() throws IOException {
		Path project = Files.createDirectory(scratch().resolve("project"));
		Files.createDirectory(project.resolve(".jbang"));
		linkDirectory(scratch().resolve("link"), project);
		Files.copy(baseDir().resolve("echo.java"), project.resolve("echo.java"));
		assertThat(run(project, baseEnv, prefixShellArgs(Collections.singletonList(
				"jbang alias add -f ../link/.jbang --name moved-echo ./echo.java"))))
			.succeeded();

		Path moved = Files.move(project, scratch().resolve("moved"));
		assertThat(run(moved, baseEnv, prefixShellArgs(Collections.singletonList(
				"jbang run --fresh moved-echo relocated"))))
			.succeeded()
			.outContains("relocated");
	}

	@Override
	protected String commandName() {
		return "alias";
	}
}