package dev.jbang.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.Settings;

class TestVersionChecker extends BaseTest {

	@Test
	void versionUrlDefaultsToJBangReleases() {
		environmentVariables.clear(Settings.ENV_DOWNLOAD_BASEURL);
		assertThat(VersionChecker.getVersionUrl(),
				equalTo("https://www.jbang.dev/releases/latest/download/version.txt"));
	}

	@Test
	void versionUrlHonorsDownloadBaseUrl() {
		environmentVariables.set(Settings.ENV_DOWNLOAD_BASEURL, "http://mirror.example/jbang/");
		assertThat(VersionChecker.getVersionUrl(), equalTo("http://mirror.example/jbang/latest/download/version.txt"));
	}
}
