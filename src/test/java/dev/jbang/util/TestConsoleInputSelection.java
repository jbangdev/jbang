package dev.jbang.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;

/**
 * Tests for ConsoleInput input-source selection (issue #608).
 *
 * When jbang is run via a piped installer (curl ... | bash -s -- url), bash
 * sets JBANG_STDIN_NOTTY=true because its own stdin is the pipe. Java must not
 * read from that pipe; it must fall back to /dev/tty (Linux/Mac) or give a
 * clear error (Windows / headless).
 */
public class TestConsoleInputSelection extends BaseTest {

	@Test
	void haveConsoleIsTrueWhenEnvVarIsAbsent() {
		environmentVariables.clear(Util.JBANG_STDIN_NOTTY);
		assertThat(Util.haveConsole(), is(true));
	}

	@Test
	void haveConsoleIsFalseWhenEnvVarIsTrue() {
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "true");
		assertThat(Util.haveConsole(), is(false));
	}

	@Test
	void haveConsoleIsTrueWhenEnvVarIsFalse() {
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "false");
		assertThat(Util.haveConsole(), is(true));
	}

	@Test
	void haveConsoleIsFalseWhenEnvVarIsTrueUpperCase() {
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "True");
		assertThat(Util.haveConsole(), is(false));
	}

	/** Returns true only if /dev/tty can actually be opened as an input stream. */
	private static boolean ttyUsable() {
		try (InputStream is = Files.newInputStream(Paths.get("/dev/tty"))) {
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * When stdin is known to be a pipe (JBANG_STDIN_NOTTY=true) and /dev/tty is not
	 * usable (CI/headless), ConsoleInput.get() must return null.
	 */
	@Test
	void consoleInputGetReturnsNullWhenPipedAndNoTty() {
		assumeTrue(!Util.isWindows(), "TTY check is Linux/Mac only");
		assumeTrue(!ttyUsable(), "Skipped: /dev/tty is usable on this machine");
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "true");
		assertThat(ConsoleInput.get(1, 1, TimeUnit.SECONDS), is(nullValue()));
	}

	/**
	 * When stdin is known to be a pipe (JBANG_STDIN_NOTTY=true) and /dev/tty IS
	 * usable, ConsoleInput.get() must return a non-null tty-based ConsoleInput.
	 */
	@Test
	void consoleInputGetReturnsTtyWhenPipedAndTtyAvailable() {
		assumeTrue(!Util.isWindows(), "TTY check is Linux/Mac only");
		assumeTrue(ttyUsable(), "Skipped: /dev/tty is not usable on this machine");
		environmentVariables.set(Util.JBANG_STDIN_NOTTY, "true");
		assertThat(ConsoleInput.get(1, 1, TimeUnit.SECONDS) != null, equalTo(true));
	}
}
