package org.sagebionetworks.docusign;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/**
 * Finds what a filled-in tab actually put on one page of a signed document: the text of its value, or the picture of a
 * signature. The template gives only where a tab starts, and often not its size, while DocuSign sizes a value's text to
 * its font and a signature's picture to its scale; marking a field precisely needs the bounds of what was drawn.
 * <p>
 * Everything here is in DocuSign's coordinates: points from the top left corner of the page's visible area.
 */
class PdfFieldLocator {

	/** A rectangle on the page, in DocuSign's coordinates. */
	record Box(double x, double y, double width, double height) {

		double middle() {
			return y + height / 2;
		}
	}

	/** How the bounds of a field were found. */
	enum Source {
		/** From the glyphs of its value. */
		TEXT,
		/** From the picture drawn for it. */
		IMAGE,
		/** Nothing drawn was found, so the tab's own, possibly estimated, size is used. */
		ESTIMATE
	}

	record Located(Box box, Source source) {}

	// How far before the tab's position a value's first glyph or picture may start: DocuSign pads its placement a little
	static final double LEADING_SLACK = 4;
	// How far into the tab its value's first glyph may start, which is what tells the value from text beside the tab
	static final double START_SLACK = 24;
	// Glyphs on one line whose baselines differ by less than this are one line
	static final double BASELINE_TOLERANCE = 1.5;
	// A picture covering more of the page than this is a page image, such as a scanned form, rather than a signature
	static final double MAX_IMAGE_PAGE_FRACTION = 0.25;

	private final List<TextPosition> glyphs;
	private final List<Box> images;
	private final double pageArea;

	private PdfFieldLocator(List<TextPosition> glyphs, List<Box> images, double pageArea) {
		this.glyphs = glyphs;
		this.images = images;
		this.pageArea = pageArea;
	}

	/**
	 * @param pageNumber 1-based
	 */
	static PdfFieldLocator forPage(PDDocument document, int pageNumber) throws IOException {
		PDPage page = document.getPage(pageNumber - 1);
		PDRectangle visible = page.getCropBox();
		return new PdfFieldLocator(glyphsOf(document, pageNumber), imagesOf(page, visible),
				visible.getWidth() * visible.getHeight());
	}

	/**
	 * The bounds of what the given tab drew: its picture if it is a signature, its text otherwise, and the tab's own size
	 * if neither is found where the tab is.
	 */
	Located locate(TabPlacement tab) {
		Optional<Box> drawn = tab.kind() == TabPlacement.Kind.GRAPHIC ? imageAt(tab) : textAt(tab);
		if (drawn.isPresent()) {
			return new Located(drawn.get(), tab.kind() == TabPlacement.Kind.GRAPHIC ? Source.IMAGE : Source.TEXT);
		}
		return new Located(new Box(tab.x(), tab.y(), tab.width(), tab.height()), Source.ESTIMATE);
	}

	/**
	 * The text of a value: the run of glyphs on one line that starts where the tab does. The run ends at a gap wider
	 * than a character, so that text further along the line, another field or a label, is not taken for part of it.
	 */
	private Optional<Box> textAt(TabPlacement tab) {
		Optional<TextPosition> first = glyphs.stream()
				.filter(glyph -> !isBlank(glyph))
				.filter(glyph -> glyph.getXDirAdj() >= tab.x() - LEADING_SLACK
						&& glyph.getXDirAdj() <= tab.x() + START_SLACK)
				.filter(glyph -> top(glyph) <= tab.y() + tab.height() && glyph.getYDirAdj() >= tab.y() - LEADING_SLACK)
				.min(Comparator.comparingDouble(TextPosition::getXDirAdj));
		if (first.isEmpty()) {
			return Optional.empty();
		}
		TextPosition start = first.get();
		List<TextPosition> line = glyphs.stream()
				.filter(glyph -> Math.abs(glyph.getYDirAdj() - start.getYDirAdj()) <= BASELINE_TOLERANCE)
				.filter(glyph -> glyph.getXDirAdj() >= start.getXDirAdj())
				.sorted(Comparator.comparingDouble(TextPosition::getXDirAdj))
				.toList();

		double maxGap = Math.max(start.getFontSizeInPt(), 3);
		double end = start.getXDirAdj() + start.getWidthDirAdj();
		double reached = end;
		double height = start.getHeightDir();
		for (TextPosition glyph : line) {
			if (glyph.getXDirAdj() - reached > maxGap) {
				break;
			}
			reached = Math.max(reached, glyph.getXDirAdj() + glyph.getWidthDirAdj());
			// a trailing space widens nothing that is visible
			if (!isBlank(glyph)) {
				end = reached;
				height = Math.max(height, glyph.getHeightDir());
			}
		}
		return Optional.of(new Box(start.getXDirAdj(), start.getYDirAdj() - height, end - start.getXDirAdj(), height));
	}

	/**
	 * The picture of a signature: of those near the tab, the one starting closest to it.
	 */
	private Optional<Box> imageAt(TabPlacement tab) {
		double left = tab.x() - LEADING_SLACK;
		double right = tab.x() + Math.max(tab.width(), TabPlacement.NOMINAL_WIDTH);
		double top = tab.y() - tab.height();
		double bottom = tab.y() + 2 * tab.height();
		return images.stream()
				.filter(image -> image.width() * image.height() <= MAX_IMAGE_PAGE_FRACTION * pageArea)
				.filter(image -> image.x() < right && image.x() + image.width() > left && image.y() < bottom
						&& image.y() + image.height() > top)
				.min(Comparator.comparingDouble(image -> Math.hypot(image.x() - tab.x(), image.y() - tab.y())));
	}

	private static double top(TextPosition glyph) {
		return glyph.getYDirAdj() - glyph.getHeightDir();
	}

	private static boolean isBlank(TextPosition glyph) {
		return glyph.getUnicode() == null || glyph.getUnicode().isBlank();
	}

	// PDFBox reports each glyph relative to the top left of the visible page, as DocuSign measures
	private static List<TextPosition> glyphsOf(PDDocument document, int pageNumber) throws IOException {
		List<TextPosition> glyphs = new ArrayList<>();
		PDFTextStripper stripper = new PDFTextStripper() {
			@Override
			protected void processTextPosition(TextPosition text) {
				glyphs.add(text);
			}
		};
		stripper.setStartPage(pageNumber);
		stripper.setEndPage(pageNumber);
		stripper.getText(document);
		return glyphs;
	}

	private static List<Box> imagesOf(PDPage page, PDRectangle visible) throws IOException {
		ImageFinder finder = new ImageFinder(page, visible);
		finder.processPage(page);
		return finder.images;
	}

	/**
	 * Records where each picture on a page is drawn. An image is drawn into the unit square, mapped onto the page by the
	 * current transformation, so its bounds are those of the transformed square.
	 */
	private static class ImageFinder extends PDFGraphicsStreamEngine {

		private final PDRectangle visible;
		private final List<Box> images = new ArrayList<>();

		ImageFinder(PDPage page, PDRectangle visible) {
			super(page);
			this.visible = visible;
		}

		@Override
		public void drawImage(PDImage image) {
			Matrix transform = getGraphicsState().getCurrentTransformationMatrix();
			double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
			for (float[] corner : new float[][] { { 0, 0 }, { 1, 0 }, { 0, 1 }, { 1, 1 } }) {
				Point2D.Float point = transform.transformPoint(corner[0], corner[1]);
				minX = Math.min(minX, point.x);
				maxX = Math.max(maxX, point.x);
				minY = Math.min(minY, point.y);
				maxY = Math.max(maxY, point.y);
			}
			// a PDF measures up from the bottom left of the page box, DocuSign down from the top left of the visible area
			images.add(new Box(minX - visible.getLowerLeftX(), visible.getUpperRightY() - maxY, maxX - minX, maxY - minY));
		}

		// Nothing but images is of interest
		@Override
		public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {}

		@Override
		public void clip(int windingRule) {}

		@Override
		public void moveTo(float x, float y) {}

		@Override
		public void lineTo(float x, float y) {}

		@Override
		public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {}

		@Override
		public Point2D getCurrentPoint() {
			return new Point2D.Float();
		}

		@Override
		public void closePath() {}

		@Override
		public void endPath() {}

		@Override
		public void strokePath() {}

		@Override
		public void fillPath(int windingRule) {}

		@Override
		public void fillAndStrokePath(int windingRule) {}

		@Override
		public void shadingFill(COSName shadingName) {}
	}
}
