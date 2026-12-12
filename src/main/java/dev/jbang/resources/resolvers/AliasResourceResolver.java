package dev.jbang.resources.resolvers;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import dev.jbang.catalog.Alias;
import dev.jbang.catalog.AliasRef;
import dev.jbang.catalog.AliasVersionPinner;
import dev.jbang.catalog.Catalog;
import dev.jbang.resources.ResourceRef;
import dev.jbang.resources.ResourceResolver;
import dev.jbang.source.ProjectBuilder;
import dev.jbang.util.PropertiesValueResolver;

public class AliasResourceResolver implements ResourceResolver {
	@Nullable
	private final Catalog catalog;
	@NonNull
	private final Function<Alias, ResourceResolver> resolverFactory;

	public AliasResourceResolver(@Nullable Catalog catalog,
			@NonNull Function<Alias, ResourceResolver> resolverFactory) {
		this.catalog = catalog;
		this.resolverFactory = resolverFactory;
	}

	@NonNull
	@Override
	public String description() {
		return String.format("Alias resolver from catalog %s using %s",
				catalog != null ? catalog.getScriptBase() : "<none>",
				resolverFactory.apply(null).description());
	}

	@NonNull
	@Override
	public List<Path> candidateFiles(String resource) {
		return resolverFactory.apply(null).candidateFiles(resource);
	}

	@Override
	public ResourceRef resolve(String resource, boolean trusted) {
		ResourceResolver resolver = resolverFactory.apply(null);
		ResourceRef ref = resolver.resolve(resource, trusted);
		if (ref == null) { // If the resource is not found in the catalog, we know this must be an alias!
			AliasRef aliasRef = AliasRef.parse(resource);
			Alias alias = (catalog != null) ? Alias.get(catalog, aliasRef.alias, aliasRef.requestedVersion)
					: Alias.get(aliasRef.alias);
			if (alias != null) {
				resolver = resolverFactory.apply(alias);
				String rawScriptRef = alias.scriptRef();
				if (aliasRef.requestedVersion != null) {
					rawScriptRef = AliasVersionPinner.applyVersion(rawScriptRef, aliasRef.requestedVersion,
							ProjectBuilder.getContextProperties(Collections.emptyMap()));
				} else {
					rawScriptRef = PropertiesValueResolver.replaceProperties(rawScriptRef);
				}
				String resolved = alias.resolve(rawScriptRef);
				ResourceRef resolvedRef = resolver.resolve(resolved, trusted);
				if (resolvedRef == null) {
					throw new IllegalArgumentException(
							"Alias " + resource + " from " + alias.catalog.catalogRef + " failed to resolve "
									+ alias.scriptRef());
				}
				ref = new AliasedResourceRef(resolvedRef, alias, aliasRef.requestedVersion);
			}
		}
		return ref;
	}

	public static class AliasedResourceRef extends ResourceRef.WrappedResourceRef {
		@NonNull
		private final Alias alias;
		@Nullable
		private final String requestedVersion;

		public AliasedResourceRef(ResourceRef aliasRef, @NonNull Alias alias, @Nullable String requestedVersion) {
			super(aliasRef);
			this.alias = alias;
			this.requestedVersion = requestedVersion;
		}

		@NonNull
		public Alias getAlias() {
			return alias;
		}

		/**
		 * The version explicitly requested via {@code alias:version}, or {@code null}
		 * if none was given. Exposed to the running script as
		 * {@code jbang.app.version}.
		 */
		@Nullable
		public String getRequestedVersion() {
			return requestedVersion;
		}
	}
}
