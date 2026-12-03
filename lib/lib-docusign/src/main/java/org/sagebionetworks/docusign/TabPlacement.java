package org.sagebionetworks.docusign;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;

import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.Text;

/**
 * Where a tab sits on a page of a document, in DocuSign's coordinates: points from the top left corner of the page.
 *
 * @param pageNumber 1-based
 */
record TabPlacement(int pageNumber, double x, double y, double width, double height) {

	/*
	 * A tab whose size the template leaves to DocuSign carries none. A signature or date tab typically does, and these
	 * stand in for the size DocuSign draws it at.
	 */
	static final double NOMINAL_WIDTH = 120;
	static final double NOMINAL_HEIGHT = 30;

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
		return Optional.of(new TabPlacement(page.intValue(), x, y,
				positiveOr(number(stringOf(tab, "getWidth")), NOMINAL_WIDTH),
				positiveOr(number(stringOf(tab, "getHeight")), NOMINAL_HEIGHT)));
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
