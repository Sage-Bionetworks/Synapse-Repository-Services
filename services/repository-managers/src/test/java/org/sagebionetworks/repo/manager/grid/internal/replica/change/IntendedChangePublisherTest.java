package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.ChangeSetCapture.ChangeSet;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

@ExtendWith(MockitoExtension.class)
public class IntendedChangePublisherTest {

	// Each change serializes to the 15 byte line [0,{"m":[1,N]}], 16 bytes with its line end.
	private static final long LINE_BYTES = 16;

	@Mock
	private PatchBuilderPublisher mockPatchBuilderPublisher;

	private GridConnectionInfo connInfo;
	private Long maxClock;
	private List<IntendedChange> changes;

	@BeforeEach
	public void beforeEach() {
		connInfo = new GridConnectionInfo().setSessionId("sessionId").setReplicaId(1L).setConnectionId("connectionId");
		maxClock = 100L;
		changes = new ArrayList<>();
		for (long i = 0; i < 5; i++) {
			changes.add(new UpdateMetadataChange()
					.setRowMetadataId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(i)));
		}
	}

	@Test
	public void testPublishWithOneChangeSet() throws Exception {
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		// exactly fits two changes
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, 1000, LINE_BYTES * 2)) {
			// call under test
			changes.subList(0, 2).forEach(publisher::publish);
			verifyNoInteractions(mockPatchBuilderPublisher);
		}
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes.subList(0, 2))), capture.getChangeSets());
	}

	@Test
	public void testPublishWithMultipleChangeSets() throws Exception {
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, 1000, LINE_BYTES * 3 - 1)) {
			// call under test
			changes.forEach(publisher::publish);
		}
		// one byte short of three changes, so two per change set
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes.subList(0, 2)),
				new ChangeSet(connInfo, maxClock, changes.subList(2, 4)),
				new ChangeSet(connInfo, maxClock, changes.subList(4, 5))), capture.getChangeSets());
	}

	@Test
	public void testPublishWithDefaultLimits() throws Exception {
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher)) {
			// call under test
			changes.forEach(publisher::publish);
		}
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes)), capture.getChangeSets());
	}

	@Test
	public void testPublishWithChangeAtLimit() throws Exception {
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, LINE_BYTES - 1, 1000)) {
			// call under test
			publisher.publish(changes.get(0));
		}
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes.subList(0, 1))), capture.getChangeSets());
	}

	@Test
	public void testPublishWithChangeTooBig() throws Exception {
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, LINE_BYTES - 2, 1000)) {
			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				publisher.publish(changes.get(0));
			}).getMessage();
			assertEquals("A single change is 15 bytes, more than the 14 bytes a patch may hold.", message);
		}
		verifyNoInteractions(mockPatchBuilderPublisher);
	}

	@Test
	public void testCloseWithNoChanges() throws Exception {
		IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock, mockPatchBuilderPublisher);
		// call under test
		publisher.close();
		verifyNoInteractions(mockPatchBuilderPublisher);
	}

	@Test
	public void testCloseWithFileDeletedAfterSend() throws Exception {
		List<Path> sentFiles = new ArrayList<>();
		doAnswer(invocation -> {
			sentFiles.add(invocation.getArgument(2));
			return null;
		}).when(mockPatchBuilderPublisher).sendChangesToPatchBuilder(any(), any(), any());
		IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock, mockPatchBuilderPublisher);
		publisher.publish(changes.get(0));
		// call under test
		publisher.close();
		assertEquals(1, sentFiles.size());
		assertFalse(Files.exists(sentFiles.get(0)));
	}

	@Test
	public void testCloseWithFailingSend() throws Exception {
		List<Path> sentFiles = new ArrayList<>();
		IllegalStateException failure = new IllegalStateException("nope");
		doAnswer(invocation -> {
			sentFiles.add(invocation.getArgument(2));
			throw failure;
		}).when(mockPatchBuilderPublisher).sendChangesToPatchBuilder(any(), any(), any());
		IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock, mockPatchBuilderPublisher);
		publisher.publish(changes.get(0));
		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			publisher.close();
		});
		assertEquals(failure, thrown);
		assertEquals(1, sentFiles.size());
		assertFalse(Files.exists(sentFiles.get(0)));
	}
}
