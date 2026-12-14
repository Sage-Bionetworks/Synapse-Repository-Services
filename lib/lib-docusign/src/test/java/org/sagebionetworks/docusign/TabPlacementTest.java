package org.sagebionetworks.docusign;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.docusign.esign.model.FullName;
import com.docusign.esign.model.SignHere;
import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.Text;

public class TabPlacementTest {

	private static Text text(String documentId, String page, String x, String y, String width, String height) {
		Text text = new Text();
		text.setDocumentId(documentId);
		text.setPageNumber(page);
		text.setXPosition(x);
		text.setYPosition(y);
		text.setWidth(width);
		text.setHeight(height);
		return text;
	}

	@Test
	public void testOnDocumentWithTabsOfSeveralTypes() {
		Tabs tabs = new Tabs();
		tabs.addTextTabsItem(text("1", "1", "100", "200", "150", "20"));
		// on another document
		tabs.addTextTabsItem(text("2", "1", "10", "10", "10", "10"));
		FullName name = new FullName();
		name.setDocumentId("1");
		name.setPageNumber("3");
		name.setXPosition("40.5");
		name.setYPosition("60");
		name.setWidth("90");
		name.setHeight("12");
		tabs.addFullNameTabsItem(name);
		// a signature the template leaves DocuSign to size
		SignHere signature = new SignHere();
		signature.setDocumentId("1");
		signature.setPageNumber("2");
		signature.setXPosition("300");
		signature.setYPosition("400");
		tabs.addSignHereTabsItem(signature);

		// call under test
		List<TabPlacement> placements = TabPlacement.onDocument(tabs, "1");

		assertEquals(List.of(new TabPlacement(1, 100, 200, 150, 20),
				new TabPlacement(2, 300, 400, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_GRAPHIC_HEIGHT,
						TabPlacement.Kind.GRAPHIC),
				new TabPlacement(3, 40.5, 60, 90, 12)),
				placements.stream().sorted((a, b) -> Integer.compare(a.pageNumber(), b.pageNumber())).toList());
	}

	// Placed by an anchor string, the tab has no position until DocuSign resolves it against the document
	@Test
	public void testOnDocumentWithAnchoredTab() {
		Tabs tabs = new Tabs();
		Text anchored = new Text();
		anchored.setDocumentId("1");
		anchored.setAnchorString("Collaborator name");
		tabs.addTextTabsItem(anchored);

		// call under test
		assertEquals(List.of(), TabPlacement.onDocument(tabs, "1"));
	}

	@Test
	public void testOnDocumentWithNullTabs() {
		// call under test
		assertEquals(List.of(), TabPlacement.onDocument(null, "1"));
	}

	@Test
	public void testOfWithZeroSize() {
		// call under test
		assertEquals(Optional.of(new TabPlacement(1, 5, 6, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_HEIGHT)),
				TabPlacement.of(text("1", "1", "5", "6", "0", "0")));
	}
}
