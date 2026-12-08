package dev.jbang.cli;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.Cache;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.catalog.Alias;
import dev.jbang.catalog.CatalogUtil;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.Util;

public class TestJdk extends BaseTest {

	private static final int SUCCESS_EXIT = ExitException.EXIT_OK;
	private static final String[] DEFAULT_PROVIDERS = { "--jdk-providers", "default,jbang,linked" };

	@BeforeEach
	void initJdk() {
		environmentVariables.clear(Settings.JBANG_CACHE_DIR + "_JDKS");
	}

	@Override
	protected CaptureResult<Integer> checkedRun(String... args) throws Exception {
		for (String arg : args) {
			if ("--jdk-providers".equals(arg)) {
				if (args.length > 0 && !"jdk".equals(args[0])) {
					String[] withJdk = new String[args.length + 1];
					withJdk[0] = "jdk";
					System.arraycopy(args, 0, withJdk, 1, args.length);
					return super.checkedRun(withJdk);
				}
				return super.checkedRun(args);
			}
		}
		String[] suffix = { "--jdk-providers", "default,jbang,linked", "--jdk-installer",
				"mock;versions=11.1,17.7,24.4" };
		int start = 0;
		List<String> newArgs = new ArrayList<>();
		newArgs.add("jdk");
		if (args.length > 0 && "jdk".equals(args[0])) {
			start = 1;
		}
		if (start < args.length) {
			newArgs.add(args[start]);
			start++;
		}
		for (String s : suffix) {
			newArgs.add(s);
		}
		for (int i = start; i < args.length; i++) {
			newArgs.add(args[i]);
		}
		return super.checkedRun(newArgs.toArray(new String[0]));
	}

	private String[] withProviders(String... args) {
		String[] result = new String[args.length + DEFAULT_PROVIDERS.length];
		System.arraycopy(args, 0, result, 0, args.length);
		System.arraycopy(DEFAULT_PROVIDERS, 0, result, args.length, DEFAULT_PROVIDERS.length);
		return result;
	}

	@Test
	void testNoJdksInstalled() throws Exception {
		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), equalTo("No JDKs installed\n"));
	}

	@Test
	void testHasJdksInstalled() throws Exception {
		Arrays.asList(11, 12, 13).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(),
				equalTo("Installed JDKs (<=default):\n   13 (13.0.7)\n   12 (12.0.7)\n   11 (11.0.7) <\n"));
	}

	@Test
	void testHasJdksInstalledWithJavaHome() throws Exception {
		Arrays.asList(11, 12).forEach(TestJdk::createMockJdk);

		Path jdkPath = jbangTempDir.resolve("jdk13");
		Util.mkdirs(jdkPath);
		initMockJdkDir(jdkPath, "13.0.7");
		environmentVariables.set("JAVA_HOME", jdkPath.toString());

		CaptureResult<Integer> result = checkedRun(
				"jdk", "list", "--jdk-providers", "default,javahome,jbang");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(),
				equalTo("Installed JDKs (<=default):\n   13 (13.0.7)\n   12 (12.0.7)\n   11 (11.0.7) <\n"));
	}

	@Test
	void testJdksAvailable() throws Exception {
		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list", "--available"));
		assertThat(result.result, equalTo(SUCCESS_EXIT));
		Pattern p = Pattern.compile("^ {3}\\d+ \\(.+?\\)$", Pattern.MULTILINE);
		Matcher m = p.matcher(result.normalizedOut());
		assertThat(m.find(), equalTo(true));
	}

	@Test
	void testJdkListDistros() throws Exception {
		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list", "--distros"));
		assertThat(result.result, equalTo(SUCCESS_EXIT));
		Pattern p = Pattern.compile("^ {3}[a-z0-9_]+?$", Pattern.MULTILINE);
		Matcher m = p.matcher(result.normalizedOut());
		assertThat(m.find(), equalTo(true));
	}

	@Test
	void testJdkListProviders() throws Exception {
		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list", "--providers"));
		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), equalTo("Available JDK Providers:\n" +
				"   default\n" +
				"   jbang\n" +
				"   linked\n"));
	}

	@Test
	void testDefault() throws Exception {
		Arrays.asList(11, 12, 13).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "default", "12"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), startsWith("[jbang] Default JDK set to 12"));

		result = checkedRun(withProviders("jdk", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("* -> 12.0.7-jbang"));
	}

	@Test
	void testDefaultPlus() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "default", "16+"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), startsWith("[jbang] Default JDK set to 17"));

		result = checkedRun(withProviders("jdk", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("* -> 17.0.7-jbang"));
	}

	@Test
	void testVersionDefaultAsDefault() throws Exception {
		Arrays.asList("11.0.7", "12.0.7", "12.0.9", "13.0.7").forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "default", "12"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), startsWith("[jbang] Default JDK set to 12"));

		result = checkedRun(withProviders("jdk", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("* -> 12.0.7-jbang"));

		result = checkedRun(withProviders("jdk", "default", "-v", "12.0.9-jbang"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), startsWith("[jbang] Default JDK for version 12 set to 12"));

		result = checkedRun(withProviders("jdk", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("* -> 12.0.9-jbang"));
	}

	@Test
	void testHome() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "home"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), endsWith(File.separator + "currentjdk\n"));
	}

	@Test
	void testHomeDefault() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "home", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), endsWith(File.separator + "currentjdk\n"));
	}

	@Test
	void testHomeWithVersion() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "home", "17"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), endsWith("cache" + File.separator + "jdks" + File.separator + "17\n"));
	}

	@Test
	void testHomePlus() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "home", "16+"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), endsWith("cache" + File.separator + "jdks" + File.separator + "17\n"));
	}

	@Test
	void testJavaEnv() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(),
				containsString(File.separator + "currentjdk" + File.separator + "bin" + File.pathSeparator));

		if (Util.isWindows()) {
			environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");
			result = checkedRun(withProviders("jdk", "java-env"));

			assertThat(result.result, equalTo(SUCCESS_EXIT));
			assertThat(result.normalizedOut(),
					containsString(File.separator + "currentjdk" + File.separator + "bin" + File.pathSeparator));
		}
	}

	@Test
	void testJavaEnvDefault() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString(File.separator + "currentjdk"));
	}

	@Test
	void testJavaEnvWithVersion() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "17"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("cache" + File.separator + "jdks" + File.separator + "17"));
	}

	@Test
	void testJavaEnvWithDefaultVersion() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "11"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("jdk"));
	}

	@Test
	void testJavaRuntimeVersion() throws Exception {
		Arrays.asList(21).forEach(TestJdk::createMockJdkRuntime);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "21"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("jdk"));
	}

	@Test
	void testJavaEnvPlus() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "16+"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("cache" + File.separator + "jdks" + File.separator + "17"));
	}

	@Test
	void testJavaEnvWithScriptRef() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		Path script = jbangTempDir.resolve("myapp.java");
		Util.writeString(script, "//JAVA 17\nclass myapp { public static void main(String... a) {} }\n");

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", script.toString()));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("cache" + File.separator + "jdks" + File.separator + "17"));
	}

	@Test
	void testJavaEnvWithScriptRefNoJavaDirective() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		Path script = jbangTempDir.resolve("myapp.java");
		Util.writeString(script, "class myapp { public static void main(String... a) {} }\n");

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", script.toString()));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(),
				containsString(File.separator + "currentjdk" + File.separator + "bin" + File.pathSeparator));
	}

	@Test
	void testJavaEnvWithJarRef() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		Path jar = jbangTempDir.resolve("myapp.jar");
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
			zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
			zip.write(("Manifest-Version: 1.0\nMain-Class: myapp\nBuild-Jdk: 17.0.5\n\n")
				.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", jar.toString()));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("cache" + File.separator + "jdks" + File.separator + "17"));
	}

	@Test
	void testJavaEnvWithAliasRef() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		Path script = cwdDir.resolve("myapp.java");
		Util.writeString(script, "class myapp { public static void main(String... a) {} }\n");
		CatalogUtil.addNearestAlias("myalias",
				new Alias(script.toString(), null, null, null, null, null, null, null, null, null, "17", null, null,
						null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
						null));

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "java-env", "myalias"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("cache" + File.separator + "jdks" + File.separator + "17"));
	}

	@Test
	void testJdkExec() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "exec", "java", "-version"));

		assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		assertThat(result.normalizedOut(),
				equalTo(expectedExecCommand(Util.getShell(), Settings.getDefaultJdkDir(), "java", "-version") + "\n"));
	}

	@Test
	void testJdkExecBashUsesConvertedPaths() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);
		environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "bash");

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "exec", "java", "-version"));

		assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		assertThat(result.normalizedOut(),
				equalTo(expectedExecCommand(Util.Shell.bash, Settings.getDefaultJdkDir(), "java", "-version") + "\n"));
	}

	@Test
	void testJdkExecPowershellUsesConvertedPaths() throws Exception {
		Arrays.asList(11, 14, 17).forEach(TestJdk::createMockJdk);
		environmentVariables.set(Util.JBANG_RUNTIME_SHELL, "powershell");

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "exec", "java", "-version"));

		assertThat(result.result, equalTo(ExitException.EXIT_EXECUTE));
		assertThat(result.normalizedOut(),
				equalTo(expectedExecCommand(Util.Shell.powershell, Settings.getDefaultJdkDir(), "java", "-version")
						+ "\n"));
	}

	@Test
	void testDefaultWithJavaHome() throws Exception {
		Arrays.asList(11, 12, 13).forEach(TestJdk::createMockJdk);

		Path jdkPath = jbangTempDir.resolve("jdk12");
		Util.mkdirs(jdkPath);
		initMockJdkDir(jdkPath, "12.0.7");
		environmentVariables.set("JAVA_HOME", jdkPath.toString());

		CaptureResult<Integer> result = checkedRun(
				"jdk", "default", "12", "--jdk-providers", "default,javahome,jbang");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), startsWith("[jbang] Default JDK set to 12"));

		result = checkedRun(withProviders("jdk", "default"));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("* ->"));
	}

	@Test
	void testJdkInstallWithLinkingToExistingJdkPathWhenPathIsInvalid() {
		Exception e = assertThrows(Exception.class,
				() -> checkedRun(withProviders("jdk", "install", "11", "/non-existent-path")));
		Throwable target = e.getCause() != null ? e.getCause() : e;
		assertInstanceOf(IllegalArgumentException.class, target);
	}

	@Test
	void testJdkInstallFromArchiveUrlUsesReleaseVersionForIntegerId() throws Exception {
		globalwms.stubFor(get(urlEqualTo("/jdk.zip"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "application/zip")
				.withBody(createMockJdkZipArchive("11.0.14"))));

		CaptureResult<Integer> result = checkedRun("install", "17",
				"http://localhost:" + globalwms.port() + "/jdk.zip");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertTrue(Files.isDirectory(Settings.getCacheDir(Cache.CacheClass.jdks).resolve("11.0.14-unknown-jbang")));
		assertFalse(Files.exists(Settings.getCacheDir(Cache.CacheClass.jdks).resolve("17-unknown-jbang")));
	}

	@Test
	void testJdkInstallFromNonArchiveUrlFails() {
		globalwms.stubFor(get(urlEqualTo("/jdk.txt"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "text/plain")
				.withBody("not an archive")));

		Exception e = assertThrows(Exception.class,
				() -> checkedRun("install", "17", "http://localhost:" + globalwms.port() + "/jdk.txt"));
		Throwable target = e.getCause() != null ? e.getCause() : e;
		assertInstanceOf(IllegalArgumentException.class, target);
		assertThat(target.getMessage(), containsString("must be a .zip or .tar.gz archive"));
	}

	@Test
	void testJdkInstallFromArchiveUrlWithIntegerIdFailsIfReleaseMissing() throws Exception {
		globalwms.stubFor(get(urlEqualTo("/jdk-no-release.zip"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "application/zip")
				.withBody(createMockJdkZipArchiveWithoutRelease())));

		Exception e = assertThrows(Exception.class,
				() -> checkedRun("install", "17", "http://localhost:" + globalwms.port() + "/jdk-no-release.zip"));
		Throwable target = e.getCause() != null ? e.getCause() : e;
		assertInstanceOf(IllegalArgumentException.class, target);
		assertThat(target.getMessage(), containsString("Unable to determine JDK version from the 'release' file"));
	}

	@Test
	void testJdkInstallFromArchiveUrlUsesVersionOrIdForNonIntegerId() throws Exception {
		globalwms.stubFor(get(urlEqualTo("/jdk-custom.zip"))
			.willReturn(aResponse()
				.withHeader("Content-Type", "application/zip")
				.withBody(createMockJdkZipArchiveWithoutRelease())));

		CaptureResult<Integer> result = checkedRun("install", "custom17",
				"http://localhost:" + globalwms.port() + "/jdk-custom.zip");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertTrue(Files.isDirectory(Settings.getCacheDir(Cache.CacheClass.jdks).resolve("custom17-unknown-jbang")));
	}

	@Test
	void testJdkInstallWithFileUrlTreatsArgumentAsLocalPath(@TempDir File javaDir) throws Exception {
		initMockJdkDir(javaDir.toPath(), "11.0.14");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);

		CaptureResult<Integer> result = checkedRun("install", "11", javaDir.toPath().toUri().toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), containsString("Numeric id detected, using '11-user' as id"));
		assertTrue(Util.isLink(jdkPath.resolve("11-user-linked")));
		assertTrue(Files.isSameFile(javaDir.toPath(), jdkPath.resolve("11-user-linked").toRealPath()));
	}

	@Test
	void testJdkInstallFromLocalArchivePathUsesReleaseVersionForIntegerId(@TempDir Path tempDir) throws Exception {
		Path archive = tempDir.resolve("jdk-local.zip");
		Files.write(archive, createMockJdkZipArchive("21.0.6"));

		CaptureResult<Integer> result = checkedRun("install", "21", archive.toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertTrue(Files.isDirectory(Settings.getCacheDir(Cache.CacheClass.jdks).resolve("21.0.6-unknown-jbang")));
	}

	@Test
	void testJdkInstallFromFileUrlArchiveUsesVersionOrIdForNonIntegerId(@TempDir Path tempDir) throws Exception {
		Path archive = tempDir.resolve("jdk-local-no-release.zip");
		Files.write(archive, createMockJdkZipArchiveWithoutRelease());

		CaptureResult<Integer> result = checkedRun("install", "custom-local", archive.toUri().toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertTrue(
				Files.isDirectory(Settings.getCacheDir(Cache.CacheClass.jdks).resolve("custom-local-unknown-jbang")));
	}

	@Test
	void testJdkInstallWithLinkingToExistingJdkPathWhenJBangManagedVersionDoesNotExist(@TempDir File javaDir)
			throws Exception {
		initMockJdkDir(javaDir.toPath(), "11.0.14");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);
		jdkPath.toFile().mkdir();

		CaptureResult<Integer> result = checkedRun("install", "my11", javaDir.toPath().toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("JDK my11-linked has been linked to: " + javaDir.toPath()));
		assertTrue(Util.isLink(jdkPath.resolve("my11-linked")));
		assertTrue(Files.isSameFile(javaDir.toPath(), jdkPath.resolve("my11-linked").toRealPath()));
	}

	@Test
	void testJdkInstallWithLinkingToExistingJdkPathWhenJBangManagedVersionExistsAndInstallIsForced(
			@TempDir File javaDir) throws Exception {
		initMockJdkDir(javaDir.toPath(), "11.0.14");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);
		Arrays.asList(11)
			.forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun("install", "--force", "my11", javaDir.toPath().toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("JDK my11-linked has been linked to: " + javaDir.toPath().toString()));
		assertTrue(Util.isLink(jdkPath.resolve("my11-linked")));
		assertTrue(Files.isSameFile(javaDir.toPath(), jdkPath.resolve("my11-linked").toRealPath()));
	}

	@Test
	void testJdkInstallWithLinkingAndIntegerIdGeneratesUserId(
			@TempDir File javaDir) throws Exception {
		initMockJdkDir(javaDir.toPath(), "11.0.14");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);

		CaptureResult<Integer> result = checkedRun("install", "--force", "11", javaDir.toPath().toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("Numeric id detected, using '11-user' as id"));
		assertThat(result.normalizedErr(),
				containsString("JDK 11-user-linked has been linked to: " + javaDir.toPath().toString()));
		assertTrue(Util.isLink(jdkPath.resolve("11-user-linked")));
		assertTrue(Files.isSameFile(javaDir.toPath(), jdkPath.resolve("11-user-linked").toRealPath()));
	}

	@Test
	void testJdkInstallWithLinkingToExistingJBangJdkPath() {
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks).resolve("11");
		initMockJdkDir(jdkPath, "11.0.14");

		assertThrows(IllegalArgumentException.class,
				() -> checkedRun("install", "my11", jdkPath.toString()),
				"The provided path cannot point to a JBang managed JDK");
	}

	@Test
	void testJdkInstallWithLinkingToExistingJdkPathWithDifferentVersion(
			@TempDir File javaDir) throws Exception {
		initMockJdkDir(javaDir.toPath(), "11.0.14");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);

		CaptureResult<Integer> result = checkedRun(withProviders(
				"jdk", "install", "--force", "13", javaDir.toPath().toString()));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("Numeric id detected, using '13-user' as id"));
		assertTrue(Util.isLink(jdkPath.resolve("13-user-linked")));
	}

	@Test
	void testJdkInstallWithLinkingToExistingJdkPathWithNoVersion(@TempDir File javaDir) {
		assertThrows(Exception.class,
				() -> checkedRun(withProviders(
						"jdk", "install", "--force", "13", javaDir.toPath().toString())));
	}

	@Test
	void testJdkInstallWithLinkingToExistingBrokenLink(
			@TempDir File javaDir) throws Exception {
		Path jdkBroken = javaDir.toPath().resolve("14broken");
		Path jdkOk = javaDir.toPath().resolve("14ok");
		initMockJdkDir(jdkBroken, "11.0.14-broken");
		initMockJdkDir(jdkOk, "11.0.14-ok");
		final Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);

		CaptureResult<Integer> result = checkedRun("install", "--force", "my11", jdkBroken.toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));

		Util.deletePath(jdkBroken, false);

		result = checkedRun("install", "--force", "my11", jdkOk.toString());

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("JDK my11-linked has been linked to: " + jdkOk));
		assertTrue(Util.isLink(jdkPath.resolve("my11-linked")));
		assertTrue(Files.isSameFile(jdkOk, (jdkPath.resolve("my11-linked").toRealPath())));
	}

	@Test
	void testJdkInstallSameVersion() throws Exception {
		Arrays.asList(11).forEach(TestJdk::createMockJdk);

		CaptureResult<Integer> result = checkedRun("install", "11");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), containsString("JDK is already installed"));
		assertThat(result.normalizedErr(), containsString("Use --force to install anyway"));
	}

	@Test
	void testJdkInstallSameVersionForced() throws Exception {
		Arrays.asList(11).forEach(TestJdk::createMockJdk);
		Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks);

		CaptureResult<Integer> result = checkedRun("install", "--force", "11");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(), containsString("Installing Mock JDK 11.1"));
		assertTrue(Files.isDirectory(jdkPath.resolve("11.1")));
		assertTrue(Util.isLink(jdkPath.resolve("11")));
	}

	@Test
	void testExistingJdkUninstall() throws Exception {
		int jdkVersion = 14;
		createMockJdk(jdkVersion);

		CaptureResult<Integer> result = checkedRun(withProviders("jdk", "list", "--show-details"));
		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(countLines(result.normalizedOut()), equalTo(4));
		assertThat(result.normalizedOut(), containsString("default"));
		assertThat(result.normalizedOut(), containsString("14-default"));
		assertThat(result.normalizedOut(), containsString("14.0.7-jbang"));

		result = checkedRun(withProviders(
				"jdk", "uninstall", Integer.toString(jdkVersion)));

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("Uninstalled JDK:"));
		assertThat(result.normalizedErr(),
				containsString("[jbang] Uninstalled JDK:\n  " + jdkVersion));

		result = checkedRun(withProviders("jdk", "list", "--show-details"));
		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedOut(), containsString("No JDKs installed"));
	}

	@Test
	void testExistingJdkUninstallWithJavaHome() throws Exception {
		int jdkVersion = 14;
		createMockJdk(jdkVersion);

		Path jdkPath = Settings.getCacheDir(Cache.CacheClass.jdks).resolve("14");
		environmentVariables.set("JAVA_HOME", jdkPath.toString());

		CaptureResult<Integer> result = checkedRun(
				"jdk", "uninstall", Integer.toString(jdkVersion),
				"--jdk-providers", "default,javahome,jbang");

		assertThat(result.result, equalTo(SUCCESS_EXIT));
		assertThat(result.normalizedErr(),
				containsString("Uninstalled JDK:"));
		assertThat(result.normalizedErr(),
				containsString("[jbang] Uninstalled JDK:\n  " + jdkVersion));
	}

	@Test
	void testNonExistingJdkUninstall() {
		assertThrows(Exception.class,
				() -> checkedRun(withProviders("jdk", "uninstall", "16")));
	}

	public static void createMockJdk(int jdkVersion) {
		String fullVersion = jdkVersion + ".0.7";
		createMockJdk(fullVersion);
	}

	public static void createMockJdk(String fullVersion) {
		createMockJdk(fullVersion, TestJdk::initMockJdkDir);
	}

	public static void createMockJdkRuntime(int jdkVersion) {
		String fullVersion = jdkVersion + ".0.7";
		createMockJdk(fullVersion, TestJdk::initMockJdkDirRuntime);
	}

	public static void createMockJdk(String fullVersion, BiConsumer<Path, String> init) {
		Path jdksPath = Settings.getCacheDir(Cache.CacheClass.jdks);
		Path jdkPath = jdksPath.resolve(fullVersion + "-jbang");
		init.accept(jdkPath, fullVersion);
		Path deflink = Settings.getDefaultJdkDir();
		if (!Files.exists(deflink)) {
			Util.createLink(deflink, jdkPath);
		}
		Path defvlink = jdksPath.resolve(String.valueOf(JavaUtil.parseJavaVersion(fullVersion)));
		if (!Files.exists(defvlink)) {
			Util.createLink(defvlink, jdkPath);
		}
	}

	public static void initMockJdkDirRuntime(Path jdkPath, String version) {
		initMockJdkDir(jdkPath, version, "JAVA_RUNTIME_VERSION");
	}

	public static void initMockJdkDir(Path jdkPath, String version) {
		initMockJdkDir(jdkPath, version, "JAVA_VERSION");
	}

	private static void initMockJdkDir(Path jdkPath, String version, String key) {
		Util.mkdirs(jdkPath);
		Path jdkBinPath = jdkPath.resolve("bin");
		Util.mkdirs(jdkBinPath);
		String rawJavaVersion = key + "=\"" + version + "\"";
		Path release = jdkPath.resolve("release");
		try {
			Path javacPath = jdkBinPath.resolve("javac");
			Util.writeString(javacPath, "dummy");
			javacPath.toFile().setExecutable(true, true);
			Util.writeString(jdkBinPath.resolve("javac.exe"), "dummy");
			Util.writeString(release, rawJavaVersion);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private int countLines(String text) {
		return text.lines()
			.filter(line -> !line.trim().isEmpty())
			.mapToInt(line -> 1)
			.sum();
	}

	private String expectedExecCommand(Util.Shell shell, Path home, String... command) {
		String homeStr = execPathToString(shell, home);
		String homeOsStr = execPathToOsString(shell, home);
		String fullCmd = String.join(" ", command);
		switch (shell) {
		case bash:
			return "env PATH=\"" + homeStr + "/bin:$PATH\" JAVA_HOME='" + homeOsStr + "' " + fullCmd;
		case cmd:
			return "set \"PATH=" + homeStr + "\\bin;%PATH%\" && set \"JAVA_HOME=" + homeOsStr + "\" && "
					+ fullCmd;
		case powershell:
			return "{ $oldPath, $env:PATH, $oldHome, $env:JAVA_HOME=$env:PATH, \"" + homeStr
					+ "\\bin;$env:PATH\", $env:JAVA_HOME, '" + homeOsStr + "' ; " + fullCmd
					+ " ; $env:PATH, $env:JAVA_HOME=$oldPath, $oldHome }";
		}
		throw new IllegalStateException("Unsupported shell: " + shell);
	}

	private String execPathToString(Util.Shell shell, Path path) {
		if (Util.isWindows() && shell == Util.Shell.bash) {
			StringBuilder str = new StringBuilder();
			if (path.isAbsolute()) {
				if (path.getRoot().toString().endsWith(":\\")) {
					str.append("/").append(path.getRoot().toString().charAt(0)).append("/");
				} else {
					str.append(path.getRoot().toString().replace("\\", "/"));
				}
				for (int i = 0; i < path.getNameCount(); i++) {
					if (i > 0) {
						str.append("/");
					}
					str.append(path.getName(i).toString());
				}
			}
			return str.toString();
		}
		return path.toString();
	}

	private String execPathToOsString(Util.Shell shell, Path path) {
		if (Util.isWindows() && shell == Util.Shell.bash) {
			return path.toString().replace("\\", "\\\\");
		}
		return path.toString();
	}

	private static byte[] createMockJdkZipArchive(String version) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		String root = mockJdkArchiveRoot();
		try (ZipOutputStream zip = new ZipOutputStream(baos)) {
			zip.putNextEntry(new ZipEntry(root + "/release"));
			zip.write(("JAVA_VERSION=\"" + version + "\"").getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();

			zip.putNextEntry(new ZipEntry(root + "/bin/javac"));
			zip.write("dummy".getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		return baos.toByteArray();
	}

	private static byte[] createMockJdkZipArchiveWithoutRelease() throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		String root = mockJdkArchiveRoot();
		try (ZipOutputStream zip = new ZipOutputStream(baos)) {
			zip.putNextEntry(new ZipEntry(root + "/bin/javac"));
			zip.write("dummy".getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		return baos.toByteArray();
	}

	private static String mockJdkArchiveRoot() {
		return Util.isMac() ? "jdk/Contents/Home" : "jdk";
	}
}
