package dev.jbang.source.sources;

import java.util.function.Function;

import org.jspecify.annotations.NonNull;

import dev.jbang.resources.ResourceRef;
import dev.jbang.source.BuildContext;
import dev.jbang.source.Builder;
import dev.jbang.source.CmdGenerator;
import dev.jbang.source.CmdGeneratorBuilder;

/**
 * A Kotlin script (.kts, including .main.kts). Like .jsh it is not compiled by
 * JBang: it is handed to Kotlin's own script runner, which compiles it and, for
 * .main.kts, caches the result. JBang provides the JDK and the dependencies.
 */
public class KotlinScriptSource extends KotlinSource {

	public KotlinScriptSource(ResourceRef script, Function<String, String> replaceProperties) {
		super(script, replaceProperties);
	}

	@Override
	public @NonNull Type getType() {
		return Type.kotlinscript;
	}

	@Override
	public Builder<CmdGeneratorBuilder> getBuilder(BuildContext ctx) {
		return () -> CmdGenerator.builder(ctx);
	}
}
