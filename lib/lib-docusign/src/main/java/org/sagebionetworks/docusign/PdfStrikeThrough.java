package org.sagebionetworks.docusign;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.sagebionetworks.docusign.PdfFieldLocator.Located;

/**
 * Strikes through fields of a PDF by drawing a line across the middle of each.
 * <p>
 * Used on the signed document of a completed eDUC, to mark the fields of a collaborator an amendment removes. The line
 * is drawn into the document itself, rather than placed as a DocuSign strike-through tab, because DocuSign makes those
 * a feature of particular account plans and refuses them otherwise. Each line runs through what the field actually
 * shows, as found by {@link PdfFieldLocator}, so that it covers exactly the value or signature it cancels.
 */
class PdfStrikeThrough {

	static final float LINE_WIDTH = 1.5f;

	/** Where the line through a field goes, and how the field's bounds were found. */
	record Strike(TabPlacement placement, Located located) {}

	/**
	 * @param pdf        the document to draw on
	 * @param placements the fields to strike through, placed as the template places their tabs
	 * @return the document with a line through each field
	 * @throws IllegalArgumentException if a field is on a page the document does not have
	 * @throws IllegalStateException    if a field is on a rotated page, whose coordinates DocuSign reports in a frame
	 *                                  this does not translate
	 */
	static byte[] strikeThrough(byte[] pdf, List<TabPlacement> placements) {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			// Every field is located before any line is drawn, so that one line cannot be taken for another's field
			for (Strike strike : plan(document, placements)) {
				draw(document, strike);
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException("Failed to strike through the signed eDUC document.", e);
		}
	}

	/**
	 * Where {@link #strikeThrough} would draw each line, without drawing any.
	 */
	static List<Strike> plan(byte[] pdf, List<TabPlacement> placements) {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return plan(document, placements);
		} catch (IOException e) {
			throw new IllegalStateException("Failed to read the signed eDUC document.", e);
		}
	}

	private static List<Strike> plan(PDDocument document, List<TabPlacement> placements) throws IOException {
		Map<Integer, PdfFieldLocator> locatorsByPage = new HashMap<>();
		List<Strike> strikes = new ArrayList<>();
		for (TabPlacement placement : placements) {
			int pageNumber = placement.pageNumber();
			if (pageNumber < 1 || pageNumber > document.getNumberOfPages()) {
				throw new IllegalArgumentException("The document has no page " + pageNumber + ".");
			}
			if (document.getPage(pageNumber - 1).getRotation() % 360 != 0) {
				throw new IllegalStateException("Cannot strike through a field on rotated page " + pageNumber + ".");
			}
			PdfFieldLocator locator = locatorsByPage.get(pageNumber);
			if (locator == null) {
				locator = PdfFieldLocator.forPage(document, pageNumber);
				locatorsByPage.put(pageNumber, locator);
			}
			strikes.add(new Strike(placement, locator.locate(placement)));
		}
		return strikes;
	}

	private static void draw(PDDocument document, Strike strike) throws IOException {
		PDPage page = document.getPage(strike.placement().pageNumber() - 1);
		PdfFieldLocator.Box box = strike.located().box();
		// DocuSign measures from the top left of the visible page, a PDF from the bottom left of the page box
		PDRectangle visible = page.getCropBox();
		float left = visible.getLowerLeftX() + (float) box.x();
		float middle = visible.getUpperRightY() - (float) box.middle();
		try (PDPageContentStream stream = new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
			stream.setStrokingColor(Color.BLACK);
			stream.setLineWidth(LINE_WIDTH);
			stream.moveTo(left, middle);
			stream.lineTo(left + (float) box.width(), middle);
			stream.stroke();
		}
	}
}
