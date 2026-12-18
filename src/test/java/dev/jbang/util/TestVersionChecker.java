package dev.jbang.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;

public class TestVersionChecker extends BaseTest {

	private static final String NEWER = "999.0.0";

	@AfterEach
	void tearDown() {
		VersionChecker.setVersionCheckResult(null);
		Util.setRunningManagedJBang(null);
	}

	private static Future<String> latestIs(String version) {
		Future<String> latest = CompletableFuture.completedFuture(version);
		VersionChecker.setVersionCheckResult(latest);
		return latest;
	}

	@Test
	void testCompareVersions() {
		assertThat(VersionChecker.compareVersions("0.141.0", "0.139.3") > 0, is(true));
		assertThat(VersionChecker.compareVersions("0.139.3", "0.141.0") < 0, is(true));
		assertThat(VersionChecker.compareVersions("0.141.0", "0.141.0"), is(0));
		assertThat(VersionChecker.compareVersions("0.141.0", "0.141.0-SNAPSHOT") > 0, is(true));
		assertThat(VersionChecker.compareVersions("1.0.0", "0.141.0") > 0, is(true));
	}

	@Test
	void testUpdateWhenNewerVersionDoesNotAlsoSuggestUpdating() throws Exception {
		Util.setRunningManagedJBang(true);
		Future<String> latest = latestIs(NEWER);

		CaptureResult<Boolean> update = captureOutput(() -> VersionChecker.updateOrInform(false));
		assertThat(update.result, is(true));

		// what Main does after every command
		CaptureResult<Object> after = captureOutput(() -> {
			VersionChecker.informOrCancel(latest);
			return null;
		});
		assertThat(after.err, not(containsString("new version of jbang available")));
	}

	@Test
	void testUpdateWhenUpToDateSaysSoAndDoesNotInstall() throws Exception {
		Util.setRunningManagedJBang(true);
		latestIs(Util.getJBangVersion());

		CaptureResult<Boolean> update = captureOutput(() -> VersionChecker.updateOrInform(false));

		assertThat(update.result, is(false));
		assertThat(update.err, containsString(Util.getJBangVersion() + " is up-to-date"));
		assertThat(update.err, containsString("jbang version --update --force"));
		assertThat(update.out, is(emptyString()));
	}

	@Test
	void testForceInstallsEvenWhenUpToDate() throws Exception {
		Util.setRunningManagedJBang(true);
		latestIs(Util.getJBangVersion());

		assertThat(captureOutput(() -> VersionChecker.updateOrInform(true)).result, is(true));
	}

	@Test
	void testUnmanagedPointsToPackageManagerWithoutNeedingTheNetwork() throws Exception {
		Util.setRunningManagedJBang(false);
		CompletableFuture<String> offline = new CompletableFuture<>();
		offline.completeExceptionally(new IOException("offline"));
		VersionChecker.setVersionCheckResult(offline);

		CaptureResult<Boolean> update = captureOutput(() -> VersionChecker.updateOrInform(true));

		assertThat(update.result, is(false));
		assertThat(update.err, containsString("Use your package manager"));
	}
}
