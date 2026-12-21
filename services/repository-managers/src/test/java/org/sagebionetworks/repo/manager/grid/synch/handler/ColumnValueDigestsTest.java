package org.sagebionetworks.repo.manager.grid.synch.handler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;

public class ColumnValueDigestsTest {

	private static final Set<String> HEADER = Set.of("b", "c");
	private static final Map<String, ConValue> BLANK_VALUES = Map.of("b", text(""), "c", text(""));

	@Test
	public void testHasSameValuesWithRowsInDifferentOrder() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x")));
		first.addRow("k2", Map.of("b", text("y")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k2", Map.of("b", text("y")));
		second.addRow("k1", Map.of("b", text("x")));

		// call under test
		assertTrue(first.hasSameValues(second, "b"));
	}

	@Test
	public void testHasSameValuesWithChangedValue() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", text("x2")));

		// call under test
		assertFalse(first.hasSameValues(second, "b"));
	}

	/**
	 * Each value is paired with its row, so values swapped between two rows are a
	 * change.
	 */
	@Test
	public void testHasSameValuesWithValuesSwappedBetweenRows() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x")));
		first.addRow("k2", Map.of("b", text("y")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", text("y")));
		second.addRow("k2", Map.of("b", text("x")));

		// call under test
		assertFalse(first.hasSameValues(second, "b"));
	}

	@Test
	public void testHasSameValuesWithOtherColumnChanged() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x"), "c", text("y")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", text("x"), "c", text("y2")));

		// call under test
		assertTrue(first.hasSameValues(second, "b"));
		assertFalse(first.hasSameValues(second, "c"));
	}

	/**
	 * A repeated value must not cancel itself out, as it would if cell hashes were
	 * combined with XOR.
	 */
	@Test
	public void testHasSameValuesWithRepeatedKeylessValue() {
		ColumnValueDigests twice = new ColumnValueDigests(HEADER, BLANK_VALUES);
		twice.addRow(null, Map.of("b", text("x")));
		twice.addRow(null, Map.of("b", text("x")));
		ColumnValueDigests once = new ColumnValueDigests(HEADER, BLANK_VALUES);
		once.addRow(null, Map.of("b", text("x")));
		ColumnValueDigests none = new ColumnValueDigests(HEADER, BLANK_VALUES);

		// call under test
		assertFalse(twice.hasSameValues(once, "b"));
		assertFalse(twice.hasSameValues(none, "b"));
	}

	@Test
	public void testHasSameValuesWithKeylessAndKeyedRow() {
		ColumnValueDigests keyless = new ColumnValueDigests(HEADER, BLANK_VALUES);
		keyless.addRow(null, Map.of("b", text("x")));
		ColumnValueDigests keyed = new ColumnValueDigests(HEADER, BLANK_VALUES);
		keyed.addRow("k1", Map.of("b", text("x")));

		// call under test
		assertFalse(keyless.hasSameValues(keyed, "b"));
	}

	@Test
	public void testHasSameValuesWithCellsWithoutValue() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", text("x")));
		second.addRow("k2", Map.of("b", new ConValue(ConType.UNDEFINED, null)));
		second.addRow("k3", Map.of("b", new ConValue(ConType.NULL, null)));
		second.addRow("k4", Map.of("b", text("")));
		second.addRow("k5", Map.of("b", text("  ")));
		second.addRow("k6", Map.of("c", text("y")));
		second.addRow(null, Map.of("b", text("")));

		// call under test
		assertTrue(first.hasSameValues(second, "b"));
	}

	/**
	 * A cell holding what a blank cell translates to, such as false for a BOOLEAN
	 * column or [""] for a list column, counts as no value.
	 */
	@Test
	public void testHasSameValuesWithBlankTranslation() {
		Map<String, ConValue> blankValues = Map.of("flag", bool(false), "tags", list(""));
		Set<String> header = blankValues.keySet();
		ColumnValueDigests first = new ColumnValueDigests(header, blankValues);
		first.addRow("k1", Map.of("flag", bool(true), "tags", list("a")));
		ColumnValueDigests second = new ColumnValueDigests(header, blankValues);
		second.addRow("k1", Map.of("flag", bool(true), "tags", list("a")));
		second.addRow("k2", Map.of("flag", bool(false), "tags", list("")));

		// call under test
		assertTrue(first.hasSameValues(second, "flag"));
		assertTrue(first.hasSameValues(second, "tags"));
	}

	@Test
	public void testHasSameValuesWithValueChangedToBlankTranslation() {
		Map<String, ConValue> blankValues = Map.of("flag", bool(false));
		ColumnValueDigests first = new ColumnValueDigests(blankValues.keySet(), blankValues);
		first.addRow("k1", Map.of("flag", bool(true)));
		ColumnValueDigests second = new ColumnValueDigests(blankValues.keySet(), blankValues);
		second.addRow("k1", Map.of("flag", bool(false)));

		// call under test
		assertFalse(first.hasSameValues(second, "flag"));
	}

	@Test
	public void testHasSameValuesWithValueCleared() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", text("x")));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", new ConValue(ConType.UNDEFINED, null)));

		// call under test
		assertFalse(first.hasSameValues(second, "b"));
	}

	@Test
	public void testHasSameValuesWithSameTextAndDifferentType() {
		ColumnValueDigests first = new ColumnValueDigests(HEADER, BLANK_VALUES);
		first.addRow("k1", Map.of("b", new ConValue(ConType.LONG, 1L)));
		ColumnValueDigests second = new ColumnValueDigests(HEADER, BLANK_VALUES);
		second.addRow("k1", Map.of("b", text("1")));

		// call under test
		assertFalse(first.hasSameValues(second, "b"));
	}

	@Test
	public void testHasColumnWithColumnNotInHeader() {
		ColumnValueDigests digests = new ColumnValueDigests(HEADER, BLANK_VALUES);
		digests.addRow("k1", Map.of("b", text("x"), "notInHeader", text("y")));

		// call under test
		assertTrue(digests.hasColumn("b"));
		assertTrue(digests.hasColumn("c"));
		assertFalse(digests.hasColumn("notInHeader"));
	}

	private static ConValue text(String value) {
		return new ConValue(ConType.STRING, value);
	}

	private static ConValue bool(boolean value) {
		return new ConValue(ConType.BOOLEAN, value);
	}

	private static ConValue list(String element) {
		return new ConValue(ConType.JSON_ARRAY, new JSONArray().put(element));
	}
}
