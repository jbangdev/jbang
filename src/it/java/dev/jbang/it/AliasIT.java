package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.jbang.catalog.Catalog;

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

	@ParameterizedTest
	@ValueSource(strings = { "", "--global" })
	void shouldRunAliasThroughLocalAndUserCatalog(String option, @TempDir Path root) throws IOException {
		Path project = Files.createDirectories(root.resolve("real/deep"));
		Path link = root.resolve("linked-project");
		linkDirectory(link, project);
		Files.copy(baseDir().resolve("echo.java"), project.getParent().resolve("echo.java"));
		Map<String, String> env = new HashMap<>(baseEnv);
		env.put("JBANG_LOCAL_ROOT", root.toRealPath().toString());
		env.put("JBANG_DIR", link.resolve(".jbang").toString());
		assertThat(run(project, env, prefixShellArgs(Collections.singletonList(
				"jbang alias add " + option + " --name outside ../echo.java"))))
			.succeeded();
		assertTrue(Files.isRegularFile(project.resolve(".jbang/jbang-catalog.json")));
		// Both creation orders must use the configured path after discovery.
		String other = option.isEmpty() ? "--global" : "";
		assertThat(run(project, env, prefixShellArgs(Collections.singletonList(
				"jbang alias add " + other + " --name second ../echo.java"))))
			.succeeded();
		Catalog catalog = Catalog.get(link.resolve(".jbang"));
		for (String alias : new String[] { "outside", "second" }) {
			assertFalse(Path.of(catalog.aliases.get(alias).scriptRef()).isAbsolute(), "Keep references relative");
		}
		for (Path cwd : new Path[] { project, root }) {
			for (String alias : new String[] { "outside", "second" }) {
				assertThat(run(cwd, env, prefixShellArgs(Collections.singletonList(
						"jbang run --fresh " + alias + " rediscovered"))))
					.succeeded()
					.outContains("rediscovered");
			}
		}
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