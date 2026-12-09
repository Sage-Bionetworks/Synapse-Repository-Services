package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.manager.grid.PatchUtils;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.GridReplicaPatchBuilderManagerImpl.BufferedPatchPublisher;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.PatchInfo;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

@ExtendWith(MockitoExtension.class)
public class GridReplicaPatchBuilderManagerImplTest {

	@Mock
	private ChangePatchBuilder mockChangePatchBuilder;
	@Mock
	private GridDao mockGridDao;
	@Mock
	private GridIndexDao mockGridIndexDao;
	@Mock
	private PatchPublisher mockPatchPublisher;
	@Mock
	private PatchFileStore mockPatchFileStore;
	@Mock
	private ChangeHandler<UpdateMetadataChange> mockChangeHandler;
	@Mock
	private BufferedPatchPublisher mockBufferedPatchPublisher;

	@TempDir
	private Path tempDir;

	private IntendedChangeSet changeSet;
	private String changesKey;
	private List<UpdateMetadataChange> changes;
	private String sessionId;
	private Long replicaId;
	private String connectionId;
	private List<LogicalTimestamp> currentClock;
	private LogicalTimestamp clock;
	private GridConnectionInfo validationConnection;
	private Long patchSpan;
	private Long clockSequenceMaximum;

	private GridReplicaPatchBuilderManagerImpl manager;

	@BeforeEach
	public void before() {
		connectionId = "con123";
		replicaId = 3L;
		sessionId = "session34";
		clockSequenceMaximum = 98L;
		changesKey = "change-sets/abc.jsonl";
		changes = List.of(
				new UpdateMetadataChange().setRowMetadataId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L)),
				new UpdateMetadataChange().setRowMetadataId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(7L)));
		changeSet = new IntendedChangeSet().setSessionId(sessionId).setReplicaId(replicaId)
				.setConnectionId(connectionId).setChangesKey(changesKey).setClockSequenceMaximum(clockSequenceMaximum);
		clock = new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L);
		currentClock = List.of(new LogicalTimestamp().setReplicaId(5L).setSequenceNumber(6L));
		patchSpan = 333L;
		when(mockChangeHandler.getType()).thenReturn(IntendedChangeType.update_row_metadata);

		manager = Mockito.spy(new GridReplicaPatchBuilderManagerImpl(mockGridDao, mockGridIndexDao, mockPatchPublisher,
				mockPatchFileStore, List.of(mockChangeHandler)));

		validationConnection = new GridConnectionInfo().setConnectionId(connectionId).setSessionId(sessionId)
				.setReplicaId(replicaId).setSource(EventSource.VALIDATION);
	}

	@Test
	public void testBuildPatchWithHighWaterLessThanMaxClock() throws IOException {
		Long highWater = clockSequenceMaximum - 1L;
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId)
				.setSequenceNumber(clockSequenceMaximum);
		setupBuildPatch(Optional.of(highWater), expectedPatchId, patchSpan);

		// call under test
		manager.buildPatch(changeSet);

		verifyRangeReservedBeforePublish(clockSequenceMaximum + patchSpan);
	}

	@Test
	public void testBuildPatchWithHighWaterEqualToMaxClock() throws IOException {
		Long highWater = clockSequenceMaximum;
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId)
				.setSequenceNumber(clockSequenceMaximum);
		setupBuildPatch(Optional.of(highWater), expectedPatchId, patchSpan);

		// call under test
		manager.buildPatch(changeSet);

		verifyRangeReservedBeforePublish(clockSequenceMaximum + patchSpan);
	}

	@Test
	public void testBuildPatchWithHighWaterGreaterThanMaxClock() throws IOException {
		Long highWater = clockSequenceMaximum + 1L;
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(highWater);
		setupBuildPatch(Optional.of(highWater), expectedPatchId, patchSpan);

		// call under test
		manager.buildPatch(changeSet);

		verifyRangeReservedBeforePublish(highWater + patchSpan);
	}

	@Test
	public void testBuildPatchWithNoHighWater() throws IOException {
		// a replica that has not written since the high-water mark was introduced, or whose backup predates it
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId)
				.setSequenceNumber(clockSequenceMaximum);
		setupBuildPatch(Optional.empty(), expectedPatchId, patchSpan);

		// call under test
		manager.buildPatch(changeSet);

		verifyRangeReservedBeforePublish(clockSequenceMaximum + patchSpan);
	}

	@Test
	public void testBuildPatchWithNoPatches() throws IOException {
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId)
				.setSequenceNumber(clockSequenceMaximum);
		setupBuildPatch(Optional.empty(), expectedPatchId, 0L);

		// call under test
		manager.buildPatch(changeSet);

		verify(mockChangePatchBuilder).finish();
		verify(mockChangePatchBuilder).close();
		verify(mockBufferedPatchPublisher).close();
		verify(mockGridDao, never()).setReplicaSequenceHighWater(any(), any(), anyLong());
		verify(mockBufferedPatchPublisher, never()).publishAll(any());
		verify(mockPatchFileStore).deleteChangeSet(changesKey);
	}

	@Test
	public void testBuildPatchWithChangeFailure() throws IOException {
		LogicalTimestamp expectedPatchId = new LogicalTimestamp().setReplicaId(replicaId)
				.setSequenceNumber(clockSequenceMaximum);
		when(mockGridDao.getConnection(connectionId)).thenReturn(Optional.of(validationConnection));
		when(mockGridDao.getReplicaSequenceHighWater(sessionId, replicaId)).thenReturn(Optional.empty());
		doReturn(mockBufferedPatchPublisher).when(manager).createNewBufferedPatchPublisher();
		doReturn(mockChangePatchBuilder).when(manager).createChangePatchBuilder(mockBufferedPatchPublisher,
				validationConnection, expectedPatchId);
		when(mockPatchFileStore.openChangeSet(changesKey)).thenReturn(changeSetReader());
		IllegalArgumentException failure = new IllegalArgumentException("A single change needs too much");
		doThrow(failure).when(manager).processChange(mockChangePatchBuilder, changes.get(0));

		IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.buildPatch(changeSet);
		});
		assertEquals(failure, thrown);

		verify(manager, never()).processChange(mockChangePatchBuilder, changes.get(1));
		verify(mockChangePatchBuilder, never()).finish();
		verify(mockChangePatchBuilder).close();
		verify(mockBufferedPatchPublisher).close();
		verify(mockGridDao, never()).setReplicaSequenceHighWater(any(), any(), anyLong());
		verify(mockBufferedPatchPublisher, never()).publishAll(any());
		verify(mockPatchFileStore).deleteChangeSet(changesKey);
	}

	@Test
	public void testBuildPatchWithNoConnection() throws IOException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(Optional.empty());
		// call under test
		manager.buildPatch(changeSet);
		verify(mockGridDao, never()).getReplicaSequenceHighWater(any(), any());
		verify(mockGridDao, never()).setReplicaSequenceHighWater(any(), any(), anyLong());
		verify(mockPatchFileStore).deleteChangeSet(changesKey);
		verifyNoMoreInteractions(mockPatchFileStore);
		verifyNoInteractions(mockGridIndexDao, mockBufferedPatchPublisher, mockPatchPublisher);
	}

	@Test
	public void testBuildPatchWithMissingChangesKey() throws IOException {
		changeSet.setChangesKey(null);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.buildPatch(changeSet);
		}).getMessage();
		assertEquals("changeset.changesKey is required.", message);
		verifyNoInteractions(mockGridDao, mockPatchFileStore, mockPatchPublisher);
	}

	BufferedReader changeSetReader() {
		return new BufferedReader(new StringReader(IntendedChangeSerializable.serialize(changes.get(0)) + "\n"
				+ IntendedChangeSerializable.serialize(changes.get(1)) + "\n"));
	}

	void setupBuildPatch(Optional<Long> highWater, LogicalTimestamp expectedPatchId, Long totalSpan)
			throws IOException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(Optional.of(validationConnection));
		when(mockGridDao.getReplicaSequenceHighWater(sessionId, replicaId)).thenReturn(highWater);
		doReturn(mockBufferedPatchPublisher).when(manager).createNewBufferedPatchPublisher();
		when(mockBufferedPatchPublisher.getTotalPatchSpan()).thenReturn(totalSpan);
		doReturn(mockChangePatchBuilder).when(manager).createChangePatchBuilder(mockBufferedPatchPublisher,
				validationConnection, expectedPatchId);
		when(mockPatchFileStore.openChangeSet(changesKey)).thenReturn(changeSetReader());
		for (UpdateMetadataChange change : changes) {
			Mockito.doNothing().when(manager).processChange(mockChangePatchBuilder, change);
		}
	}

	void verifyRangeReservedBeforePublish(long expectedHighWater) throws IOException {
		InOrder inOrder = inOrder(manager, mockChangePatchBuilder, mockGridDao, mockBufferedPatchPublisher,
				mockPatchFileStore);
		inOrder.verify(manager).processChange(mockChangePatchBuilder, changes.get(0));
		inOrder.verify(manager).processChange(mockChangePatchBuilder, changes.get(1));
		inOrder.verify(mockChangePatchBuilder).finish();
		inOrder.verify(mockGridDao).setReplicaSequenceHighWater(sessionId, replicaId, expectedHighWater);
		inOrder.verify(mockBufferedPatchPublisher).publishAll(mockPatchPublisher);
		inOrder.verify(mockChangePatchBuilder).close();
		inOrder.verify(mockBufferedPatchPublisher).close();
		inOrder.verify(mockPatchFileStore).deleteChangeSet(changesKey);
		// the index database is no longer the record of the writer's sequence
		verifyNoMoreInteractions(mockGridIndexDao);
	}

	@Test
	public void testBufferedPatchPublisher() throws IOException {
		Path first = Files.writeString(tempDir.resolve("first.json"), "[1]");
		Path second = Files.writeString(tempDir.resolve("second.json"), "[2]");
		try (BufferedPatchPublisher buffer = new BufferedPatchPublisher()) {
			// call under test
			buffer.publishPatch(validationConnection, first, 3L);
			buffer.publishPatch(validationConnection, second, 4L);

			assertEquals(7L, buffer.getTotalPatchSpan());
			// nothing is published until publishAll()
			verifyNoInteractions(mockPatchPublisher);

			// call under test
			buffer.publishAll(mockPatchPublisher);
		}

		InOrder inOrder = inOrder(mockPatchPublisher);
		inOrder.verify(mockPatchPublisher).publishPatch(validationConnection, first, 3L);
		inOrder.verify(mockPatchPublisher).publishPatch(validationConnection, second, 4L);
		verifyNoMoreInteractions(mockPatchPublisher);
		// the publisher owns published files, so closing the buffer leaves them
		assertEquals("[1]", Files.readString(first));
		assertEquals("[2]", Files.readString(second));
	}

	@Test
	public void testBufferedPatchPublisherCloseWithUnpublishedPatches() throws IOException {
		Path first = Files.writeString(tempDir.resolve("first.json"), "[1]");
		Path second = Files.writeString(tempDir.resolve("second.json"), "[2]");
		BufferedPatchPublisher buffer = new BufferedPatchPublisher();
		buffer.publishPatch(validationConnection, first, 3L);
		buffer.publishPatch(validationConnection, second, 4L);

		// call under test
		buffer.close();

		assertFalse(Files.exists(first));
		assertFalse(Files.exists(second));
		verifyNoInteractions(mockPatchPublisher);
	}

	@Test
	public void testBufferedPatchPublisherCloseWithFailedPublish() throws IOException {
		Path first = Files.writeString(tempDir.resolve("first.json"), "[1]");
		Path second = Files.writeString(tempDir.resolve("second.json"), "[2]");
		BufferedPatchPublisher buffer = new BufferedPatchPublisher();
		buffer.publishPatch(validationConnection, first, 3L);
		buffer.publishPatch(validationConnection, second, 4L);
		IOException failure = new IOException("send failed");
		doThrow(failure).when(mockPatchPublisher).publishPatch(validationConnection, first, 3L);

		IOException thrown = assertThrows(IOException.class, () -> {
			// call under test
			buffer.publishAll(mockPatchPublisher);
		});
		assertEquals(failure, thrown);
		verify(mockPatchPublisher, never()).publishPatch(validationConnection, second, 4L);

		// call under test
		buffer.close();
		// the first file belongs to the publisher that failed; the second was never handed over
		assertFalse(Files.exists(second));
	}

	@Test
	public void testCreateChangePatchBuilder() throws IOException {
		try (ChangePatchBuilder builder = manager.createChangePatchBuilder(mockPatchPublisher, validationConnection,
				clock)) {
			assertEquals(PatchUtils.MAX_PATCH_BYTES, builder.getMaxBytesPerPatch());
		}
	}

	@Test
	public void testProcessChange() {
		// call under test
		manager.processChange(mockChangePatchBuilder, changes.get(0));

		InOrder inOrder = inOrder(mockChangeHandler, mockChangePatchBuilder);
		inOrder.verify(mockChangeHandler).handleChange(mockChangePatchBuilder, changes.get(0));
		inOrder.verify(mockChangePatchBuilder).endChange();
	}

	@Test
	public void testProcessChangeWithNoHandler() {
		IntendedChange change = new DeleteArrayNodeChange(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L),
				new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(3L));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.processChange(mockChangePatchBuilder, change);
		}).getMessage();
		assertEquals("No handler for: " + change.getType(), message);
		verifyNoInteractions(mockChangePatchBuilder);
	}

	@Test
	public void testGetCurrentClock() {
		Long last = 101L;
		when(mockGridIndexDao.getClockSequenceNumber(sessionId, replicaId, replicaId)).thenReturn(Optional.of(last));
		when(mockGridIndexDao.getClock(sessionId, replicaId)).thenReturn(currentClock);
		when(mockGridDao.listMissingPatchInfoForClock(sessionId, currentClock, 1)).thenReturn(List.of());

		// call under test
		Optional<LogicalTimestamp> result = manager.getCurrentClockIfAllPatchesApplied(sessionId, replicaId);
		assertEquals(Optional.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(last)), result);
	}

	@Test
	public void testGetCurrentClockWithNoSequence() {
		when(mockGridIndexDao.getClockSequenceNumber(sessionId, replicaId, replicaId)).thenReturn(Optional.empty());
		when(mockGridIndexDao.getClock(sessionId, replicaId)).thenReturn(currentClock);
		when(mockGridDao.listMissingPatchInfoForClock(sessionId, currentClock, 1)).thenReturn(List.of());

		// call under test
		Optional<LogicalTimestamp> result = manager.getCurrentClockIfAllPatchesApplied(sessionId, replicaId);
		assertEquals(Optional.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(0L)), result);
	}

	@Test
	public void testGetCurrentClockWithMissingPatches() {
		when(mockGridIndexDao.getClock(sessionId, replicaId)).thenReturn(currentClock);
		when(mockGridDao.listMissingPatchInfoForClock(sessionId, currentClock, 1))
				.thenReturn(List.of(new PatchInfo().setPatchId(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(999L))));

		// call under test
		Optional<LogicalTimestamp> result = manager.getCurrentClockIfAllPatchesApplied(sessionId, replicaId);
		assertEquals(Optional.empty(), result);
	}

}
