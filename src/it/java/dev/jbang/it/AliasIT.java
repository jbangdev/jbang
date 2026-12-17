package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Test;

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

	@Test
	void shouldRunAliasAfterMovingProject() throws IOException {
		Path project = Files.createDirectory(scratch().resolve("project"));
		Path catalog = Files.createDirectory(project.resolve(".jbang"));
		try {
			Files.createSymbolicLink(scratch().resolve("link"), catalog);
		} catch (IOException | UnsupportedOperationException e) {
			assumeTrue(false, "symlinks not supported here: " + e);
		}
		Files.copy(baseDir().resolve("echo.java"), project.resolve("echo.java"));
		assertThat(run(project, baseEnv, prefixShellArgs(Collections.singletonList(
				"jbang alias add -f ../link --name moved-echo ./echo.java"))))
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