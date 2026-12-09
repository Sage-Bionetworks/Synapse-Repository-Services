package org.sagebionetworks.repo.manager.grid.synch.handler;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;

import com.google.common.hash.HashFunction;
import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;

/**
 * The values of each column in one revision of a RecordSet CSV, reduced to a
 * digest per column so that two revisions can be compared column by column. A
 * column's digest covers each of its cells that has a value, paired with the
 * row's {@code upsertKey}, and does not depend on the order of the rows. Rows
 * without a complete {@code upsertKey} have no identity, so their values are
 * compared by how many times each occurs.
 */
final class ColumnValueDigests {

	private static final HashFunction CELL_HASH = Hashing.murmur3_128();

	private final Set<String> header;
	private final Map<String, ConValue> blankValueByColumn;
	private final Map<String, Digest> digestByColumn = new HashMap<>();

	/**
	 * @param header             the names of the columns in the revision's CSV
	 *                           header
	 * @param blankValueByColumn the columns to digest, each mapped to the value a
	 *                           blank cell in it translates to, which counts as no
	 *                           value
	 */
	ColumnValueDigests(Set<String> header, Map<String, ConValue> blankValueByColumn) {
		this.header = Set.copyOf(header);
		this.blankValueByColumn = Map.copyOf(blankValueByColumn);
	}

	/**
	 * @param rowKey the row's {@code upsertKey}, or null for a row without a
	 *               complete {@code upsertKey}
	 * @param cells  the row's values by column name
	 */
	void addRow(String rowKey, Map<String, ConValue> cells) {
		blankValueByColumn.forEach((columnName, blankValue) -> {
			ConValue value = cells.get(columnName);
			// A cell without a value adds nothing, so a row added with no value in a
			// column, or written back as an empty cell, leaves that column unchanged.
			if (hasValue(value, blankValue)) {
				digestByColumn.computeIfAbsent(columnName, name -> new Digest()).add(cellHash(rowKey, value));
			}
		});
	}

	/**
	 * @return true if the column is in this revision's CSV header
	 */
	boolean hasColumn(String columnName) {
		return header.contains(columnName);
	}

	/**
	 * @param columnName one of the columns this was constructed to digest
	 * @return true if the column holds the same values for the same rows in both
	 *         revisions
	 */
	boolean hasSameValues(ColumnValueDigests other, String columnName) {
		return digestOf(columnName).equals(other.digestOf(columnName));
	}

	private Digest digestOf(String columnName) {
		return digestByColumn.getOrDefault(columnName, new Digest());
	}

	private static boolean hasValue(ConValue value, ConValue blankValue) {
		// Some types translate a blank cell to a value (false for BOOLEAN, [""] for a
		// list) that a push writes back, so a revision pushed without edits holds that
		// value where the revision before it held a blank cell. Counting it as no value
		// keeps the two the same. An explicit false is then no value too, which the
		// grid cannot tell apart from a blank cell anyway.
		if (RecordSetSourceHandler.isNullValue(value) || value.equals(blankValue)) {
			return false;
		}
		return !(ConType.STRING.equals(value.getType()) && ((String) value.getValue()).isBlank());
	}

	private static byte[] cellHash(String rowKey, ConValue value) {
		Hasher hasher = CELL_HASH.newHasher();
		// The flag and the length keep a keyless cell, and the boundary between the key
		// and the value, from producing the same input as some other cell.
		hasher.putBoolean(rowKey != null);
		if (rowKey != null) {
			hasher.putInt(rowKey.length()).putString(rowKey, StandardCharsets.UTF_8);
		}
		hasher.putString(value.toCompact().toString(), StandardCharsets.UTF_8);
		return hasher.hash().asBytes();
	}

	/**
	 * The sum of a column's cell hashes. A sum does not depend on the order the
	 * cells are added in and, unlike XOR, a repeated cell does not cancel out.
	 */
	private static final class Digest {

		private long high;
		private long low;

		void add(byte[] cellHash) {
			ByteBuffer buffer = ByteBuffer.wrap(cellHash);
			high += buffer.getLong();
			low += buffer.getLong();
		}

		@Override
		public int hashCode() {
			return Objects.hash(high, low);
		}

		@Override
		public boolean equals(Object obj) {
			return obj instanceof Digest other && high == other.high && low == other.low;
		}
	}
}
