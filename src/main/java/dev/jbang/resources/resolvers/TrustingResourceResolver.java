package dev.jbang.resources.resolvers;

import java.nio.file.Path;
import java.util.List;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.ResourceResolver;

public class TrustingResourceResolver implements ResourceResolver {
	private final ResourceResolver resolver;

	public TrustingResourceResolver(ResourceResolver resolver) {
		this.resolver = resolver;
	}

	@Override
	public @Nullable ResourceRef resolve(String resource, boolean trusted) {
		return resolver.resolve(resource, trusted);
	}

	@Override
	public @Nullable ResourceRef resolve(String resource) {
		return resolve(resource, true);
	}

	@Override
	public @NonNull List<Path> candidateFiles(String resource) {
		return resolver.candidateFiles(resource);
	}

	@Override
	public @Nullable ResourceRef getReferrer() {
		return resolver.getReferrer();
	}

	@Override
	public @NonNull String description() {
		return "A trusting resource resolver";
	}
}
