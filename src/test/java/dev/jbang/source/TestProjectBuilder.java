package dev.jbang.source;

import static dev.jbang.util.Util.MAIN_JAVA;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasEntry;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.iterableWithSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
import dev.jbang.dependencies.MavenRepo;
import dev.jbang.resources.ResourceNotFoundException;
import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.resolvers.AliasResourceResolver;
import dev.jbang.util.Util;
import dev.jbang.util.WarTestFixtures;

public class TestProjectBuilder extends BaseTest {

	/**
	 * A //SOURCES, //FILES or //DOCS entry that no resolver recognizes is kept as
	 * an unresolvable reference with the same reason, so that the project still
	 * builds (for "jbang info"). A //FILES entry into a folder ("dir/=file") gets
	 * the file name from the entry, and its reason is not wrapped in a second error
	 * (#2914).
	 */
	@Test
	void testUnresolvableSourcesFilesAndDocs() throws IOException {
		Path src = cwdDir.resolve("missingrefs.java");
		Files.write(src, ("//SOURCES nosuchsource.java\n"
				+ "//FILES conf/=nosuchfile.txt\n"
				+ "//DOCS nosuchdoc.md\n"
				+ "public class missingrefs { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);

		ResourceRef srcRef = prj.getMainSourceSet()
			.getSources()
			.stream()
			.filter(r -> "nosuchsource.java".equals(r.getOriginalResource()))
			.findFirst()
			.get();
		assertUnresolvable(srcRef);
		assertThat(srcRef.getUnresolvedReason().get(),
				startsWith("not found at " + src.resolveSibling("nosuchsource.java")));

		assertThat(prj.getMainSourceSet().getResources(), hasSize(1));
		RefTarget file = prj.getMainSourceSet().getResources().get(0);
		assertUnresolvable(file.getSource());
		assertThat(file.getTarget(), equalTo(Paths.get("conf", "nosuchfile.txt")));

		assertThat(prj.getDocs(), hasSize(1));
		DocRef doc = prj.getDocs().get(0);
		assertUnresolvable(doc.getRef());
	}

	/**
	 * An absolute //FILES path is not allowed. The reason tells which part is
	 * absolute: the file or its target.
	 */
	@Test
	void testFilesWithAbsolutePaths() throws IOException {
		Files.write(cwdDir.resolve("local.txt"), "hi".getBytes());
		Path absolute = cwdDir.resolve("abs.txt").toAbsolutePath();
		Path absoluteTarget = cwdDir.resolve("out").toAbsolutePath();
		Path src = cwdDir.resolve("absfiles.java");
		Files.write(src, ("//FILES " + absoluteTarget + "=local.txt\n"
				+ "//FILES " + absolute + "\n"
				+ "public class absfiles { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);

		List<RefTarget> files = prj.getMainSourceSet().getResources();
		assertThat(files, hasSize(2));
		assertThat(files.get(0).getSource().getUnresolvedReason().get(),
				equalTo("its target " + absoluteTarget + " is an absolute path, and //FILES allows only relative paths"
						+ " (referenced from " + src + ")"));
		assertThat(files.get(1).getSource().getUnresolvedReason().get(),
				equalTo("it is an absolute path, and //FILES allows only relative paths"
						+ " (referenced from " + src + ")"));
	}

	/**
	 * "//FILES alias=folder" puts all files of the folder into the folder "alias",
	 * also files in subfolders. Before, the alias was a folder only for a glob, so
	 * all files got the target "alias", and only one of them was in the jar
	 * (#1664).
	 */
	@Test
	void testFilesWithFolderAndAlias() throws IOException {
		Path templates = Files.createDirectories(cwdDir.resolve("resources").resolve("templates"));
		Files.write(templates.resolve("a.txt"), "a".getBytes());
		Files.write(templates.resolve("b.txt"), "b".getBytes());
		Files.write(Files.createDirectories(templates.resolve("sub")).resolve("c.txt"), "c".getBytes());
		Path app = Files.createDirectories(cwdDir.resolve("app"));
		Path src = app.resolve("folderfiles.java");
		Files.write(src, ("//FILES templates=../resources/templates\n"
				+ "//FILES slash/=../resources/templates\n"
				+ "//FILES sourceslash=../resources/templates/\n"
				+ "//FILES one.txt=../resources/templates/a.txt\n"
				+ "public class folderfiles { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);

		List<Path> targets = prj.getMainSourceSet()
			.getResources()
			.stream()
			.map(RefTarget::getTarget)
			.collect(Collectors.toList());
		assertThat(targets, containsInAnyOrder(
				Paths.get("templates", "a.txt"), Paths.get("templates", "b.txt"),
				Paths.get("templates", "sub", "c.txt"),
				Paths.get("slash", "a.txt"), Paths.get("slash", "b.txt"), Paths.get("slash", "sub", "c.txt"),
				// a "/" at the end of the source does not change anything
				Paths.get("sourceslash", "a.txt"), Paths.get("sourceslash", "b.txt"),
				Paths.get("sourceslash", "sub", "c.txt"),
				// a single file keeps the alias as its name
				Paths.get("one.txt")));
	}

	/**
	 * Two //FILES entries with other sources that go to the same place in the jar
	 * give a warning: only the last one is used. The same entry two times, and a
	 * folder with an alias, give no warning.
	 */
	@Test
	void testFilesWithSameTargetWarns() throws Exception {
		Files.write(cwdDir.resolve("x.txt"), "x".getBytes());
		Files.write(cwdDir.resolve("y.txt"), "y".getBytes());
		Path templates = Files.createDirectories(cwdDir.resolve("templates"));
		Files.write(templates.resolve("a.txt"), "a".getBytes());
		Files.write(templates.resolve("b.txt"), "b".getBytes());
		Path src = cwdDir.resolve("samefiles.java");
		Files.write(src, ("//FILES a.txt=x.txt\n"
				+ "//FILES a.txt=y.txt\n"
				+ "//FILES x.txt\n"
				+ "//FILES x.txt\n"
				+ "//FILES tpl=templates\n"
				+ "public class samefiles { public static void main(String... a) {} }\n")
			.getBytes());

		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));

		assertThat(result.err, containsString("//FILES: 'x.txt' and 'y.txt' both go to 'a.txt' in the jar."
				+ " Only 'y.txt' is used."));
		// one warning only: not for "x.txt" two times, and not for the folder
		assertThat(result.err.split("both go to", -1).length - 1, equalTo(1));
	}

	/**
	 * The //FILES entries of all files of a project go into one jar, so two entries
	 * in different files (the script and a //SOURCES file) with the same target
	 * also give a warning.
	 */
	@Test
	void testFilesWithSameTargetInOtherFileWarns() throws Exception {
		Files.write(cwdDir.resolve("x.txt"), "x".getBytes());
		Files.write(cwdDir.resolve("y.txt"), "y".getBytes());
		Path lib = Files.createDirectories(cwdDir.resolve("lib"));
		Files.write(lib.resolve("Other.java"), "//FILES a.txt=../y.txt\nclass Other {}\n".getBytes());
		Path src = cwdDir.resolve("twofiles.java");
		Files.write(src, ("//SOURCES lib/Other.java\n"
				+ "//FILES a.txt=x.txt\n"
				+ "public class twofiles { public static void main(String... a) {} }\n")
			.getBytes());

		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));

		assertThat(result.err, containsString("//FILES: 'x.txt' and 'y.txt' both go to 'a.txt' in the jar."
				+ " Only 'y.txt' is used."));
	}

	/**
	 * A URL gets the name of its download, without the query, so
	 * "https://example.com/x.txt?v2" goes to "x.txt" in the jar. The check does not
	 * download the file.
	 */
	@Test
	void testFilesWithSameTargetFromUrlWarns() throws Exception {
		Files.write(cwdDir.resolve("y.txt"), "y".getBytes());
		Path src = cwdDir.resolve("urlfiles.java");
		Files.write(src, ("//FILES https://example.com/x.txt?v2\n"
				+ "//FILES x.txt=y.txt\n"
				+ "public class urlfiles { public static void main(String... a) {} }\n")
			.getBytes());

		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));

		assertThat(result.err, containsString("//FILES: 'https://example.com/x.txt?v2' and 'y.txt' both go to"
				+ " 'x.txt' in the jar. Only 'y.txt' is used."));
	}

	/**
	 * A jar cannot have a file and a folder with the same name: "conf=settings.txt"
	 * and "conf=confdir" give one warning, in both orders, also when the folder has
	 * many files.
	 */
	@Test
	void testFilesWithFileAndFolderOfSameNameWarns() throws Exception {
		Files.write(cwdDir.resolve("settings.txt"), "s".getBytes());
		Path confdir = Files.createDirectories(cwdDir.resolve("confdir"));
		Files.write(confdir.resolve("a.txt"), "a".getBytes());
		Files.write(confdir.resolve("b.txt"), "b".getBytes());
		String[][] orders = { { "conf=settings.txt", "conf=confdir" }, { "conf=confdir", "conf=settings.txt" } };
		for (String[] order : orders) {
			Path src = cwdDir.resolve("fileandfolder.java");
			Files.write(src, ("//FILES " + order[0] + "\n//FILES " + order[1] + "\n"
					+ "public class fileandfolder { public static void main(String... a) {} }\n")
				.getBytes());

			CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));

			assertThat(Arrays.toString(order), result.err,
					containsString("//FILES: 'settings.txt' goes to the file 'conf', and 'confdir" + File.separator));
			assertThat(Arrays.toString(order), result.err,
					containsString("A jar cannot have a file and a folder with the same name."));
			assertThat(Arrays.toString(order), result.err.split("A jar cannot have", -1).length - 1, equalTo(1));
		}
	}

	/**
	 * A //FILES URL must not go through the check for an absolute path: on Windows,
	 * Paths.get("https://...") fails with "Illegal char <:>", so the build failed
	 * for every //FILES URL. The project builds without a download.
	 */
	@Test
	void testFilesWithUrl() throws IOException {
		Path src = cwdDir.resolve("urlfile.java");
		Files.write(src, ("//FILES https://example.com/x.txt\n"
				+ "//FILES conf/=https://example.com/y.txt\n"
				+ "public class urlfile { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);
		assertThat(prj.getMainSourceSet()
			.getResources()
			.stream()
			.map(r -> r.getSource().getOriginalResource())
			.collect(Collectors.toList()),
				containsInAnyOrder("https://example.com/x.txt", "https://example.com/y.txt"));
	}

	/**
	 * On Linux and macOS a backslash is a character of a file name, so "dir\x.txt"
	 * and "dir/x.txt" are two files, and there is no warning.
	 */
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testFilesWithBackslashInTargetOnPosix() throws Exception {
		Files.write(cwdDir.resolve("a.txt"), "a".getBytes());
		Files.write(cwdDir.resolve("b.txt"), "b".getBytes());
		Path src = cwdDir.resolve("backslash.java");
		Files.write(src, ("//FILES dir\\x.txt=a.txt\n"
				+ "//FILES dir/x.txt=b.txt\n"
				+ "public class backslash { public static void main(String... a) {} }\n")
			.getBytes());
		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));
		assertThat(result.err, not(containsString("//FILES:")));
	}

	/**
	 * On Windows a backslash and "/" are the same separator, so "dir\x.txt" and
	 * "dir/x.txt" go to the same place.
	 */
	@Test
	@EnabledOnOs(OS.WINDOWS)
	void testFilesWithBackslashInTargetOnWindows() throws Exception {
		Files.write(cwdDir.resolve("a.txt"), "a".getBytes());
		Files.write(cwdDir.resolve("b.txt"), "b".getBytes());
		Path src = cwdDir.resolve("backslash.java");
		Files.write(src, ("//FILES dir\\x.txt=a.txt\n"
				+ "//FILES dir/x.txt=b.txt\n"
				+ "public class backslash { public static void main(String... a) {} }\n")
			.getBytes());
		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));
		assertThat(result.err, containsString("both go to 'dir\\x.txt' in the jar. Only 'b.txt' is used."));
	}

	/**
	 * A file: URL keeps its query in the download name (only HTTP removes it), so
	 * "file:.../x.txt?v2" and "x.txt=..." go to different places.
	 */
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void testFilesWithFileUrlKeepsQuery() throws Exception {
		Files.write(cwdDir.resolve("local.txt"), "l".getBytes());
		Path src = cwdDir.resolve("fileurl.java");
		Files.write(src, ("//FILES file:" + cwdDir.resolve("x.txt") + "?v2\n"
				+ "//FILES x.txt=local.txt\n"
				+ "public class fileurl { public static void main(String... a) {} }\n")
			.getBytes());
		CaptureResult<Project> result = captureOutput(() -> Project.builder().build(src));
		assertThat(result.err, not(containsString("//FILES:")));
	}

	private static void assertUnresolvable(ResourceRef ref) {
		assertThat(ref.isResolved(), is(false));
		assertThat(ref.getUnresolvedReason().get(), startsWith("not found at "));
	}

	/**
	 * A //DEPS entry that is not a Maven coordinate and not a file that exists must
	 * not give a NullPointerException (#2330). As for a missing //SOURCES file, the
	 * project builds (so "jbang info" works), and the code build fails with an
	 * error that names the entry.
	 */
	@Test
	void testDepsWithUnresolvableSourceRef() throws IOException {
		Path src = cwdDir.resolve("missingdep.java");
		Files.write(src, ("//DEPS nosuchfile.java\n"
				+ "public class missingdep { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);
		assertThat(prj.getSubProjects(), hasSize(1));
		ResourceRef depRef = prj.getSubProjects().get(0).getResourceRef();
		assertThat(depRef.isResolved(), is(false));
		assertThat(depRef.getOriginalResource(), equalTo("nosuchfile.java"));

		ResourceNotFoundException e = assertThrows(ResourceNotFoundException.class, prj::codeBuilder);
		assertThat(e.getMessage(), startsWith("Could not read 'nosuchfile.java': not found at "));
	}

	/**
	 * A comma separates dependencies, so "g:a:v:mac,linux,win" gives the entries
	 * "linux" and "win". Each one is an unresolvable entry like any other.
	 */
	@Test
	void testDepsWithCommaSeparatedClassifiers() throws IOException {
		Path src = cwdDir.resolve("classifiers.java");
		Files.write(src, ("//DEPS org.openjfx:javafx-controls:21.0.5:mac,linux,win\n"
				+ "public class classifiers { public static void main(String... a) {} }\n")
			.getBytes());
		Project prj = Project.builder().build(src);
		assertThat(prj.getMainSourceSet().getDependencies(), hasItem("org.openjfx:javafx-controls:21.0.5:mac"));
		assertThat(prj.getSubProjects()
			.stream()
			.map(p -> p.getResourceRef().getOriginalResource())
			.collect(Collectors.toList()), contains("linux", "win"));

		ResourceNotFoundException e = assertThrows(ResourceNotFoundException.class, prj::codeBuilder);
		assertThat(e.getMessage(), containsString("'linux'"));
	}

	@Test
	void testDuplicateAnonRepos() {
		ProjectBuilder pb = Project.builder();
		pb.additionalRepositories(Arrays.asList("foo=http://foo", "foo=http://foo"));
		Path src = examplesTestFolder.resolve("quote.java");
		Project prj = pb.build(src);
		assertThrows(ExitException.class, () -> {
			BuildContext.forProject(prj).resolveClassPath();
		});
	}

	@Test
	void testDuplicateNamedRepos() {
		ProjectBuilder pb = Project.builder();
		pb.additionalRepositories(Arrays.asList("foo=http://foo", "foo=http://foo"));
		Path src = examplesTestFolder.resolve("quote.java");
		Project prj = pb.build(src);
		assertThrows(ExitException.class, () -> {
			BuildContext.forProject(prj).resolveClassPath();
		});
	}

	@Test
	void testReposSameIdDifferentUrl() {
		ProjectBuilder pb = Project.builder();
		pb.additionalRepositories(Arrays.asList("foo=http://foo", "foo=http://bar"));
		Path src = examplesTestFolder.resolve("quote.java");
		Project prj = pb.build(src);
		assertThrows(IllegalArgumentException.class, () -> {
			BuildContext.forProject(prj).resolveClassPath();
		});
	}

	@Test
	void testSourceTags() {
		ProjectBuilder pb = Project.builder();
		Path src = examplesTestFolder.resolve("alltags.java");
		Project prj = pb.build(src);
		assertThat(prj.getDescription().get(), equalTo("some description"));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(2));
		assertThat(prj.getRuntimeOptions(), contains("--add-opens", "java.base/java.net=ALL-UNNAMED"));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(6));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				ResourceRef.forFile(src),
				ResourceRef.forFile(examplesTestFolder.resolve("Two.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("gh_fetch_release_assets.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("gh_release_stats.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("nested/NestedTwo.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("nested/NestedOne.java"))));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(3));
		assertThat(prj.getMainSourceSet().getResources(), containsInAnyOrder(
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")), null),
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")),
						Paths.get("renamed.properties")),
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")),
						Paths.get("META-INF/application.properties"))));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(5));
		assertThat(prj.getMainSourceSet().getDependencies(), contains(
				"dummy.org:dummy:1.2.3",
				"info.picocli:picocli:4.6.3",
				"org.kohsuke:github-api:1.116",
				"info.picocli:picocli:4.6.3",
				"org.kohsuke:github-api:1.116"));
		assertThat(prj.getRepositories(), iterableWithSize(1));
		assertThat(prj.getRepositories(), contains(new MavenRepo("dummy", "http://dummy")));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(0));
		assertThat(prj.getProperties(), anEmptyMap());
		assertThat(prj.getJavaVersion(), equalTo("11+"));
		assertThat(prj.getMainClass(), equalTo("mainclass"));
		assertThat(prj.getModuleName().get(), equalTo("mymodule"));
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(4));
		assertThat(prj.getMainSourceSet().getCompileOptions(),
				contains("-g", "-parameters", "--enable-preview", "--verbose"));
		assertThat(prj.isNativeImage(), is(Boolean.FALSE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet().getNativeOptions(), contains("-O1", "-d"));
		assertThat(prj.enableCDS(), is(Boolean.TRUE));
		assertThat(prj.enablePreview(), is(Boolean.TRUE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(3));
		assertThat(prj.getManifestAttributes(), hasEntry("one", "1"));
		assertThat(prj.getManifestAttributes(), hasEntry("two", "2"));
		assertThat(prj.getManifestAttributes(), hasEntry("three", "3"));
		assertThat(prj.getDocs(), iterableWithSize(2));
		assertThat(prj.getDocs(), containsInAnyOrder(
				DocRef.create("javadoc", ResourceRef.forFile(examplesTestFolder.resolve("readme.md"))),
				DocRef.create(ResourceRef.forFile(examplesTestFolder.resolve("readme.adoc")))));
	}

	@Test
	void testJar() {
		ProjectBuilder pb = Project.builder();
		Path src = examplesTestFolder.resolve("hellojar.jar");
		Project prj = pb.build(src);
		assertThat(prj.getDescription().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(0));
		assertThat(prj.getRepositories(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(0));
		assertThat(prj.getProperties(), anEmptyMap());
		assertThat(prj.getJavaVersion(), equalTo("8+"));
		assertThat(prj.getMainClass(), equalTo("helloworld"));
		assertThat(prj.getModuleName().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(0));
		assertThat(prj.isNativeImage(), is(Boolean.FALSE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(0));
		assertThat(prj.enableCDS(), is(Boolean.FALSE));
		assertThat(prj.enablePreview(), is(Boolean.FALSE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(0));
	}

	@Test
	void testGAV() {
		ProjectBuilder pb = Project.builder();
		String gav = "org.eclipse.jgit:org.eclipse.jgit.pgm:5.9.0.202009080501-r";
		Project prj = pb.build(gav);
		assertThat(prj.getDescription().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getDependencies(), contains(gav));
		assertThat(prj.getRepositories(), iterableWithSize(0));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(0));
		assertThat(prj.getProperties(), anEmptyMap());
		assertThat(prj.getJavaVersion(), nullValue());
		assertThat(prj.getMainClass(), equalTo("org.eclipse.jgit.pgm.Main"));
		assertThat(prj.getModuleName().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(0));
		assertThat(prj.isNativeImage(), is(Boolean.FALSE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(0));
		assertThat(prj.enableCDS(), is(Boolean.FALSE));
		assertThat(prj.enablePreview(), is(Boolean.FALSE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(0));
	}

	@Test
	void testAliasSource() throws IOException {
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build("alltags");
		assertThat(prj.getDescription().get(), equalTo("some description"));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(4));
		assertThat(prj.getRuntimeOptions(),
				contains("--add-opens", "java.base/java.net=ALL-UNNAMED", "-Dfoo=bar", "-Dbar=aap noot mies"));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(7));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				new AliasResourceResolver.AliasedResourceRef(prj.getResourceRef(), null, null),
				ResourceRef.forFile(examplesTestFolder.resolve("Two.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("gh_fetch_release_assets.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("gh_release_stats.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("nested/NestedTwo.java")),
				ResourceRef.forFile(examplesTestFolder.resolve("nested/NestedOne.java")),
				ResourceRef.forResolvedResource("helloworld.java", examplesTestFolder.resolve("helloworld.java"))));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(4));
		assertThat(prj.getMainSourceSet().getResources(), containsInAnyOrder(
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")), null),
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")),
						Paths.get("renamed.properties")),
				RefTarget.create(ResourceRef.forFile(examplesTestFolder.resolve("res/resource.properties")),
						Paths.get("META-INF/application.properties")),
				RefTarget.create(ResourceRef.forResolvedResource("res/test.properties",
						examplesTestFolder.resolve("res/test.properties")), null)));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(6));
		assertThat(prj.getMainSourceSet().getDependencies(), contains(
				"dummy.org:dummy:1.2.3",
				"info.picocli:picocli:4.6.3",
				"org.kohsuke:github-api:1.116",
				"info.picocli:picocli:4.6.3",
				"org.kohsuke:github-api:1.116",
				"twodep"));
		assertThat(prj.getRepositories(), iterableWithSize(2));
		assertThat(prj.getRepositories(),
				contains(new MavenRepo("dummy", "http://dummy"), new MavenRepo("tworepo", "tworepo")));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getClassPaths(), contains("twocp"));
		assertThat(prj.getProperties(), aMapWithSize(1));
		assertThat(prj.getProperties(), hasEntry("two", "2"));
		assertThat(prj.getJavaVersion(), equalTo("twojava"));
		assertThat(prj.getMainClass(), equalTo("mainclass")); // This is not updated from Alias here!
		assertThat(prj.getModuleName().get(), equalTo("mymodule")); // This is not updated from Alias here!
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(5));
		assertThat(prj.getMainSourceSet().getCompileOptions(),
				contains("-g", "-parameters", "--enable-preview", "--verbose", "--ctwo"));
		assertThat(prj.isNativeImage(), is(Boolean.TRUE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(4));
		assertThat(prj.getMainSourceSet().getNativeOptions(), contains("-O1", "-d", "-O1", "--ntwo"));
		assertThat(prj.enableCDS(), is(Boolean.TRUE));
		assertThat(prj.enablePreview(), is(Boolean.TRUE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(7));
		assertThat(prj.getManifestAttributes(), hasEntry("one", "1"));
		assertThat(prj.getManifestAttributes(), hasEntry("two", "2"));
		assertThat(prj.getManifestAttributes(), hasEntry("three", "3"));
		assertThat(prj.getManifestAttributes(), hasEntry("foo", "true"));
		assertThat(prj.getManifestAttributes(), hasEntry("bar", "baz"));
		assertThat(prj.getManifestAttributes(), hasEntry("baz", "nada"));
		assertThat(prj.getManifestAttributes(), hasEntry("twom", "2"));
	}

	@Test
	void testAliasExplicitVersionExposedAsProperty() throws IOException {
		// alias:version on a plain file (no pattern) exposes jbang.app.version to the
		// script
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build("helloworld:1.2.3");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "1.2.3"));
	}

	@Test
	void testAliasWithoutVersionHasNoVersionProperty() throws IOException {
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build("helloworld");
		assertThat(prj.getProperties(), not(hasEntry("jbang.app.version", "1.2.3")));
		assertThat(prj.getProperties().containsKey("jbang.app.version"), is(Boolean.FALSE));
	}

	@Test
	void testExplicitVersionPropertyWinsOverAliasVersion() throws IOException {
		// An explicit -Djbang.app.version=<version> must not be clobbered by
		// alias:version
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder()
			.setProperties(Collections.singletonMap("jbang.app.version", "2.33"));
		Project prj = pb.build("helloworld:1.2");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "2.33"));
	}

	// --- Scenarios discussed on PR #2433 ---------------------------------------
	// Alias `versiondefault` defines a default via its properties block:
	// { "script-ref": "helloworld.java", "properties": { "jbang.app.version":
	// "2.7.4" } }
	// Agreed precedence: -D (command line) > alias:version selector > alias
	// properties
	// default.

	@Test
	void testAliasPropertiesDefaultVersion() throws IOException {
		// No :version, no -D -> the alias properties-block default is used
		Util.setCwd(examplesTestFolder);
		Project prj = Project.builder().build("versiondefault");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "2.7.4"));
	}

	@Test
	void testAliasVersionOverridesPropertiesDefault() throws IOException {
		// alias:version must override the alias properties-block default
		Util.setCwd(examplesTestFolder);
		Project prj = Project.builder().build("versiondefault:2.7.5b1");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "2.7.5b1"));
	}

	@Test
	void testExplicitPropertyWinsOverVersionAndPropertiesDefault() throws IOException {
		// An explicit -Djbang.app.version wins over both the selector and the alias
		// default
		Util.setCwd(examplesTestFolder);
		Project prj = Project.builder()
			.setProperties(Collections.singletonMap("jbang.app.version", "1.2.3"))
			.build("versiondefault:2.7.5b1");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "1.2.3"));
	}

	// --- Command-line -D vs alias `properties` block: should MERGE per-key, -D
	// winning
	// (today it is an all-or-nothing block override; these pin the desired merge)
	// ------

	@Test
	void testAliasPropertiesMergedWithCommandLineProperties() throws IOException {
		// alias `alltags` defines properties { "two": "2" }; an unrelated -D must merge
		// in
		Util.setCwd(examplesTestFolder);
		Map<String, String> cli = new HashMap<>();
		cli.put("foo", "bar");
		Project prj = Project.builder().setProperties(cli).build("alltags");
		assertThat(prj.getProperties(), hasEntry("two", "2")); // from alias properties
		assertThat(prj.getProperties(), hasEntry("foo", "bar")); // from -D
	}

	@Test
	void testCommandLinePropertyOverridesAliasPropertyPerKey() throws IOException {
		// same key in both -> -D wins for that key
		Util.setCwd(examplesTestFolder);
		Project prj = Project.builder()
			.setProperties(Collections.singletonMap("two", "99"))
			.build("alltags");
		assertThat(prj.getProperties(), hasEntry("two", "99"));
	}

	@Test
	void testUnrelatedCommandLinePropertyKeepsAliasDefault() throws IOException {
		// an unrelated -D must NOT wipe the alias properties-block default
		Util.setCwd(examplesTestFolder);
		Project prj = Project.builder()
			.setProperties(Collections.singletonMap("foo", "bar"))
			.build("versiondefault");
		assertThat(prj.getProperties(), hasEntry("jbang.app.version", "2.7.4"));
		assertThat(prj.getProperties(), hasEntry("foo", "bar"));
	}

	@Test
	void testAliasJar() throws IOException {
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder();
		Project prj = pb.build("hellojar");
		assertThat(prj.getDescription().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(2));
		assertThat(prj.getRuntimeOptions(), contains("-Dfoo=bar", "-Dbar=aap noot mies"));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				ResourceRef.forResolvedResource("helloworld.java", examplesTestFolder.resolve("helloworld.java"))));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getResources(), containsInAnyOrder(
				RefTarget.create(ResourceRef.forResolvedResource("res/test.properties",
						examplesTestFolder.resolve("res/test.properties")), null)));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getDependencies(), contains("twodep"));
		assertThat(prj.getRepositories(), iterableWithSize(1));
		assertThat(prj.getRepositories(), contains(new MavenRepo("tworepo", "tworepo")));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getClassPaths(), contains("twocp"));
		assertThat(prj.getProperties(), aMapWithSize(1));
		assertThat(prj.getProperties(), hasEntry("two", "2"));
		assertThat(prj.getJavaVersion(), equalTo("twojava"));
		assertThat(prj.getMainClass(), equalTo("helloworld")); // This is not updated from Alias here!
		assertThat(prj.getModuleName().isPresent(), equalTo(Boolean.FALSE)); // This is not updated from Alias here!
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getCompileOptions(), contains("--ctwo"));
		assertThat(prj.isNativeImage(), is(Boolean.TRUE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet().getNativeOptions(), contains("-O1", "--ntwo"));
		assertThat(prj.enableCDS(), is(Boolean.FALSE)); // This is not updated from Alias here!
		assertThat(prj.enablePreview(), is(Boolean.TRUE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(4));
		assertThat(prj.getManifestAttributes(), hasEntry("foo", "true"));
		assertThat(prj.getManifestAttributes(), hasEntry("bar", "baz"));
		assertThat(prj.getManifestAttributes(), hasEntry("baz", "nada"));
		assertThat(prj.getManifestAttributes(), hasEntry("twom", "2"));
	}

	@Test
	void testAliasGAV() throws IOException {
		Util.setCwd(examplesTestFolder);
		ProjectBuilder pb = Project.builder();
		String gav = "org.eclipse.jgit:org.eclipse.jgit.pgm:5.9.0.202009080501-r";
		Project prj = pb.build("pgmgav");
		assertThat(prj.getDescription().isPresent(), equalTo(Boolean.FALSE));
		assertThat(prj.getRuntimeOptions(), iterableWithSize(2));
		assertThat(prj.getRuntimeOptions(), contains("-Dfoo=bar", "-Dbar=aap noot mies"));
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				ResourceRef.forResolvedResource("helloworld.java", examplesTestFolder.resolve("helloworld.java"))));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getResources(), containsInAnyOrder(
				RefTarget.create(ResourceRef.forResolvedResource("res/test.properties",
						examplesTestFolder.resolve("res/test.properties")), null)));
		assertThat(prj.getMainSourceSet().getDependencies(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet().getDependencies(), contains(
				gav, "info.picocli:picocli:4.6.3"));
		assertThat(prj.getRepositories(), iterableWithSize(2));
		assertThat(prj.getRepositories(),
				contains(new MavenRepo("mavencentral", "https://repo.maven.apache.org/maven2/"),
						new MavenRepo("tworepo", "tworepo")));
		assertThat(prj.getMainSourceSet().getClassPaths(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getClassPaths(), contains("twocp"));
		assertThat(prj.getProperties(), aMapWithSize(1));
		assertThat(prj.getProperties(), hasEntry("two", "2"));
		assertThat(prj.getJavaVersion(), equalTo("twojava"));
		assertThat(prj.getMainClass(), equalTo("org.eclipse.jgit.pgm.Main")); // This is not updated from Alias here!
		assertThat(prj.getModuleName().isPresent(), equalTo(Boolean.FALSE)); // This is not updated from Alias here!
		assertThat(prj.getMainSourceSet().getCompileOptions(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getCompileOptions(), contains("--ctwo"));
		assertThat(prj.isNativeImage(), is(Boolean.TRUE));
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet().getNativeOptions(), contains("-O1", "--ntwo"));
		assertThat(prj.enableCDS(), is(Boolean.FALSE)); // This is not updated from Alias here!
		assertThat(prj.enablePreview(), is(Boolean.TRUE));
		assertThat(prj.getManifestAttributes(), aMapWithSize(4));
		assertThat(prj.getManifestAttributes(), hasEntry("foo", "true"));
		assertThat(prj.getManifestAttributes(), hasEntry("bar", "baz"));
		assertThat(prj.getManifestAttributes(), hasEntry("baz", "nada"));
		assertThat(prj.getManifestAttributes(), hasEntry("twom", "2"));
	}

	@Test
	void testAbsoluteFileTags() {
		ProjectBuilder pb = Project.builder();
		Path src;
		if (Util.isWindows()) {
			src = examplesTestFolder.resolve("abstagswin.java");
		} else {
			src = examplesTestFolder.resolve("abstagsnix.java");
		}
		Project prj = pb.build(src);
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(3));
		assertThat(prj.getMainSourceSet()
			.getResources()
			.stream()
			.filter(rt -> !rt.getSource().isResolved())
			.collect(Collectors.toList()), iterableWithSize(2));
	}

	@Test
	void testMissingFilesTags() {
		ProjectBuilder pb = Project.builder();
		Path src = examplesTestFolder.resolve("badtags.java");
		Project prj = pb.build(src);
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet().getSources().get(1).isResolved(), is(false));
		assertThat(prj.getMainSourceSet().getResources(), iterableWithSize(2));
		assertThat(prj.getMainSourceSet()
			.getResources()
			.stream()
			.filter(rt -> !rt.getSource().isResolved())
			.collect(Collectors.toList()), iterableWithSize(2));
	}

	@Test
	void testBuildJbangAutoSourcesMainJava(@TempDir Path tmpDir) throws IOException {
		Util.setPreview(true);

		Path src = tmpDir.resolve("build.jbang");
		Util.writeString(src, "//DESCRIPTION Test\n");
		Util.writeString(tmpDir.resolve(MAIN_JAVA), "//Dummy source file");

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(src);
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getSources().get(0).getFile().toString(),
				endsWith(File.separator + MAIN_JAVA));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				ResourceRef.forFile(tmpDir.resolve(MAIN_JAVA))));
	}

	@Test
	void testBuildJbangAutoSourcesDirs(@TempDir Path tmpDir) throws IOException {
		Util.setPreview(true);

		Path src = tmpDir.resolve("build.jbang");
		Util.writeString(src, "//DESCRIPTION Test\n");
		Path dirs = tmpDir.resolve("src/main/java");
		dirs.toFile().mkdirs();
		Util.writeString(dirs.resolve("Foo.java"), "//Dummy source file");
		Util.writeString(dirs.resolve("Bar.java"), "//Dummy source file");
		dirs.resolve("baz").toFile().mkdirs();
		Util.writeString(dirs.resolve("baz/Baz.java"), "//Dummy source file");

		ProjectBuilder pb = Project.builder();
		Project prj = pb.build(src);
		assertThat(prj.getMainSourceSet().getSources(), iterableWithSize(3));
		assertThat(prj.getMainSourceSet().getSources(), containsInAnyOrder(
				ResourceRef.forFile(dirs.resolve("Foo.java")),
				ResourceRef.forFile(dirs.resolve("Bar.java")),
				ResourceRef.forFile(dirs.resolve("baz/Baz.java"))));
	}

	@Test
	void testEnvJavaOptionsNotDuplicatedWithSources(@TempDir Path dir) throws IOException {
		// issue #2361: JBANG_APP_JAVA_OPTIONS was appended once per //SOURCES file
		Path main = dir.resolve("Main.java");
		Path extra = dir.resolve("Extra.java");
		Util.writeString(main, "//SOURCES Extra.java\npublic class Main { public static void main(String... a){} }\n");
		Util.writeString(extra, "public class Extra {}\n");
		environmentVariables.set("JBANG_APP_JAVA_OPTIONS", "-Xmx256m");
		Project prj = Project.builder().build(main);
		// env var must appear exactly once regardless of how many //SOURCES files there
		// are
		assertThat(prj.getRuntimeOptions(), iterableWithSize(1));
		assertThat(prj.getRuntimeOptions(), contains("-Xmx256m"));
	}

	@Test
	void testEnvRuntimeOptionsNotDuplicatedWithSources(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Path extra = dir.resolve("Extra.java");
		Util.writeString(main, "//SOURCES Extra.java\npublic class Main { public static void main(String... a){} }\n");
		Util.writeString(extra, "public class Extra {}\n");
		environmentVariables.set("JBANG_APP_RUNTIME_OPTIONS", "-Dfoo=bar");
		Project prj = Project.builder().build(main);
		assertThat(prj.getRuntimeOptions(), iterableWithSize(1));
		assertThat(prj.getRuntimeOptions(), contains("-Dfoo=bar"));
	}

	@Test
	void testEnvCompileOptionsNotDuplicatedWithSources(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Path extra = dir.resolve("Extra.java");
		Util.writeString(main, "//SOURCES Extra.java\npublic class Main { public static void main(String... a){} }\n");
		Util.writeString(extra, "public class Extra {}\n");
		environmentVariables.set("JBANG_APP_COMPILE_OPTIONS", "--verbose");
		Project prj = Project.builder().build(main);
		// Java sources always get -g and -parameters; env var must appear exactly once
		long count = prj.getMainSourceSet()
			.getCompileOptions()
			.stream()
			.filter("--verbose"::equals)
			.count();
		assertThat(count, equalTo(1L));
	}

	@Test
	void testEnvJavacOptionsNotDuplicatedWithSources(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Path extra = dir.resolve("Extra.java");
		Util.writeString(main, "//SOURCES Extra.java\npublic class Main { public static void main(String... a){} }\n");
		Util.writeString(extra, "public class Extra {}\n");
		environmentVariables.set("JBANG_APP_JAVAC_OPTIONS", "--verbose");
		Project prj = Project.builder().build(main);
		long count = prj.getMainSourceSet()
			.getCompileOptions()
			.stream()
			.filter("--verbose"::equals)
			.count();
		assertThat(count, equalTo(1L));
	}

	@Test
	void testEnvNativeOptionsNotDuplicatedWithSources(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Path extra = dir.resolve("Extra.java");
		Util.writeString(main, "//SOURCES Extra.java\npublic class Main { public static void main(String... a){} }\n");
		Util.writeString(extra, "public class Extra {}\n");
		environmentVariables.set("JBANG_APP_NATIVE_OPTIONS", "-O1");
		Project prj = Project.builder().build(main);
		assertThat(prj.getMainSourceSet().getNativeOptions(), iterableWithSize(1));
		assertThat(prj.getMainSourceSet().getNativeOptions(), contains("-O1"));
	}

	@Test
	void testEnvCdsEnablesProject(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Util.writeString(main, "public class Main { public static void main(String... a){} }\n");
		environmentVariables.set("JBANG_APP_CDS", "");
		Project prj = Project.builder().build(main);
		assertThat(prj.enableCDS(), is(Boolean.TRUE));
	}

	@Test
	void testEnvPreviewEnablesProject(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Util.writeString(main, "public class Main { public static void main(String... a){} }\n");
		environmentVariables.set("JBANG_APP_PREVIEW", "");
		Project prj = Project.builder().build(main);
		assertThat(prj.enablePreview(), is(Boolean.TRUE));
	}

	@Test
	void testEnvNoIntegrationsDisablesProject(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Util.writeString(main, "public class Main { public static void main(String... a){} }\n");
		environmentVariables.set("JBANG_APP_NOINTEGRATIONS", "");
		Project prj = Project.builder().build(main);
		assertThat(prj.disableIntegrations(), is(Boolean.TRUE));
	}

	@Test
	void testEnvJavaSetsVersion(@TempDir Path dir) throws IOException {
		Path main = dir.resolve("Main.java");
		Util.writeString(main, "public class Main { public static void main(String... a){} }\n");
		environmentVariables.set("JBANG_APP_JAVA", "17+");
		Project prj = Project.builder().build(main);
		assertThat(prj.getJavaVersion(), equalTo("17+"));
	}

	@Test
	void testBuildWarFile() throws IOException {
		Path warPath = Files.createTempFile("test", ".war");
		try {
			WarTestFixtures.createExecutableWar(warPath, "TestMain");
			ProjectBuilder pb = Project.builder();
			Project project = pb.build(warPath);
			assertTrue(project.isExecutableArchive());
			assertThat(project.getMainClass(), equalTo("TestMain"));
		} finally {
			Files.deleteIfExists(warPath);
		}
	}
}
