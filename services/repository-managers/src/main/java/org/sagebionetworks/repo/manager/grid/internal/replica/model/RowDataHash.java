package org.sagebionetworks.repo.manager.grid.internal.replica.model;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.SortedMap;
import java.util.StringJoiner;
import java.util.TreeMap;

import org.json.JSONObject;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.util.ValidateArgument;

import com.google.common.hash.Hashing;

/**
 * Identifies the version of a row's data that a validation result was computed from (PLFM-10230). A row's
 * validation result is current when the hash stored with it equals the hash of the row's current data vector.
 * <p>
 * The browser computes the same hash, so the format must not change without changing it there too:
 * <ol>
 * <li>One entry for each index of the data vector, in index order. An entry is
 * {@code <replicaId>.<sequenceNumber>} of the cell's constant ID in base 10, or empty when the index has no
 * cell.</li>
 * <li>The entries are joined with {@code ,}, and trailing empty entries are dropped.</li>
 * <li>The hash is MurmurHash3 x86_32 of that string's ASCII bytes with seed 0, followed by the same with seed 1,
 * each as 8 lowercase hex digits of the unsigned value.</li>
 * </ol>
 */
public class RowDataHash {

	/**
	 * The key of the hash in a row's validation result constant, next to the
	 * {@link org.sagebionetworks.repo.model.schema.ValidationResults} fields.
	 */
	public static final String DATA_HASH_KEY = "dataHash";

	/**
	 * @param cellIds the ID of the constant at each index of a row's data vector. An index without a cell is
	 *                absent.
	 * @return the row's data hash
	 */
	public static String of(Map<Integer, LogicalTimestamp> cellIds) {
		ValidateArgument.required(cellIds, "cellIds");
		return hashString(canonicalString(new TreeMap<>(cellIds)));
	}

	/**
	 * @param vectorJson the value of a data vector as stored in {@code GRID_REPLICA_VEC.VEC_VAL}
	 * @return the row's data hash
	 */
	public static String fromVectorJson(String vectorJson) {
		ValidateArgument.required(vectorJson, "vectorJson");
		JSONObject vector = new JSONObject(vectorJson);
		SortedMap<Integer, LogicalTimestamp> cellIds = new TreeMap<>();
		for (String key : vector.keySet()) {
			// Keys are "c<index>", and each cell is {"i": <constant ID>, "v": <value>}.
			cellIds.put(Integer.valueOf(key.substring(1)),
					LogicalTimestampCompactSerializable.deserialize(vector.getJSONObject(key).getJSONArray("i")));
		}
		return hashString(canonicalString(cellIds));
	}

	static String canonicalString(SortedMap<Integer, LogicalTimestamp> cellIds) {
		StringJoiner joiner = new StringJoiner(",");
		if (!cellIds.isEmpty()) {
			int lastIndex = cellIds.lastKey();
			for (int i = 0; i <= lastIndex; i++) {
				LogicalTimestamp id = cellIds.get(i);
				joiner.add(id == null ? "" : id.getReplicaId() + "." + id.getSequenceNumber());
			}
		}
		return joiner.toString();
	}

	static String hashString(String canonical) {
		byte[] bytes = canonical.getBytes(StandardCharsets.US_ASCII);
		return murmur3Hex(bytes, 0) + murmur3Hex(bytes, 1);
	}

	static String murmur3Hex(byte[] bytes, int seed) {
		return String.format("%08x", Hashing.murmur3_32_fixed(seed).hashBytes(bytes).asInt());
	}

}
