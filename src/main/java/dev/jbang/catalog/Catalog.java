package dev.jbang.catalog;

import static dev.jbang.ExitException.EXIT_INVALID_INPUT;
import static dev.jbang.ExitException.EXIT_UNEXPECTED_STATE;
import static java.lang.Boolean.TRUE;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.resources.ResourceRef;
import dev.jbang.util.Util;

public class Catalog {

	public static class SkipEmptyMapSerializer<K, V> implements JsonSerializer<Map<K, V>> {
		@Override
		public JsonElement serialize(Map<K, V> src, Type typeOfSrc, JsonSerializationContext context) {
			if (src == null || src.isEmpty()) {
				return null;
			}
			return context.serialize(src);
		}
	}

	public static class SkipEmptyListSerializer<T> implements JsonSerializer<List<T>> {
		@Override
		public JsonElement serialize(List<T> src, Type typeOfSrc, JsonSerializationContext context) {
			if (src == null || src.isEmpty()) {
				return null;
			}
			return context.serialize(src);
		}
	}

	public static final String JBANG_CATALOG_JSON = "jbang-catalog.json";
	public static final String JBANG_IMPLICIT_CATALOG_JSON = "implicit-catalog.json";

	// catalogs read so far: the catalog, or why it couldn't be read
	static final Map<String, CachedCatalog> catalogCache = new HashMap<>();

	static final String JBANG_CATALOG_REPO = "jbang-catalog";

	// HEAD at least on github gives you latest commit on default branch
	static final String DEFAULT_REF = "HEAD";

	private static final String CACHE_BUILTIN = ":::BUILTIN:::";

	@JsonAdapter(SkipEmptyMapSerializer.class)
	public Map<String, CatalogRef> catalogs = new HashMap<>();
	@JsonAdapter(SkipEmptyMapSerializer.class)
	public Map<String, Alias> aliases = new HashMap<>();
	@JsonAdapter(SkipEmptyMapSerializer.class)
	public Map<String, Template> templates = new HashMap<>();

	@SerializedName(value = "base-ref", alternate = { "baseRef" })
	private String baseRef;
	private String description;
	public transient ResourceRef catalogRef;

	private Catalog() {
		// Used by Gson when deserializing; a no-args constructor means Gson
		// doesn't need sun.misc.Unsafe (absent on jlink'ed runtimes without
		// the jdk.unsupported module)
	}

	public Catalog(String baseRef, String description, ResourceRef catalogRef, Map<String, CatalogRef> catalogs,
			Map<String, Alias> aliases, Map<String, Template> templates) {
		this.baseRef = baseRef;
		this.description = description;
		this.catalogRef = catalogRef;
		catalogs.forEach((key, c) -> this.catalogs.put(key,
				new CatalogRef(c.catalogRef(), c.description(), c.importItems(), this)));
		aliases.forEach((key, a) -> this.aliases.put(key, a.withCatalog(this)));
		templates.forEach((key, t) -> this.templates.put(key,
				new Template(t.fileRefs(), t.description(), t.properties(), this)));
	}

	public String baseRef() {
		return baseRef;
	}

	public String description() {
		return description;
	}

	/**
	 * Catalog JSON uses kebab-case names, fields only need a `@SerializedName` when
	 * the JSON name differs from the kebab-cased field name or has alternates.
	 */
	static GsonBuilder gsonBuilder() {
		return new GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_DASHES);
	}

	public static Catalog empty() {
		return new Catalog(null, null, null, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
	}

	/**
	 * Returns in all cases the absolute base reference that can be used to resolve
	 * an Alias' script location. The result will either be a URL or an absolute
	 * path.
	 *
	 * @return A string to be used as the base for Alias script locations
	 */
	public String getScriptBase() {
		if (catalogRef.isClasspath()) {
			return "classpath:" + ((baseRef != null) ? "/" + baseRef : "");
		}
		Path result;
		Path catFile = catalogRef.getFile();
		if (baseRef != null) {
			if (!Util.isRemoteRef(baseRef)) {
				Path base = Paths.get(baseRef);
				if (!base.isAbsolute()) {
					result = catFile.getParent().resolve(base);
				} else {
					result = Paths.get(baseRef);
				}
			} else {
				if (baseRef.endsWith("/")) {
					return baseRef.substring(0, baseRef.length() - 1);
				} else {
					return baseRef;
				}
			}
		} else {
			result = catFile.getParent();
		}
		return result.normalize().toString();
	}

	/**
	 * Finds a directory shared by the catalog base and working directory, even when
	 * a symlink gives it different names. Replaces that prefix of the script path
	 * with the catalog's spelling before calling {@link Path#relativize}.
	 * <p>
	 * For example, with a base of {@code /tmp/app/.jbang} and a working directory
	 * of {@code /private/tmp/app}, the two {@code app} directories can be the same.
	 * Returning {@code /tmp/app/hello.java} lets us save {@code ../hello.java}
	 * instead of climbing to the filesystem root and back through {@code /private}.
	 * <p>
	 * Match only the working directory and its ancestors, not links named in the
	 * script argument. For example, {@code current/tool.java} must still follow
	 * {@code current} when it is retargeted to a new version.
	 *
	 * @return the script path with the matching prefix replaced, or the original
	 *         path if no replacement is needed or possible
	 */
	private static Path inCatalogTree(Path base, Path cwd, Path script) {
		for (Path dir = base; dir != null && !script.startsWith(dir); dir = dir.getParent()) {
			for (Path parent = cwd; parent != null && !base.startsWith(parent); parent = parent.getParent()) {
				if (script.startsWith(parent) && Util.isSameFile(dir, parent)) {
					return dir.resolve(parent.relativize(script));
				}
			}
		}
		return script;
	}

	String relativize(String scriptRef) {
		if (!Util.isRemoteRef(scriptRef) && !isValidCatalogReference(scriptRef)) {
			// If the scriptRef points to an existing file on the local filesystem
			// or it's obviously a path (but not an absolute path) we'll make it
			// relative to the location of the catalog we're adding the alias to.
			Path cwd = Util.getCwd();
			Path script = cwd.resolve(scriptRef).normalize();
			if (script.startsWith(cwd.normalize())) {
				scriptRef = cwd.relativize(script).toString();
			}
			String baseRef = getScriptBase();
			if (!Util.isAbsoluteRef(scriptRef)
					&& !Util.isRemoteRef(baseRef)
					&& (!isValidName(scriptRef) || Files.isRegularFile(script))) {
				Path base = Paths.get(baseRef);
				Path target = inCatalogTree(base, cwd, script);
				if (base.getRoot().equals(target.getRoot())) {
					scriptRef = base.relativize(target).toString();
				} else {
					scriptRef = target.toString();
				}
			}
			if (!Util.isRemoteRef(baseRef)
					&& !isValidName(scriptRef)
					&& !Files.isRegularFile(script)) {
				throw new IllegalArgumentException("Source file not found: " + scriptRef);
			}
		}
		return scriptRef;
	}

	void write() throws IOException {
		write(catalogRef.getFile(), this);
	}

	/**
	 * Load a Catalog given the name of a previously registered Catalog
	 *
	 * @param catalogName The name of a registered
	 * @return An Aliases object
	 */
	public static Catalog getByName(String catalogName) {
		CatalogRef catalogRef = CatalogRef.get(simplifyRef(catalogName));
		if (catalogRef != null) {
			return getByRef(catalogRef.catalogRef());
		} else {
			throw new ExitException(EXIT_INVALID_INPUT, "Unknown catalog '" + catalogName + "'");
		}
	}

	/**
	 * Will either return the given catalog or search for the nearest catalog
	 * starting from cwd.
	 *
	 * @param catFile The catalog to return or null to return the nearest catalog
	 * @return Path to a catalog
	 */
	public static Path getCatalogFile(Path catFile) {
		if (catFile == null) {
			Catalog catalog = findNearestCatalog(Util.getCwd());
			if (catalog != null && !catalog.catalogRef.isClasspath()) {
				catFile = catalog.catalogRef.getFile();
			} else {
				// This is here as a backup for when the user catalog doesn't
				// exist yet, because `findNearestCatalog()` only returns
				// existing files
				catFile = Settings.getUserCatalogFile();
			}
		}
		return catFile;
	}

	/**
	 * Load a Catalog's aliases given a file path or URL
	 *
	 * @param catalogRef File path or URL to a Catalog JSON file. If this does not
	 *                   end in .json then jbang-catalog.json will be appended to
	 *                   the end.
	 * @return A Catalog object
	 */
	public static Catalog getByRef(String catalogRef) {
		if (!catalogRef.endsWith(".json")) {
			if (!catalogRef.endsWith("/")) {
				catalogRef += "/";
			}
			catalogRef += JBANG_CATALOG_JSON;
		}
		try {
			Catalog catalog = get(ResourceRef.forResource(catalogRef));
			if (catalog == null) {
				throw new ExitException(EXIT_UNEXPECTED_STATE,
						"Unable to download catalog: " + catalogRef);
			}
			Util.verboseMsg(String.format("Obtained catalog from %s", catalogRef));
			int p = catalogRef.lastIndexOf('/');
			if (p > 0) {
				String baseRef = catalog.baseRef;
				String catalogBaseRef = catalogRef.substring(0, p);
				if (baseRef != null) {
					if (!baseRef.startsWith("/") && !baseRef.contains(":")) {
						baseRef = catalogBaseRef + "/" + baseRef;
					}
				} else {
					baseRef = catalogBaseRef;
				}
				catalog = new Catalog(baseRef, catalog.description, catalog.catalogRef, catalog.catalogs,
						catalog.aliases, catalog.templates);
			}
			return catalog;
		} catch (JsonParseException ex) {
			throw new ExitException(EXIT_UNEXPECTED_STATE, unreadableCatalogMessage(catalogRef, ex), ex);
		}
	}

	/**
	 * Returns a Catalog containing all the aliases from local catalog files merged
	 * into one. This follows the system where aliases that are "nearest" have
	 * priority.
	 *
	 * @param includeImplicits Determines if the implicit catalogs should be merged
	 *                         or not
	 * @return a Catalog object
	 */
	public static Catalog getMerged(boolean includeImported, boolean includeImplicits) {
		List<Catalog> catalogs = new ArrayList<>();
		findNearestCatalogWith(Util.getCwd(), includeImported, includeImplicits, cat -> {
			catalogs.add(0, cat);
			return null;
		});

		Catalog result = Catalog.empty();
		for (Catalog catalog : catalogs) {
			result.aliases.putAll(catalog.aliases);
			result.templates.putAll(catalog.templates);
			result.catalogs.putAll(catalog.catalogs);
		}

		return result;
	}

	private static Catalog findNearestCatalog(Path dir) {
		Path catalogFile = Util.findNearestWith(dir, Util.acceptFile(JBANG_CATALOG_JSON));
		return catalogFile != null ? get(catalogFile) : null;
	}

	static Catalog findNearestCatalogWith(Path dir, boolean includeImported, boolean includeImplicits,
			Function<Catalog, Catalog> acceptCatalog) {
		Function<Path, Path> acceptFile = Util.acceptFile(JBANG_CATALOG_JSON);
		Catalog catalog = Util.findNearestWith(dir, acceptFile.andThen(Util.notNull(p -> {
			Catalog cat = getIfReadable(p);
			return cat != null ? acceptCatalog.apply(cat) : null;
		})));
		if (catalog == null && includeImported) {
			catalog = Util.findNearestWith(dir, acceptFile.andThen(Util.notNull(p -> {
				Catalog cat = getIfReadable(p);
				return cat != null ? findImportedCatalogsWith(cat, acceptCatalog) : null;
			})));
		}
		if (catalog == null && includeImplicits) {
			Path file = Settings.getUserImplicitCatalogFile();
			if (Files.isRegularFile(file) && Files.isReadable(file)) {
				Catalog cat = getIfReadable(file);
				if (cat == null) {
					return null;
				}
				catalog = acceptCatalog.apply(cat);
			}
		}
		if (catalog == null) {
			catalog = acceptCatalog.apply(getBuiltin());
			if (catalog == null && includeImported) {
				catalog = findImportedCatalogsWith(getBuiltin(), acceptCatalog);
			}
		}
		return catalog;
	}

	static Catalog findImportedCatalogsWith(Catalog catalog, Function<Catalog, Catalog> accept) {
		for (CatalogRef cr : catalog.catalogs.values()) {
			if (TRUE.equals(cr.importItems())) {
				try {
					Catalog cat = Catalog.getByRef(cr.catalogRef());
					Catalog result = accept.apply(cat);
					if (result != null)
						return result;
				} catch (Exception e) {
					Util.verboseMsg("Unable to read catalog " + cr.catalogRef() + ": " + e.getMessage(), e);
				}
			}
		}
		return null;
	}

	public static Catalog get(Path catalogPath) {
		if (Files.isDirectory(catalogPath)) {
			catalogPath = catalogPath.resolve(Catalog.JBANG_CATALOG_JSON);
		}
		return get(ResourceRef.forFile(catalogPath));
	}

	private static Catalog get(ResourceRef ref) {
		String key = ref.getFile().toString();
		CachedCatalog cached = catalogCache.get(key);
		if (Util.isFresh() || cached == null) {
			try {
				Catalog catalog = read(ref);
				catalog.catalogRef = ref;
				cached = new CachedCatalog(catalog, null);
			} catch (RuntimeException e) {
				cached = new CachedCatalog(null, e);
			}
			catalogCache.put(key, cached);
		}
		return cached.get();
	}

	/**
	 * Like {@link #get(Path)}, but returns null for a catalog that can't be read,
	 * for the catalogs found while searching (a broken one shouldn't stop
	 * everything). The reason is shown once, when the failure is first cached;
	 * every later search finds the cached failure.
	 */
	static Catalog getIfReadable(Path catalogPath) {
		if (Files.isDirectory(catalogPath)) {
			catalogPath = catalogPath.resolve(Catalog.JBANG_CATALOG_JSON);
		}
		CachedCatalog cached = catalogCache.get(catalogPath.toString());
		if (cached != null && cached.failure != null) {
			return null;
		}
		try {
			return get(catalogPath);
		} catch (RuntimeException e) {
			Util.warnMsg(unreadableCatalogMessage(catalogPath.toString(), e));
			return null;
		}
	}

	static final class CachedCatalog {
		final Catalog catalog;
		final RuntimeException failure;

		CachedCatalog(Catalog catalog, RuntimeException failure) {
			this.catalog = catalog;
			this.failure = failure;
		}

		Catalog get() {
			if (failure != null) {
				throw failure;
			}
			return catalog;
		}
	}

	// This returns the built-in Catalog that can be found in the resources
	public static Catalog getBuiltin() {
		Catalog catalog = Catalog.empty();
		if (Util.isFresh() || !catalogCache.containsKey(CACHE_BUILTIN)) {
			String res = "classpath:/" + JBANG_CATALOG_JSON;
			ResourceRef catRef = ResourceRef.forResource(res);
			if (catRef != null) {
				catalog = read(catRef);
				catalog.catalogRef = catRef;
				catalogCache.put(CACHE_BUILTIN, new CachedCatalog(catalog, null));
			}
		} else {
			catalog = catalogCache.get(CACHE_BUILTIN).get();
		}
		return catalog;
	}

	/**
	 * Explains why a catalog can't be used: the parser's own message for JSON
	 * errors (it has the line and column), without exception class names.
	 */
	static String unreadableCatalogMessage(String catalogRef, Exception e) {
		if (e instanceof JsonParseException) {
			Throwable reason = e.getCause() != null ? e.getCause() : e;
			return "Unable to parse catalog: " + catalogRef + ": " + reason.getMessage();
		}
		return "Unable to read catalog: " + catalogRef + ": "
				+ (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
	}

	public static void clearCache() {
		catalogCache.clear();
	}

	static Catalog read(ResourceRef catalogRef) {
		Util.verboseMsg(String.format("Reading catalog from %s", catalogRef.getOriginalResource()));
		Catalog catalog = Catalog.empty();
		if (catalogRef.exists()) {
			try (InputStream is = catalogRef.getInputStream()) {
				catalog = read(is);
			} catch (IOException e) {
				// Ignore errors
			}
		}
		return catalog;
	}

	private static Catalog read(InputStream is) {
		Gson parser = gsonBuilder().create();
		Catalog catalog = parser.fromJson(new InputStreamReader(is), Catalog.class);
		if (catalog != null) {
			// Validate the result (Gson can't do this)
			if (catalog.catalogs == null) {
				catalog.catalogs = new HashMap<>();
			}
			if (catalog.aliases == null) {
				catalog.aliases = new HashMap<>();
			}
			if (catalog.templates == null) {
				catalog.templates = new HashMap<>();
			}
			for (String catName : catalog.catalogs.keySet()) {
				CatalogRef cat = catalog.catalogs.get(catName);
				cat.catalog = catalog;
				check(cat.catalogRef() != null, "Missing required attribute 'catalogs.catalogRef'");
			}
			for (String aliasName : catalog.aliases.keySet()) {
				Alias alias = catalog.aliases.get(aliasName);
				alias.catalog = catalog;
				check(alias.scriptRef() != null, "Missing required attribute 'aliases.script-ref'");
			}
			for (String tplName : catalog.templates.keySet()) {
				Template tpl = catalog.templates.get(tplName);
				tpl.catalog = catalog;
				check(tpl.fileRefs() != null, "Missing required attribute 'templates.file-refs'");
				check(!tpl.fileRefs().isEmpty(), "Attribute 'templates.file-refs' has no elements");
			}
		} else {
			catalog = Catalog.empty();
		}
		return catalog;
	}

	static void write(Path catalogPath, Catalog catalog) throws IOException {
		try (Writer out = Files.newBufferedWriter(catalogPath)) {
			Gson parser = gsonBuilder().setPrettyPrinting().create();
			parser.toJson(catalog, out);
		}
	}

	static void check(boolean ok, String message) {
		if (!ok) {
			throw new JsonParseException(message);
		}
	}

	public static String simplifyRef(String catalogRefString) {
		if (Util.isURL(catalogRefString)) {
			ImplicitCatalogRef ref = ImplicitCatalogRef.extract(catalogRefString);
			if (ref != null) {
				return ref.toString();
			}
		} else if (!isValidCatalogReference(catalogRefString)) {
			String[] parts = catalogRefString.split("~", 2);
			String[] names = parts[0].split("/", 3);
			if (names.length == 2 && !names[0].isEmpty()
					&& !".".equals(names[0]) && !"..".equals(names[0])
					&& JBANG_CATALOG_REPO.equals(names[1])) {
				return parts.length == 2 ? names[0] + "~" + parts[1] : names[0];
			}
		}
		return catalogRefString;
	}

	public static boolean isValidName(String name) {
		return name.matches("^[a-zA-Z][-\\w]*$");
	}

	public static boolean isValidCatalogReference(String name) {
		String[] parts = name.split("@");
		if (parts.length < 2) {
			return false;
		}
		for (String p : parts) {
			if (p.isEmpty())
				return false;
		}
		for (int i = 0; i < parts.length - 1; i++) {
			if (!isValidName(parts[i]))
				return false;
		}
		return true;
	}

}
