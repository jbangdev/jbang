package dev.jbang.util;

import static dev.jbang.util.NetUtil.ConnectionConfigurator.authentication;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import dev.jbang.BaseTest;
import dev.jbang.catalog.Catalog;

public class TestUtil extends BaseTest {
	public static void clearSettingsCaches() {
		Catalog.clearCache();
	}

	@Test
	void testMessageHeaderIsLocaleIndependent() {
		Locale defaultLocale = Locale.getDefault();
		try {
			// ar-SA, not ar: since Java 25 plain ar formats with Latin digits
			Locale.setDefault(Locale.forLanguageTag("ar-SA"));
			assertTrue(Util.getMsgHeader().matches("\\[jbang\\] \\[[0-9]+:[0-9]{3}\\] "));
		} finally {
			Locale.setDefault(defaultLocale);
		}
	}

	@Test
	void testRelativizeLinkTargetWithinLinkParent() throws IOException {
		Path root = Files.createTempDirectory("jbang-link");
		Path link = root.resolve("current");
		Path target = root.resolve("cache").resolve("jdks").resolve("21");

		assertEquals(root.relativize(target), Util.relativizeLinkTarget(link, target));
	}

	@Test
	void testRelativizeLinkTargetOutsideLinkParent() throws IOException {
		Path root = Files.createTempDirectory("jbang-link");
		Path link = root.resolve("links").resolve("current");
		Path target = root.resolve("targets").resolve("21");

		assertEquals(target.toAbsolutePath(), Util.relativizeLinkTarget(link, target));
	}

	@Test
	void testRelativizeLinkTargetEqualToLinkParent() {
		Path root = Paths.get("sandbox").toAbsolutePath();

		assertEquals(Paths.get("."), Util.relativizeLinkTarget(root.resolve("current"), root));
	}

	@Test
	void testRelativizeLinkTargetPreservesParentTraversal() {
		Path root = Paths.get("sandbox").toAbsolutePath();
		Path target = root.resolve("A.java");
		Path throughAlias = root.resolve("alias").resolve("..");

		assertEquals(throughAlias.resolve("A.java"),
				Util.relativizeLinkTarget(root.resolve("current"), throughAlias.resolve("A.java")));
		assertEquals(target, Util.relativizeLinkTarget(throughAlias.resolve("current"), target));
	}

	@Test
	void testGetSourcePackage() {
		assertEquals("blah", Util.getSourcePackage("package blah;").get());
		assertEquals("blahpackage", Util.getSourcePackage("package blahpackage;").get());
		assertEquals("blahpackagewonka", Util.getSourcePackage("package blahpackagewonka;").get());

	}

	@Test
	void testHasMainMethod() {

		// it's a false positive but it doesn't matter, because the code
		// would not compile anyway.
		assertTrue(Util.hasMainMethod("WOWpublic static void main("));

		// this is an edge case: when it's inside a String ...
		// But I don't think we need to handle it now
		assertTrue(Util.hasMainMethod("\"public static void main(\""));

		assertTrue(Util.hasMainMethod("public static void main("));
		assertTrue(Util.hasMainMethod("public static void main(String[] args)\n"));
		assertTrue(Util.hasMainMethod("public static void main(String... args)\n"));
		assertTrue(Util.hasMainMethod("    public static void main(String... args) {"));
		assertTrue(Util.hasMainMethod("    public static void main(String... args) {\n"));
		assertTrue(Util.hasMainMethod("class Main {public static void main("));
		assertTrue(Util.hasMainMethod("class Main { public static void main(\n"));
		assertTrue(Util.hasMainMethod("class Main {\tpublic static void main("));
		assertTrue(Util.hasMainMethod("class Main {\npublic static void main("));
		assertTrue(Util.hasMainMethod("class Main {\n\n    public static void main("));
		assertTrue(Util.hasMainMethod("       public   static   void   main  ("));
		assertTrue(Util.hasMainMethod("class Main {static public void main("));
		assertTrue(Util.hasMainMethod("       static   public   void   main  ( "));
		assertTrue(Util.hasMainMethod("}public static void main("));
		assertTrue(Util.hasMainMethod(";public static void main("));

		assertFalse(Util.hasMainMethod("class Main {public void main("));
		assertFalse(Util.hasMainMethod("class Main {static void main("));
		assertFalse(Util.hasMainMethod("public String helloWorld("));

		String content = "public class one { " +
				"              " +
				"public static void main(String... args) { " +
				"	out.println(\"ok\");" +
				"}" +
				"}";
		assertTrue(Util.hasMainMethod(content));

		content = "public static\nvoid\nmain(String\nargs[]) {";
		assertTrue(Util.hasMainMethod(content));

		// the Java 21 / JEP-445

		content = "class HelloWorld {\n" +
				"\tvoid main() {\n" +
				"\t\tSystem.out.println(\"Hello world from an instance main method o/\");\n" +
				"\t}\n" +
				"}";
		assertTrue(Util.hasMainMethod(content));

		content = "void main() {\n" +
				"\t\tSystem.out.println(\"Hello world from an unnamed main method o/\");\n" +
				"\t}\n";
		assertTrue(Util.hasMainMethod(content));

	}

	@Test
	void testExplode() throws IOException {
		Path baseDir = examplesTestFolder;

		String source = ".";

		final List<String> p = Util.explode(source, baseDir, "**.java");

		assertThat(p, hasItem("res/resource.java"));
		assertThat(p, not(hasItem("hello.jsh")));
		assertThat(p, hasItem("quote.java"));

		p.clear();
		p.addAll(Util.explode(source, baseDir, "**/*.java"));

		assertThat(p, hasItem("res/resource.java"));
		assertThat(p, not(hasItem("quote.java")));
		assertThat(p, not(hasItem("main.jsh")));

		p.clear();
		p.addAll(Util.explode(source, baseDir, "res/resource.java"));

		assertThat(p, containsInAnyOrder("res/resource.java"));
		assertThat(p, not(hasItem("test.java")));

	}

	/**
	 * On Windows a backslash is a path separator also after the first wildcard.
	 * Before, "**\\*.java" matched nothing, because the glob matcher reads a
	 * backslash as an escape.
	 */
	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testExplodeWithBackslashOnWindows() throws IOException {
		Path baseDir = examplesTestFolder;
		assertThat(Util.explode(".", baseDir, "res\\*.java"), hasItem("res/resource.java"));
		assertThat(Util.explode(".", baseDir, "**\\*.java"), hasItem("res/resource.java"));
		assertThat(Util.explode(".", baseDir, "res\\**\\*.java"), not(hasItem("quote.java")));
		assertThat(Util.explode(".", baseDir, "**\\*.java"), not(hasItem("quote.java")));
	}

	@Test
	void testExplodeWithDoubleSlash() throws IOException {
		assertThat(Util.explode(".", examplesTestFolder, "res//*.java"), hasItem("res/resource.java"));
	}

	/**
	 * A link to a folder is a folder: a glob does not match it, and "**" goes into
	 * it, as for any other folder. Before, a link to a folder was matched as a file
	 * (so "//FILES res/*" failed the build), and "**" did not go into it.
	 */
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testExplodeTreatsLinkToFolderAsFolder() throws IOException {
		Path res = Files.createDirectories(cwdDir.resolve("res"));
		Files.createFile(res.resolve("a.txt"));
		Files.createFile(Files.createDirectories(res.resolve("realdir")).resolve("inreal.txt"));
		Path elsewhere = Files.createDirectories(cwdDir.resolve("elsewhere"));
		Files.createFile(elsewhere.resolve("inlinked.txt"));
		Files.createSymbolicLink(res.resolve("linkdir"), Paths.get("../elsewhere"));

		assertThat(Util.explode(".", cwdDir, "res/*"), containsInAnyOrder("res/a.txt"));
		assertThat(Util.explode(".", cwdDir, "res/**.txt"),
				containsInAnyOrder("res/a.txt", "res/realdir/inreal.txt", "res/linkdir/inlinked.txt"));
	}

	/**
	 * A link to a folder above it is a loop. The walk skips it and stops.
	 */
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testExplodeStopsAtLinkLoop() throws IOException {
		Path res = Files.createDirectories(cwdDir.resolve("res"));
		Files.createFile(res.resolve("a.txt"));
		Files.createSymbolicLink(res.resolve("loop"), Paths.get(".."));
		assertThat(Util.explode(".", cwdDir, "res/**.txt"), containsInAnyOrder("res/a.txt"));
	}

	@Test
	void testExplodeAbs() throws IOException {

		String source = ".";
		String dir = examplesTestFolder.toString().replace('\\', '/');

		final List<String> p = Util.explode(source, cwdDir, dir + "/**.java");

		assertThat(p, hasItem(dir + "/res/resource.java"));
		assertThat(p, not(hasItem(dir + "/hello.jsh")));
		assertThat(p, hasItem(dir + "/quote.java"));

		p.clear();
		p.addAll(Util.explode(source, cwdDir, dir + "/**/*.java"));

		assertThat(p, hasItem(dir + "/res/resource.java"));
		assertThat(p, not(hasItem(dir + "/quote.java")));
		assertThat(p, not(hasItem(dir + "/main.jsh")));

		p.clear();
		p.addAll(Util.explode(source, cwdDir, dir + "/res/resource.java"));

		assertThat(p, containsInAnyOrder(dir + "/res/resource.java"));
		assertThat(p, not(hasItem(dir + "/test.java")));

	}

	@Test
	void testFileNameFromUrl() {
		assertThat(NetUtil.fileNameFromUrl("https://example.com/dir/x.txt"), equalTo("x.txt"));
		assertThat(NetUtil.fileNameFromUrl("https://example.com/x.txt?v2"), equalTo("x.txt"));
		assertThat(NetUtil.fileNameFromUrl("https://example.com/dir/"), equalTo("dir"));
		// the fragment is not part of the name
		assertThat(NetUtil.fileNameFromUrl("https://example.com/x.txt#part"), equalTo("x.txt"));
		assertThat(NetUtil.fileNameFromUrl("https://example.com/x.txt?a=b/c#part"), equalTo("x.txt"));
		// not decoded, so that an encoded "/" does not split the name
		assertThat(NetUtil.fileNameFromUrl("https://example.com/a%2Fb.txt"), equalTo("a%2Fb.txt"));
		// not a strict URI (a space that is not encoded): the same rules without URI
		assertThat(NetUtil.fileNameFromUrl("https://example.com/my file.txt#x"), equalTo("my file.txt"));
		// no path: the host, as before
		assertThat(NetUtil.fileNameFromUrl("https://example.com"), equalTo("example.com"));
		// the download keeps the query for other URLs than HTTP(S)
		assertThat(NetUtil.downloadFileName("https://example.com/x.txt?v2"), equalTo("x.txt"));
		assertThat(NetUtil.downloadFileName("file:/tmp/x.txt?v2"), equalTo("x.txt?v2"));
	}

	@Test
	void testDispostionFilename() {
		assertThat(NetUtil.getDispositionFilename("inline; filename=token"), equalTo("token"));
		assertThat(NetUtil.getDispositionFilename("inline; filename=\"quoted string\""), equalTo("quoted string"));
		assertThat(NetUtil.getDispositionFilename("inline; filename*=iso-8859-1'en'%A3%20rates"), equalTo("£ rates"));
		assertThat(NetUtil.getDispositionFilename("inline; filename*=UTF-8''%c2%a3%20and%20%e2%82%ac%20rates"),
				equalTo("£ and € rates"));
		assertThat(NetUtil.getDispositionFilename("inline; filename=token; filename*=iso-8859-1'en'%A3%20rates"),
				equalTo("£ rates"));
		// The spec actually tells us to always use filename* but our implementation is
		// too dumb for that
		assertThat(NetUtil.getDispositionFilename("inline; filename*=iso-8859-1'en'%A3%20rates; filename=token"),
				equalTo("token"));
		// assertThat(Util.getDispositionFilename("inline;
		// filename*=iso-fake-1''dummy"), equalTo(""));
	}

	@Test
	void testUrlBasicAuth() throws IOException {
		System.setProperty("SOME_USERNAME", "JohnDoe");
		System.setProperty("SOME_PASSWORD", "VeryStrongPassword1");
		URLConnection connection = new NoOpUrlConnection(
				new URL("https://${SOME_USERNAME}:${SOME_PASSWORD}@example.com"));

		authentication().configure(connection);

		assertThat(connection.getRequestProperty("Authorization"),
				equalTo("Basic Sm9obkRvZTpWZXJ5U3Ryb25nUGFzc3dvcmQx"));
	}

	@Test
	void testToJavaIdentifier() {
		// dont get a leading underscore if a valid name
		assertThat(Util.toJavaIdentifier("HelloWorld"), equalTo("HelloWorld"));
		assertThat(Util.toJavaIdentifier("_underscore"), equalTo("_underscore"));
		assertThat(Util.toJavaIdentifier("Ångström"), equalTo("Ångström"));
		assertThat(Util.toJavaIdentifier("café"), equalTo("café"));

		// Leading digits are handled by the extra underscore
		assertThat(Util.toJavaIdentifier("123abc"), equalTo("_123abc"));
		assertThat(Util.toJavaIdentifier("0test"), equalTo("_0test"));

		// Invalid characters are replaced with underscores
		assertThat(Util.toJavaIdentifier("foo-bar"), equalTo("_foo_bar"));
		assertThat(Util.toJavaIdentifier("hello world"), equalTo("_hello_world"));
		assertThat(Util.toJavaIdentifier("my.package.Class"), equalTo("_my_package_Class"));
		assertThat(Util.toJavaIdentifier("test+plus"), equalTo("_test_plus"));
	}

	@Test
	void testHasExecutableExtension() {
		// Should recognize .jar files
		assertTrue(Util.hasExecutableExtension("myapp.jar"));
		assertTrue(Util.hasExecutableExtension("MyApp.JAR"));
		assertTrue(Util.hasExecutableExtension("/path/to/app.jar"));

		// Should recognize .war files
		assertTrue(Util.hasExecutableExtension("myapp.war"));
		assertTrue(Util.hasExecutableExtension("MyApp.WAR"));
		assertTrue(Util.hasExecutableExtension("/path/to/app.war"));

		// Should not recognize other files
		assertFalse(Util.hasExecutableExtension("script.java"));
		assertFalse(Util.hasExecutableExtension("script.jsh"));
		assertFalse(Util.hasExecutableExtension("script.kt"));
		assertFalse(Util.hasExecutableExtension("script"));
		assertFalse(Util.hasExecutableExtension((String) null));
	}

	@Test
	void testUnkebabify() {
		// Executable archives should not be renamed
		assertThat(Util.unkebabify("myapp.jar"), equalTo("myapp.jar"));
		assertThat(Util.unkebabify("myapp.war"), equalTo("myapp.war"));
		assertThat(Util.unkebabify("script.jsh"), equalTo("script.jsh"));

		// Java source files should remain unchanged
		assertThat(Util.unkebabify("MyClass.java"), equalTo("MyClass.java"));

		// Extension-less files should get .java added
		assertThat(Util.unkebabify("my-script"), equalTo("MyScript.java"));
	}

	@Test
	void testRunCommandQuietlyReturnsOnlyStdout() throws IOException {
		// like glab, which prints an update notice on stderr next to the token
		Path script = writeScript("token", "[glab] Update available");
		assertEquals("token", Util.runCommandQuietly(null, null, 10, script.toString()));
	}

	@Test
	void testRunCommandQuietlyIgnoresStderrWithoutStdout() throws IOException {
		// like glab for a host it has no token for: exit 0, nothing on stdout
		Path script = writeScript(null, "[glab] Update available");
		assertEquals("", Util.runCommandQuietly(null, null, 10, script.toString()));
	}

	@Test
	void testRunCommandStillIncludesStderr() throws IOException {
		// e.g. java -version prints to stderr
		Path script = writeScript("out", "err");
		assertThat(Util.runCommand(script.toString()), containsString("err"));
	}

	private Path writeScript(String stdout, String stderr) throws IOException {
		Path script;
		StringBuilder sb = new StringBuilder();
		if (Util.isWindows()) {
			script = cwdDir.resolve("cmd.cmd");
			sb.append("@echo off\r\n");
			if (stdout != null) {
				sb.append("echo ").append(stdout).append("\r\n");
			}
			sb.append("echo ").append(stderr).append(" 1>&2\r\n");
		} else {
			script = cwdDir.resolve("cmd.sh");
			sb.append("#!/bin/sh\n");
			if (stdout != null) {
				sb.append("echo '").append(stdout).append("'\n");
			}
			sb.append("echo '").append(stderr).append("' >&2\n");
		}
		Files.write(script, sb.toString().getBytes());
		script.toFile().setExecutable(true);
		return script;
	}
}
