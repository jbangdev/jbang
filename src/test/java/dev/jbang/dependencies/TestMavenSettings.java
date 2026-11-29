package dev.jbang.dependencies;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.aether.repository.MirrorSelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.util.repository.DefaultMirrorSelector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.Configuration;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.util.Util;

public class TestMavenSettings extends BaseTest {

	@TempDir
	Path tempDir;

	private static RemoteRepository repo(String id, String url) {
		return new RemoteRepository.Builder(id, "default", url).build();
	}

	private static final RemoteRepository CENTRAL = repo("central", "https://repo1.maven.org/maven2/");
	private static final RemoteRepository JITPACK = repo("jitpack", "https://jitpack.io/");
	private static final RemoteRepository LOCAL = repo("local", "file:///tmp/repo");

	private static MirrorSelector selector(String spec) {
		return ArtifactResolver.toMirrorSelector(Collections.singletonMap(Settings.REPOS_MIRROR_ID, spec));
	}

	@Test
	void testNoSettingsOverrideByDefault() {
		environmentVariables.clear(Settings.JBANG_MAVEN_SETTINGS);
		assertThat(Settings.getMavenSettingsXmlOverride(), nullValue());
		assertThat(Settings.getReposMirrors().isEmpty(), equalTo(true));
	}

	@Test
	void testSettingsXmlFromConfig() {
		environmentVariables.clear(Settings.JBANG_MAVEN_SETTINGS);
		Path fromConfig = Util.withConfig(Settings.CONFIG_MAVEN_SETTINGS, "/config/settings.xml",
				Settings::getMavenSettingsXmlOverride);
		assertThat(fromConfig, equalTo(Path.of("/config/settings.xml")));

		environmentVariables.set(Settings.JBANG_MAVEN_SETTINGS, "/env/settings.xml");
		Path fromEnv = Util.withConfig(Settings.CONFIG_MAVEN_SETTINGS, "/config/settings.xml",
				Settings::getMavenSettingsXmlOverride);
		assertThat("environment variable wins over config", fromEnv, equalTo(Path.of("/env/settings.xml")));
	}

	@Test
	void testMirrorFromConfig() {
		Map<String, String> mirrors = Util.withConfig(Settings.CONFIG_REPOS_MIRROR, " https://nexus.example/maven/ ",
				Settings::getReposMirrors);
		assertThat(mirrors,
				equalTo(Collections.singletonMap(Settings.REPOS_MIRROR_ID, "https://nexus.example/maven/")));
	}

	@Test
	void testNamedMirrorsSortedByIdThenUnnamed() {
		Configuration global = Configuration.create(Configuration.instance());
		global.put("repos-mirror.zeta", "https://zeta.example/");
		global.put("repos-mirror.corp", "https://global-corp.example/");
		Configuration local = Configuration.create(global);
		local.put("repos-mirror.corp", "https://local-corp.example/");
		local.put("repos-mirror.alpha", "jitpack=https://alpha.example/");
		local.put(Settings.CONFIG_REPOS_MIRROR, "https://fallback.example/");

		Map<String, String> mirrors = Util.withConfig(local, Settings::getReposMirrors);

		assertThat(new ArrayList<>(mirrors.keySet()),
				equalTo(Arrays.asList("alpha", "corp", "zeta", Settings.REPOS_MIRROR_ID)));
		assertThat("local config overrides global per id", mirrors.get("corp"),
				equalTo("https://local-corp.example/"));
	}

	@Test
	void testReservedMirrorId() {
		assertThrows(ExitException.class, () -> Util.withConfig(
				Settings.CONFIG_REPOS_MIRROR + "." + Settings.REPOS_MIRROR_ID, "https://x.example/",
				Settings::getReposMirrors));
	}

	@Test
	void testExactMatchThenOrder() {
		Map<String, String> mirrors = new LinkedHashMap<>();
		mirrors.put("corp", "*=https://corp.example/");
		mirrors.put("jp", "jitpack=https://jp.example/");
		MirrorSelector selector = ArtifactResolver.toMirrorSelector(mirrors);

		assertThat("exact match wins over an earlier wildcard", selector.getMirror(JITPACK).getId(), equalTo("jp"));
		assertThat(selector.getMirror(CENTRAL).getId(), equalTo("corp"));
	}

	@Test
	void testMirrorWithoutScopeMirrorsExternalRepositories() {
		MirrorSelector selector = selector("https://nexus.example/maven/?token=a=b");

		RemoteRepository mirror = selector.getMirror(CENTRAL);
		assertThat(mirror, notNullValue());
		assertThat(mirror.getId(), equalTo(Settings.REPOS_MIRROR_ID));
		assertThat(mirror.getUrl(), equalTo("https://nexus.example/maven/?token=a=b"));
		assertThat(selector.getMirror(JITPACK), notNullValue());
		assertThat("file repositories are not external", selector.getMirror(LOCAL), nullValue());
	}

	@Test
	void testMirrorWithScope() {
		MirrorSelector selector = selector("central=https://mirror.example/maven2/");

		assertThat(selector.getMirror(CENTRAL).getUrl(), equalTo("https://mirror.example/maven2/"));
		assertThat(selector.getMirror(JITPACK), nullValue());
	}

	@Test
	void testMirrorWithMavenPattern() {
		MirrorSelector selector = selector(" external:*, !jitpack = https://nexus.example/");

		assertThat(selector.getMirror(CENTRAL), notNullValue());
		assertThat(selector.getMirror(JITPACK), nullValue());
		assertThat(selector.getMirror(LOCAL), nullValue());
	}

	@Test
	void testCentralMatchedWhateverItsId() {
		MirrorSelector selector = ArtifactResolver.mirrorSelector(
				selector("central=https://mirror.example/maven2/"), r -> null);

		RemoteRepository mirror = selector.getMirror(repo("mavencentral", "https://repo1.maven.org/maven2/"));
		assertThat(mirror, notNullValue());
		assertThat(mirror.getUrl(), equalTo("https://mirror.example/maven2/"));
		assertThat(selector.getMirror(repo("mavencentral", "https://repo.maven.apache.org/maven2")), notNullValue());
		MavenRepo googleCentral = DependencyUtil.toMavenRepo("google-central");
		assertThat(selector.getMirror(repo(googleCentral.getId(), googleCentral.getUrl())), notNullValue());
		assertThat(selector.getMirror(JITPACK), nullValue());
	}

	private static RemoteRepository mirrorFor(String mirrorOf, RemoteRepository repo) {
		DefaultMirrorSelector settings = new DefaultMirrorSelector().add("corp", "https://corp.example/", "default",
				false, false, mirrorOf, null);
		return ArtifactResolver.mirrorSelector(null, settings).getMirror(repo);
	}

	@Test
	void testRulesNamingTheOriginalCentralIdAreKept() {
		RemoteRepository mavencentral = repo("mavencentral", "https://repo1.maven.org/maven2/");

		assertThat(mirrorFor("mavencentral", mavencentral), notNullValue());
		assertThat(mirrorFor("central", mavencentral), notNullValue());
		assertThat(mirrorFor("*,!mavencentral", mavencentral), nullValue());
		assertThat(mirrorFor("*,!central", mavencentral), nullValue());
		assertThat(mirrorFor("*", mavencentral), notNullValue());
		assertThat(mirrorFor("jitpack", mavencentral), nullValue());
	}

	@Test
	void testJBangMirrorFallsBackToSettingsMirrors() {
		RemoteRepository settingsMirror = repo("corp", "https://corp.example/");
		MirrorSelector selector = ArtifactResolver.mirrorSelector(
				selector("central=https://mirror.example/maven2/"), r -> settingsMirror);

		assertThat(selector.getMirror(CENTRAL).getId(), equalTo(Settings.REPOS_MIRROR_ID));
		assertThat(selector.getMirror(JITPACK), equalTo(settingsMirror));
	}

	@Test
	void testMirrorTargetCanBeAliasOrPath() {
		assertThat(selector("central=google-central").getMirror(CENTRAL).getUrl(),
				equalTo("https://maven-central.storage-download.googleapis.com/maven2/"));
		assertThat(selector("jitpack").getMirror(CENTRAL).getUrl(), equalTo("https://jitpack.io/"));
		assertThat(selector("*=./build/seeded-repo").getMirror(CENTRAL).getUrl(),
				equalTo(Paths.get("build/seeded-repo").toAbsolutePath().toUri().toString()));
	}

	@Test
	void testGoogleCentralAlias() {
		assertThat(DependencyUtil.toMavenRepo("google-central").getUrl(),
				equalTo("https://maven-central.storage-download.googleapis.com/maven2/"));
	}

	@Test
	void testInvalidMirror() {
		assertThrows(ExitException.class, () -> selector("central="));
		assertThrows(ExitException.class, () -> selector("=https://nexus.example/"));
		assertThrows(ExitException.class, () -> selector("nexus.example"));
		for (String id : Arrays.asList("", "local", "a/b", "a:b", "a b?")) {
			assertThrows(ExitException.class,
					() -> ArtifactResolver.toMirrorSelector(Collections.singletonMap(id, "https://x.example/")),
					"id '" + id + "'");
		}
	}

	@Test
	void testLocalMavenRepoHonorsSettingsXml() throws IOException {
		Path localRepo = tempDir.resolve("custom-repo");
		Path settingsXml = tempDir.resolve("settings.xml");
		Files.write(settingsXml, ("<settings><localRepository>" + localRepo + "</localRepository></settings>")
			.getBytes());
		environmentVariables.set(Settings.JBANG_MAVEN_SETTINGS, settingsXml.toString());
		environmentVariables.clear(Settings.JBANG_REPO);
		// would take precedence over settings.xml
		System.clearProperty("maven.repo.local");

		assertThat(Settings.getMavenSettingsXmlOverride(), equalTo(settingsXml));
		assertThat(ArtifactResolver.getLocalMavenRepo(), equalTo(localRepo));
	}
}
