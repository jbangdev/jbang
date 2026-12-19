package dev.jbang.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

import dev.jbang.util.Util;

/**
 * Functional test for the bootstrap JDK install in jbang.ps1, specifically that
 * renaming jdks\&lt;version&gt;.tmp to its final name survives a handle briefly
 * held on a file inside it. That is what happens in the wild: the image
 * mappings of the just-run javac validation are released asynchronously by
 * Windows (and AV scanners open freshly written files), so an immediate rename
 * can lose that race. The fake JDK's javac stub deterministically recreates the
 * condition by leaving a background process holding an exclusively-opened file
 * inside the .tmp dir for a few seconds.
 *
 * See https://github.com/jbangdev/jbang/issues/2374
 */
class TestScriptJdkBootstrap extends AbstractScriptTest {

	/**
	 * Creates a fake JDK zip as served by the Disco API: a top-level folder (which
	 * the script flattens) with a bin\javac.bat that passes the script's validation
	 * but leaves a background process holding an open file inside the extraction
	 * dir for ~3 seconds after it returns.
	 */
	private byte[] createFakeJdkZip() throws Exception {
		// The locker must be started fully detached (fresh stdio via
		// Start-Process); if it inherits javac's output pipe, the calling
		// PowerShell waits for the locker to exit before renaming and the
		// lock is gone by then. The bounded wait makes javac return once
		// the lock is actually held.
		String javacBat = "@echo off\r\n"
				+ "del \"%~dp0lock.tmp\" >nul 2>&1\r\n"
				+ "set \"JBANG_TEST_BIN=%~dp0\"\r\n"
				+ "powershell -NoProfile -Command \"Start-Process -WindowStyle Hidden powershell"
				+ " -WorkingDirectory $env:JBANG_TEST_BIN -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File','locker.ps1';"
				+ " $lock=Join-Path $env:JBANG_TEST_BIN 'lock.tmp';"
				+ " for ($i=0; $i -lt 200 -and !(Test-Path -LiteralPath $lock); $i++) { Start-Sleep -Milliseconds 50 }\"\r\n"
				+ "echo javac 17.0.1\r\n"
				+ "exit /b 0\r\n";
		String lockerPs1 = "$f=[IO.File]::Open(\"$PSScriptRoot\\lock.tmp\",'Create','ReadWrite','None')\n"
				+ "Start-Sleep -Seconds 3\n"
				+ "$f.Close()\n";
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(baos)) {
			zip.putNextEntry(new ZipEntry("jdk-17.0.1/bin/javac.bat"));
			zip.write(javacBat.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("jdk-17.0.1/bin/locker.ps1"));
			zip.write(lockerPs1.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("jdk-17.0.1/release"));
			zip.write("JAVA_VERSION=\"17.0.1\"\n".getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		return baos.toByteArray();
	}

	@Test
	void bashUsesSeparateJdkCacheWhenSettingDefaultFails() throws Exception {
		requireBash();
		assumeTrue(!Util.isWindows() && isCommandAvailable("tar") && isCommandAvailable("curl"));
		Path bin = Files.createDirectories(tempSubDir("launcher"));
		Files.copy(BASH_SCRIPT, bin.resolve("jbang"));
		Files.createFile(bin.resolve("jbang.jar"));
		Map<String, String> env = baseBashEnv("jdk-cache");
		Path jdks = tempSubDir("local JDKs");
		env.put("JBANG_CACHE_DIR_JDKS", jdks.toString());
		env.put("JBANG_DEFAULT_JAVA_VERSION", "17");
		env.put("JBANG_JDK_DOWNLOAD_BASEURL", wm.baseUrl());

		Path java = Files.createDirectories(bin.resolve(Util.isMac() ? "jdk/Contents/Home/bin" : "jdk/bin"))
			.resolve("java");
		Files.writeString(java, "#!/bin/sh\nif [ \"$3 $4\" = 'jdk default' ]; then exit 4; fi\necho \"$JAVA_HOME\"\n");
		assertTrue(java.toFile().setExecutable(true));
		RunResult tar = runProcess(
				List.of("tar", "czf", bin.resolve("jdk.tar.gz").toString(), "-C", bin.toString(), "jdk"), env);
		assertEquals(0, tar.exitCode, tar.stderr);
		wm.stubFor(get(urlPathEqualTo("/disco/v3.0/directuris"))
			.willReturn(aResponse().withBody(Files.readAllBytes(bin.resolve("jdk.tar.gz")))));

		// Shadow the system javac so the launcher has to bootstrap.
		List<String> cmd = List.of("bash", "-c", "javac() { :; }; source \"$0\" version",
				bin.resolve("jbang").toString());
		RunResult result = runProcess(cmd, env);
		assertEquals(0, result.exitCode, result.stderr);
		assertTrue(result.stderr.contains("Could not set the default JDK"), result.stderr);
		assertTrue(Files.isRegularFile(jdks.resolve("bootstrap-jdk.tar.gz")));
		assertFalse(Files.exists(Paths.get(env.get("JBANG_CACHE_DIR"), "bootstrap-jdk.tar.gz")));
		assertEquals(jdks.resolve("17").toString(), result.stdout.trim());
		assertEquals(jdks.resolve("17").toString(), runProcess(cmd, env).stdout.trim());
	}

	@Test
	void bashRejectsInsecureJdkMirrors() throws Exception {
		requireBash();
		checkInsecureMirrors(bashCmd("version"), baseBashEnv("mirror"));
	}

	@Test
	void powerShellRejectsInsecureJdkMirrors() throws Exception {
		requirePowerShell();
		checkInsecureMirrors(psCmd("version"), basePsEnv("mirror"));
	}

	private void checkInsecureMirrors(List<String> command, Map<String, String> env) throws Exception {
		env.put("JBANG_DOWNLOAD_BASEURL", wm.baseUrl());
		env.put("JBANG_DOWNLOAD_RETRY", "0");
		for (String url : List.of("http://mirror.invalid", "http://localhost.example.org",
				"http://127.0.0.1:8080@mirror.invalid", "file:///tmp/jdk")) {
			env.put("JBANG_JDK_DOWNLOAD_BASEURL", url);
			RunResult result = runProcess(command, env);
			assertTrue(result.exitCode != 0, url);
			assertTrue(result.stderr.contains("JBANG_JDK_DOWNLOAD_BASEURL"), url + ": " + result.stderr);
		}
	}

	@Test
	void cmdPreservesSpecialCharactersInJdkCache() throws Exception {
		assumeTrue(Util.isWindows());
		Path bin = Files.createDirectories(tempSubDir("cmd-jdk"));
		Files.copy(PS1_SCRIPT.resolveSibling("jbang.cmd"), bin.resolve("jbang.cmd"));
		Files.createFile(bin.resolve("jbang.jar"));
		Path jdks = tempSubDir("cache&!local!jdks");
		Path java = Files.createDirectories(jdks.resolve("17/bin")).resolve("java.exe");
		Path cmd = Paths.get(System.getenv("ComSpec"));
		Files.copy(cmd, java);
		Map<String, String> env = basePsEnv("cmd-jdk");
		env.keySet().removeIf("Path"::equalsIgnoreCase);
		env.put("Path", cmd.getParent().toString());
		env.put("JBANG_CACHE_DIR_JDKS", jdks.toString());
		env.put("JBANG_DEFAULT_JAVA_VERSION", "17");
		// Use cmd.exe as a stand-in for java.exe to echo the launch arguments.
		env.put("JBANG_JAVA_OPTIONS", "/d /c echo");
		RunResult result = runProcess(List.of("cmd.exe", "/d", "/c", bin.resolve("jbang.cmd").toString(), "version"),
				env);
		assertEquals(0, result.exitCode, result.stderr);
		assertTrue(result.stdout.contains("jbang.jar"), result.stdout + result.stderr);
	}

	@Test
	void cmdReportsMissingCachedJava() throws Exception {
		assumeTrue(Util.isWindows());
		Path bin = Files.createDirectories(tempSubDir("cmd-missing-java"));
		Files.copy(PS1_SCRIPT.resolveSibling("jbang.cmd"), bin.resolve("jbang.cmd"));
		Files.createFile(bin.resolve("jbang.jar"));
		Map<String, String> env = basePsEnv("cmd-missing-java");
		env.keySet().removeIf("Path"::equalsIgnoreCase);
		env.put("Path", Paths.get(System.getenv("ComSpec")).getParent().toString());
		env.put("JBANG_DEFAULT_JAVA_VERSION", "17");
		Path home = Files.createDirectories(Paths.get(env.get("JBANG_CACHE_DIR"), "jdks", "17"));
		RunResult result = runProcess(List.of("cmd.exe", "/d", "/c", bin.resolve("jbang.cmd").toString(), "version"),
				env);
		assertEquals(1, result.exitCode, result.stderr);
		assertTrue(result.stderr.contains("Missing Java executable"), result.stderr);
		assertTrue(result.stderr.contains(home.resolve("bin/java.exe").toString()), result.stderr);
	}

	@Test
	void powerShellContinuesWhenNativeErrorsArePromoted() throws Exception {
		assumeTrue(!Util.isWindows(), "Uses a shell script as java.exe");
		requirePowerShell();
		Path bin = Files.createDirectories(tempSubDir("native-error"));
		Files.copy(PS1_SCRIPT, bin.resolve("jbang.ps1"));
		Files.createFile(bin.resolve("jbang.jar"));
		ByteArrayOutputStream archive = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(archive)) {
			zip.putNextEntry(new ZipEntry("jdk/bin/javac.ps1"));
			zip.write("& /bin/chmod +x \"$PSScriptRoot/java.exe\"".getBytes(StandardCharsets.UTF_8));
			zip.putNextEntry(new ZipEntry("jdk/bin/java.exe"));
			zip.write("#!/bin/sh\ncase \"$*\" in *'jdk default'*) exit 4;; esac\necho launched\n"
				.getBytes(StandardCharsets.UTF_8));
		}
		wm.stubFor(get(urlPathEqualTo("/disco/v3.0/directuris"))
			.willReturn(aResponse().withBody(archive.toByteArray())));
		Map<String, String> env = basePsEnv("native-error");
		// A wildcard probe of config[1] would pick up this sibling's JDK.
		env.put("JBANG_DIR", tempSubDir("config[1]").toString());
		Files.createFile(Files.createDirectories(tempSubDir("config1/currentjdk/bin")).resolve("javac.exe"));
		env.put("JBANG_JDK_DOWNLOAD_BASEURL", wm.baseUrl());
		env.put("JBANG_TEST_SCRIPT", bin.resolve("jbang.ps1").toString());
		String command = "$env:PATH=$PSHOME; $PSNativeCommandUseErrorActionPreference=$true; & $env:JBANG_TEST_SCRIPT version";
		RunResult result = runProcess(List.of(psCommand, "-NoProfile", "-Command", command), env);
		assertEquals(0, result.exitCode, result.stderr);
		assertTrue(result.stderr.contains("Could not set the default JDK"), result.stderr);
		assertTrue(result.stdout.contains("launched"), result.stdout + result.stderr);
	}

	@Test
	void testPermanentRenameFailureCanBeCaughtByCaller() throws Exception {
		requirePowerShell();
		Path bin = tempSubDir("bin-rename-failure");
		Files.createDirectories(bin);
		Files.copy(PS1_SCRIPT, bin.resolve("jbang.ps1"));
		Files.createFile(bin.resolve("jbang.jar"));
		ByteArrayOutputStream archive = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(archive)) {
			zip.putNextEntry(new ZipEntry("jdk/bin/javac.ps1"));
			zip.write("Write-Output 'javac 17'".getBytes(StandardCharsets.UTF_8));
		}
		wm.stubFor(get(urlPathEqualTo("/disco/v3.0/directuris"))
			.willReturn(aResponse().withBody(archive.toByteArray())));

		Map<String, String> env = basePsEnv("rename-failure");
		env.put("JBANG_JDK_DOWNLOAD_BASEURL", wm.baseUrl());
		Path jdks = tempSubDir("[local] JDKs");
		env.put("JBANG_CACHE_DIR_JDKS", jdks.toString());
		env.put("JBANG_DEFAULT_JAVA_VERSION", "17");
		env.put("JBANG_TEST_SCRIPT", bin.resolve("jbang.ps1").toString());
		String command = "$env:PATH=$PSHOME; $global:attempts=0; "
				+ "function Rename-Item { $global:attempts++; throw 'locked' }; "
				+ "try { . $env:JBANG_TEST_SCRIPT version } "
				+ "catch { Write-Output ('caught {0} {1}' -f $global:attempts, $_.Exception.Message) }";
		RunResult result = runProcess(Arrays.asList(psCommand, "-NoProfile", "-ExecutionPolicy", "Bypass",
				"-Command", command), env);
		assertTrue(result.stdout.contains("caught 10 Error installing JDK: locked"), result.stdout + result.stderr);
		assertTrue(Files.isRegularFile(jdks.resolve("bootstrap-jdk.zip")));
		assertFalse(Files.exists(Paths.get(env.get("JBANG_CACHE_DIR"), "bootstrap-jdk.zip")));
		assertTrue(Files.isRegularFile(jdks.resolve("17.tmp/bin/javac.ps1")));
		assertFalse(Files.exists(Paths.get(env.get("JBANG_CACHE_DIR"), "jdks")));
	}

	@Test
	void testBootstrapJdkRenameSurvivesLingeringHandle() throws Exception {
		assumeTrue(Util.isWindows(), "Windows-only: directory rename blocking requires Windows file locking");
		requirePowerShell();

		// Run a copy of the real script with a jbang.jar next to it so the
		// script doesn't try to download JBang itself
		Path bin = tempSubDir("bin-jdkboot");
		Files.createDirectories(bin);
		Files.copy(PS1_SCRIPT, bin.resolve("jbang.ps1"));
		Files.createFile(bin.resolve("jbang.jar"));

		wm.stubFor(get(urlPathEqualTo("/disco/v3.0/directuris"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "application/zip")
				.withBody(createFakeJdkZip())));

		Map<String, String> env = basePsEnv("jdkboot");
		env.put("JBANG_JDK_DOWNLOAD_BASEURL", wm.baseUrl());
		env.put("JBANG_DOWNLOAD_RETRY", "0");
		env.put("JBANG_DEFAULT_JAVA_VERSION", "17");
		// Strip the PATH down so no JDK is found and the bootstrap install
		// kicks in; keep system32 (cmd, start) and Windows PowerShell for the
		// javac stub's background locker
		List<String> pathKeys = env.keySet()
			.stream()
			.filter(k -> k.equalsIgnoreCase("Path"))
			.collect(Collectors.toList());
		pathKeys.forEach(env::remove);
		String winDir = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
		env.put("Path", winDir + "\\system32;" + winDir + ";"
				+ winDir + "\\System32\\WindowsPowerShell\\v1.0");
		env.put("PATHEXT", ".COM;.EXE;.BAT;.CMD;.PS1");

		// The run itself fails after the install (the fake JDK has no
		// java.exe), so assert on the resulting directory state instead
		runProcess(Arrays.asList(psCommand, "-NoProfile", "-ExecutionPolicy", "Bypass",
				"-File", bin.resolve("jbang.ps1").toString(), "version"), env);

		Path jdks = Paths.get(env.get("JBANG_CACHE_DIR"), "jdks");
		assertTrue(Files.isRegularFile(jdks.resolve("17").resolve("bin").resolve("javac.bat")),
				"bootstrap JDK should have been renamed to its final name despite the lingering handle");
		assertTrue(Files.isRegularFile(jdks.resolve("17/bin/lock.tmp")), "the locker must have run");
		assertFalse(Files.exists(jdks.resolve("17.tmp")),
				"no .tmp leftover should remain after a successful install");
	}
}
