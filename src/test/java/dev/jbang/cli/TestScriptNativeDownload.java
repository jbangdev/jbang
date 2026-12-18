package dev.jbang.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import com.github.tomakehurst.wiremock.client.WireMock;

/**
 * Functional tests verifying that JBANG_USE_NATIVE=true causes the startup
 * script to download a platform-specific bundle (e.g. jbang-linux-x64.tar)
 * instead of the generic jbang.tar.
 *
 * See https://github.com/jbangdev/jbang/pull/2534
 */
class TestScriptNativeDownload extends AbstractScriptTest {

	/**
	 * Returns the OS identifier used by the jbang bash script for the current
	 * platform.
	 */
	private static String detectOs() {
		String uname = System.getProperty("os.name", "").toLowerCase();
		if (uname.contains("linux")) {
			return "linux";
		} else if (uname.contains("mac") || uname.contains("darwin")) {
			return "mac";
		} else if (uname.contains("win")) {
			return "windows";
		}
		return "unknown";
	}

	/**
	 * Returns the arch identifier used by the jbang bash script for the current
	 * platform.
	 */
	private static String detectArch() {
		String arch = System.getProperty("os.arch", "").toLowerCase();
		if (arch.equals("aarch64") || arch.equals("arm64")) {
			return "aarch64";
		} else if (arch.equals("amd64") || arch.equals("x86_64")) {
			return "x64";
		}
		return arch;
	}

	private Map<String, String> bashEnv(boolean useNative) {
		Map<String, String> env = baseBashEnv("native-" + useNative);
		env.put("JBANG_DOWNLOAD_BASEURL", wm.baseUrl());
		env.put("JBANG_DOWNLOAD_RETRY", "0");
		env.put("JBANG_USE_NATIVE", useNative ? "true" : "false");
		env.remove("JBANG_DOWNLOAD_URL");
		env.remove("JBANG_DOWNLOAD_VERSION");
		return env;
	}

	private Map<String, String> bashEnvWithVersion(boolean useNative, String version) {
		Map<String, String> env = bashEnv(useNative);
		env.put("JBANG_DIR", tempSubDir("jbdir-native-" + useNative + "-" + version).toString());
		env.put("JBANG_CACHE_DIR", tempSubDir("cache-native-" + useNative + "-" + version).toString());
		env.put("JBANG_DOWNLOAD_VERSION", version);
		return env;
	}

	private Map<String, String> psEnv(boolean useNative) {
		Map<String, String> env = basePsEnv("ps-native-" + useNative);
		env.put("JBANG_DOWNLOAD_BASEURL", wm.baseUrl());
		env.put("JBANG_DOWNLOAD_RETRY", "0");
		env.put("JBANG_USE_NATIVE", useNative ? "true" : "false");
		env.remove("JBANG_DOWNLOAD_URL");
		env.remove("JBANG_DOWNLOAD_VERSION");
		return env;
	}

	private Map<String, String> psEnvWithVersion(boolean useNative, String version) {
		Map<String, String> env = psEnv(useNative);
		env.put("JBANG_DIR", tempSubDir("jbdir-ps-native-" + useNative + "-" + version).toString());
		env.put("JBANG_CACHE_DIR", tempSubDir("cache-ps-native-" + useNative + "-" + version).toString());
		env.put("JBANG_DOWNLOAD_VERSION", version);
		return env;
	}

	// -------------------------------------------------------------------------
	// Bash tests
	// -------------------------------------------------------------------------

	@Nested
	class Bash {

		@BeforeEach
		void checkBash() {
			requireBash();
		}

		@Test
		void latestDownloadUsesGenericBundleByDefault() throws Exception {
			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/latest/download/jbang.tar"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			RunResult result = runProcess(bashCmd("version"), bashEnv(false));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.tar")));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void latestDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String os = detectOs();
			String arch = detectArch();
			String expectedPath = "/latest/download/jbang-" + os + "-" + arch + ".tar";

			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			RunResult result = runProcess(bashCmd("version"), bashEnv(true));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void versionedDownloadUsesGenericBundleByDefault() throws Exception {
			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/download/v0.120.0/jbang.tar"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			RunResult result = runProcess(bashCmd("version"), bashEnvWithVersion(false, "0.120.0"));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/download/v0.120.0/jbang.tar")));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void versionedDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String os = detectOs();
			String arch = detectArch();
			String expectedPath = "/download/v0.120.0/jbang-" + os + "-" + arch + ".tar";

			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			RunResult result = runProcess(bashCmd("version"), bashEnvWithVersion(true, "0.120.0"));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void namedTagDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String os = detectOs();
			String arch = detectArch();
			String expectedPath = "/download/early-access/jbang-" + os + "-" + arch + ".tar";

			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			RunResult result = runProcess(bashCmd("version"), bashEnvWithVersion(true, "early-access"));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void retriesNativeServerErrorWithoutFallingBack() throws Exception {
			String nativePath = "/latest/download/jbang-" + detectOs() + "-" + detectArch() + ".tar";
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(nativePath)).willReturn(WireMock.aResponse().withStatus(503)));
			Map<String, String> env = bashEnv(true);
			env.put("JBANG_DOWNLOAD_RETRY", "1");

			RunResult result = runProcess(bashCmd("version"), env);

			assertTrue(result.exitCode != 0, result.stderr);
			wm.verify(2, WireMock.getRequestedFor(WireMock.urlEqualTo(nativePath)));
			wm.verify(0, WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.tar")));
		}

		@Test
		void fallsBackToGenericBundleWhenNoNativeBundle() throws Exception {
			String nativePath = "/latest/download/jbang-" + detectOs() + "-" + detectArch() + ".tar";
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/latest/download/jbang.tar"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(createJbangTar())));

			Map<String, String> env = bashEnv(true);
			// a missing native bundle must not be retried
			env.put("JBANG_DOWNLOAD_RETRY", "1");
			RunResult result = runProcess(bashCmd("version"), env);

			wm.verify(1, WireMock.getRequestedFor(WireMock.urlEqualTo(nativePath)));
			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.tar")));
			assertTrue(result.stderr.contains("No native JBang bundle available"),
					"expected fallback warning, stderr: " + result.stderr);
			assertFalse(result.stderr.contains("Error downloading JBang"),
					"fallback download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void downloadUrlOverrideIgnoresNativeFlag() throws Exception {
			byte[] tar = createJbangTar();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/custom/my-jbang.tar"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(tar)));

			Map<String, String> env = bashEnv(true);
			env.put("JBANG_DOWNLOAD_URL", wm.url("/custom/my-jbang.tar"));

			RunResult result = runProcess(bashCmd("version"), env);

			// When JBANG_DOWNLOAD_URL is set explicitly, it should be used as-is
			// regardless of JBANG_USE_NATIVE
			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/custom/my-jbang.tar")));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		/**
		 * On Windows `jbang version --update` can't overwrite the running native exe,
		 * so it stages it as .exe.new. Under Git Bash/MSYS the bash launcher must apply
		 * that staged update, like jbang.cmd and jbang.ps1 do.
		 */
		@Test
		void stagedNativeUpdateIsAppliedOnWindowsBash() throws Exception {
			// The launcher acts on files next to itself, so run a copy of the real
			// script from a temporary bin dir.
			Path binDir = Files.createDirectories(tempSubDir("winbin"));
			Path script = binDir.resolve("jbang");
			Files.copy(BASH_SCRIPT, script, StandardCopyOption.REPLACE_EXISTING);

			String newExe = "#!/bin/sh\necho native-NEW 1>&2\n";
			Path exe = binDir.resolve("jbang.bin-windows-x64.exe");
			Path staged = binDir.resolve("jbang.bin-windows-x64.exe.new");
			writeExecutable(exe, "#!/bin/sh\necho native-OLD 1>&2\n");
			writeExecutable(staged, newExe);

			// Fake uname so the real script believes it runs under Git Bash on Windows
			Path shimDir = Files.createDirectories(tempSubDir("unameshim"));
			writeExecutable(shimDir.resolve("uname"),
					"#!/bin/sh\ncase \"$1\" in -m) echo x86_64;; *) echo MINGW64_NT-10.0;; esac\n");

			Map<String, String> env = bashEnv(true);
			env.put("PATH", shimDir + File.pathSeparator + System.getenv("PATH"));

			RunResult result = runProcess(Arrays.asList("bash", script.toString(), "version"), env);

			assertTrue(result.stderr.contains("native-NEW"),
					"staged native update should have been applied, stderr: " + result.stderr);
			assertFalse(Files.exists(staged), "staged .exe.new should be gone");
			assertEquals(newExe, new String(Files.readAllBytes(exe), StandardCharsets.UTF_8));
		}

		/**
		 * Windows only has an x64 native build, so Git Bash on ARM64 Windows must use
		 * it, like jbang itself does (#2829).
		 */
		@Test
		void windowsArm64BashUsesX64NativeBinary() throws Exception {
			Path binDir = Files.createDirectories(tempSubDir("winarmbin"));
			Path script = binDir.resolve("jbang");
			Files.copy(BASH_SCRIPT, script, StandardCopyOption.REPLACE_EXISTING);
			writeExecutable(binDir.resolve("jbang.bin-windows-x64.exe"), "#!/bin/sh\necho native-x64 1>&2\n");

			Path shimDir = Files.createDirectories(tempSubDir("unameshim-winarm"));
			writeExecutable(shimDir.resolve("uname"),
					"#!/bin/sh\ncase \"$1\" in -m) echo aarch64;; *) echo MINGW64_NT-10.0-ARM64;; esac\n");

			Map<String, String> env = bashEnv(true);
			env.put("PATH", shimDir + File.pathSeparator + System.getenv("PATH"));

			RunResult result = runProcess(Arrays.asList("bash", script.toString(), "version"), env);

			assertTrue(result.stderr.contains("native-x64"),
					"x64 native binary should be used, stderr: " + result.stderr);
		}

		/**
		 * A Rosetta (x86_64) shell on Apple Silicon must find the arm64 binary that
		 * jbang installs there (#2829).
		 */
		@Test
		void rosettaBashUsesArm64NativeBinary() throws Exception {
			Path binDir = Files.createDirectories(tempSubDir("rosettabin"));
			Path script = binDir.resolve("jbang");
			Files.copy(BASH_SCRIPT, script, StandardCopyOption.REPLACE_EXISTING);
			writeExecutable(binDir.resolve("jbang.bin-mac-aarch64"), "#!/bin/sh\necho native-aarch64 1>&2\n");

			Path shimDir = Files.createDirectories(tempSubDir("unameshim-rosetta"));
			writeExecutable(shimDir.resolve("uname"),
					"#!/bin/sh\ncase \"$1\" in -m) echo x86_64;; *) echo Darwin;; esac\n");
			writeExecutable(shimDir.resolve("sysctl"), "#!/bin/sh\necho 1\n");

			Map<String, String> env = bashEnv(true);
			env.put("PATH", shimDir + File.pathSeparator + System.getenv("PATH"));

			RunResult result = runProcess(Arrays.asList("bash", script.toString(), "version"), env);

			assertTrue(result.stderr.contains("native-aarch64"),
					"arm64 native binary should be used, stderr: " + result.stderr);
		}

		private void writeExecutable(Path file, String content) throws Exception {
			Files.write(file, content.getBytes(StandardCharsets.UTF_8));
			assertTrue(file.toFile().setExecutable(true), "could not make executable: " + file);
		}
	}

	// -------------------------------------------------------------------------
	// PowerShell tests
	// -------------------------------------------------------------------------

	@Nested
	class PowerShellNativeDownload {

		@BeforeEach
		void checkPowerShell() {
			requirePowerShell();
		}

		/**
		 * Returns the arch identifier used by the jbang.ps1 script. The PS1 script uses
		 * RuntimeInformation to detect Arm64 vs x64.
		 */
		// Windows only has an x64 native build, also used on ARM64 (#2829)
		private String psArch() {
			return "x64";
		}

		@Test
		void latestDownloadUsesGenericBundleByDefault() throws Exception {
			byte[] zip = createJbangZip();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/latest/download/jbang.zip"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			RunResult result = runProcess(psCmd("version"), psEnv(false));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.zip")));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void latestDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String arch = psArch();
			String expectedPath = "/latest/download/jbang-windows-" + arch + ".zip";

			byte[] zip = createJbangZip();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			RunResult result = runProcess(psCmd("version"), psEnv(true));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void versionedDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String arch = psArch();
			String expectedPath = "/download/v0.120.0/jbang-windows-" + arch + ".zip";

			byte[] zip = createJbangZip();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			RunResult result = runProcess(psCmd("version"), psEnvWithVersion(true, "0.120.0"));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void namedTagDownloadUsesPlatformBundleWhenNativeEnabled() throws Exception {
			String arch = psArch();
			String expectedPath = "/download/early-access/jbang-windows-" + arch + ".zip";

			byte[] zip = createJbangZip();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			RunResult result = runProcess(psCmd("version"), psEnvWithVersion(true, "early-access"));

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo(expectedPath)));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}

		/**
		 * If the staged .exe.new can't be moved into place (e.g. the exe is locked by
		 * another jbang process) startup must continue and keep the staged file for the
		 * next run, instead of aborting because of $erroractionpreference='stop'.
		 */
		@Test
		void failedStagedNativeUpdateDoesNotAbortStartup() throws Exception {
			// The launcher acts on files next to itself, so run a copy of the real
			// script from a temporary bin dir, made read-only so the move fails.
			Path binDir = Files.createDirectories(tempSubDir("ps-lockedbin"));
			Path script = binDir.resolve("jbang.ps1");
			Files.copy(PS1_SCRIPT, script, StandardCopyOption.REPLACE_EXISTING);
			Path exe = binDir.resolve("jbang.bin-windows-" + psArch() + ".exe");
			Path staged = binDir.resolve(exe.getFileName() + ".new");
			Files.write(exe, Collections.singletonList("old"));
			Files.write(staged, Collections.singletonList("new"));
			assumeTrue(binDir.toFile().setWritable(false), "could not make bin dir read-only");
			try {
				List<String> cmd = psCmd("version");
				cmd.set(cmd.size() - 2, script.toString());
				RunResult result = runProcess(cmd, psEnv(false));

				assertTrue(result.stderr.contains("could not apply staged JBang update"),
						"expected deferred update warning, stderr: " + result.stderr);
				assertTrue(Files.exists(staged), "staged .exe.new should be kept for the next run");
				// startup continued past the update to the jar download
				wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.zip")));
			} finally {
				binDir.toFile().setWritable(true);
			}
		}

		@Test
		void failedStagedJarUpdateDoesNotAbortStartup() throws Exception {
			Path binDir = Files.createDirectories(tempSubDir("ps-lockedjar"));
			Path script = binDir.resolve("jbang.ps1");
			Files.copy(PS1_SCRIPT, script, StandardCopyOption.REPLACE_EXISTING);
			Path staged = binDir.resolve("jbang.jar.new");
			Files.write(binDir.resolve("jbang.jar"), Collections.singletonList("old"));
			Files.write(staged, Collections.singletonList("new"));
			assumeTrue(binDir.toFile().setWritable(false), "could not make bin dir read-only");
			try {
				List<String> cmd = psCmd("version");
				cmd.set(cmd.size() - 2, script.toString());
				RunResult result = runProcess(cmd, psEnv(false));

				assertTrue(result.stderr.contains("could not apply staged JBang update"),
						"expected deferred update warning, stderr: " + result.stderr);
				assertTrue(Files.exists(staged), "staged jbang.jar.new should be kept for the next run");
			} finally {
				binDir.toFile().setWritable(true);
			}
		}

		@Test
		void retriesNativeServerErrorWithoutFallingBack() throws Exception {
			String nativePath = "/latest/download/jbang-windows-" + psArch() + ".zip";
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(nativePath)).willReturn(WireMock.aResponse().withStatus(503)));
			Map<String, String> env = psEnv(true);
			env.put("JBANG_DOWNLOAD_RETRY", "1");

			RunResult result = runProcess(psCmd("version"), env);

			assertTrue(result.exitCode != 0, result.stderr);
			wm.verify(2, WireMock.getRequestedFor(WireMock.urlEqualTo(nativePath)));
			wm.verify(0, WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.zip")));
		}

		@Test
		void fallsBackToGenericBundleWhenNoNativeBundle() throws Exception {
			String nativePath = "/latest/download/jbang-windows-" + psArch() + ".zip";
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/latest/download/jbang.zip"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(createJbangZip())));

			Map<String, String> env = psEnv(true);
			// a missing native bundle must not be retried
			env.put("JBANG_DOWNLOAD_RETRY", "1");
			RunResult result = runProcess(psCmd("version"), env);

			wm.verify(1, WireMock.getRequestedFor(WireMock.urlEqualTo(nativePath)));
			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/latest/download/jbang.zip")));
			assertTrue(result.stderr.contains("No native JBang bundle available"),
					"expected fallback warning, stderr: " + result.stderr);
			assertFalse(result.stderr.contains("Error downloading JBang"),
					"fallback download should have succeeded, stderr: " + result.stderr);
		}

		@Test
		void downloadUrlOverrideIgnoresNativeFlag() throws Exception {
			byte[] zip = createJbangZip();
			wm.stubFor(WireMock.get(WireMock.urlEqualTo("/custom/my-jbang.zip"))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			Map<String, String> env = psEnv(true);
			env.put("JBANG_DOWNLOAD_URL", wm.url("/custom/my-jbang.zip"));

			RunResult result = runProcess(psCmd("version"), env);

			wm.verify(WireMock.getRequestedFor(WireMock.urlEqualTo("/custom/my-jbang.zip")));
			assertTrue(!result.stderr.contains("Error downloading JBang"),
					"download should have succeeded, stderr: " + result.stderr);
		}
	}

	@Nested
	@EnabledOnOs(OS.WINDOWS)
	class CmdNativeWarning {

		@Test
		void bootstrapWithNativeEnabledWarnsOnlyOnceWhenFallingBackToJar() throws Exception {
			Path cmdScript = Paths.get("src/main/scripts/jbang.cmd").toAbsolutePath();
			Path scriptsDir = Files.createDirectories(tempSubDir("cmd-bootstrap-scripts"));
			Files.copy(cmdScript, scriptsDir.resolve("jbang.cmd"), StandardCopyOption.REPLACE_EXISTING);
			Files.copy(PS1_SCRIPT, scriptsDir.resolve("jbang.ps1"), StandardCopyOption.REPLACE_EXISTING);

			byte[] zip = createRealLauncherZip(cmdScript, PS1_SCRIPT);
			String expectedPath = "/latest/download/jbang-windows-" + detectArch() + ".zip";
			wm.stubFor(WireMock.get(WireMock.urlEqualTo(expectedPath))
				.willReturn(WireMock.aResponse().withStatus(200).withBody(zip)));

			Map<String, String> env = psEnv(true);
			env.put("JAVA_HOME", System.getProperty("java.home"));

			RunResult result = runProcess(
					Arrays.asList("cmd.exe", "/c", scriptsDir.resolve("jbang.cmd").toString(), "version"), env);

			assertEquals(0, result.exitCode, "jbang.cmd failed, stderr: " + result.stderr);
			assertEquals("probe ran", result.stdout.trim(), "unexpected stdout, stderr: " + result.stderr);
			int warningCount = countOccurrences(result.stderr, "WARNING: JBang native binary");
			assertEquals(1, warningCount,
					"expected native binary fallback warning exactly once, stderr:\n" + result.stderr);
		}

		private byte[] createRealLauncherZip(Path cmdScript, Path ps1Script) throws IOException {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			try (ZipOutputStream zip = new ZipOutputStream(baos)) {
				zip.putNextEntry(new ZipEntry("jbang/bin/jbang.cmd"));
				zip.write(Files.readAllBytes(cmdScript));
				zip.closeEntry();

				zip.putNextEntry(new ZipEntry("jbang/bin/jbang.ps1"));
				zip.write(Files.readAllBytes(ps1Script));
				zip.closeEntry();

				zip.putNextEntry(new ZipEntry("jbang/bin/jbang.jar"));
				zip.write(createProbeJarBytes());
				zip.closeEntry();
			}
			return baos.toByteArray();
		}

		private byte[] createProbeJarBytes() throws IOException {
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			Manifest manifest = new Manifest();
			manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
			manifest.getMainAttributes()
				.put(Attributes.Name.MAIN_CLASS, TestPowerShellExecutionPolicy.Probe.class.getName());
			String classResource = TestPowerShellExecutionPolicy.Probe.class.getName().replace('.', '/') + ".class";
			try (InputStream input = TestPowerShellExecutionPolicy.Probe.class.getClassLoader()
				.getResourceAsStream(classResource);
					JarOutputStream jar = new JarOutputStream(baos, manifest)) {
				if (input == null) {
					throw new IOException("Could not find test probe class: " + classResource);
				}
				jar.putNextEntry(new JarEntry(classResource));
				input.transferTo(jar);
				jar.closeEntry();
			}
			return baos.toByteArray();
		}

		private int countOccurrences(String text, String needle) {
			int count = 0;
			int idx = 0;
			while ((idx = text.indexOf(needle, idx)) != -1) {
				count++;
				idx += needle.length();
			}
			return count;
		}
	}
}
