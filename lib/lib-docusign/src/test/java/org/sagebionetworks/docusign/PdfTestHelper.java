package org.sagebionetworks.docusign;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

class PdfTestHelper {

	/** A line segment drawn on a page, in PDF coordinates. */
	record Line(int pageNumber, float x1, float y1, float x2, float y2) {}

	/** A document of the given number of blank US letter pages (612 x 792 points). */
	static byte[] blankPdf(int pageCount) {
		try (PDDocument document = new PDDocument()) {
			for (int i = 0; i < pageCount; i++) {
				document.addPage(new PDPage(PDRectangle.LETTER));
			}
			return save(document);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	static byte[] save(PDDocument document) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		document.save(out);
		return out.toByteArray();
	}

	/**
	 * Every straight line stroked on the document's pages: each "x y m" followed by "x y l".
	 */
	static List<Line> strokedLines(byte[] pdf) {
		List<Line> lines = new ArrayList<>();
		try (PDDocument document = Loader.loadPDF(pdf)) {
			for (int pageIndex = 0; pageIndex < document.getNumberOfPages(); pageIndex++) {
				List<Object> tokens = new PDFStreamParser(document.getPage(pageIndex)).parse();
				float[] moveTo = null;
				for (int i = 0; i < tokens.size(); i++) {
					if (!(tokens.get(i) instanceof Operator operator)) {
						continue;
					}
					if ("m".equals(operator.getName())) {
						moveTo = new float[] { number(tokens.get(i - 2)), number(tokens.get(i - 1)) };
					} else if ("l".equals(operator.getName()) && moveTo != null) {
						lines.add(new Line(pageIndex + 1, moveTo[0], moveTo[1], number(tokens.get(i - 2)),
								number(tokens.get(i - 1))));
						moveTo = null;
					}
				}
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		return lines;
	}

	private static float number(Object token) {
		return ((COSNumber) token).floatValue();
	}
}
