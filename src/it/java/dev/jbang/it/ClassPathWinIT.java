package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;
import static java.lang.System.lineSeparator;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * --cp with globs, backslashes, drive letters and path lists, through the real
 * jbang.cmd and jbang.ps1 start scripts (#2904).
 */
@EnabledOnOs(OS.WINDOWS)
public class ClassPathWinIT extends BaseIT {

	@BeforeEach
	void createFiles() throws IOException {
		ClassPathFixture.create(baseDir());
	}

	@AfterEach
	void removeFiles() {
		rmrf("cpglob");
	}

	/**
	 * The native jbang.exe expands a "*" in its own arguments on Windows, also when
	 * the argument is quoted, so JBang gets "--cp lib\a.jar lib\b.jar". The tests
	 * with a glob that matches more than one file cannot pass then: #2922.
	 */
	private static void assumeNotNative() {
		assumeFalse(Boolean.parseBoolean(System.getenv("JBANG_USE_NATIVE")),
				"the native jbang.exe expands * in its arguments: #2922");
	}

	@Test
	public void shouldExpandClassPathGlobWithBackslash() {
		assumeNotNative();
		assertThat(shell("jbang --cp \"cpglob\\lib\\*.jar\" cpglob\\cpres.java")).succeeded()
			.outIsExactly("[a, b]" + lineSeparator());
	}

	@Test
	public void shouldExpandJavaStyleWildcard() {
		assumeNotNative();
		// the command of #2904
		assertThat(shell("jbang --cp \"cpglob\\lib\\*\" cpglob\\cpres.java")).succeeded()
			.outIsExactly("[a, b]" + lineSeparator());
	}

	@Test
	public void shouldExpandClassPathGlobInSubfolders() {
		assumeNotNative();
		assertThat(shell("jbang --cp \"cpglob\\lib\\**\\*.jar\" cpglob\\cpres.java")).succeeded()
			.outIsExactly("[c]" + lineSeparator());
		assertThat(shell("jbang --cp \"cpglob\\lib\\**.jar\" cpglob\\cpres.java")).succeeded()
			.outIsExactly("[a, b, c]" + lineSeparator());
	}

	@Test
	public void shouldSplitOnSemicolonAndKeepDriveLetters() {
		String lib = baseDir().resolve("cpglob").resolve("lib").toAbsolutePath().toString();
		assertThat(shell("jbang --cp \"" + lib + "\\a.jar;" + lib + "\\area\\*.jar\" cpglob\\cpres.java"))
			.succeeded()
			.outIsExactly("[a, c]" + lineSeparator());
	}

	@Test
	@Disabled("java.exe expands the glob before JBang gets it, because jbang.ps1 does not quote it: #2922")
	public void shouldExpandClassPathGlobWithPowershell() {
		System.setProperty("jbang.it.usePowershell", "true");
		try {
			// single quotes, powershell -Command drops double quotes
			assertThat(shell("jbang --cp 'cpglob\\lib\\*.jar' cpglob\\cpres.java")).succeeded()
				.outIsExactly("[a, b]" + lineSeparator());
		} finally {
			System.clearProperty("jbang.it.usePowershell");
		}
	}
}
