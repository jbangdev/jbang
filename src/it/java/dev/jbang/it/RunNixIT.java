package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

@DisabledOnOs(OS.WINDOWS)
public class RunNixIT extends BaseIT {

// 	Feature: run on non-windows

// Background:
//   * if (windows) karate.abort()

// Scenario: as code option 2
//   * command('jbang --code "$(cat helloworld.java)" jbangtest')
//   * match err == "[jbang] Building jar for helloworld.java...\n"
//   * match out == "Hello jbangtest\n"
	@Test
	public void shouldRunAsCodeOption2() {
		assertThat(shell("jbang --code \"$(cat helloworld.java)\" jbangtest"))
			.errContains(
					"[jbang] Building jar for helloworld.java...\n")
			.outIsExactly("Hello jbangtest\n");
	}

// Scenario: as code option 3
//   * command('jbang "--code=$(cat helloworld.java)" jbangtest')
//   * match err == "[jbang] Building jar for helloworld.java...\n"
//   * match out == "Hello jbangtest\n"
	@Test
	public void shouldRunAsCodeOption3() {
		// TODO: fresh should not be needed. isolation issue.
		assertThat(shell("jbang --fresh \"--code=$(cat helloworld.java)\" jbangtest"))
			.errIsExactly(
					"[jbang] Building jar for helloworld.java...\n")
			.outIsExactly(
					"Hello jbangtest\n");
	}

	private static final String PID_SCRIPT = "class pidcheck {\n"
			+ "    public static void main(String... args) {\n"
			// RuntimeMXBean name is "<pid>@<host>"; ProcessHandle needs Java 9+ and the IT
			// matrix runs Java 8
			+ "        System.out.println(\"java=\" + java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split(\"@\")[0]);\n"
			+ "        System.exit(3);\n"
			+ "    }\n"
			+ "}\n";

	private void writeExecutableScript(String name, String header) throws IOException {
		Files.write(baseDir().resolve(name), (header + "\n" + PID_SCRIPT).getBytes());
		assertThat(shell("chmod +x " + name)).succeeded();
	}

	// The process started for the script becomes java itself, so signals sent to
	// it (timeout, kill, CI cancellation) reach java instead of a waiting shell
	@Test
	public void shouldExecJavaWithExecHeader() throws IOException {
		writeExecutableScript("execheader.java", "///usr/bin/env true; exec jbang \"$0\" \"$@\"");
		assertThat(shell("./execheader.java & bg=$!; wait $bg; rc=$?; echo \"script=$bg\"; exit $rc"))
			.exitedWith(3)
			.outMatches(Pattern.compile("(?s)java=(\\d+)\\s+script=\\1\\s*"));
	}

	@Test
	public void shouldStillRunWithOlderHeader() throws IOException {
		writeExecutableScript("oldheader.java", "///usr/bin/env jbang \"$0\" \"$@\" ; exit $?");
		assertThat(shell("./oldheader.java"))
			.exitedWith(3)
			.outMatches(Pattern.compile("java=\\d+\\s*"));
	}

	@Test
	public void shouldNotLeaveVariables() {
		assertThat(shell("jbang run -c \"System.exit(0)\" ; echo $JBANG_RUNTIME_SHELL"))
			.outMatches(Pattern.compile("\\s*"));
	}

}
