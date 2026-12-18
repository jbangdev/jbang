package dev.jbang.source.buildsteps;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import dev.jbang.BaseTest;
import dev.jbang.ExitException;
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
		// GraalVM JDK is the current project JDK. native-image must be resolved from
		// it.
		TestJdk.createMockGraalVmJdk(21);

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd, "21", false);

		String cmd = capturedCmd.get();
		assertThat("resolved path must contain the JDK bin directory",
				cmd, containsString("bin"));
		assertThat("resolved path must name the native-image binary",
				cmd, containsString("native-image"));
	}

	@Test
	void testGraalVmHomeOverridesJdkSearch() throws IOException {
		// Regular JDK is the project JDK, but GRAALVM_HOME points to a different
		// GraalVM.
		TestJdk.createMockJdk(21);

		Path fakeGraalHome = jbangTempDir.resolve("fake-graalvm");
		Path fakeBin = fakeGraalHome.resolve("bin");
		Files.createDirectories(fakeBin);
		Path fakeNi = fakeBin.resolve(Util.isWindows() ? "native-image.exe" : "native-image");
		Util.writeString(fakeNi, "dummy");
		fakeNi.toFile().setExecutable(true, true);

		environmentVariables.set("GRAALVM_HOME", fakeGraalHome.toString());

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd, "21", false);

		assertThat("GRAALVM_HOME must be preferred over any installed JDK",
				capturedCmd.get(), containsString(fakeGraalHome.toString()));
	}

	@Test
	void testGraalVmHomeWithMissingBinaryFallsThrough() throws IOException {
		// GRAALVM_HOME is set but its bin dir has no native-image.
		// Step 1 must fall through to step 2 (project JDK check).
		TestJdk.createMockGraalVmJdk(21);

		Path emptyGraalHome = jbangTempDir.resolve("empty-graalvm");
		Files.createDirectories(emptyGraalHome.resolve("bin"));
		environmentVariables.set("GRAALVM_HOME", emptyGraalHome.toString());

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd, "21", false);

		String cmd = capturedCmd.get();
		assertThat("must NOT use the empty GRAALVM_HOME",
				cmd, not(containsString(emptyGraalHome.toString())));
		assertThat("must still resolve native-image from the project JDK",
				cmd, containsString("native-image"));
	}

	@Test
	void testFindAlreadyInstalledGraalVmJdkWhenCurrentJdkLacksNativeImage() throws IOException {
		// Regular (non-GraalVM) JDK is the project JDK.
		// A separate GraalVM JDK is also installed.
		// native-image must be resolved from the installed GraalVM JDK.
		TestJdk.createMockJdk(21);
		TestJdk.createMockGraalVmJdk(21);

		AtomicReference<String> capturedCmd = new AtomicReference<>();
		buildNativeCapturingCmd(capturedCmd, "21", false);

		String cmd = capturedCmd.get();
		assertThat("resolved path must contain the JDK bin directory",
				cmd, containsString("bin"));
		assertThat("resolved path must name the native-image binary",
				cmd, containsString("native-image"));
	}

	@Test
	void testExceptionWhenNoGraalVmAvailable() {
		// resolveNativeImageCommand is overridden to simulate that no GraalVM is
		// available.
		// Tests that ExitException propagates through build() regardless of installed
		// JDKs.
		TestJdk.createMockJdk(21);

		assertThrows(ExitException.class,
				() -> buildNativeCapturingCmd(new AtomicReference<>(), "21", true),
				"Must throw ExitException when no GraalVM JDK can be found or installed");
	}

	private void buildNativeCapturingCmd(AtomicReference<String> capturedCmd, String javaVersion,
			boolean simulateNoGraalVm) throws IOException {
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

							@Override
							protected String resolveNativeImageCommand(Project project) {
								if (simulateNoGraalVm) {
									throw new ExitException(1,
											"No GraalVM JDK available (simulated for test)");
								}
								return super.resolveNativeImageCommand(project);
							}
						};
					}
				}.setFresh(true);
			}
		}.get().build();
	}
}
