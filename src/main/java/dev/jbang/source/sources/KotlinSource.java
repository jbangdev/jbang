package dev.jbang.source.sources;

import static dev.jbang.net.KotlinManager.resolveInKotlinHome;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;

import dev.jbang.net.KotlinManager;
import dev.jbang.resources.ResourceRef;
import dev.jbang.source.*;
import dev.jbang.source.AppBuilder;
import dev.jbang.source.buildsteps.CompileBuildStep;
import dev.jbang.source.parser.Directives;
import dev.jbang.util.Util;

public class KotlinSource extends Source {

	public KotlinSource(ResourceRef script, Function<String, String> replaceProperties) {
		super(script, replaceProperties);
	}

	@Override
	public @NonNull Type getType() {
		return Type.kotlin;
	}

	@Override
	protected List<String> collectBinaryDependencies() {
		final List<String> allDependencies = super.collectBinaryDependencies();
		if (getType() == Type.kotlin) {
			// a Kotlin script gets the standard library from the script runner
			allDependencies.add("org.jetbrains.kotlin:kotlin-stdlib:" + getKotlinVersion());
		}
		return allDependencies;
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
		return new KotlinAppBuilder(ctx);
	}

	public String getKotlinVersion() {
		return getDirectives().collectDirectives(Directives.Names.KOTLIN)
			.findFirst()
			.orElse(KotlinManager.DEFAULT_KOTLIN_VERSION);
	}

	// Java versions the Kotlin compiler itself runs on, see #2820 for how these
	// were found
	@Override
	public String preferredJavaVersion(int javaVersion) {
		String kotlin = getKotlinVersion();
		if (javaVersion >= 25 && compareKotlinVersion(kotlin, 2, 1, 10) < 0) {
			// kotlinc before 2.1.10 cannot parse the version of Java 25 and newer
			// (KT-83610)
			return useJavaInstead("Kotlin " + kotlin, javaVersion, "21");
		}
		if (javaVersion < 17 && compareKotlinVersion(kotlin, 2, 5, 0) >= 0) {
			return useJavaInstead("Kotlin " + kotlin, javaVersion, "17+");
		}
		return null;
	}

	private static int compareKotlinVersion(String version, int... other) {
		String[] parts = version.split("[.-]");
		for (int i = 0; i < other.length; i++) {
			int part = 0;
			if (i < parts.length) {
				try {
					part = Integer.parseInt(parts[i]);
				} catch (NumberFormatException e) {
					// not a release number we know about, assume it is a recent one
					return 1;
				}
			}
			if (part != other[i]) {
				return Integer.compare(part, other[i]);
			}
		}
		return 0;
	}

	public static class KotlinAppBuilder extends AppBuilder {
		public KotlinAppBuilder(BuildContext ctx) {
			super(ctx);
		}

		@Override
		protected Builder<Project> getCompileBuildStep() {
			return new KotlinCompileBuildStep();
		}

		protected class KotlinCompileBuildStep extends CompileBuildStep {

			public KotlinCompileBuildStep() {
				super(KotlinAppBuilder.this.ctx);
			}

			@Override
			protected boolean compilerUsesJavaHome() {
				return true;
			}

			@Override
			protected String getCompilerBinary() {
				return resolveInKotlinHome("kotlinc",
						((KotlinSource) ctx.getProject().getMainSource()).getKotlinVersion());
			}

			@Override
			protected List<String> getCompileCommandOptions() throws IOException {
				List<String> optionList = new ArrayList<>();
				optionList.addAll(ctx.getProject().getMainSourceSet().getCompileOptions());
				String path = ctx.resolveClassPath().getClassPath();
				if (!Util.isBlankString(path)) {
					optionList.addAll(Arrays.asList("-classpath", path));
				}
				optionList.addAll(Arrays.asList("-d", ctx.getCompileDir().toAbsolutePath().toString()));
				return optionList;
			}

			@Override
			protected String getMainExtension() {
				return Type.kotlin.extension;
			}
		}
	}
}
