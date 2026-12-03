package org.sagebionetworks.docusign;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/**
 * Strikes through regions of a PDF by drawing a line across the middle of each.
 * <p>
 * Used on the signed document of a completed eDUC, to mark the fields of a collaborator an amendment removes. The line
 * is drawn into the document itself, rather than placed as a DocuSign strike-through tab, because DocuSign makes those
 * a feature of particular account plans and refuses them otherwise.
 */
class PdfStrikeThrough {

	static final float LINE_WIDTH = 1.5f;

	/**
	 * @param pdf        the document to draw on
	 * @param placements the regions to strike through, in DocuSign's coordinates
	 * @return the document with a line through each region
	 * @throws IllegalArgumentException if a region is on a page the document does not have
	 * @throws IllegalStateException    if a region is on a rotated page, whose coordinates DocuSign reports in a frame
	 *                                  this does not translate
	 */
	static byte[] strikeThrough(byte[] pdf, List<TabPlacement> placements) {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			for (TabPlacement placement : placements) {
				strike(document, placement);
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new IllegalStateException("Failed to strike through the signed eDUC document.", e);
		}
	}

	private static void strike(PDDocument document, TabPlacement placement) throws IOException {
		if (placement.pageNumber() < 1 || placement.pageNumber() > document.getNumberOfPages()) {
			throw new IllegalArgumentException("The document has no page " + placement.pageNumber() + ".");
		}
		PDPage page = document.getPage(placement.pageNumber() - 1);
		if (page.getRotation() % 360 != 0) {
			throw new IllegalStateException("Cannot strike through a field on rotated page " + placement.pageNumber() + ".");
		}
		// DocuSign measures from the top left of the visible page, a PDF from the bottom left of the page box
		PDRectangle visible = page.getCropBox();
		float left = visible.getLowerLeftX() + (float) placement.x();
		float middle = visible.getUpperRightY() - (float) (placement.y() + placement.height() / 2);
		try (PDPageContentStream stream = new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
			stream.setStrokingColor(Color.BLACK);
			stream.setLineWidth(LINE_WIDTH);
			stream.moveTo(left, middle);
			stream.lineTo(left + (float) placement.width(), middle);
			stream.stroke();
		}
	}
}
