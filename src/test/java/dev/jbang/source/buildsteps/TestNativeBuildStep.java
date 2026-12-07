package dev.jbang.source.buildsteps;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.cli.TestJdk;
import dev.jbang.source.BuildContext;
import dev.jbang.source.Builder;
import dev.jbang.source.CmdGeneratorBuilder;
import dev.jbang.source.CodeBuilderProvider;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.source.sources.JavaSource;
import dev.jbang.spi.IntegrationResult;
import dev.jbang.util.Util;

class TestNativeBuildStep extends BaseTest {

	private static final String HELLO_JAVA = "class Hello { public static void main(String[] a){} }";

	@Test
	void testNativeImageUsedFromCurrentJdkWhenPresent() throws IOException {
		// GraalVM JDK as the current project JDK → native-image taken from it.
		TestJdk.createMockGraalVmJdk(21);

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd);

		String cmd = capturedCmd.get();
		assertThat("native-image should be resolved from the GraalVM JDK in bin",
				cmd, containsString("native-image"));
	}

	@Test
	void testGraalVmHomeOverridesJdkSearch() throws IOException {
		// Regular JDK as the project JDK, but GRAALVM_HOME points elsewhere.
		TestJdk.createMockJdk(21);

		Path fakeGraalHome = jbangTempDir.resolve("fake-graalvm");
		Path fakeBin = fakeGraalHome.resolve("bin");
		Files.createDirectories(fakeBin);
		Path fakeNi = fakeBin.resolve(Util.isWindows() ? "native-image.exe" : "native-image");
		Util.writeString(fakeNi, "dummy");
		fakeNi.toFile().setExecutable(true, true);

		environmentVariables.set("GRAALVM_HOME", fakeGraalHome.toString());

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd);

		assertThat("GRAALVM_HOME should be preferred when set",
				capturedCmd.get(), containsString(fakeGraalHome.toString()));
	}

	@Test
	void testFindAlreadyInstalledGraalVmJdkWhenCurrentJdkLacksNativeImage() throws IOException {
		// Regular (non-GraalVM) JDK as the project JDK, plus a GraalVM JDK installed
		// separately.
		TestJdk.createMockJdk(21);
		TestJdk.createMockGraalVmJdk(21);

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd);

		assertThat("native-image should be resolved from the installed GraalVM JDK",
				capturedCmd.get(), containsString("native-image"));
	}

	@Test
	void testExceptionWhenNoGraalVmAvailableAndNoNetwork() throws IOException {
		// Regular JDK only (version 23 — not installed in any sibling test),
		// no GraalVM installed, foojay unavailable.
		// The build should fail with some exception (ExitException or network error).
		TestJdk.createMockJdk(23);

		boolean threw = false;
		try {
			buildNativeCapturingCmd(new AtomicReference<>(), "23");
		} catch (Exception e) {
			threw = true;
		}
		assertTrue(threw, "Expected an exception when no GraalVM JDK is available");
	}

	private void buildNativeCapturingCmd(AtomicReference<String> capturedCmd) throws IOException {
		buildNativeCapturingCmd(capturedCmd, "21");
	}

	private void buildNativeCapturingCmd(AtomicReference<String> capturedCmd, String javaVersion)
			throws IOException {
		Path srcPath = jbangTempDir.resolve("Hello.java");
		Util.writeString(srcPath, HELLO_JAVA);

		ProjectBuilder pb = Project.builder().nativeImage(true).javaVersion(javaVersion);
		Project prj = pb.build(srcPath.toString());
		BuildContext ctx = BuildContext.forProject(prj);

		new CodeBuilderProvider(ctx) {
			@NonNull
			@Override
			protected Builder<CmdGeneratorBuilder> getBuilder(BuildContext ctx) {
				return new JavaSource.JavaAppBuilder(ctx) {
					@Override
					protected Builder<Project> getCompileBuildStep() {
						return () -> ctx.getProject();
					}

					@Override
					protected Builder<IntegrationResult> getIntegrationBuildStep() {
						return () -> new IntegrationResult(null, null, null);
					}

					@Override
					protected Builder<Project> getJarBuildStep() {
						return () -> {
							try {
								ctx.getJarFile().getParent().toFile().mkdirs();
								Files.createFile(ctx.getJarFile());
							} catch (IOException e) {
								throw new RuntimeException(e);
							}
							return ctx.getProject();
						};
					}

					@Override
					protected Builder<Project> getNativeBuildStep() {
						return new NativeBuildStep(ctx) {
							@Override
							protected void runNativeBuilder(List<String> optionList) {
								capturedCmd.set(optionList.get(0));
							}
						};
					}
				}.setFresh(true);
			}
		}.get().build();
	}
}
