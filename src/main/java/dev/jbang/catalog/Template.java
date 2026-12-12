package dev.jbang.catalog;

import static dev.jbang.ExitException.EXIT_INVALID_INPUT;

import java.nio.file.Path;
import java.util.Map;

import dev.jbang.ExitException;
import dev.jbang.util.Util;

public class Template extends CatalogItem {
	private Map<String, String> fileRefs;
	private String description;
	private Map<String, TemplateProperty> properties;

	private Template() {
		// Used by Gson when deserializing, see Catalog()
		super(null);
	}

	public Template(Map<String, String> fileRefs, String description, Map<String, TemplateProperty> properties,
			Catalog catalog) {
		super(catalog);
		this.fileRefs = fileRefs;
		this.description = description;
		this.properties = properties;
	}

	public Map<String, String> fileRefs() {
		return fileRefs;
	}

	public String description() {
		return description;
	}

	public Map<String, TemplateProperty> properties() {
		return properties;
	}

	public static Template get(String templateName) {
		String[] parts = templateName.split("@", 2);
		if (parts[0].isEmpty()) {
			throw new RuntimeException("Invalid template name '" + templateName + "'");
		}
		Template template;
		if (parts.length == 1) {
			template = getLocal(templateName);
		} else {
			if (parts[1].isEmpty()) {
				throw new RuntimeException("Invalid template name '" + templateName + "'");
			}
			template = fromCatalog(parts[1], parts[0]);
		}
		return template;
	}

	/**
	 * Returns the given Template from the local file system
	 *
	 * @param templateName The name of a Template
	 * @return A Template object
	 */
	private static Template getLocal(String templateName) {
		Catalog catalog = findNearestCatalogWithTemplate(Util.getCwd(), templateName);
		if (catalog != null) {
			return catalog.templates.getOrDefault(templateName, null);
		}
		return null;
	}

	static Catalog findNearestCatalogWithTemplate(Path dir, String templateName) {
		return Catalog.findNearestCatalogWith(dir, true, true,
				catalog -> catalog.templates.containsKey(templateName) ? catalog : null);
	}

	/**
	 * Returns the given Template from the given registered Catalog
	 *
	 * @param catalogName  The name of a registered Catalog
	 * @param templateName The name of a Template
	 * @return A Template object
	 */
	private static Template fromCatalog(String catalogName, String templateName) {
		Catalog catalog = Catalog.getByName(catalogName);
		Template template = catalog.templates.get(templateName);
		if (template == null) {
			throw new ExitException(EXIT_INVALID_INPUT, "No template found with name '" + templateName + "'");
		}
		return template;
	}
}
