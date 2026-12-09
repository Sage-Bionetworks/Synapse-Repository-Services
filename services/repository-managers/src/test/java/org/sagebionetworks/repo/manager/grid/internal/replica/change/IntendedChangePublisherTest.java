package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
			verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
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
	public void testPublishWithPatchAtLimit() throws Exception {
		when(mockPatchBuilderPublisher.getPatchBytes(changes.get(0))).thenReturn(500L);
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, 500L, 1000)) {
			// call under test
			publisher.publish(changes.get(0));
		}
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes.subList(0, 1))), capture.getChangeSets());
	}

	@Test
	public void testPublishWithPatchTooBig() throws Exception {
		// the first change fits exactly; the second is one byte over
		when(mockPatchBuilderPublisher.getPatchBytes(changes.get(0))).thenReturn(500L);
		when(mockPatchBuilderPublisher.getPatchBytes(changes.get(1))).thenReturn(501L);
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock,
				mockPatchBuilderPublisher, 500L, 1000)) {
			publisher.publish(changes.get(0));
			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				publisher.publish(changes.get(1));
			}).getMessage();
			assertEquals("A single change needs a patch of 501 bytes, more than the 500 bytes a patch may hold.",
					message);
			verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
		}
		// the rejected change is not added to the change set
		assertEquals(List.of(new ChangeSet(connInfo, maxClock, changes.subList(0, 1))), capture.getChangeSets());
	}

	@Test
	public void testPublishWithSmallLineButPatchTooBig() throws Exception {
		// the line is only 16 bytes, far under both limits, but its patch is not
		when(mockPatchBuilderPublisher.getPatchBytes(changes.get(0))).thenReturn(1001L);
		Set<Path> before = listTempChangeSetFiles();
		IntendedChangePublisher publisher = new IntendedChangePublisher(connInfo, maxClock, mockPatchBuilderPublisher,
				1000L, 1000L);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			publisher.publish(changes.get(0));
		}).getMessage();
		assertEquals("A single change needs a patch of 1001 bytes, more than the 1000 bytes a patch may hold.",
				message);
		publisher.close();
		verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
		Set<Path> created = listTempChangeSetFiles();
		created.removeAll(before);
		assertEquals(Set.of(), created);
	}

	static Set<Path> listTempChangeSetFiles() throws IOException {
		try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
			return files.filter(p -> {
				String name = p.getFileName().toString();
				return name.startsWith("grid-change-set") && name.endsWith(".jsonl");
			}).collect(Collectors.toSet());
		}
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
