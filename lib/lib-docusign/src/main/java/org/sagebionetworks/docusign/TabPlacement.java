package org.sagebionetworks.docusign;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;

import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.Text;

/**
 * Where a tab sits on a page of a document, in DocuSign's coordinates: points from the top left corner of the page.
 * The size is the one the template gives the tab, or an estimate when it gives none.
 *
 * @param pageNumber 1-based
 * @param kind       what the tab shows once it is filled in
 */
record TabPlacement(int pageNumber, double x, double y, double width, double height, Kind kind) {

	/** What a filled-in tab is drawn as on the document. */
	enum Kind {
		/** A value written as text: a name, a user name, a date. */
		TEXT,
		/** A mark drawn as a picture: a signature or initials. */
		GRAPHIC
	}

	/*
	 * A tab whose size the template leaves to DocuSign carries none, as text tabs that size themselves to their value,
	 * and signature tabs, typically do. These stand in for the size DocuSign draws it at.
	 */
	static final double NOMINAL_WIDTH = 120;
	static final double NOMINAL_HEIGHT = 30;
	static final double NOMINAL_GRAPHIC_HEIGHT = 48;

	// The tab types whose value is a picture rather than text
	private static final Set<String> GRAPHIC_TAB_TYPES = Set.of("SignHere", "InitialHere");

	TabPlacement(int pageNumber, double x, double y, double width, double height) {
		this(pageNumber, x, y, width, height, Kind.TEXT);
	}

	/**
	 * The placements of every tab, whatever its type, that the given tabs hold on the given document. A tab placed by an
	 * anchor rather than by coordinates has no position until DocuSign resolves it, and is left out.
	 */
	static List<TabPlacement> onDocument(Tabs tabs, String documentId) {
		List<TabPlacement> placements = new ArrayList<>();
		if (tabs == null) {
			return placements;
		}
		for (List<?> tabsOfOneType : TabIdentifiers.tabLists(tabs)) {
			for (Object tab : tabsOfOneType) {
				if (documentId.equals(stringOf(tab, "getDocumentId"))) {
					placementOf(tab).ifPresent(placements::add);
				}
			}
		}
		return placements;
	}

	/**
	 * The placement of a sender field definition, which belongs to a document rather than to a recipient.
	 */
	static Optional<TabPlacement> of(Text senderField) {
		return placementOf(senderField);
	}

	private static Optional<TabPlacement> placementOf(Object tab) {
		Double x = number(stringOf(tab, "getXPosition"));
		Double y = number(stringOf(tab, "getYPosition"));
		Double page = number(stringOf(tab, "getPageNumber"));
		if (x == null || y == null || page == null) {
			return Optional.empty();
		}
		Kind kind = GRAPHIC_TAB_TYPES.contains(tab.getClass().getSimpleName()) ? Kind.GRAPHIC : Kind.TEXT;
		return Optional.of(new TabPlacement(page.intValue(), x, y,
				positiveOr(number(stringOf(tab, "getWidth")), NOMINAL_WIDTH),
				positiveOr(number(stringOf(tab, "getHeight")),
						kind == Kind.GRAPHIC ? NOMINAL_GRAPHIC_HEIGHT : NOMINAL_HEIGHT),
				kind));
	}

	private static double positiveOr(Double value, double fallback) {
		return value == null || value <= 0 ? fallback : value;
	}

	private static Double number(String value) {
		if (StringUtils.isBlank(value)) {
			return null;
		}
		try {
			return Double.valueOf(value);
		} catch (NumberFormatException e) {
			return null;
		}
	}

	// Tab types share no supertype, so each one's getters are found by name.
	private static String stringOf(Object tab, String getterName) {
		Method getter;
		try {
			getter = tab.getClass().getMethod(getterName);
		} catch (NoSuchMethodException e) {
			return null;
		}
		Object value = TabIdentifiers.invoke(getter, tab);
		return value == null ? null : value.toString();
	}
}
