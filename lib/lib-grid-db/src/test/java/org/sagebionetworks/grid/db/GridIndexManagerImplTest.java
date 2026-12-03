package org.sagebionetworks.grid.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;
import org.sagebionetworks.repo.model.grid.ClockTable;
import org.sagebionetworks.repo.model.grid.encoding.IndexedNodeCodecMapper;
import org.sagebionetworks.repo.model.grid.encoding.SeekingNodeReader;
import org.sagebionetworks.repo.model.grid.encoding.SnapshotFileIndex;
import org.sagebionetworks.repo.model.grid.encoding.SnapshotFileIndex.NodePointer;
import org.sagebionetworks.repo.model.grid.encoding.SnapshotFileIndexBuilder;
import org.sagebionetworks.repo.model.grid.node.ArrayNode;
import org.sagebionetworks.repo.model.grid.node.ConstantNode;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.node.Node;
import org.sagebionetworks.repo.model.grid.node.ObjectNode;
import org.sagebionetworks.repo.model.grid.node.RGANode;
import org.sagebionetworks.repo.model.grid.node.ValueNode;
import org.sagebionetworks.repo.model.grid.node.VectorNode;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.repo.model.grid.patch.operation.NewConstant;
import org.sagebionetworks.repo.model.grid.patch.operation.NewVector;
import org.sagebionetworks.util.FileProviderImpl;

@ExtendWith(MockitoExtension.class)
public class GridIndexManagerImplTest {
	@Mock
	private GridIndexDao mockDao;

	@Mock
	private OperationDispatcher mockOperationDispatcher;

	@Mock
	private SnapshotFileIndexBuilder mockIndexBuilder;

	@Mock
	private SeekingNodeReaderProvider mockReaderProvider;

	@Mock
	private SnapshotFileIndex mockIndex;

	@Mock
	private SeekingNodeReader mockReader;

	private GridIndexManagerImpl manager;

	private String sessionId;
	private Long replicaId;
	private Patch patch;
	private NewConstant newConstant;
	private NewVector newVector;
	private LogicalTimestamp rootValueId;

	@BeforeEach
	public void before() {
		// Explicitly create the manager with default batch size and wrap it in a spy
		manager = spy(new GridIndexManagerImpl(mockDao, mockOperationDispatcher, mockIndexBuilder, mockReaderProvider,
				new FileProviderImpl()));

		sessionId = "sessionOne";
		replicaId = 123L;
		newConstant = new NewConstant(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L),
				new ConValue(ConType.BOOLEAN, true));
		newVector = new NewVector(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L));
		patch = new Patch().setPatchId(new LogicalTimestamp().setReplicaId(5L).setSequenceNumber(6L))
				.setOperations(List.of(newConstant, newVector));
		rootValueId = new LogicalTimestamp().setReplicaId(0L).setSequenceNumber(0L);
	}

	@Test
	public void testApplyPatch() {
		doReturn(false).when(manager).isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId());
		when(mockDao.createReplicaIfNotExists(sessionId, replicaId)).thenReturn(true);
		Map<IndexType, Set<LogicalTimestamp>> expected = Map.of(IndexType.con,
				Set.of(new LogicalTimestamp().setReplicaId(7L).setSequenceNumber(8L)));
		when(mockOperationDispatcher.processAll(sessionId, replicaId, patch.getOperations())).thenReturn(expected);

		// call under test
		Map<IndexType, Set<LogicalTimestamp>> changes = manager.applyPatch(sessionId, replicaId, patch);
		assertEquals(expected, changes);
		verify(mockDao).createReplicaIfNotExists(sessionId, replicaId);
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.val, List.of(rootValueId));
		verify(mockDao).saveValues(sessionId, replicaId, List.of(new ValueNode().setId(rootValueId)));
		verify(mockOperationDispatcher).processAll(sessionId, replicaId, patch.getOperations());
		verify(mockDao).setClock(sessionId, replicaId, new LogicalTimestamp().setReplicaId(5L).setSequenceNumber(8L));
		// no vector changed, so no row is pending validation
		verify(mockDao).addPendingValidation(sessionId, replicaId, Collections.emptySet(), patch.getPatchId());
	}

	@Test
	public void testApplyPatchWithChangedVectors() {
		doReturn(false).when(manager).isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId());
		when(mockDao.createReplicaIfNotExists(sessionId, replicaId)).thenReturn(false);
		Set<LogicalTimestamp> changedVectors = Set.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L),
				new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(9L));
		Map<IndexType, Set<LogicalTimestamp>> expected = Map.of(IndexType.con,
				Set.of(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L)), IndexType.vec, changedVectors);
		when(mockOperationDispatcher.processAll(sessionId, replicaId, patch.getOperations())).thenReturn(expected);

		// call under test
		Map<IndexType, Set<LogicalTimestamp>> changes = manager.applyPatch(sessionId, replicaId, patch);

		assertEquals(expected, changes);
		verify(mockDao).addPendingValidation(sessionId, replicaId, changedVectors, patch.getPatchId());
	}

	@Test
	public void testApplyPatchWithNotFirst() {
		doReturn(false).when(manager).isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId());
		when(mockDao.createReplicaIfNotExists(sessionId, replicaId)).thenReturn(false);
		// call under test
		manager.applyPatch(sessionId, replicaId, patch);
		verify(mockDao).createReplicaIfNotExists(sessionId, replicaId);
		verify(mockDao, never()).saveIndex(sessionId, replicaId, IndexType.val, List.of(rootValueId));
		verify(mockDao, never()).saveValues(sessionId, replicaId, List.of(new ValueNode().setId(rootValueId)));
		verify(mockOperationDispatcher).processAll(sessionId, replicaId, patch.getOperations());
		verify(mockDao).setClock(sessionId, replicaId, new LogicalTimestamp().setReplicaId(5L).setSequenceNumber(8L));
	}

	@Test
	public void testApplyPatchWithPatchFromThisReplica() {
		this.patch.getPatchId().setReplicaId(replicaId);
		doReturn(false).when(manager).isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId());
		when(mockDao.createReplicaIfNotExists(sessionId, replicaId)).thenReturn(true);
		// call under test
		manager.applyPatch(sessionId, replicaId, patch);
		verify(mockDao).createReplicaIfNotExists(sessionId, replicaId);
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.val, List.of(rootValueId));
		verify(mockDao).saveValues(sessionId, replicaId, List.of(new ValueNode().setId(rootValueId)));
		verify(mockOperationDispatcher).processAll(sessionId, replicaId, patch.getOperations());
		// only need one call to set clock for this case.
		verify(mockDao, times(1)).setClock(any(), any(), any());
		verify(mockDao).setClock(sessionId, replicaId,
				new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(8L));
	}

	@Test
	public void testApplyPatchWithAlreadyApplied() {
		doReturn(true).when(manager).isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId());
		when(mockDao.createReplicaIfNotExists(sessionId, replicaId)).thenReturn(false);
		// call under test
		Map<IndexType, Set<LogicalTimestamp>> changes = manager.applyPatch(sessionId, replicaId, patch);
		assertEquals(Collections.emptyMap(), changes);
		verifyNoMoreInteractions(mockOperationDispatcher);
		verify(mockDao).createReplicaIfNotExists(sessionId, replicaId);
		verify(mockDao, never()).setClock(any(), any(), any());
		verify(mockDao, never()).addPendingValidation(any(), any(), any(), any());
	}

	@Test
	public void testApplyPatchWithNullSessionId() {
		sessionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applyPatch(sessionId, replicaId, patch);
		}).getMessage();
		assertEquals("sessionId is required.", message);
		verifyNoMoreInteractions(mockOperationDispatcher, mockDao);
	}

	@Test
	public void testApplyPatchWithNullReplicaId() {
		replicaId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applyPatch(sessionId, replicaId, patch);
		}).getMessage();
		assertEquals("replicaId is required.", message);
		verifyNoMoreInteractions(mockOperationDispatcher, mockDao);
	}

	@Test
	public void testApplyPatchWithNullPatch() {
		patch = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applyPatch(sessionId, replicaId, patch);
		}).getMessage();
		assertEquals("patch is required.", message);
		verifyNoMoreInteractions(mockOperationDispatcher, mockDao);
	}

	@Test
	public void testApplyPatchWithNullPatchOperations() {
		patch.setOperations(null);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applyPatch(sessionId, replicaId, patch);
		}).getMessage();
		assertEquals("patch.operations is required.", message);
		verifyNoMoreInteractions(mockOperationDispatcher, mockDao);
	}

	@Test
	public void testIsPatchAlreadyApplied() {
		when(mockDao.getClockSequenceNumber(sessionId, replicaId, patch.getPatchId().getReplicaId()))
				.thenReturn(Optional.empty());

		// call under test
		assertFalse(manager.isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId()));
	}

	@Test
	public void testIsPatchAlreadyAppliedWithSameRepica() {
		Long patchSequence = patch.getPatchId().getSequenceNumber();
		when(mockDao.getClockSequenceNumber(sessionId, replicaId, patch.getPatchId().getReplicaId()))
				.thenReturn(Optional.of(patchSequence));

		// call under test
		assertFalse(manager.isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId()));
	}

	@Test
	public void testIsPatchAlreadyAppliedWithOlderReplica() {
		Long patchSequence = patch.getPatchId().getSequenceNumber();
		when(mockDao.getClockSequenceNumber(sessionId, replicaId, patch.getPatchId().getReplicaId()))
				.thenReturn(Optional.of(patchSequence - 1L));

		// call under test
		assertFalse(manager.isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId()));
	}

	@Test
	public void testIsPatchAlreadyAppliedWithNewerReplica() {
		Long patchSequence = patch.getPatchId().getSequenceNumber();
		when(mockDao.getClockSequenceNumber(sessionId, replicaId, patch.getPatchId().getReplicaId()))
				.thenReturn(Optional.of(patchSequence + 1L));

		// call under test
		assertTrue(manager.isPatchAlreadyApplied(sessionId, replicaId, patch.getPatchId()));
	}

	@Test
	public void testStartMessageChain() {
		int nextId = 101;
		String methodName = "some-method";
		when(mockDao.createNextMessageId(sessionId, replicaId, GridIndexManagerImpl.MAX_MESSAGE_ID)).thenReturn(nextId);
		MessageChain chain = new MessageChain().setId(nextId).setSessionId(sessionId).setReplicaId(replicaId)
				.setMethod(methodName);
		when(mockDao.createMessageChain(chain, GridIndexManagerImpl.MAX_MESSAGE_DURATION)).thenReturn(chain);
		// call under test
		assertEquals(chain, manager.startMessageChain(sessionId, replicaId, methodName));
	}
	
	@Test
	public void testRefreshMessageChain() {
		int chainId = 111;
		when(mockDao.refreshMessageChain(sessionId, replicaId, chainId, GridIndexManagerImpl.MAX_MESSAGE_DURATION))
				.thenReturn(true);
		// call under test
		assertTrue(manager.refreshMessageChain(sessionId, replicaId, chainId));
	}

	@Test
	public void testApplySnapshotWithNullSessionId() {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");
		sessionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applySnapshot(sessionId, replicaId, snapshotFile);
		}).getMessage();
		assertEquals("sessionId is required.", message);
		verifyNoMoreInteractions(mockDao);
	}

	@Test
	public void testApplySnapshotWithNullReplicaId() {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");
		replicaId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applySnapshot(sessionId, replicaId, snapshotFile);
		}).getMessage();
		assertEquals("replicaId is required.", message);
		verifyNoMoreInteractions(mockDao);
	}

	@Test
	public void testApplySnapshotWithNullFile() {
		Path snapshotFile = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.applySnapshot(sessionId, replicaId, null);
		}).getMessage();
		assertEquals("snapshotFile is required.", message);
		verifyNoMoreInteractions(mockDao);
	}

	@Test
	public void testApplySnapshotWithAllNodeTypes() throws Exception {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");
		LogicalTimestamp rootId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(1L);
		LogicalTimestamp constId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(2L);
		LogicalTimestamp objectId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(3L);
		LogicalTimestamp arrayId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(4L);
		LogicalTimestamp arrayElementId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(5L);
		LogicalTimestamp vectorId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(6L);
		LogicalTimestamp vectorConstId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(7L);
		ClockTable clockTable = new ClockTable(List.of(rootId));

		// Create nodes
		ConstantNode constantNode = new ConstantNode().setId(constId).setValue(new ConValue(ConType.LONG, 42L));
		ConstantNode vectorConstNode = new ConstantNode().setId(vectorConstId).setValue(new ConValue(ConType.STRING, "vec"));
		ObjectNode objectNode = new ObjectNode().setId(objectId).setValue(Map.of("key", constId));
		ValueNode valueNode = new ValueNode().setId(rootId).setValue(objectId);
		RGANode rgaElement = new RGANode()
				.setContainerId(arrayId)
				.setNodeId(arrayElementId)
				.setDataId(constId)
				.setIsDeleted(false);
		ArrayNode arrayNode = new ArrayNode().setId(arrayId).setElements(List.of(rgaElement));
		ConstantNode vectorConstStub = new ConstantNode().setId(vectorConstId);
		VectorNode vectorNode = new VectorNode().setId(vectorId).setValues(Map.of(0, vectorConstStub));

		// Create entries
		Map<LogicalTimestamp, NodePointer> constantEntries = new LinkedHashMap<>();
		constantEntries.put(constId, new NodePointer(100L, 50));
		constantEntries.put(vectorConstId, new NodePointer(150L, 50));

		when(mockIndexBuilder.build(snapshotFile)).thenReturn(mockIndex);
		when(mockIndex.getClockTable()).thenReturn(clockTable);
		when(mockIndex.getRootNodeId()).thenReturn(rootId);
		when(mockReaderProvider.create(snapshotFile, mockIndex)).thenReturn(mockReader);

		// readNodes is called once per type that has entries (constants, objects, values, arrays, vectors)
		when(mockReader.streamConstantNodes()).thenReturn(Stream.of(constantNode, vectorConstNode)); // constants
		when(mockReader.streamObjectNodes()).thenReturn(Stream.of(objectNode));                    	// objects
		when(mockReader.streamValueNodes()).thenReturn(Stream.of(valueNode));                      	// values
		when(mockReader.streamArrayNodes()).thenReturn(Stream.of(arrayNode));                    	// arrays
		when(mockReader.streamVectorNodes()).thenReturn(Stream.of(vectorNode));                   	// vectors
		when(mockReader.readNode(eq(IndexedNodeCodecMapper.CONSTANT), eq(vectorConstId))).thenReturn(vectorConstNode);

		// call under test
		manager.applySnapshot(sessionId, replicaId, snapshotFile);

		// Verify clearReplicaData is used (not deleteReplica) so message chains are preserved
		verify(mockDao).clearReplicaData(sessionId, replicaId);

		// Verify constants
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.con, new ArrayList<>(constantEntries.keySet()));
		verify(mockDao).saveNewConstants(sessionId, replicaId, List.of(constantNode, vectorConstNode));

		// Verify objects
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.obj, List.of(objectId));
		verify(mockDao).saveObjects(sessionId, replicaId, List.of(objectNode));

		// Verify values
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.val, List.of(rootId));
		verify(mockDao).saveValues(sessionId, replicaId, List.of(valueNode));

		// Verify arrays
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.arr, List.of(arrayId));
		verify(mockDao).createArrayBatch(sessionId, replicaId, List.of(arrayId));
		verify(mockDao).batchInsertRgaNodes(sessionId, replicaId, List.of(rgaElement));

		// Verify vectors
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.vec, List.of(vectorId));
		verify(mockDao).saveVectors(eq(sessionId), eq(replicaId), eq(List.of(new VectorNode().setId(vectorId).setValues(Map.of(0, vectorConstNode)))));

		// Verify update the root value node
		verify(mockDao).saveValues(sessionId, replicaId,
				List.of(new ValueNode().setId(new LogicalTimestamp().setReplicaId(0L).setSequenceNumber(0L)).setValue(rootId))
		);

		// Verify clocks
		verify(mockDao).setClocks(sessionId, replicaId, clockTable.getClocks());
		verify(mockReader).close();

		verifyNoMoreInteractions(mockDao, mockIndexBuilder, mockReaderProvider, mockReader);
	}

	@Test
	public void testImportSnapshotWithDecoderBuildFailure() throws Exception {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");

		when(mockIndexBuilder.build(snapshotFile)).thenThrow(new IOException("Failed to read file"));

		// call under test
		RuntimeException ex = assertThrows(RuntimeException.class, () -> {
			manager.applySnapshot(sessionId, replicaId, snapshotFile);
		});
		assertTrue(ex.getMessage().contains("Failed to build snapshot index"));
		assertTrue(ex.getCause() instanceof IOException);
	}

	@Test
	public void testImportSnapshotWithReaderCreateFailure() throws Exception {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");
		LogicalTimestamp rootId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(1L);
		ClockTable clockTable = new ClockTable(List.of(rootId));

		when(mockIndexBuilder.build(snapshotFile)).thenReturn(mockIndex);
		when(mockIndex.getClockTable()).thenReturn(clockTable);
		when(mockReaderProvider.create(snapshotFile, mockIndex)).thenThrow(new IOException("Failed to open file"));

		// call under test
		RuntimeException ex = assertThrows(RuntimeException.class, () -> {
			manager.applySnapshot(sessionId, replicaId, snapshotFile);
		});
		assertTrue(ex.getMessage().contains("Failed to import snapshot"));
		assertTrue(ex.getCause() instanceof IOException);
	}

	@Test
	public void testApplySnapshotWithBatching() throws Exception {
		Path snapshotFile = Path.of("/tmp/snapshot.cbor");

		// Use a small batch size to verify batching behavior
		int batchSize = 2;
		GridIndexManagerImpl managerWithSmallBatch = new GridIndexManagerImpl(
			mockDao, mockOperationDispatcher, mockIndexBuilder, mockReaderProvider, new FileProviderImpl(), batchSize
		);

		LogicalTimestamp rootId = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(1L);

		// Create 5 constant nodes to ensure multiple batches (5 nodes / batch size of 2 = 3 batches)
		LogicalTimestamp constId1 = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(2L);
		LogicalTimestamp constId2 = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(3L);
		LogicalTimestamp constId3 = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(4L);
		LogicalTimestamp constId4 = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(5L);
		LogicalTimestamp constId5 = new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(6L);

		ConstantNode constantNode1 = new ConstantNode().setId(constId1).setValue(new ConValue(ConType.LONG, 1L));
		ConstantNode constantNode2 = new ConstantNode().setId(constId2).setValue(new ConValue(ConType.LONG, 2L));
		ConstantNode constantNode3 = new ConstantNode().setId(constId3).setValue(new ConValue(ConType.LONG, 3L));
		ConstantNode constantNode4 = new ConstantNode().setId(constId4).setValue(new ConValue(ConType.LONG, 4L));
		ConstantNode constantNode5 = new ConstantNode().setId(constId5).setValue(new ConValue(ConType.LONG, 5L));

		ClockTable clockTable = new ClockTable(List.of(rootId));

		when(mockIndexBuilder.build(snapshotFile)).thenReturn(mockIndex);
		when(mockIndex.getClockTable()).thenReturn(clockTable);
		when(mockIndex.getRootNodeId()).thenReturn(rootId);
		when(mockReaderProvider.create(snapshotFile, mockIndex)).thenReturn(mockReader);

		// Return 5 constant nodes
		when(mockReader.streamConstantNodes()).thenReturn(Stream.of(constantNode1, constantNode2, constantNode3, constantNode4, constantNode5));
		when(mockReader.streamObjectNodes()).thenReturn(Stream.empty());
		when(mockReader.streamValueNodes()).thenReturn(Stream.empty());
		when(mockReader.streamArrayNodes()).thenReturn(Stream.empty());
		when(mockReader.streamVectorNodes()).thenReturn(Stream.empty());

		// call under test
		managerWithSmallBatch.applySnapshot(sessionId, replicaId, snapshotFile);

		// Verify that saveIndex and saveNewConstants were called 3 times (5 nodes / 2 per batch = 3 batches)
		verify(mockDao, times(3)).saveIndex(eq(sessionId), eq(replicaId), eq(IndexType.con), any());
		verify(mockDao, times(3)).saveNewConstants(eq(sessionId), eq(replicaId), any());

		// Verify first batch contains 2 nodes
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.con, List.of(constId1, constId2));
		verify(mockDao).saveNewConstants(sessionId, replicaId, List.of(constantNode1, constantNode2));

		// Verify second batch contains 2 nodes
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.con, List.of(constId3, constId4));
		verify(mockDao).saveNewConstants(sessionId, replicaId, List.of(constantNode3, constantNode4));

		// Verify third batch contains 1 node (remainder)
		verify(mockDao).saveIndex(sessionId, replicaId, IndexType.con, List.of(constId5));
		verify(mockDao).saveNewConstants(sessionId, replicaId, List.of(constantNode5));

		verify(mockReader).close();
	}

	@Test
	public void testExportSnapshotWithNullSessionId() {
		assertThrows(IllegalArgumentException.class, () -> {
			manager.exportSnapshot(null, replicaId, Path.of("/tmp/test.cbor"));
		});
	}

	@Test
	public void testExportSnapshotWithNullReplicaId() {
		assertThrows(IllegalArgumentException.class, () -> {
			manager.exportSnapshot(sessionId, null, Path.of("/tmp/test.cbor"));
		});
	}

	@Test
	public void testExportSnapshotWithNullSnapshotFile() {
		assertThrows(IllegalArgumentException.class, () -> {
			manager.exportSnapshot(sessionId, replicaId, null);
		});
	}

	@Test
	public void testExportSnapshotWithNoRootObject() {
		when(mockDao.getRootObject(sessionId, replicaId)).thenReturn(Optional.empty());

		assertThrows(IllegalStateException.class, () -> {
			manager.exportSnapshot(sessionId, replicaId, Path.of("/tmp/test.cbor"));
		});
	}

	@Test
	public void testExportSnapshotWithAllNodeTypes(@TempDir Path tempDir) {
		Path snapshotFile = tempDir.resolve("test-snapshot.cbor");

		LogicalTimestamp rootObjId = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		ObjectNode rootObj = new ObjectNode().setId(rootObjId)
				.setValue(Collections.singletonMap("key", new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L)));
		when(mockDao.getRootObject(sessionId, replicaId)).thenReturn(Optional.of(rootObj));

		// Constants
		ConstantNode con1 = new ConstantNode().setId(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(3L))
				.setValue(new ConValue(ConType.STRING, "hello"));
		doAnswer(supplyNodes(List.of(con1))).when(mockDao).forEachConstant(eq(sessionId), eq(replicaId), any());
		doAnswer(supplyNodes(List.of(rootObj))).when(mockDao).forEachObject(eq(sessionId), eq(replicaId), any());
		ValueNode val1 = new ValueNode().setId(new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L))
				.setValue(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(3L));
		doAnswer(supplyNodes(List.of(val1))).when(mockDao).forEachValue(eq(sessionId), eq(replicaId), any());
		when(mockDao.getAllArrayIds(sessionId, replicaId)).thenReturn(Collections.emptyList());

		// call under test
		ClockTable result = manager.exportSnapshot(sessionId, replicaId, snapshotFile);

		assertNotNull(result);
		assertTrue(Files.exists(snapshotFile));

		verify(mockDao).getRootObject(sessionId, replicaId);
		verify(mockDao).forEachConstant(eq(sessionId), eq(replicaId), any());
		verify(mockDao).forEachObject(eq(sessionId), eq(replicaId), any());
		verify(mockDao).forEachValue(eq(sessionId), eq(replicaId), any());
		verify(mockDao).forEachVector(eq(sessionId), eq(replicaId), any());
		verify(mockDao).getAllArrayIds(sessionId, replicaId);
	}

	@Test
	public void testExportSnapshotWithArrays(@TempDir Path tempDir) {
		Path snapshotFile = tempDir.resolve("test-snapshot-arrays.cbor");

		LogicalTimestamp rootObjId = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		ObjectNode rootObj = new ObjectNode().setId(rootObjId)
				.setValue(Collections.singletonMap("rows", new LogicalTimestamp().setReplicaId(10L).setSequenceNumber(10L)));
		when(mockDao.getRootObject(sessionId, replicaId)).thenReturn(Optional.of(rootObj));

		doAnswer(supplyNodes(List.of(rootObj))).when(mockDao).forEachObject(eq(sessionId), eq(replicaId), any());

		// One array with elements
		LogicalTimestamp arrayId = new LogicalTimestamp().setReplicaId(10L).setSequenceNumber(10L);
		RGANode rgaNode = new RGANode()
				.setContainerId(arrayId)
				.setNodeId(new LogicalTimestamp().setReplicaId(11L).setSequenceNumber(11L))
				.setDataId(new LogicalTimestamp().setReplicaId(12L).setSequenceNumber(12L))
				.setReferenceNodeId(arrayId)
				.setIsDeleted(false);
		ArrayNode arrayNode = new ArrayNode().setId(arrayId).setElements(List.of(rgaNode));

		when(mockDao.getAllArrayIds(sessionId, replicaId)).thenReturn(List.of(arrayId));
		when(mockDao.getArrayNode(sessionId, replicaId, arrayId, true, Long.MAX_VALUE, 0L)).thenReturn(arrayNode);

		// call under test
		ClockTable result = manager.exportSnapshot(sessionId, replicaId, snapshotFile);

		assertNotNull(result);
		verify(mockDao).getArrayNode(sessionId, replicaId, arrayId, true, Long.MAX_VALUE, 0L);
	}

	@Test
	public void testExportSnapshotWithNotNull(@TempDir Path tempDir) {
		Path snapshotFile = tempDir.resolve("test-snapshot-notnull.cbor");

		LogicalTimestamp rootObjId = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		ObjectNode rootObj = new ObjectNode().setId(rootObjId).setValue(Collections.emptyMap());
		when(mockDao.getRootObject(sessionId, replicaId)).thenReturn(Optional.of(rootObj));

		doAnswer(supplyNodes(List.of(rootObj))).when(mockDao).forEachObject(eq(sessionId), eq(replicaId), any());
		when(mockDao.getAllArrayIds(sessionId, replicaId)).thenReturn(Collections.emptyList());

		// call under test
		ClockTable result = manager.exportSnapshot(sessionId, replicaId, snapshotFile);

		assertNotNull(result);
		assertNotNull(result.getClocks());
	}

	/**
	 * Answer for a {@code GridIndexDao.forEach*} call that passes each node to the call's consumer.
	 */
	private static Answer<Void> supplyNodes(List<? extends Node> nodes) {
		return invocation -> {
			Consumer<Node> consumer = invocation.getArgument(2);
			nodes.forEach(consumer);
			return null;
		};
	}

	@Test
	public void testGetPendingValidation() {
		List<PendingValidation> pending = List.of(
				new PendingValidation(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L), patch.getPatchId(), false),
				new PendingValidation(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(9L), patch.getPatchId(), true));
		when(mockDao.getPendingValidation(sessionId, replicaId, 10)).thenReturn(pending);

		// call under test
		assertEquals(pending, manager.getPendingValidation(sessionId, replicaId, 10));
	}

	@Test
	public void testMarkValidated() {
		List<PendingValidation> validated = List.of(
				new PendingValidation(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L), patch.getPatchId(), false));
		Set<LogicalTimestamp> changed = Set.of(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L));
		when(mockDao.markValidated(sessionId, replicaId, validated)).thenReturn(changed);

		// call under test
		assertEquals(changed, manager.markValidated(sessionId, replicaId, validated));
	}

}
