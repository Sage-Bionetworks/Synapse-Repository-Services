package org.sagebionetworks.repo.manager.grid.internal.replica.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.grid.node.ConstantNode;
import org.sagebionetworks.repo.model.grid.node.VectorNode;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * The expected hashes are shared with the browser's implementation in synapse-react-client, which must produce the
 * same values.
 */
public class RowDataHashTest {

	private static LogicalTimestamp id(long replicaId, long sequenceNumber) {
		return new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(sequenceNumber);
	}

	@Test
	public void testMurmur3HexWithPublishedVectors() {
		assertEquals("00000000", RowDataHash.murmur3Hex(bytes(""), 0));
		assertEquals("514e28b7", RowDataHash.murmur3Hex(bytes(""), 1));
		assertEquals("ba6bd213", RowDataHash.murmur3Hex(bytes("test"), 0));
		assertEquals("c0363e43", RowDataHash.murmur3Hex(bytes("Hello, world!"), 0));
		assertEquals("2e4ff723", RowDataHash.murmur3Hex(bytes("The quick brown fox jumps over the lazy dog"), 0));
	}

	@Test
	public void testCanonicalStringWithEmptyIndexes() {
		TreeMap<Integer, LogicalTimestamp> cellIds = new TreeMap<>(Map.of(0, id(17, 40), 2, id(9, 101)));
		// call under test
		assertEquals("17.40,,9.101", RowDataHash.canonicalString(cellIds));
	}

	@Test
	public void testCanonicalStringWithEmptyFirstIndex() {
		TreeMap<Integer, LogicalTimestamp> cellIds = new TreeMap<>(Map.of(1, id(5, 6)));
		// call under test
		assertEquals(",5.6", RowDataHash.canonicalString(cellIds));
	}

	@Test
	public void testCanonicalStringWithNoCells() {
		// call under test
		assertEquals("", RowDataHash.canonicalString(new TreeMap<>()));
	}

	@Test
	public void testOf() {
		assertEquals("ea2492da45a83ddf", RowDataHash.of(Map.of(0, id(17, 40), 2, id(9, 101))));
		assertEquals("fb949041dfa3afdc", RowDataHash.of(Map.of(0, id(17, 40))));
		assertEquals("db8065785d3d04fd", RowDataHash.of(Map.of(0, id(17, 40), 1, id(9, 101))));
		assertEquals("00c1490a7f8bd4dc", RowDataHash.of(Map.of(1, id(5, 6))));
		assertEquals("00000000514e28b7", RowDataHash.of(Map.of()));
		assertEquals("2482f3f1665fe71d",
				RowDataHash.of(Map.of(0, id(123456789012L, 3000000), 3, id(9007199254740991L, 42))));
	}

	@Test
	public void testOfWithReplacedCell() {
		// Replacing a cell gives it a new constant ID, even when the new ID is lower than another cell's.
		assertNotEquals(RowDataHash.of(Map.of(0, id(1, 50), 1, id(2, 10))),
				RowDataHash.of(Map.of(0, id(1, 50), 1, id(3, 9))));
	}

	@Test
	public void testOfWithNullCellIds() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			RowDataHash.of(null);
		}).getMessage();
		assertEquals("cellIds is required.", message);
	}

	@Test
	public void testFromVectorJson() {
		VectorNode vector = new VectorNode().setId(id(1, 1));
		vector.getValues().put(0, new ConstantNode().setId(id(17, 40)).setValue(new ConValue(ConType.STRING, "a")));
		vector.getValues().put(2, new ConstantNode().setId(id(9, 101)).setValue(new ConValue(ConType.LONG, 3L)));
		// call under test
		assertEquals("ea2492da45a83ddf", RowDataHash.fromVectorJson(vector.getValueAsJson()));
	}

	@Test
	public void testFromVectorJsonWithMoreThanTenIndexes() {
		// Index 10 must come after index 9, not after index 1.
		VectorNode vector = new VectorNode().setId(id(1, 1));
		Map<Integer, LogicalTimestamp> cellIds = new TreeMap<>();
		for (int i = 0; i <= 10; i++) {
			cellIds.put(i, id(7, 100 + i));
			vector.getValues().put(i, new ConstantNode().setId(id(7, 100 + i)).setValue(new ConValue(ConType.STRING, "v")));
		}
		// call under test
		assertEquals(RowDataHash.of(cellIds), RowDataHash.fromVectorJson(vector.getValueAsJson()));
	}

	@Test
	public void testFromVectorJsonWithEmptyVector() {
		// call under test
		assertEquals("00000000514e28b7", RowDataHash.fromVectorJson("{}"));
	}

	@Test
	public void testFromVectorJsonWithNullJson() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			RowDataHash.fromVectorJson(null);
		}).getMessage();
		assertEquals("vectorJson is required.", message);
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.US_ASCII);
	}
}
