package dev.jbang.dependencies;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.Settings;

public class TestMavenSettings extends BaseTest {

	@TempDir
	Path tempDir;

	@Test
	void testNoSettingsOverrideByDefault() {
		environmentVariables.clear(Settings.JBANG_MAVEN_SETTINGS);
		assertThat(Settings.getMavenSettingsXmlOverride(), nullValue());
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
