package dev.jbang.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.hamcrest.io.FileMatchers.anExistingFile;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Assert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.dependencies.MavenRepo;
import dev.jbang.devkitman.util.OsUtils;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.util.Util;

public class TestApp extends BaseTest {
	private final String originalUseNative = System.getenv(Settings.ENV_USE_NATIVE);

	@AfterEach
	void restoreUseNative() {
		environmentVariables.set(Settings.ENV_USE_NATIVE, originalUseNative);
	}

	private static final List<String> shContents = Arrays.asList("#!/bin/sh",
			"exec jbang run '$CWD/itests/with space/helloworld.java' \"$@\"");
	private static final List<String> cmdContents = Arrays.asList("@echo off",
			"jbang run ^\"$CWD\\itests\\with^ space\\helloworld.java^\" %*");
	private static final List<String> ps1Contents = Collections.singletonList(
			"jbang run '$CWD\\itests\\with space\\helloworld.java' @args");

	private static final List<String> nativeShContents = Arrays.asList("#!/bin/sh",
			"exec jbang run --native '$CWD/itests/with space/helloworld.java' \"$@\"");
	private static final List<String> nativeCmdContents = Arrays.asList("@echo off",
			"jbang run --native ^\"$CWD\\itests\\with^ space\\helloworld.java^\" %*");
	private static final List<String> nativePs1Contents = Collections.singletonList(
			"jbang run --native '$CWD\\itests\\with space\\helloworld.java' @args");

	private static final List<String> h2shContents = Arrays.asList("#!/bin/sh",
			"exec jbang run com.h2database:h2:1.4.200 \"$@\"");
	private static final List<String> h2cmdContents = Arrays.asList("@echo off",
			"jbang run com.h2database:h2:1.4.200 %*");
	private static final List<String> h2ps1Contents = Collections.singletonList(
			"jbang run 'com.h2database:h2:1.4.200' @args");

	@Test
	void testNativePlatformFollowsLaunchers() {
		BooleanSupplier armHw = () -> true;
		BooleanSupplier intelHw = () -> false;
		BooleanSupplier unused = () -> {
			throw new AssertionError("hardware check not expected");
		};

		// Windows only has an x64 native build, also for an x64 or arm64 JVM on ARM64
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.windows, OsUtils.Arch.x64, unused),
				equalTo("windows-x64"));
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.windows, OsUtils.Arch.aarch64, unused),
				equalTo("windows-x64"));

		// an Intel JDK on Apple Silicon gets the arm64 binary
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.mac, OsUtils.Arch.x64, armHw), equalTo("mac-aarch64"));
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.mac, OsUtils.Arch.x64, intelHw), equalTo("mac-x64"));
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.mac, OsUtils.Arch.aarch64, unused),
				equalTo("mac-aarch64"));

		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.linux, OsUtils.Arch.x64, unused), equalTo("linux-x64"));
		assertThat(App.AppInstall.getNativePlatform(OsUtils.OS.alpine_linux, OsUtils.Arch.arm64, unused),
				equalTo("linux-aarch64"));
	}

	@Test
	void testNativeUpdateSelection() {
		environmentVariables.clear(Settings.ENV_USE_NATIVE);
		assertThat(App.AppInstall.shouldUseNative(), is(false));

		environmentVariables.set(Settings.ENV_USE_NATIVE, "true");
		assertThat(App.AppInstall.shouldUseNative(), is(true));
	}

	@Test
	void testJBangUpdateUrlMatchesRuntime() {
		assertThat(App.AppInstall.getJBangUrl(false),
				equalTo("https://www.jbang.dev/releases/latest/download/jbang.zip"));
		assertThat(App.AppInstall.getJBangUrl(true),
				equalTo("https://www.jbang.dev/releases/latest/download/jbang-"
						+ App.AppInstall.getNativeBinaryName().replace("jbang.bin-", "").replace(".exe", "") + ".zip"));
	}

	@Test
	void testJBangUpdateUrlHonorsDownloadBaseUrl() {
		environmentVariables.set(Settings.ENV_DOWNLOAD_BASEURL, "http://mirror.example/jbang//");
		assertThat(App.AppInstall.getJBangUrl(false),
				equalTo("http://mirror.example/jbang/latest/download/jbang.zip"));
	}

	@Test
	void testDownloadJBangFallsBackWhenNoNativeBundle() throws IOException {
		stubJBangDownload(false);
		environmentVariables.set(Settings.ENV_USE_NATIVE, "true");
		String nativePath = URI.create(App.AppInstall.getJBangUrl(true)).getPath();
		globalwms.stubFor(get(urlEqualTo(nativePath)).willReturn(aResponse().withStatus(404)));
		Path bin = Files.createDirectories(Settings.getConfigBinDir());
		Path nativeFile = Files.writeString(bin.resolve(App.AppInstall.getNativeBinaryName()), "old");

		App.AppInstall.installJBang(true);

		globalwms.verify(1, getRequestedFor(urlEqualTo(nativePath)));
		assertThat(Files.readString(bin.resolve("jbang.jar")), is("new jbang.jar"));
		assertThat(Files.exists(nativeFile), is(false));
	}

	@ParameterizedTest
	@ValueSource(ints = { 403, 503 })
	void testDownloadJBangKeepsNativeInstallOnError(int status) throws IOException {
		stubJBangDownload(false);
		environmentVariables.set(Settings.ENV_USE_NATIVE, "true");
		String nativePath = URI.create(App.AppInstall.getJBangUrl(true)).getPath();
		globalwms.stubFor(get(urlEqualTo(nativePath)).willReturn(aResponse().withStatus(status)));
		Path bin = Files.createDirectories(Settings.getConfigBinDir());
		Path nativeFile = Files.writeString(bin.resolve(App.AppInstall.getNativeBinaryName()), "old");

		assertThrows(RuntimeException.class, () -> App.AppInstall.installJBang(true));

		globalwms.verify(0, getRequestedFor(urlEqualTo("/latest/download/jbang.zip")));
		assertThat(Files.readString(nativeFile), is("old"));
	}

	@Test
	void testCopyNativeJBangFiles(@TempDir Path tempDir) throws IOException {
		Path from = Files.createDirectory(tempDir.resolve("from"));
		Path to = tempDir.resolve("to");
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar",
				App.AppInstall.getNativeBinaryName())) {
			Files.write(from.resolve(file), Collections.singletonList(file));
		}

		App.AppInstall.copyJBangFiles(from, to, true);

		assertThat(to.resolve("jbang.jar").toFile(), anExistingFile());
		assertThat(to.resolve(App.AppInstall.getNativeBinaryName()).toFile(), anExistingFile());
		if (Util.isWindows()) {
			Files.write(from.resolve(App.AppInstall.getNativeBinaryName()), Collections.singletonList("updated"));
			App.AppInstall.copyJBangFiles(from, to, true);
			assertThat(to.resolve(App.AppInstall.getNativeBinaryName() + ".new").toFile(), anExistingFile());
		}
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testFreshInstallDiscardsOrphanedWindowsUpdates(@TempDir Path tempDir) throws IOException {
		Path from = Files.createDirectory(tempDir.resolve("from"));
		Path to = Files.createDirectory(tempDir.resolve("to"));
		String nativeName = App.AppInstall.getNativeBinaryName();
		List<String> staged = Arrays.asList("jbang.cmd", "jbang.jar", nativeName);
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar", nativeName)) {
			Files.writeString(from.resolve(file), "fresh " + file);
		}
		for (String file : staged) {
			Files.writeString(to.resolve(file + ".new"), "stale " + file);
		}

		App.AppInstall.copyJBangFiles(from, to, true);

		for (String file : staged) {
			assertThat(Files.readString(to.resolve(file)), is("fresh " + file));
			assertThat(to.resolve(file + ".new").toFile(), not(anExistingFile()));
		}
	}

	@Test
	void testCopyLocalJBangFilesFallsBackToJarWithoutNativeBinary(@TempDir Path tempDir) throws IOException {
		Path from = Files.createDirectory(tempDir.resolve("from"));
		Path to = tempDir.resolve("to");
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar")) {
			Files.write(from.resolve(file), Collections.singletonList(file));
		}

		App.AppInstall.copyLocalJBangFiles(from, to, true);

		assertThat(to.resolve("jbang.jar").toFile(), anExistingFile());
		assertThat(Files.exists(to.resolve(App.AppInstall.getNativeBinaryName())), is(false));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testLocalJarInstallRemovesObsoleteNativeFiles(boolean useNative, @TempDir Path tempDir) throws IOException {
		Path from = Files.createDirectory(tempDir.resolve("from"));
		Path to = Files.createDirectory(tempDir.resolve("to"));
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar")) {
			Files.write(from.resolve(file), Collections.singletonList(file));
		}
		Path oldNative = to.resolve(App.AppInstall.getNativeBinaryName());
		Path staged = to.resolve(App.AppInstall.getNativeBinaryName() + ".new");
		Files.write(oldNative, Collections.singletonList("old native"));
		Files.write(staged, Collections.singletonList("old staged native"));
		Path fallback = Files.createFile(to.resolve(Util.isWindows() ? "jbang.bin.exe" : "jbang.bin"));

		App.AppInstall.copyLocalJBangFiles(from, to, useNative);

		assertThat(to.resolve("jbang.jar").toFile(), anExistingFile());
		assertThat(Files.exists(oldNative), is(false));
		assertThat(Files.exists(staged), is(false));
		assertThat(Files.exists(fallback), is(false));
	}

	@Test
	void testFailedLocalJarCopyPreservesNativeBinary(@TempDir Path tempDir) throws IOException {
		Path from = Files.createDirectory(tempDir.resolve("from"));
		Path to = Files.createDirectory(tempDir.resolve("to"));
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1")) {
			Files.createFile(from.resolve(file));
		}
		Path nativeFile = Files.writeString(to.resolve(App.AppInstall.getNativeBinaryName()), "working binary");

		// The distribution has neither the requested binary nor a fallback JAR.
		assertThrows(ExitException.class, () -> App.AppInstall.copyLocalJBangFiles(from, to, true));
		assertThat(Files.readString(nativeFile), is("working binary"));
	}

	@Test
	void testLocalReinstallPreservesSourceBinaries(@TempDir Path bin) throws IOException {
		String platform = App.AppInstall.getNativeBinaryName();
		String fallback = Util.isWindows() ? "jbang.bin.exe" : "jbang.bin";
		for (String file : Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar", platform, fallback)) {
			Files.writeString(bin.resolve(file), file);
		}

		App.AppInstall.copyLocalJBangFiles(bin, bin.resolve("."), false);

		assertThat(Files.readString(bin.resolve(platform)), is(platform));
		assertThat(Files.readString(bin.resolve(fallback)), is(fallback));
	}

	@Test
	void testHasJBangSetup(@TempDir Path tempDir) throws IOException {
		Path rcFile = tempDir.resolve(".bashrc");
		assertThat(App.AppSetup.hasJBangSetup(rcFile), is(false));

		Files.write(rcFile, Collections.singletonList("export PATH=/usr/bin"));
		assertThat(App.AppSetup.hasJBangSetup(rcFile), is(false));

		Files.write(rcFile, Collections.singletonList("# Add JBang to environment"));
		assertThat(App.AppSetup.hasJBangSetup(rcFile), is(true));
	}

	private List<String> stubJBangDownload(boolean useNative) throws IOException {
		environmentVariables.set(Settings.ENV_USE_NATIVE, Boolean.toString(useNative));
		List<String> files = new ArrayList<>(Arrays.asList("jbang", "jbang.cmd", "jbang.ps1", "jbang.jar"));
		if (useNative) {
			files.add(App.AppInstall.getNativeBinaryName());
		}
		ByteArrayOutputStream archive = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(archive)) {
			for (String file : files) {
				zip.putNextEntry(new ZipEntry("jbang/bin/" + file));
				zip.write(("new " + file).getBytes(StandardCharsets.UTF_8));
			}
		}
		globalwms.stubFor(get(urlEqualTo(URI.create(App.AppInstall.getJBangUrl(useNative)).getPath()))
			.willReturn(aResponse().withBody(archive.toByteArray())));
		return files;
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	void testDownloadedUpdateRemovesOnlyObsoleteNativeFiles(boolean useNative) throws IOException {
		stubJBangDownload(useNative);
		Path bin = Files.createDirectories(Settings.getConfigBinDir());
		Path nativeFile = Files.createFile(bin.resolve(App.AppInstall.getNativeBinaryName()));
		Path staged = Files.createFile(bin.resolve(App.AppInstall.getNativeBinaryName() + ".new"));
		Path fallback = Files.createFile(bin.resolve(Util.isWindows() ? "jbang.bin.exe" : "jbang.bin"));
		Path unrelated = Files.createFile(bin.resolve("jbang.notes"));

		App.AppInstall.installJBang(true);

		if (useNative) {
			Path replacement = Util.isWindows() ? staged : nativeFile;
			assertThat(Files.readString(replacement), is("new " + nativeFile.getFileName()));
		} else {
			assertThat(Files.exists(nativeFile), is(false));
			assertThat(Files.exists(staged), is(false));
		}
		assertThat(Files.exists(fallback), is(false));
		assertThat(Files.exists(unrelated), is(true));
		assertThat(Files.readString(bin.resolve("jbang.jar")), is("new jbang.jar"));
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@EnabledOnOs({ OS.LINUX, OS.MAC })
	void testDownloadedUpdateReplacesUnixFilesWithoutStaging(boolean useNative) throws IOException {
		List<String> files = stubJBangDownload(useNative);
		Path bin = Files.createDirectories(Settings.getConfigBinDir());
		for (String file : files) {
			Files.writeString(bin.resolve(file), "old " + file);
		}

		App.AppInstall.installJBang(true);

		for (String file : files) {
			assertThat(Files.readString(bin.resolve(file)), is("new " + file));
			assertThat(Files.exists(bin.resolve(file + ".new")), is(false));
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = { false, true })
	@EnabledOnOs(OS.WINDOWS)
	void testDownloadedUpdateStagesCmdLauncher(boolean onPath) throws Exception {
		stubJBangDownload(false);
		Path target = Files.createDirectories(Settings.getConfigBinDir());
		Files.writeString(target.resolve("jbang.cmd"), "running cmd");
		Files.writeString(target.resolve("jbang.jar"), "running jar");
		environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "cmd");
		String path = System.getenv("PATH");
		try {
			if (onPath) {
				environmentVariables.set("PATH", target + ";" + path);
			}
			CaptureResult<Integer> result = checkedRun("app", "install", "--force", "jbang");

			assertThat(Files.readString(target.resolve("jbang.cmd")), is("running cmd"));
			assertThat(Files.readString(target.resolve("jbang.cmd.new")), is("new jbang.cmd"));
			assertThat(result.result, is(ExitException.EXIT_EXECUTE));
			String update = App.AppInstall.cmdLauncherUpdateCommand();
			assertThat(update, notNullValue());
			if (onPath) {
				assertThat(result.out.trim(), is(update));
			} else {
				assertThat(result.out.trim(), endsWith(" & " + update));
			}
		} finally {
			environmentVariables.set("PATH", path);
		}
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testUpdateStagesWindowsCmdLauncher(@TempDir Path tempDir) throws IOException, InterruptedException {
		Path source = Files.createDirectory(tempDir.resolve("source"));
		Path target = Settings.getConfigBinDir();
		Files.createDirectories(target);
		Files.writeString(source.resolve("jbang"), "new sh");
		Files.writeString(source.resolve("jbang.cmd"), "new cmd");
		Files.writeString(source.resolve("jbang.ps1"), "new ps1");
		Files.writeString(source.resolve("jbang.jar"), "new jar");
		Files.writeString(target.resolve("jbang.cmd"), "running cmd");
		Files.writeString(target.resolve("jbang.jar"), "running jar");
		environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "cmd");

		App.AppInstall.copyJBangFiles(source, target, false);

		assertThat(Files.readString(target.resolve("jbang.cmd")), is("running cmd"));
		assertThat(Files.readString(target.resolve("jbang.cmd.new")), is("new cmd"));
		assertThat(Files.readString(target.resolve("jbang")), is("new sh"));
		assertThat(Files.readString(target.resolve("jbang.ps1")), is("new ps1"));
		assertThat(Files.readString(target.resolve("jbang.jar")), is("running jar"));
		assertThat(Files.readString(target.resolve("jbang.jar.new")), is("new jar"));

		String updateCommand = App.AppInstall.cmdLauncherUpdateCommand();
		assertThat(updateCommand, notNullValue());
		Process process = new ProcessBuilder("cmd", "/d", "/c", updateCommand).start();
		assertThat(process.waitFor(), is(0));
		assertThat(Files.readString(target.resolve("jbang.cmd")), is("new cmd"));
		assertThat(target.resolve("jbang.cmd.new").toFile(), not(anExistingFile()));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testUpdateReplacesStagedCmdLauncherOutsideCmd(@TempDir Path tempDir) throws IOException {
		Path source = Files.createDirectory(tempDir.resolve("source"));
		Path target = Files.createDirectory(tempDir.resolve("target"));
		Files.writeString(source.resolve("jbang"), "new sh");
		Files.writeString(source.resolve("jbang.cmd"), "new cmd");
		Files.writeString(source.resolve("jbang.ps1"), "new ps1");
		Files.writeString(source.resolve("jbang.jar"), "new jar");
		Files.writeString(target.resolve("jbang.cmd"), "old cmd");
		environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");

		App.AppInstall.copyJBangFiles(source, target, false);

		assertThat(Files.readString(target.resolve("jbang.cmd")), is("new cmd"));
		assertThat(target.resolve("jbang.cmd.new").toFile(), not(anExistingFile()));
	}

	@Test
	void testAppInstallFile() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", src);
		assertThat(result.err, containsString("Command installed: helloworld"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		testScripts();
	}

	@Test
	void testAppInstallWithRepos() throws Exception {
		String src = examplesTestFolder.resolve("repos.java").toString();
		App.AppInstall app = JBang.parseCommand("app", "install", "--no-build", "--fresh", "--force",
				"--repos=https://maven.repository.redhat.com/ga/", src);

		ProjectBuilder pb = app.createBaseProjectBuilder();
		Project prj = pb.build(src);
		assertThat(prj.getRepositories(), hasItem(new MavenRepo("central", "https://repo.maven.apache.org/maven2/")));
	}

	@Test
	void testAppNativeInstallFile() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--native", src);
		assertThat(result.err, containsString("Command installed: helloworld"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		testNativeScripts();
	}

	@Test
	void testAppInstallExtensionLessFile() throws Exception {
		String src = examplesTestFolder.resolve("kubectl-example").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", src);
		assertThat(result.err, containsString("Command installed: kubectl-example"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}

	}

	@Test
	@Timeout(value = 2, unit = TimeUnit.MINUTES)
	void testAppInstallURL() throws Exception {
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build",
				"https://github.com/jbangdev/k8s-cli-java/blob/jbang/kubectl-example");
		assertThat(result.err, containsString("Command installed: kubectl-example"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}

	}

	@Test
	void testAppInstallGVA() throws Exception {
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--name", "h2",
				"com.h2database:h2:1.4.200");
		assertThat(result.err, containsString("Command installed: h2"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}

		String cwd = examplesTestFolder.getParent().toString();
		if (Util.isWindows()) {
			testScript("h2.cmd", cwd, h2cmdContents);
			testScript("h2.ps1", cwd, h2ps1Contents);
			testScript("h2", cwd.replace('\\', '/'), h2shContents);
		} else {
			testScript("h2", cwd, h2shContents);
		}
	}

	@Test
	void testAppInstallWithSystemProperty() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--force",
				"--name=helloprops", "-Djavafx.preview=true", "-Dcamel.jbang.version=4.21.0-SNAPSHOT", src);
		assertThat(result.err, containsString("Command installed: helloprops"));

		String cwd = examplesTestFolder.getParent().toString();
		Path shFile = Settings.getConfigBinDir().resolve(Util.isWindows() ? "helloprops.cmd" : "helloprops");
		String content = String.join("\n", Files.readAllLines(shFile));
		// -D must be joined with the property key (no space)
		assertThat(content, containsString("-Djavafx.preview=true"));
		assertThat(content, containsString("-Dcamel.jbang.version=4.21.0-SNAPSHOT"));
		assertThat(content, not(containsString("-D javafx.preview")));
		assertThat(content, not(containsString("-D camel.jbang.version")));

		if (Util.isWindows()) {
			// Also check ps1 script
			Path ps1File = Settings.getConfigBinDir().resolve("helloprops.ps1");
			String ps1Content = String.join("\n", Files.readAllLines(ps1File));
			assertThat(ps1Content, containsString("-Djavafx.preview=true"));
			assertThat(ps1Content, containsString("-Dcamel.jbang.version=4.21.0-SNAPSHOT"));
			assertThat(ps1Content, not(containsString("-D javafx.preview")));
			assertThat(ps1Content, not(containsString("-D camel.jbang.version")));
		}
	}

	@Test
	void testAppInstallFileExists() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", src);
		assertThat(result.err, containsString("Command installed: helloworld"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		result = checkedRun("app", "install", "--no-build", src);
		assertThat(result.err,
				containsString("A script with name 'helloworld' already exists, use '--force' to install anyway."));
	}

	@Test
	void testAppInstallFileForce() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", src);
		assertThat(result.err, containsString("Command installed: helloworld"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		result = checkedRun("app", "install", "--no-build", "--force", src);
		assertThat(result.err, containsString("Command installed: helloworld"));
		testScripts();
	}

	private void testScripts() throws IOException {
		String cwd = examplesTestFolder.getParent().toString();
		if (Util.isWindows()) {
			testScript("helloworld.cmd", cwd, cmdContents);
			testScript("helloworld.ps1", cwd, ps1Contents);
			testScript("helloworld", cwd.replace('\\', '/'), shContents);
		} else {
			testScript("helloworld", cwd, shContents);
		}
	}

	private void testNativeScripts() throws IOException {
		String cwd = examplesTestFolder.getParent().toString();
		if (Util.isWindows()) {
			testScript("helloworld.cmd", cwd, nativeCmdContents);
			testScript("helloworld.ps1", cwd, nativePs1Contents);
			testScript("helloworld", cwd.replace('\\', '/'), nativeShContents);
		} else {
			testScript("helloworld", cwd, nativeShContents);
		}
	}

	private void testScript(String name, String cwd, List<String> contents) throws IOException {
		List<String> cs = contents.stream()
			.map(l -> l.replace("$CWD", cwd))
			.collect(Collectors.toList());
		Path shFile = Settings.getConfigBinDir().resolve(name);
		assertThat(shFile.toFile(), anExistingFile());
		assertThat(Files.readAllLines(shFile), is(cs));
	}

	@Test
	void testAppInstallFileWithName() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--name=hello", src);
		assertThat(result.err, containsString("Command installed: hello"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
			assertThat(Settings.getConfigBinDir().resolve("hello.cmd").toFile(), anExistingFile());
			assertThat(Settings.getConfigBinDir().resolve("hello.ps1").toFile(), anExistingFile());
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
			assertThat(Settings.getConfigBinDir().resolve("hello").toFile(), anExistingFile());
		}
	}

	@Test
	void testAppInstallFileWithNameExists() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--name=hello", src);
		assertThat(result.err, containsString("Command installed: hello"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		result = checkedRun("app", "install", "--no-build", "--name=hello", src);
		assertThat(result.err,
				containsString("A script with name 'hello' already exists, use '--force' to install anyway."));
	}

	@Test
	void testAppInstallFileWithNameForce() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "--name=hello", src);
		assertThat(result.err, containsString("Command installed: hello"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
		}
		result = checkedRun("app", "install", "--no-build", "--force", "--name=hello", src);
		assertThat(result.err, containsString("Command installed: hello"));
	}

	@Test
	void testAppInstallAlias() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		checkedRun("alias", "add", "-g", "--name=apptest", src);
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "apptest");
		assertThat(result.err, containsString("Command installed: apptest"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
			assertThat(Settings.getConfigBinDir().resolve("apptest.cmd").toFile(), anExistingFile());
			assertThat(Settings.getConfigBinDir().resolve("apptest.ps1").toFile(), anExistingFile());
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
			assertThat(Settings.getConfigBinDir().resolve("apptest").toFile(), anExistingFile());
		}
	}

	@Test
	void testAppInstallAliasFromRepo() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		checkedRun("alias", "add", "-g", "--name=apptest", src);
		checkedRun("catalog", "add", "-g", "--name=testrepo",
				jbangTempDir.resolve("jbang-catalog.json").toString());
		CaptureResult<Integer> result = checkedRun("app", "install", "--no-build", "apptest@testrepo");
		assertThat(result.err, containsString("Command installed: apptest"));
		if (Util.isWindows()) {
			assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
			assertThat(Settings.getConfigBinDir().resolve("apptest.cmd").toFile(), anExistingFile());
			assertThat(Settings.getConfigBinDir().resolve("apptest.ps1").toFile(), anExistingFile());
		} else {
			assertThat(result.result, equalTo(ExitException.EXIT_OK));
			assertThat(Settings.getConfigBinDir().resolve("apptest").toFile(), anExistingFile());
		}
	}

	@Test
	void testAppInstallInvalidName() throws Exception {
		try {
			checkedRun("app", "install", "--no-build", "--name=invalid>name", "def/not/existing/file");
			Assert.fail();
		} catch (ExitException e) {
			assertThat(e.getMessage(), containsString("Not a valid command name"));
		}
	}

	@Test
	void testAppInstallInvalidRef() throws Exception {
		try {
			checkedRun("app", "install", "--no-build", "def/not/existing/file");
			Assert.fail();
		} catch (ExitException e) {
			assertThat(e.getMessage(),
					containsString("Script or alias could not be found or read: 'def/not/existing/file'"));
		}
	}

	@Test
	void testAppList() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		checkedRun("app", "install", "--no-build", "--name=hello1", src);
		checkedRun("app", "install", "--no-build", "--name=hello2", src);
		checkedRun("app", "install", "--no-build", "--name=hello3", src);
		CaptureResult<Integer> result = checkedRun("app", "list");
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.normalizedOut(), equalTo("hello1\nhello2\nhello3\n"));
	}

	@Test
	void testAppUninstall() throws Exception {
		String src = examplesTestFolder.resolve("with space/helloworld.java").toString();
		checkedRun("app", "install", "--no-build", src);
		if (Util.isWindows()) {
			assertThat(Settings.getConfigBinDir().resolve("helloworld.cmd").toFile(), anExistingFile());
			assertThat(Settings.getConfigBinDir().resolve("helloworld.ps1").toFile(), anExistingFile());
		} else {
			assertThat(Settings.getConfigBinDir().resolve("helloworld").toFile(), anExistingFile());
		}
		CaptureResult<Integer> result = checkedRun("app", "uninstall", "helloworld");
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.err, containsString("Command removed: helloworld"));
		assertThat(Settings.getConfigBinDir().resolve("helloworld").toFile(), not(anExistingFile()));
		assertThat(Settings.getConfigBinDir().resolve("helloworld.cmd").toFile(), not(anExistingFile()));
		assertThat(Settings.getConfigBinDir().resolve("helloworld.ps1").toFile(), not(anExistingFile()));
	}

	@Test
	void testAppUninstallUnknown() throws Exception {
		CaptureResult<Integer> result = checkedRun("app", "uninstall", "hello");
		assertThat(result.result, equalTo(ExitException.EXIT_INVALID_INPUT));
		assertThat(result.err, containsString("Command not found: hello"));
	}

	@Test
	void testAppSetupJavaFlag() {
		// --java/--no-java are on/off flags; without them jbang guesses (null)
		App.AppSetup setup = JBang.parseCommand("app", "setup");
		assertThat(setup.java, nullValue());
		setup = JBang.parseCommand("app", "setup", "--java");
		assertThat(setup.java, is(true));
		setup = JBang.parseCommand("app", "setup", "--no-java");
		assertThat(setup.java, is(false));
	}
}
