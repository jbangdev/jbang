package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * --cp with globs and path lists, through the real bash start script.
 */
@DisabledOnOs(OS.WINDOWS)
public class ClassPathIT extends BaseIT {

	@BeforeEach
	void createFiles() throws IOException {
		ClassPathFixture.create(baseDir());
	}

	@AfterEach
	void removeFiles() {
		rmrf("cpglob");
	}

	@Test
	public void shouldExpandClassPathGlob() {
		assertThat(shell("jbang --cp 'cpglob/lib/*.jar' cpglob/cpres.java")).succeeded().outIsExactly("[a, b]\n");
	}

	@Test
	public void shouldExpandClassPathGlobInSubfolders() {
		assertThat(shell("jbang --cp 'cpglob/lib/**.jar' cpglob/cpres.java")).succeeded()
			.outIsExactly("[a, b, c]\n");
	}

	@Test
	public void shouldUseAllFilesForStar() {
		// lib/* is all files, also notes.txt, which java ignores on the class path
		assertThat(shell("jbang --cp 'cpglob/lib/*' cpglob/cpres.java")).succeeded().outIsExactly("[a, b]\n");
	}

	@Test
	public void shouldSplitClassPathEntryOnPathSeparator() {
		assertThat(shell("jbang --cp 'cpglob/lib/a.jar:cpglob/lib/area/*.jar' cpglob/cpres.java")).succeeded()
			.outIsExactly("[a, c]\n");
	}

	@Test
	public void shouldWarnForGlobWithoutMatch() {
		assertThat(shell("jbang --cp 'cpglob/none/*.jar' --cp cpglob/lib/b.jar cpglob/cpres.java")).succeeded()
			.outIsExactly("[b]\n")
			.errContains("Class path entry 'cpglob/none/*.jar' matches no files");
	}
}
