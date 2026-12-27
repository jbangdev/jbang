package dev.jbang.resources;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import dev.jbang.resources.resolvers.*;

/**
 * An interface used for analysing a resource string, resolving what exact file
 * it refers to and returning a <code>ResourceRef</code> for it.
 */
public interface ResourceResolver {
	/**
	 * Given a resource string either returns a `ResourceRef` that identifies that
	 * resource or <code>null</code> if the resolver wasn't able to handle the
	 * resource string.
	 *
	 * The method should _only_ return <code>null</code> if it does not recognize
	 * the resource string, thereby informing the caller it should probably try some
	 * other resolver. In case the resolver _does_ recognize the resource string as
	 * having a supported format but something goes wrong and no reference can be
	 * created it's normal to throw an exception.
	 *
	 * The <code>trusted</code> argument is used to indicate if a resolve request
	 * should be considered trusted or not. Untrusted requests might cause a
	 * resolver to check a request against some kind of trust provider and throwing
	 * an exception if the request was considered unauthorized. Trusted requests
	 * should never do that.
	 *
	 * @param resource The resource string to resolve
	 * @param trusted  If the request should be considered trusted or not
	 * @return A <code>ResourceRef</code> or <code>null</code>
	 */
	@Nullable
	default ResourceRef resolve(String resource, boolean trusted) {
		return resolve(resource);
	}

	/**
	 * Given a resource string either returns a `ResourceRef` that identifies that
	 * resource or <code>null</code> if the resolver wasn't able to handle the
	 * resource string.
	 *
	 * The method should _only_ return <code>null</code> if it does not recognize
	 * the resource string, thereby informing the caller it should probably try some
	 * other resolver. In case the resolver _does_ recognize the resource string as
	 * having a supported format but something goes wrong and no reference can be
	 * created it's normal to throw an exception.
	 *
	 * Calls to this method are always considered untrusted.
	 *
	 * @param resource The resource string to resolve
	 * @return A <code>ResourceRef</code> or <code>null</code>
	 */
	@Nullable
	default ResourceRef resolve(String resource) {
		return resolve(resource, false);
	}

	/**
	 * Resolves the given resource string like {@link #resolve(String, boolean)},
	 * but never returns <code>null</code>. When no resolver recognizes the resource
	 * string, the result is an unresolvable <code>ResourceRef</code> (see
	 * {@link ResourceRef#forUnresolvable(String, String)}). Its
	 * <code>getFile()</code> fails with an error that has the reason.
	 * <p>
	 * Use this method when the caller needs a result. A resolver in a chain still
	 * returns <code>null</code> from <code>resolve()</code>, so that the next
	 * resolver can try.
	 *
	 * @param resource The resource string to resolve
	 * @param trusted  See {@link #resolve(String, boolean)}
	 * @return A <code>ResourceRef</code>, never <code>null</code>
	 */
	@NonNull
	default ResourceRef resolveOrUnresolvable(String resource, boolean trusted) {
		ResourceRef ref = resolve(resource, trusted);
		return ref != null ? ref : ResourceRef.forUnresolvable(resource, this);
	}

	/**
	 * Resolves the given resource string like {@link #resolve(String)}, but never
	 * returns <code>null</code>. See
	 * {@link #resolveOrUnresolvable(String, boolean)}.
	 * <p>
	 * This calls {@link #resolve(String)} and not <code>resolve(resource,
	 * false)</code>, because a resolver can override <code>resolve(String)</code>
	 * (for example {@link TrustingResourceResolver} trusts the request).
	 *
	 * @param resource The resource string to resolve
	 * @return A <code>ResourceRef</code>, never <code>null</code>
	 */
	@NonNull
	default ResourceRef resolveOrUnresolvable(String resource) {
		ResourceRef ref = resolve(resource);
		return ref != null ? ref : ResourceRef.forUnresolvable(resource, this);
	}

	/**
	 * Gives the files that this resolver looks at for the given resource string.
	 * When no resolver recognizes a resource, the error message shows these files,
	 * so that the user knows where JBang looked.
	 *
	 * @param resource The resource string
	 * @return The files, or an empty list if this resolver does not look at files
	 */
	@NonNull
	default List<Path> candidateFiles(String resource) {
		return Collections.emptyList();
	}

	/**
	 * Gives the resource that this resolver resolves other resources from, for
	 * example the script for its <code>//SOURCES</code>. The error message for a
	 * resource that no resolver recognizes names it.
	 *
	 * @return The resource, or <code>null</code> if there is none
	 */
	@Nullable
	default ResourceRef getReferrer() {
		return null;
	}

	@NonNull
	String description();

	/**
	 * Factory method that returns a resource resolver that knows how to deal with
	 * simple resource files (so it's _not_ meant for resolving sources/scripts).
	 *
	 * @return A <code>ResourceRef</code> or <code>null</code>
	 */
	@NonNull
	static ResourceResolver forResources() {
		return new CombinedResourceResolver(
				new RemoteResourceResolver(true),
				new ClasspathResourceResolver(),
				new FileResourceResolver());
	}

	static ResourceResolver combined(ResourceResolver... resolvers) {
		return new CombinedResourceResolver(resolvers);
	}

	static ResourceResolver trusting(ResourceResolver resolver) {
		return new TrustingResourceResolver(resolver);
	}

	class NullResourceResolver implements ResourceResolver {
		@Override
		public @Nullable ResourceRef resolve(String resource, boolean trusted) {
			return null;
		}

		@Override
		public @NonNull String description() {
			return "A resource resolver that never resolves anything";
		}
	}
}
