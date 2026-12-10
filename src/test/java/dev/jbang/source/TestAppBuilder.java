package dev.jbang.source;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.source.buildsteps.IntegrationBuildStep;
import dev.jbang.source.buildsteps.NativeBuildStep;
import dev.jbang.source.sources.JavaSource;
import dev.jbang.spi.IntegrationResult;
import dev.jbang.util.Util;
import dev.jbang.util.WarTestFixtures;

public class TestAppBuilder extends BaseTest {

	@Test
	void testWarSkipsCompilation() throws IOException {
		Path warPath = Files.createTempFile("test", ".war");
		try {
			WarTestFixtures.createExecutableWar(warPath, "TestMain");
			Project project = Project.builder().build(warPath);
			BuildContext ctx = BuildContext.forProject(project);
			assertTrue(project.isExecutableArchive());
			assertNotNull(ctx.getJarFile());
		} finally {
			Files.deleteIfExists(warPath);
		}
	}

	@Test
	void testCompileDirDeletedByDefault(@TempDir Path buildDir) throws IOException {
		Path foo = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Project prj = Project.builder().build(foo.toString());
		BuildContext ctx = BuildContext.forProject(prj, buildDir);

		runBuildWithNoOp(ctx);

		Path compileDir = ctx.getCompileDir();
		assertFalse(Files.exists(compileDir), "compile dir should be deleted after build by default");
	}

	@Test
	void testKeepBuildViaUtilFlag(@TempDir Path buildDir) throws IOException {
		Path foo = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Project prj = Project.builder().build(foo.toString());
		BuildContext ctx = BuildContext.forProject(prj, buildDir);

		Util.setKeepBuild(true);
		try {
			runBuildWithNoOp(ctx);
		} finally {
			Util.setKeepBuild(false);
		}

		Path compileDir = ctx.getCompileDir();
		assertTrue(Files.exists(compileDir), "compile dir should be kept when Util.keepBuild=true");
	}

	@Test
	void testKeepBuildViaSystemProperty(@TempDir Path buildDir) throws IOException {
		Path foo = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Project prj = Project.builder().build(foo.toString());
		BuildContext ctx = BuildContext.forProject(prj, buildDir);

		System.setProperty("jbang.build.keepclasses", "true");
		try {
			runBuildWithNoOp(ctx);
		} finally {
			System.clearProperty("jbang.build.keepclasses");
		}

		Path compileDir = ctx.getCompileDir();
		assertTrue(Files.exists(compileDir),
				"compile dir should be kept when jbang.build.keepclasses=true system property is set");
	}

	@Test
	void testKeepBuildOnFailure(@TempDir Path buildDir) throws IOException {
		Path foo = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Project prj = Project.builder().build(foo.toString());
		BuildContext ctx = BuildContext.forProject(prj, buildDir);

		Util.setKeepBuild(true);
		try {
			try {
				runBuildWithCompileFailure(ctx);
			} catch (RuntimeException e) {
				// expected - compile step throws
			}
		} finally {
			Util.setKeepBuild(false);
		}

		Path compileDir = ctx.getCompileDir();
		assertTrue(Files.exists(compileDir), "compile dir should be kept even on build failure when keepBuild=true");
	}

	@Test
	void testCompileDirDeletedOnFailureByDefault(@TempDir Path buildDir) throws IOException {
		Path foo = examplesTestFolder.resolve("helloworld.java").toAbsolutePath();
		Project prj = Project.builder().build(foo.toString());
		BuildContext ctx = BuildContext.forProject(prj, buildDir);

		try {
			runBuildWithCompileFailure(ctx);
		} catch (RuntimeException e) {
			// expected
		}

		Path compileDir = ctx.getCompileDir();
		assertFalse(Files.exists(compileDir), "compile dir should be deleted on failure by default");
	}

	private void runBuildWithNoOp(BuildContext ctx) throws IOException {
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
						return new IntegrationBuildStep(ctx) {
							@Override
							public IntegrationResult build() throws IOException {
								return new IntegrationResult(null, null, null);
							}
						};
					}

					@Override
					protected Builder<Project> getJarBuildStep() {
						return () -> ctx.getProject();
					}

					@Override
					protected Builder<Project> getNativeBuildStep() {
						return new NativeBuildStep(ctx) {
							@Override
							protected void runNativeBuilder(List<String> optionList) throws IOException {
							}
						};
					}
				}.setFresh(true);
			}
		}.get().build();
	}

	private void runBuildWithCompileFailure(BuildContext ctx) throws IOException {
		new CodeBuilderProvider(ctx) {
			@NonNull
			@Override
			protected Builder<CmdGeneratorBuilder> getBuilder(BuildContext ctx) {
				return new JavaSource.JavaAppBuilder(ctx) {
					@Override
					protected Builder<Project> getCompileBuildStep() {
						return () -> {
							throw new RuntimeException("simulated compile failure");
						};
					}

					@Override
					protected Builder<IntegrationResult> getIntegrationBuildStep() {
						return new IntegrationBuildStep(ctx) {
							@Override
							public IntegrationResult build() throws IOException {
								return new IntegrationResult(null, null, null);
							}
						};
					}

					@Override
					protected Builder<Project> getJarBuildStep() {
						return () -> ctx.getProject();
					}

					@Override
					protected Builder<Project> getNativeBuildStep() {
						return new NativeBuildStep(ctx) {
							@Override
							protected void runNativeBuilder(List<String> optionList) throws IOException {
							}
						};
					}
				}.setFresh(true);
			}
		}.get().build();
	}
}
