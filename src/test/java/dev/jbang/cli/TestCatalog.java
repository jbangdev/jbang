package dev.jbang.cli;

import static dev.jbang.util.TestUtil.clearSettingsCaches;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
import dev.jbang.catalog.Alias;
import dev.jbang.catalog.Catalog;
import dev.jbang.catalog.CatalogUtil;
import dev.jbang.util.Util;

public class TestCatalog extends BaseTest {

	static final String testCatalog = "{\n" +
			"  \"aliases\": {\n" +
			"    \"one\": {\n" +
			"      \"script-ref\": \"http://dummy\"\n" +
			"    },\n" +
			"    \"two\": {\n" +
			"      \"script-ref\": \"one\",\n" +
			"      \"arguments\": [\"2\"],\n" +
			"      \"properties\": {\"two\":\"2\"}\n" +
			"    },\n" +
			"    \"fj\": {\n" +
			"      \"script-ref\": \"i.look:like-a-gav:1.0.0.Beta5@fatjar\"\n" +
			"    }\n" +
			"  }\n" +
			"}";

	static final String badCatalog = "{\n" +
			"  \"aliases\": {\n" +
			"    \"one\": {\n" +
			"      \"script-ref\": \"one.java\"\n" +
			"      \"description\": \"missing comma before this line\"\n" +
			"    }\n" +
			"  }\n" +
			"}";

	static Path catsFile = null;
	static Path testCatalogFile = null;

	@BeforeEach
	void initEach() throws IOException {
		catsFile = jbangTempDir.resolve("jbang-catalog.json");
		testCatalogFile = cwdDir.resolve("test-catalog.json");
		Files.write(testCatalogFile, testCatalog.getBytes());
		clearSettingsCaches();
		CatalogUtil.addCatalogRef(catsFile, "test", testCatalogFile.toAbsolutePath().toString(), "Test catalog", null);
	}

	@Test
	void testAddSucceeded() throws IOException {
		assertThat(Files.isRegularFile(catsFile), is(true));
		String cat = new String(Files.readAllBytes(catsFile));
		assertThat(cat, containsString("\"test\""));
		assertThat(cat, containsString("test-catalog.json\""));

		assertThat(Catalog.get(catsFile).catalogs, hasKey("test"));
		assertThat(Catalog.get(catsFile).catalogs.get("test").catalogRef(),
				is(testCatalogFile.toAbsolutePath().toString()));
	}

	@Test
	void testAddInvalidName() throws IOException {
		JBang.execute("catalog", "add", "--name=invalid!", "dummy");
	}

	@Test
	void testGetAlias() throws IOException {
		Alias alias = Alias.get("one@test");
		assertThat(alias, notNullValue());
		assertThat(alias.scriptRef(), equalTo("http://dummy"));
	}

	@Test
	void testGetFatJar() throws IOException {
		Alias alias = Alias.get("fj@test");
		assertThat(alias, notNullValue());
		assertThat(alias.scriptRef(), equalTo("i.look:like-a-gav:1.0.0.Beta5@fatjar"));
	}

	@Test
	void testUpdate() throws IOException {
		JBang.execute("catalog", "update");
	}

	@Test
	void testRemove() throws IOException {
		assertThat(Catalog.get(catsFile).catalogs, hasKey("test"));
		CatalogUtil.removeCatalogRef(catsFile, "test");
		assertThat(Catalog.get(catsFile).catalogs, not(hasKey("test")));
	}

	@Test
	void testRemoveCommandReportsCatalogLocation() throws Exception {
		CaptureResult<Integer> result = captureOutput(() -> JBang.execute("catalog", "remove", "test"));
		assertThat(result.result, equalTo(ExitException.EXIT_OK));
		assertThat(result.err, containsString("Catalog 'test' removed from '" + catsFile + "'"));
		assertThat(Catalog.get(catsFile).catalogs, not(hasKey("test")));

		CaptureResult<Integer> missingResult = captureOutput(() -> JBang.execute("catalog", "remove", "nonexistent"));
		assertThat(missingResult.result, equalTo(ExitException.EXIT_OK));
		assertThat(missingResult.err, containsString("Catalog 'nonexistent' not found"));
		assertThat(missingResult.err, not(containsString("removed from")));
	}

	@Test
	void testInvalidCatalogJson() throws IOException {
		Path badCatalogFile = cwdDir.resolve("bad-catalog.json");
		Files.write(badCatalogFile, badCatalog.getBytes());

		ExitException ex = assertThrows(ExitException.class,
				() -> Catalog.getByRef(badCatalogFile.toString()));

		assertThat(ex.getMessage(), startsWith("Unable to parse catalog: " + badCatalogFile));
		assertThat(ex.getMessage(), containsString("line 5 column 8"));
		assertThat(ex.getMessage(), not(containsString("via null")));
	}

	@Test
	void testInvalidLocalCatalogWarnsOnce() throws Exception {
		Path dir = Files.createDirectories(cwdDir.resolve("broken"));
		Path catalogFile = dir.resolve(Catalog.JBANG_CATALOG_JSON);
		Files.write(catalogFile, badCatalog.getBytes());
		Util.setCwd(dir);

		// several lookups in one run, also with --fresh: the failure is cached like a
		// successfully read catalog, so it's only reported once
		CaptureResult<Catalog> result = captureOutput(() -> {
			Catalog.getMerged(true, true);
			Util.setFresh(true);
			try {
				return Catalog.getMerged(true, true);
			} finally {
				Util.setFresh(false);
			}
		});

		String warning = "[WARN] Unable to parse catalog: " + catalogFile + ": ";
		assertThat(result.err, containsString(warning));
		assertThat(result.err, containsString("line 5 column 8"));
		assertThat(result.err, not(containsString("JsonSyntaxException")));
		assertThat(result.err.indexOf(warning), equalTo(result.err.lastIndexOf(warning)));
	}

	@Test
	void testNameFromGAV() throws IOException {
		String name = CatalogUtil.nameFromRef("com.intuit.karate:karate-core:LATEST");
		assertThat(name, equalTo("karate-core"));
	}

	@Test
	void testNameFromReleasedJar() throws IOException {
		String name = CatalogUtil
			.nameFromRef("https://github.com/blazmrak/veles/releases/download/0.1.0/veles-0.1.0.jar");
		assertThat(name, equalTo("veles"));
	}

	@Test
	void testNameFromHyphenatedName() throws IOException {
		String name = CatalogUtil.nameFromRef("my-app.jar");
		assertThat(name, equalTo("my-app"));
	}

	@Test
	void testNameFromHyphenatedVersionedName() throws IOException {
		String name = CatalogUtil.nameFromRef("my-app-1.2.3.jar");
		assertThat(name, equalTo("my-app"));
	}

	@Test
	void testNameFromMixedVersions() throws IOException {
		String name = CatalogUtil.nameFromRef("my-app-1.2.a.jar");
		assertThat(name, equalTo("my-app"));
	}

	@Test
	void testNameFromAliasWithCatalog() throws IOException {
		String name = CatalogUtil.nameFromRef("reposilite@dzikoysk/reposilite");
		assertThat(name, equalTo("reposilite"));
	}

	@Test
	void testNameFromVersionedAliasWithCatalog() throws IOException {
		String name = CatalogUtil.nameFromRef("reposilite:3.6.8@dzikoysk/reposilite");
		assertThat(name, equalTo("reposilite"));
	}

	@Test
	void testNameFromVersionedAliasWithLocalCatalog() throws IOException {
		String name = CatalogUtil.nameFromRef("hello:1.0@/tmp/some/jbang-catalog.json");
		assertThat(name, equalTo("hello"));
	}

	@Test
	void testNameFromVersionedAlias() throws IOException {
		String name = CatalogUtil.nameFromRef("hello:1.0");
		assertThat(name, equalTo("hello"));
	}

	@Test
	void testNameFromUrlWithUserInfo() throws IOException {
		String name = CatalogUtil.nameFromRef("https://user@example.com/path/my-app.jar");
		assertThat(name, equalTo("my-app"));
	}

	@Test
	void testSimplifyRef() {
		assertThat(Catalog.simplifyRef("someorg/jbang-catalog"), equalTo("someorg"));
		assertThat(Catalog.simplifyRef("someorg/jbang-catalog~sub/path"), equalTo("someorg~sub/path"));
		assertThat(Catalog.simplifyRef("someorg/somerepo/jbang-catalog"),
				equalTo("someorg/somerepo/jbang-catalog"));
		assertThat(Catalog.simplifyRef("someorg/somerepo/jbang-catalog~sub/path"),
				equalTo("someorg/somerepo/jbang-catalog~sub/path"));
		assertThat(Catalog.simplifyRef("someorg/jbang-catalog/jbang-catalog"),
				equalTo("someorg/jbang-catalog/jbang-catalog"));
		assertThat(Catalog.simplifyRef("someorg/jbang-catalog/main"),
				equalTo("someorg/jbang-catalog/main"));
		assertThat(Catalog.simplifyRef("/tmp/dir/jbang-catalog"),
				equalTo("/tmp/dir/jbang-catalog"));
		assertThat(Catalog.simplifyRef("./jbang-catalog"),
				equalTo("./jbang-catalog"));
		assertThat(Catalog.simplifyRef("https://github.com/someorg/somerepo/blob/jbang-catalog/jbang-catalog.json"),
				equalTo("someorg/somerepo/jbang-catalog"));
		assertThat(Catalog.simplifyRef("https://github.com/someorg/jbang-catalog/blob/HEAD/jbang-catalog.json"),
				equalTo("someorg"));
	}
}
