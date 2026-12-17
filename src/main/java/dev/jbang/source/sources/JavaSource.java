package dev.jbang.source.sources;

import static dev.jbang.util.JavaUtil.resolveInJavaHome;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;

import dev.jbang.devkitman.Jdk;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.*;
import dev.jbang.source.AppBuilder;
import dev.jbang.source.buildsteps.CompileBuildStep;
import dev.jbang.util.Util;

public class JavaSource extends Source {

	public JavaSource(ResourceRef script, Function<String, String> replaceProperties) {
		super(script, replaceProperties);
	}

	protected JavaSource(ResourceRef ref, String script, Function<String, String> replaceProperties) {
		super(ref, script, replaceProperties);
	}

	@Override
	public @NonNull Type getType() {
		return Type.java;
	}

	@Override
	protected List<String> getCompileOptions() {
		return getDirectives().compileOptions();
	}

	@Override
	protected List<String> getNativeOptions() {
		return getDirectives().nativeOptions();
	}

	@Override
	protected List<String> getRuntimeOptions() {
		return getDirectives().runtimeOptions();
	}

	@Override
	public Builder<CmdGeneratorBuilder> getBuilder(BuildContext ctx) {
		return new JavaAppBuilder(ctx);
	}

	public static class JavaAppBuilder extends AppBuilder {
		public JavaAppBuilder(BuildContext ctx) {
			super(ctx);
		}

		@Override
		protected Builder<Project> getCompileBuildStep() {
			return new JavaCompileBuildStep();
		}

		public class JavaCompileBuildStep extends CompileBuildStep {

			public JavaCompileBuildStep() {
				super(JavaAppBuilder.this.ctx);
			}

			@Override
			protected String getCompilerBinary() {
				Project project = ctx.getProject();
				Jdk jdk = project.projectJdk();
				String requestedJavaVersion = project.getJavaVersion();
				if (requestedJavaVersion == null
						&& project.getModuleName().isPresent()
						&& jdk.majorVersion() < 9) {
					// Make sure we use at least Java 9 when dealing with modules
					requestedJavaVersion = "9+";
					jdk = project.projectJdkManager().getOrInstallJdk(requestedJavaVersion);
				}
				return resolveInJavaHome("javac", jdk);
			}

			@Override
			protected List<String> getCompileCommandOptions() throws IOException {
				List<String> optionList = new ArrayList<>();

				Project project = ctx.getProject();
				if (project.enablePreview()) {
					optionList.add("--enable-preview");
					addPreviewVersion(optionList, project.getMainSourceSet().getCompileOptions(),
							project.projectJdk().majorVersion());
				}
				optionList.addAll(project.getMainSourceSet().getCompileOptions());
				String path = ctx.resolveClassPath().getClassPath();
				if (!Util.isBlankString(path)) {
					if (project.getModuleName().isPresent()) {
						optionList.addAll(Arrays.asList("-p", path));
					} else {
						optionList.addAll(Arrays.asList("-classpath", path));
					}
				}
				optionList.addAll(Arrays.asList("-d", ctx.getCompileDir().toAbsolutePath().toString()));

				return optionList;
			}

			private void addPreviewVersion(List<String> options, List<String> userOpts, int jdkVersion) {
				boolean target = false;
				boolean argumentFile = false;
				boolean useRelease = jdkVersion >= 9;
				for (int i = 0; i < userOpts.size(); i++) {
					String opt = userOpts.get(i);
					int equals = opt.indexOf('=');
					String flag = equals < 0 ? opt : opt.substring(0, equals);
					switch (flag) {
					case "-source":
					case "--source":
					case "--release":
						return;
					case "-target":
					case "--target":
						target = true;
						useRelease = false;
						break;
					case "--add-exports":
					case "--add-opens":
					case "--add-reads":
					case "--patch-module":
					case "--system":
					case "--upgrade-module-path":
						useRelease = false;
						break;
					case "-sourcepath":
					case "--source-path":
					case "-classpath":
					case "-cp":
					case "--class-path":
					case "-p":
					case "--module-path":
					case "--module-source-path":
					case "-processorpath":
					case "--processor-path":
					case "--processor-module-path":
					case "-d":
					case "-s":
					case "-h":
						break;
					default:
						// javac expands @files later. Keep the old -source behavior for opaque options.
						if (opt.startsWith("@")) {
							argumentFile = true;
							useRelease = false;
						}
						continue;
					}
					// A separate operand can itself look like a version flag.
					if (equals < 0) {
						i++;
					}
				}
				options.add(useRelease ? "--release" : "-source");
				options.add(Integer.toString(jdkVersion));
				if (!useRelease && jdkVersion >= 9 && !target && !argumentFile) {
					options.add("-target");
					options.add(Integer.toString(jdkVersion));
				}
			}

			@Override
			protected String getMainExtension() {
				return Type.java.extension;
			}
		}
	}
}
