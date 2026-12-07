package dev.jbang.cli;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import org.aesh.command.option.Mixin;
import org.aesh.command.option.Option;

import dev.jbang.devkitman.Jdk;
import dev.jbang.devkitman.JdkManager;
import dev.jbang.source.Project;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.util.Util;

public abstract class BaseBuildCommand extends BaseCommand {

	@Mixin
	ScriptMixin scriptMixin;

	@Mixin
	BuildMixin buildMixin;

	@Mixin
	DependencyInfoMixin dependencyInfoMixin;

	@Mixin
	NativeMixin nativeMixin;

	@Option(name = "build-dir", helpGroup = "Build options", description = "Use given directory for build results")
	String buildDirStr;

	@Option(name = "keep-build", hasValue = false, negatable = true, helpGroup = "Build options", description = "Keep build files (classes, generated sources) after build; always prints the build dir location")
	Boolean keepBuild;

	@Option(name = "enable-preview", hasValue = false, helpGroup = "Build options", description = "Activate Java preview features")
	Boolean enablePreviewRequested;

	@Override
	protected void validateArguments() {
		requireScriptArgument(scriptMixin.scriptOrFile);
	}

	@Override
	public void afterParse() {
		super.afterParse();
		dependencyInfoMixin.applyIgnoreTransitiveRepositories();
		if (Boolean.TRUE.equals(keepBuild)) {
			Util.setKeepBuild(true);
		}
		// backward compat: -Djbang.build.keepclasses=true on the CLI
		Map<String, String> props = dependencyInfoMixin.getProperties();
		if (props != null && "true".equals(props.get("jbang.build.keepclasses"))) {
			Util.setKeepBuild(true);
		}
	}

	protected JdkManager getJdkManager() {
		return buildMixin.jdkMixin.getJdkManager();
	}

	public Jdk getProjectJdk(Project project) {
		Jdk jdk = project.projectJdk();
		if (buildMixin.javaVersion != null) {
			jdk = getJdkManager().getOrInstallJdk(buildMixin.javaVersion);
		}
		return jdk;
	}

	protected Path getBuildDir() {
		return buildDirStr != null ? Paths.get(buildDirStr) : null;
	}

	protected ProjectBuilder createBaseProjectBuilder() {
		return Project
			.builder()
			.setProperties(dependencyInfoMixin.getProperties())
			.additionalDependencies(dependencyInfoMixin.getDependencies())
			.additionalRepositories(dependencyInfoMixin.getRepositories())
			.additionalClasspaths(dependencyInfoMixin.getClasspaths())
			.additionalSources(scriptMixin.sources)
			.additionalResources(scriptMixin.resources)
			.forceType(scriptMixin.getForceType())
			.catalog(scriptMixin.catalog)
			.javaVersion(buildMixin.javaVersion)
			.moduleName(buildMixin.module)
			.compileOptions(buildMixin.compileOptions)
			.manifestOptions(buildMixin.manifestOptions)
			.nativeImage(nativeMixin.nativeImage)
			.nativeOptions(nativeMixin.nativeOptions)
			.integrations(buildMixin.getIntegrations())
			.enablePreview(enablePreviewRequested)
			.jdkManager(getJdkManager());

		// NB: Do not put .mainClass(main) here
	}
}
