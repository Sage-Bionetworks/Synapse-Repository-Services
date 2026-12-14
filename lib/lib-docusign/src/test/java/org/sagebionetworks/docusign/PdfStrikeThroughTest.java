package org.sagebionetworks.docusign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.docusign.PdfTestHelper.Line;

public class PdfStrikeThroughTest {

	@Test
	public void testStrikeThroughWithPlacementsOnSeveralPages() {
		byte[] pdf = PdfTestHelper.blankPdf(2);
		List<TabPlacement> placements = List.of(new TabPlacement(1, 100, 200, 150, 20),
				new TabPlacement(2, 50, 700, 80, 10));

		// call under test
		byte[] struck = PdfStrikeThrough.strikeThrough(pdf, placements);

		// DocuSign's y is measured down from the top of the 792 point page; the line runs through the middle
		assertEquals(List.of(new Line(1, 100, 582, 250, 582), new Line(2, 50, 87, 130, 87)),
				PdfTestHelper.strokedLines(struck));
	}

	@Test
	public void testStrikeThroughWithOffsetCropBox() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			// Only the part of the page from (10, 20) to (522, 712) is visible, which is what DocuSign measures from
			page.setCropBox(new PDRectangle(10, 20, 512, 692));
			document.addPage(page);
			pdf = PdfTestHelper.save(document);
		}

		// call under test
		byte[] struck = PdfStrikeThrough.strikeThrough(pdf, List.of(new TabPlacement(1, 100, 200, 150, 20)));

		assertEquals(List.of(new Line(1, 110, 502, 260, 502)), PdfTestHelper.strokedLines(struck));
	}

	@Test
	public void testStrikeThroughWithNoPlacements() throws IOException {
		byte[] pdf = PdfTestHelper.blankPdf(1);

		// call under test
		byte[] struck = PdfStrikeThrough.strikeThrough(pdf, List.of());

		assertEquals(List.of(), PdfTestHelper.strokedLines(struck));
		try (PDDocument document = Loader.loadPDF(struck)) {
			assertEquals(1, document.getNumberOfPages());
		}
	}

	@Test
	public void testStrikeThroughWithMissingPage() {
		byte[] pdf = PdfTestHelper.blankPdf(1);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			PdfStrikeThrough.strikeThrough(pdf, List.of(new TabPlacement(2, 100, 200, 150, 20)));
		}).getMessage();

		assertEquals("The document has no page 2.", message);
	}

	@Test
	public void testStrikeThroughWithRotatedPage() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			page.setRotation(90);
			document.addPage(page);
			pdf = PdfTestHelper.save(document);
		}

		String message = assertThrows(IllegalStateException.class, () -> {
			// call under test
			PdfStrikeThrough.strikeThrough(pdf, List.of(new TabPlacement(1, 100, 200, 150, 20)));
		}).getMessage();

		assertEquals("Cannot strike through a field on rotated page 1.", message);
	}

	@Test
	public void testStrikeThroughWithUnreadableDocument() {
		String message = assertThrows(IllegalStateException.class, () -> {
			// call under test
			PdfStrikeThrough.strikeThrough("not a pdf".getBytes(), List.of());
		}).getMessage();

		assertEquals("Failed to strike through the signed eDUC document.", message);
	}
}
