package dev.jbang.dependencies;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.aether.repository.MirrorSelector;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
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

	@Test
	void testNoSettingsOverrideByDefault() {
		environmentVariables.clear(Settings.JBANG_MAVEN_SETTINGS);
		assertThat(Settings.getMavenSettingsXmlOverride(), nullValue());
		assertThat(Settings.getMavenMirror(), nullValue());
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
		String mirror = Util.withConfig(Settings.CONFIG_MAVEN_MIRROR, " https://nexus.example/maven/ ",
				Settings::getMavenMirror);
		assertThat(mirror, equalTo("https://nexus.example/maven/"));
	}

	@Test
	void testMirrorWithoutScopeMirrorsExternalRepositories() {
		MirrorSelector selector = ArtifactResolver.toMirrorSelector("https://nexus.example/maven/?token=a=b");

		RemoteRepository mirror = selector.getMirror(CENTRAL);
		assertThat(mirror, notNullValue());
		assertThat(mirror.getId(), equalTo(ArtifactResolver.JBANG_MIRROR_ID));
		assertThat(mirror.getUrl(), equalTo("https://nexus.example/maven/?token=a=b"));
		assertThat(selector.getMirror(JITPACK), notNullValue());
		assertThat("file repositories are not external", selector.getMirror(LOCAL), nullValue());
	}

	@Test
	void testMirrorWithScope() {
		MirrorSelector selector = ArtifactResolver.toMirrorSelector("central=https://mirror.example/maven2/");

		assertThat(selector.getMirror(CENTRAL).getUrl(), equalTo("https://mirror.example/maven2/"));
		assertThat(selector.getMirror(JITPACK), nullValue());
	}

	@Test
	void testMirrorWithMavenPattern() {
		MirrorSelector selector = ArtifactResolver.toMirrorSelector(" external:*, !jitpack = https://nexus.example/");

		assertThat(selector.getMirror(CENTRAL), notNullValue());
		assertThat(selector.getMirror(JITPACK), nullValue());
		assertThat(selector.getMirror(LOCAL), nullValue());
	}

	@Test
	void testCentralMatchedWhateverItsId() {
		MirrorSelector selector = ArtifactResolver.mirrorSelector(
				ArtifactResolver.toMirrorSelector("central=https://mirror.example/maven2/"), r -> null);

		RemoteRepository mirror = selector.getMirror(repo("mavencentral", "https://repo1.maven.org/maven2/"));
		assertThat(mirror, notNullValue());
		assertThat(mirror.getUrl(), equalTo("https://mirror.example/maven2/"));
		assertThat(selector.getMirror(repo("mavencentral", "https://repo.maven.apache.org/maven2")), notNullValue());
		assertThat(selector.getMirror(JITPACK), nullValue());
	}

	@Test
	void testJBangMirrorFallsBackToSettingsMirrors() {
		RemoteRepository settingsMirror = repo("corp", "https://corp.example/");
		MirrorSelector selector = ArtifactResolver.mirrorSelector(
				ArtifactResolver.toMirrorSelector("central=https://mirror.example/maven2/"), r -> settingsMirror);

		assertThat(selector.getMirror(CENTRAL).getId(), equalTo(ArtifactResolver.JBANG_MIRROR_ID));
		assertThat(selector.getMirror(JITPACK), equalTo(settingsMirror));
	}

	@Test
	void testInvalidMirror() {
		assertThrows(ExitException.class, () -> ArtifactResolver.toMirrorSelector("central="));
		assertThrows(ExitException.class, () -> ArtifactResolver.toMirrorSelector("=https://nexus.example/"));
		assertThrows(ExitException.class, () -> ArtifactResolver.toMirrorSelector("nexus.example"));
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
