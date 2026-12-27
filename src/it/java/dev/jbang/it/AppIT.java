package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static java.lang.System.lineSeparator;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import io.qameta.allure.Description;

public class AppIT extends AbstractHelpBaseIT {

	@Test
	@EnabledOnOs({ OS.LINUX, OS.MAC })
	void offlineReinstallImmediatelyRunsUpdatedJar(@TempDir Path home) throws IOException {
		Path bin = Files.createDirectory(home.resolve("bin"));
		Path launcher = Files.writeString(bin.resolve("jbang"), "old launcher");
		Files.writeString(bin.resolve("jbang.jar"), "old jar");
		Path fallback = Files.writeString(bin.resolve("jbang.bin"), "#!/bin/sh\necho stale-native\n");
		assertTrue(fallback.toFile().setExecutable(true));
		Path notes = Files.writeString(bin.resolve("jbang.notes"), "keep me");

		Map<String, String> env = new HashMap<>(baseEnv);
		env.put("JBANG_DIR", home.toString());
		env.put("JBANG_CACHE_DIR", home.resolve("cache").toString());
		env.put("JBANG_USE_NATIVE", "false");
		env.put("PATH", bin + File.pathSeparator + env.get("PATH"));
		String source = Path.of("build/install/jbang/bin/jbang").toAbsolutePath().toString();
		CommandResult version = run(home, env, List.of(source, "--offline", "version"));
		assertThat(version).succeeded();
		assertThat(run(home, env, List.of(source, "--offline", "app", "install", "--force", "jbang"))).succeeded();

		assertTrue(Files.isExecutable(launcher));
		assertFalse(Files.exists(fallback));
		assertEquals("keep me", Files.readString(notes));
		env.put("JBANG_USE_NATIVE", "true");
		assertThat(run(home, env, List.of(launcher.toString(), "--offline", "version"))).succeeded()
			.outIsExactly(version.out());
	}

	// Scenario: check quotes are kept when wrapped with quotes
	// * command('jbang app install --force --name jbang-itest-app-quote echo.java')
	// When command('$JBANG_DIR/bin/jbang-itest-app-quote \'foo *\'')
	// Then match out == "0:foo *\n"
	@Test
	@DisabledOnOs(OS.WINDOWS)
	@Description("check quotes are kept when wrapped with quotes")
	public void shouldKeepQuotes() {
		assertThat(shell("jbang app install --force --name jbang-itest-app-quote echo.java")).succeeded();
		assertThat(shell("$JBANG_DIR/bin/jbang-itest-app-quote 'foo *'")).succeeded()
			.outIsExactly(
					"0:foo *" + lineSeparator());
	}

	// Scenario: check quotes are kept when wrapped with quotes
	// * command('jbang app install --force --name jbang-itest-app-quote echo.java')
	// When command('%JBANG_DIR%\\bin\\jbang-itest-app-quote.cmd "foo *"')
	// Then match out == "0:foo *\n"
	@Test
	@EnabledOnOs(OS.WINDOWS)
	public void shouldKeepQuotesWindows() {
		assertThat(shell("jbang app install --force --name jbang-itest-app-quote echo.java")).succeeded();
		assertThat(shell(
				"%JBANG_DIR%\\bin\\jbang-itest-app-quote.cmd \"foo *\"" + lineSeparator()))
			.succeeded()
			.outIsExactly("0:foo *"
					+ lineSeparator());
	}

	// Scenario: app install with -D should keep -D attached to property name
	// Regression test for https://github.com/jbangdev/jbang/issues/2564
	@Test
	@DisabledOnOs(OS.WINDOWS)
	@Description("app install with -D should produce -Dkey=value (no space) in wrapper script")
	public void shouldKeepSystemPropertyAttached() {
		assertThat(shell("jbang app install --force --name jbang-itest-app-sysprop"
				+ " -Djavafx.preview=true -Dcamel.jbang.version=4.21.0 printjvmargs.java"))
			.succeeded();
		assertThat(shell("$JBANG_DIR/bin/jbang-itest-app-sysprop"))
			.succeeded()
			.outContains("JVMARG:-Djavafx.preview=true")
			.outContains("JVMARG:-Dcamel.jbang.version=4.21.0");
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	@Description("app install with -D should produce -Dkey=value (no space) in wrapper scripts on Windows")
	public void shouldKeepSystemPropertyAttachedWindows() {
		assertThat(shell("jbang app install --force --name jbang-itest-app-sysprop"
				+ " -Djavafx.preview=true -Dcamel.jbang.version=4.21.0 printjvmargs.java"))
			.succeeded();
		assertThat(shell("%JBANG_DIR%\\bin\\jbang-itest-app-sysprop.cmd"))
			.succeeded()
			.outContains("JVMARG:-Djavafx.preview=true")
			.outContains("JVMARG:-Dcamel.jbang.version=4.21.0");
	}

	@Override
	protected String commandName() {
		return "app";
	}
}