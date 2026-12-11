package org.sagebionetworks.grid.db.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.grid.db.LogicalTimestampTestHelper;
import org.sagebionetworks.repo.model.grid.node.RGANode;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.operation.InsertArray;

@ExtendWith(MockitoExtension.class)
public class InsertArrayHandlerTest {

	@Mock
	private GridIndexDao mockDao;

	@Spy
	@InjectMocks
	private InsertArrayHandler handler;

	private String sessionId;
	private Long replicaId;
	private List<LogicalTimestamp> ids;
	private List<InsertArray> batch;

	@BeforeEach
	public void before() {
		sessionId = "sessionOne";
		replicaId = 123L;
		ids = LogicalTimestampTestHelper.createIds(7);
		batch = List.of(
				// one
				new InsertArray(
						new LogicalTimestamp().setReplicaId(99L).setSequenceNumber(1L),
						ids.get(0),
						ids.get(0),
						List.of(ids.get(1), ids.get(2))
				),
				// two
				new InsertArray(
						new LogicalTimestamp().setReplicaId(101L).setSequenceNumber(1L),
						ids.get(3),
						ids.get(4),
						List.of(ids.get(5), ids.get(6))
				)
		);
	}

	@Test
	public void testExpandInsertArrays() {

		// call under test
		List<RGANode> results = handler.expandInsertArrays(batch);
		List<RGANode> expected = List.of(
				//
				new RGANode().setNodeId(new LogicalTimestamp().setReplicaId(99L).setSequenceNumber(1L))
						.setContainerId(ids.get(0)).setDataId(ids.get(1)).setReferenceNodeId(ids.get(0)),
				//
				new RGANode().setNodeId(new LogicalTimestamp().setReplicaId(99L).setSequenceNumber(2L))
						.setContainerId(ids.get(0)).setDataId(ids.get(2))
						.setReferenceNodeId(new LogicalTimestamp().setReplicaId(99L).setSequenceNumber(1L)),
				//
				new RGANode().setNodeId(new LogicalTimestamp().setReplicaId(101L).setSequenceNumber(1L))
						.setContainerId(ids.get(3)).setDataId(ids.get(5)).setReferenceNodeId(ids.get(4)),
				//
				new RGANode().setNodeId(new LogicalTimestamp().setReplicaId(101L).setSequenceNumber(2L))
						.setContainerId(ids.get(3)).setDataId(ids.get(6))
						.setReferenceNodeId(new LogicalTimestamp().setReplicaId(101L).setSequenceNumber(1L))

		);
		assertEquals(expected, results);

	}

	private static LogicalTimestamp ts(long replicaId, long sequenceNumber) {
		return new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(sequenceNumber);
	}

	private static RGANode node(long nodeSeq, LogicalTimestamp reference, long dataSeq) {
		return new RGANode().setNodeId(ts(5L, nodeSeq)).setContainerId(ts(1L, 1L)).setReferenceNodeId(reference)
				.setDataId(ts(5L, dataSeq));
	}

	@Test
	public void testHandleBatch() {
		RGANode one = node(10L, ts(1L, 2L), 11L);
		RGANode two = node(20L, ts(1L, 3L), 21L);
		List<RGANode> expanded = List.of(one, two);

		doReturn(expanded).when(handler).expandInsertArrays(batch);
		when(mockDao.findRgaInsertLocation(sessionId, replicaId, one)).thenReturn(Optional.empty());
		when(mockDao.findRgaInsertLocation(sessionId, replicaId, two)).thenReturn(Optional.of(ids.get(2)));

		// call under test
		Set<LogicalTimestamp> changes = handler.handleBatch(sessionId, replicaId, batch);
		assertEquals(Set.of(two.getId()), changes);

		verify(mockDao).insertIntoRepeatedGrowableArray(sessionId, replicaId, List.of(two));
		assertEquals(ids.get(2), two.getReferenceNodeId());
		verifyNoMoreInteractions(mockDao);
	}

	@Test
	public void testHandleBatchWithSiblingsAfterReference() {
		LogicalTimestamp reference = ts(1L, 2L);
		RGANode one = node(10L, reference, 11L);
		RGANode two = node(20L, reference, 21L);
		RGANode three = node(30L, reference, 31L);
		doReturn(List.of(one, two, three)).when(handler).expandInsertArrays(batch);
		when(mockDao.findRgaInsertLocation(sessionId, replicaId, one)).thenReturn(Optional.of(reference));

		// call under test
		Set<LogicalTimestamp> changes = handler.handleBatch(sessionId, replicaId, batch);

		assertEquals(Set.of(one.getId(), two.getId(), three.getId()), changes);
		// each later sibling goes directly after the reference, so the run is written in reverse as one chain
		verify(mockDao).insertIntoRepeatedGrowableArray(sessionId, replicaId, List.of(three, two, one));
		assertEquals(reference, three.getReferenceNodeId());
		assertEquals(three.getNodeId(), two.getReferenceNodeId());
		assertEquals(two.getNodeId(), one.getReferenceNodeId());
		verifyNoMoreInteractions(mockDao);
	}

	@Test
	public void testHandleBatchWithSiblingsNotAfterReference() {
		LogicalTimestamp reference = ts(1L, 2L);
		RGANode one = node(10L, reference, 11L);
		RGANode two = node(20L, reference, 21L);
		doReturn(List.of(one, two)).when(handler).expandInsertArrays(batch);
		// a newer node already follows the reference, so the first sibling goes after it
		when(mockDao.findRgaInsertLocation(sessionId, replicaId, one)).thenReturn(Optional.of(ts(9L, 99L)));
		when(mockDao.findRgaInsertLocation(sessionId, replicaId, two)).thenReturn(Optional.of(ts(9L, 98L)));

		// call under test
		Set<LogicalTimestamp> changes = handler.handleBatch(sessionId, replicaId, batch);

		assertEquals(Set.of(one.getId(), two.getId()), changes);
		verify(mockDao).insertIntoRepeatedGrowableArray(sessionId, replicaId, List.of(one));
		verify(mockDao).insertIntoRepeatedGrowableArray(sessionId, replicaId, List.of(two));
		assertEquals(ts(9L, 99L), one.getReferenceNodeId());
		assertEquals(ts(9L, 98L), two.getReferenceNodeId());
	}

	@Test
	public void testSplitIntoSiblingRuns() {
		LogicalTimestamp reference = ts(1L, 2L);
		RGANode one = node(10L, reference, 11L);
		RGANode two = node(20L, reference, 21L);
		// data not greater than the node before
		RGANode three = node(30L, reference, 21L);
		// another reference
		RGANode four = node(40L, ts(1L, 3L), 41L);
		RGANode five = node(50L, ts(1L, 3L), 51L).setContainerId(ts(1L, 7L));

		// call under test
		List<List<RGANode>> runs = InsertArrayHandler.splitIntoSiblingRuns(List.of(one, two, three, four, five));

		assertEquals(List.of(List.of(one, two), List.of(three), List.of(four), List.of(five)), runs);
	}
}
