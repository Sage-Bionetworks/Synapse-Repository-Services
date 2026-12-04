package org.sagebionetworks.docusign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.docusign.PdfFieldLocator.Box;
import org.sagebionetworks.docusign.PdfFieldLocator.Source;
import org.sagebionetworks.docusign.PdfStrikeThrough.Strike;
import org.sagebionetworks.docusign.PdfTestHelper.Line;

public class PdfFieldLocatorTest {

	// A font belongs to the document it is drawn into, so each drawing gets its own; one shared across documents carries
	// state from one test's document into another's
	private static PDType1Font helvetica() {
		return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
	}

	private static final float FONT_SIZE = 11;
	private static final double TOLERANCE = 0.01;

	// Text at the given point of a letter page, in PDF coordinates (from the bottom left, at the baseline)
	private static void text(PDDocument document, PDPage page, float x, float baseline, String text) throws IOException {
		try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND,
				true)) {
			stream.beginText();
			stream.setFont(helvetica(), FONT_SIZE);
			stream.newLineAtOffset(x, baseline);
			stream.showText(text);
			stream.endText();
		}
	}

	private static void image(PDDocument document, PDPage page, float x, float y, float width, float height)
			throws IOException {
		PDImageXObject image = LosslessFactory.createFromImage(document, new BufferedImage(10, 5, BufferedImage.TYPE_INT_RGB));
		try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND,
				true)) {
			stream.drawImage(image, x, y, width, height);
		}
	}

	private static float widthOf(String text) throws IOException {
		return helvetica().getStringWidth(text) / 1000 * FONT_SIZE;
	}

	private static Strike onlyStrike(byte[] pdf, TabPlacement tab) {
		List<Strike> strikes = PdfStrikeThrough.plan(pdf, List.of(tab));
		assertEquals(1, strikes.size());
		return strikes.get(0);
	}

	// The line has to run through the glyphs, between their baseline and the top of their capitals
	private static void assertThroughText(double baseline, Box box) {
		assertTrue(box.middle() < baseline && box.middle() > baseline - FONT_SIZE * 0.75,
				() -> "line at " + box.middle() + " is not through text on baseline " + baseline);
	}

	/*
	 * A name tab the template gives no size: its value is found among a label before it and another field's value further
	 * along the same line, and the line covers the value exactly.
	 */
	@Test
	public void testLocateWithTextValueBetweenOtherText() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			text(document, page, 60, 600, "Name:");
			text(document, page, 102, 600, "Ada Lovelace");
			text(document, page, 102 + widthOf("Ada Lovelace") + 40, 600, "2026-12-03");
			pdf = PdfTestHelper.save(document);
		}
		// DocuSign's frame: the baseline is 792 - 600 = 192 points down, the tab placed just above the text
		TabPlacement tab = new TabPlacement(1, 100, 182, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_HEIGHT);

		// call under test
		Strike strike = onlyStrike(pdf, tab);

		assertEquals(Source.TEXT, strike.located().source());
		Box box = strike.located().box();
		assertEquals(102, box.x(), TOLERANCE);
		assertEquals(widthOf("Ada Lovelace"), box.width(), TOLERANCE);
		assertThroughText(192, box);
	}

	@Test
	public void testStrikeThroughWithTextValue() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			text(document, page, 102, 600, "adalovelace");
			pdf = PdfTestHelper.save(document);
		}

		// call under test
		byte[] struck = PdfStrikeThrough.strikeThrough(pdf,
				List.of(new TabPlacement(1, 100, 182, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_HEIGHT)));

		List<Line> lines = PdfTestHelper.strokedLines(struck);
		assertEquals(1, lines.size());
		Line line = lines.get(0);
		assertEquals(102, line.x1(), TOLERANCE);
		assertEquals(102 + widthOf("adalovelace"), line.x2(), TOLERANCE);
		// in PDF coordinates the line is above the baseline, within the glyphs
		assertTrue(line.y1() > 600 && line.y1() < 600 + FONT_SIZE * 0.75, () -> "line at " + line.y1());
		assertEquals(line.y1(), line.y2(), TOLERANCE);
	}

	// Text that does not start where the tab does is some other field's, so the tab's own size is used
	@Test
	public void testLocateWithTextStartingAwayFromTab() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			text(document, page, 102 + (float) PdfFieldLocator.START_SLACK + 10, 600, "Someone Else");
			pdf = PdfTestHelper.save(document);
		}
		TabPlacement tab = new TabPlacement(1, 100, 182, 150, 20);

		// call under test
		Strike strike = onlyStrike(pdf, tab);

		assertEquals(Source.ESTIMATE, strike.located().source());
		assertEquals(new Box(100, 182, 150, 20), strike.located().box());
	}

	// A signature is a picture, which is found in preference to the page's background picture
	@Test
	public void testLocateWithSignatureImage() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			image(document, page, 0, 0, 612, 792);
			image(document, page, 300, 500, 100, 40);
			pdf = PdfTestHelper.save(document);
		}
		TabPlacement tab = new TabPlacement(1, 298, 250, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_GRAPHIC_HEIGHT,
				TabPlacement.Kind.GRAPHIC);

		// call under test
		Strike strike = onlyStrike(pdf, tab);

		assertEquals(Source.IMAGE, strike.located().source());
		// 792 - (500 + 40) = 252 points down
		Box box = strike.located().box();
		assertEquals(300, box.x(), TOLERANCE);
		assertEquals(252, box.y(), TOLERANCE);
		assertEquals(100, box.width(), TOLERANCE);
		assertEquals(40, box.height(), TOLERANCE);
	}

	@Test
	public void testStrikeThroughWithSignatureImage() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			image(document, page, 300, 500, 100, 40);
			pdf = PdfTestHelper.save(document);
		}

		// call under test
		byte[] struck = PdfStrikeThrough.strikeThrough(pdf, List.of(new TabPlacement(1, 298, 250,
				TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_GRAPHIC_HEIGHT, TabPlacement.Kind.GRAPHIC)));

		assertEquals(List.of(new Line(1, 300, 520, 400, 520)), PdfTestHelper.strokedLines(struck));
	}

	// Only a page-sized picture where the signature should be: no signature was drawn, so the tab's own size is used
	@Test
	public void testLocateWithOnlyPageImage() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			image(document, page, 0, 0, 612, 792);
			pdf = PdfTestHelper.save(document);
		}
		TabPlacement tab = new TabPlacement(1, 300, 250, 120, 48, TabPlacement.Kind.GRAPHIC);

		// call under test
		Strike strike = onlyStrike(pdf, tab);

		assertEquals(Source.ESTIMATE, strike.located().source());
		assertEquals(new Box(300, 250, 120, 48), strike.located().box());
	}

	// A signature tab is not struck through some text that happens to be where it is, nor a text tab an image
	@Test
	public void testLocateWithContentOfTheOtherKind() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			document.addPage(page);
			text(document, page, 102, 600, "Signature");
			image(document, page, 300, 500, 100, 40);
			pdf = PdfTestHelper.save(document);
		}

		// call under test
		List<Strike> strikes = PdfStrikeThrough.plan(pdf,
				List.of(new TabPlacement(1, 100, 182, 120, 30, TabPlacement.Kind.GRAPHIC),
						new TabPlacement(1, 298, 250, 120, 48, TabPlacement.Kind.TEXT)));

		assertEquals(Source.ESTIMATE, strikes.get(0).located().source());
		assertEquals(Source.ESTIMATE, strikes.get(1).located().source());
	}

	// DocuSign and PDFBox both measure from the visible area, which here is offset from the page box
	@Test
	public void testLocateWithOffsetCropBox() throws IOException {
		byte[] pdf;
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.LETTER);
			page.setCropBox(new PDRectangle(10, 20, 512, 692));
			document.addPage(page);
			// 10 points into the visible area, and 712 - 600 = 112 points down from its top
			text(document, page, 112, 600, "Ada Lovelace");
			pdf = PdfTestHelper.save(document);
		}

		// call under test
		Strike strike = onlyStrike(pdf, new TabPlacement(1, 100, 102, TabPlacement.NOMINAL_WIDTH,
				TabPlacement.NOMINAL_HEIGHT));

		assertEquals(Source.TEXT, strike.located().source());
		assertEquals(102, strike.located().box().x(), TOLERANCE);
		assertThroughText(112, strike.located().box());

		// call under test
		List<Line> lines = PdfTestHelper.strokedLines(PdfStrikeThrough.strikeThrough(pdf,
				List.of(new TabPlacement(1, 100, 102, TabPlacement.NOMINAL_WIDTH, TabPlacement.NOMINAL_HEIGHT))));
		assertEquals(112, lines.get(0).x1(), TOLERANCE);
	}
}
