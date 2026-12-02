package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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


	private static int jsonBytes(ReplicaChangeSet changeSet) {
		return changeSet.toJson().getBytes(StandardCharsets.UTF_8).length;
	}

	@Test
	public void testSplitToMaxJsonBytesWithFittingChangeSet() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);
		// call under test
		assertEquals(List.of(rcs), rcs.splitToMaxJsonBytes(jsonBytes(rcs)));
	}

	@Test
	public void testSplitToMaxJsonBytesWithOneByteOver() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, map);
		int max = jsonBytes(rcs) - 1;

		// call under test
		List<ReplicaChangeSet> parts = rcs.splitToMaxJsonBytes(max);

		// without the empty obj set, every ID fits in one part
		Map<IndexType, Set<LogicalTimestamp>> withoutEmpty = new LinkedHashMap<>(map);
		withoutEmpty.remove(IndexType.obj);
		assertEquals(List.of(ReplicaChangeSet.fromPatch(connection, withoutEmpty)), parts);
	}

	@Test
	public void testSplitToMaxJsonBytesWithExactFitWithinType() {
		map.remove(IndexType.obj);
		Map<IndexType, Set<LogicalTimestamp>> first = new LinkedHashMap<>();
		first.put(IndexType.arr, map.get(IndexType.arr));
		first.put(IndexType.con, Set.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(113L)));
		Map<IndexType, Set<LogicalTimestamp>> second = Map.of(IndexType.con,
				Set.of(new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(10L)));
		int max = jsonBytes(ReplicaChangeSet.fromPatch(connection, first));

		// call under test
		List<ReplicaChangeSet> parts = ReplicaChangeSet.fromPatch(connection, map).splitToMaxJsonBytes(max);

		// the first part fills the limit exactly
		assertEquals(List.of(ReplicaChangeSet.fromPatch(connection, first), ReplicaChangeSet.fromPatch(connection, second)), parts);
	}

	@Test
	public void testSplitToMaxJsonBytesWithExactFitAtTypeBoundary() {
		map.remove(IndexType.obj);
		Map<IndexType, Set<LogicalTimestamp>> first = Map.of(IndexType.arr, map.get(IndexType.arr));
		Map<IndexType, Set<LogicalTimestamp>> second = Map.of(IndexType.con, map.get(IndexType.con));
		int max = jsonBytes(ReplicaChangeSet.fromPatch(connection, first));

		// call under test
		List<ReplicaChangeSet> parts = ReplicaChangeSet.fromPatch(connection, map).splitToMaxJsonBytes(max);

		assertEquals(List.of(ReplicaChangeSet.fromPatch(connection, first), ReplicaChangeSet.fromPatch(connection, second)), parts);
	}

	@Test
	public void testSplitToMaxJsonBytesWithLimitBelowOneId() {
		map.remove(IndexType.obj);

		// call under test
		List<ReplicaChangeSet> parts = ReplicaChangeSet.fromPatch(connection, map).splitToMaxJsonBytes(1);

		// each ID gets a part of its own, in order
		List<ReplicaChangeSet> expected = new ArrayList<>();
		map.forEach((type, ids) -> ids.forEach(id -> expected.add(ReplicaChangeSet.fromPatch(connection, Map.of(type, Set.of(id))))));
		assertEquals(expected, parts);
	}

	@Test
	public void testSplitToMaxJsonBytesWithManyIds() {
		Map<IndexType, Set<LogicalTimestamp>> large = new LinkedHashMap<>();
		Set<LogicalTimestamp> expectedVecs = new LinkedHashSet<>();
		Set<LogicalTimestamp> expectedCons = new LinkedHashSet<>();
		for (long i = 0; i < 1000; i++) {
			expectedVecs.add(new LogicalTimestamp().setReplicaId(65536L).setSequenceNumber(100_000L + i));
			expectedCons.add(new LogicalTimestamp().setReplicaId(65537L).setSequenceNumber(200_000L + i));
		}
		large.put(IndexType.vec, expectedVecs);
		large.put(IndexType.con, expectedCons);
		ReplicaChangeSet rcs = ReplicaChangeSet.fromPatch(connection, large);
		int max = 1024;

		// call under test
		List<ReplicaChangeSet> parts = rcs.splitToMaxJsonBytes(max);

		assertTrue(parts.size() > 1);
		Set<LogicalTimestamp> actualVecs = new LinkedHashSet<>();
		Set<LogicalTimestamp> actualCons = new LinkedHashSet<>();
		for (ReplicaChangeSet part : parts) {
			assertTrue(jsonBytes(part) <= max, "part has " + jsonBytes(part) + " bytes");
			assertEquals(part, new ReplicaChangeSet(part.toJson()));
			assertEquals("session444", part.getSessionId());
			assertEquals(2L, part.getReplicaId());
			assertEquals(ReplicaChangeSet.ChangeSource.PATCH, part.getChangeSource());
			actualVecs.addAll(part.getChanges().getOrDefault(IndexType.vec, Set.of()));
			actualCons.addAll(part.getChanges().getOrDefault(IndexType.con, Set.of()));
		}
		// IDs keep their order across parts
		assertEquals(List.copyOf(expectedVecs), List.copyOf(actualVecs));
		assertEquals(List.copyOf(expectedCons), List.copyOf(actualCons));
	}

	@Test
	public void testSplitToMaxJsonBytesWithNullChanges() {
		ReplicaChangeSet rcs = ReplicaChangeSet.fromSchemaChange("session444");
		// call under test
		assertEquals(List.of(rcs), rcs.splitToMaxJsonBytes(1));
	}

}
