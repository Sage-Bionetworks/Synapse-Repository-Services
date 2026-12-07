package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

public class ReplicaChangeSetTest {

	private GridConnectionInfo connection;
	private Map<IndexType, Set<LogicalTimestamp>> map;

	@BeforeEach
	public void before() {
		connection = new GridConnectionInfo().setConnectionId("con123").setReplicaId(2L).setSessionId("session444");
		map = new LinkedHashMap<>();
		List<LogicalTimestamp> arrs = List.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(110L),
				new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(8L),
				new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(112L));
		map.put(IndexType.arr, new LinkedHashSet<>(arrs));
		List<LogicalTimestamp> cons = List.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(113L),
				new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(10L));
		map.put(IndexType.con, new LinkedHashSet<>(cons));
		map.put(IndexType.obj, Collections.emptySet());
	}

	@Test
	public void testToAndFromJson() {

		// call under test
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);
		// call under test
		String json = rcs.toJson();
		assertEquals("{\"sessionId\":\"session444\",\"replicaId\":2,\"changeSource\":\"PATCH\","
				+ "\"changes\":{\"arr\":[[3,110],[2,8],[3,112]],\"con\":[[3,113],[2,10]],\"obj\":[]}}", json);

		// call under test
		ReplicaChangeSet clone = new ReplicaChangeSet(json);
		assertEquals(rcs, clone);
	}

	@Test
	public void testToAndFromJsonWithNull() {

		// call under test
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, null);
		// call under test
		String json = rcs.toJson();
		assertEquals("{\"sessionId\":\"session444\",\"replicaId\":2,\"changeSource\":\"PATCH\"}", json);

		// call under test
		ReplicaChangeSet clone = new ReplicaChangeSet(json);
		assertEquals(rcs, clone);
	}

	@Test
	public void testSnapshot() {

		// call under test
		ReplicaChangeSet rcs = ReplicaChangeSet.fromSnapshot(connection);
		// call under test
		String json = rcs.toJson();
		assertEquals("{\"sessionId\":\"session444\",\"replicaId\":2,\"changeSource\":\"SNAPSHOT\",\"changes\":{}}", json);

		// call under test
		ReplicaChangeSet clone = new ReplicaChangeSet(json);
		assertEquals(rcs, clone);
	}

	@Test
	public void testSchemaChanged() {
		// call under test
		ReplicaChangeSet rcs = ReplicaChangeSet.fromSchemaChange("session444");
		// call under test
		String json = rcs.toJson();
		assertEquals("{\"sessionId\":\"session444\",\"changeSource\":\"SCHEMA_CHANGED\"}", json);

		// call under test
		ReplicaChangeSet clone = new ReplicaChangeSet(json);
		assertEquals(rcs, clone);
	}


	@Test
	public void testSplitWithAtMostMaxIds() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);
		// call under test
		assertEquals(List.of(rcs), rcs.split(5));
	}

	@Test
	public void testSplitWithMoreThanMaxIds() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);

		// call under test
		List<ReplicaChangeSet> parts = rcs.split(2);

		Map<IndexType, Set<LogicalTimestamp>> second = new LinkedHashMap<>();
		second.put(IndexType.arr, Set.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(112L)));
		second.put(IndexType.con, Set.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(113L)));
		// a part can span index types, and the empty obj set is not carried
		List<ReplicaChangeSet> expected = List.of(
				ReplicaChangeSet.fromPatch(connection, Map.of(IndexType.arr, Set.of(
						new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(110L),
						new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(8L)))),
				ReplicaChangeSet.fromPatch(connection, second),
				ReplicaChangeSet.fromPatch(connection, Map.of(IndexType.con, Set.of(
						new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(10L)))));
		assertEquals(expected, parts);
		// IDs keep their order across parts
		List<LogicalTimestamp> expectedOrder = new ArrayList<>();
		map.values().forEach(expectedOrder::addAll);
		List<LogicalTimestamp> actualOrder = new ArrayList<>();
		parts.forEach(part -> part.getChanges().values().forEach(actualOrder::addAll));
		assertEquals(expectedOrder, actualOrder);
	}

	@Test
	public void testSplitWithOneIdPerPart() {
		map.remove(IndexType.obj);

		// call under test
		List<ReplicaChangeSet> parts = ReplicaChangeSet.fromPatch(connection, map).split(1);

		List<ReplicaChangeSet> expected = new ArrayList<>();
		map.forEach((type, ids) -> ids.forEach(id -> expected.add(ReplicaChangeSet.fromPatch(connection, Map.of(type, Set.of(id))))));
		assertEquals(expected, parts);
	}

	@Test
	public void testSplitWithNullChanges() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromSchemaChange("session444");
		// call under test
		assertEquals(List.of(rcs), rcs.split(1));
	}

	@Test
	public void testSplitWithZeroMaxIds() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			rcs.split(0);
		});
	}

	@Test
	public void testMaxIdJsonBytesWithLongestId() {
		LogicalTimestamp longest = new LogicalTimestamp().setReplicaId(Long.MIN_VALUE).setSequenceNumber(Long.MIN_VALUE);
		LogicalTimestamp other = new LogicalTimestamp().setReplicaId(Long.MIN_VALUE).setSequenceNumber(Long.MIN_VALUE + 1);
		Set<LogicalTimestamp> one = new LinkedHashSet<>(List.of(longest));
		Set<LogicalTimestamp> two = new LinkedHashSet<>(List.of(longest, other));

		int oneBytes = jsonBytes(ReplicaChangeSet.fromPatch(connection, Map.of(IndexType.vec, one)));
		int twoBytes = jsonBytes(ReplicaChangeSet.fromPatch(connection, Map.of(IndexType.vec, two)));

		assertEquals(ReplicaChangeSet.MAX_ID_JSON_BYTES, twoBytes - oneBytes);
	}

	private static int jsonBytes(ReplicaChangeSet changeSet) {
		return changeSet.toJson().getBytes(StandardCharsets.UTF_8).length;
	}

}
