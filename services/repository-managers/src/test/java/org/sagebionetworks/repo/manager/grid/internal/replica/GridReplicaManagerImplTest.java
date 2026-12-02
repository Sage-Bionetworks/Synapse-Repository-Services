package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.json.JSONArray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.grid.db.GridIndexManager;
import org.sagebionetworks.grid.db.MessageChain;
import org.sagebionetworks.repo.manager.grid.response.InternalReplicaToHubEventPublisher;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessage;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.util.progress.ProgressCallback;

@ExtendWith(MockitoExtension.class)
public class GridReplicaManagerImplTest {

	@Mock
	private GridIndexManager mockGridIndexManager;
	@Mock
	private InternalReplicaToHubEventPublisher mockPublisher;
	@Mock
	private ProgressCallback mockCallback;
	@Mock
	HttpClient mockHttpClient;
	@Mock
	private HttpResponse<Path> mockHttpResponse;
	@Mock
	private GridValidationRequestPublisher mockValidationRequestPublisher;

	private GridConnectionInfo connection;
	private String sessionId;
	private String connectionId;
	private Long replicaId;
	private Integer methodId;
	private List<LogicalTimestamp> clock;
	private Patch patch1;
	private Patch patch2;
	private Map<IndexType, Set<LogicalTimestamp>> changes;
	private Map<IndexType, Set<LogicalTimestamp>> rowChanges;

	@BeforeEach
	public void before() {
		sessionId = "session456";
		connectionId = "con123";
		replicaId = 111L;
		methodId = 444;
		connection = new GridConnectionInfo().setConnectionId(connectionId).setReplicaId(replicaId)
				.setSessionId(sessionId);
		clock = List.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(99L));
		patch1 = new Patch().setPatchId(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L))
				.setOperations(List.of());
		patch2 = new Patch().setPatchId(new LogicalTimestamp().setReplicaId(5L).setSequenceNumber(6L))
				.setOperations(List.of());

		changes = Map.of(IndexType.arr, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(55L)));
		rowChanges = Map.of(IndexType.vec, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(77L)),
				IndexType.con, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(78L)));
	}

	@Spy
	@InjectMocks
	private GridReplicaManagerImpl manager;

	@Test
	public void testOnConnect() {
		doNothing().when(manager).synchronizeClock(mockCallback, connection);
		// call under test
		manager.onConnected(mockCallback, connection);
	}

	@Test
	public void testOnNewPatch() {
		doNothing().when(manager).synchronizeClock(mockCallback, connection);
		// call under test
		manager.onNewPatch(mockCallback, connection);
	}

	@Test
	public void testOnResponseComplete() {
		// call under test
		manager.onResponseComplete(mockCallback, connection, methodId);

		verify(mockGridIndexManager).completeMessageChain(sessionId, replicaId, methodId);
	}

	@Test
	public void testSendClockMessage() {
		// call under test
		manager.sendClockMessage(methodId, connectionId, clock);
		verify(mockPublisher).publishEvent(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId),
				new JsonRxMessage(JsonRxMessageType.RequestData).setMethod(GridReplicaManager.SYNCHRONIZE_CLOCK)
						.setId(methodId).setBody(LogicalTimestampCompactSerializable.serializeClock(clock)));
	}

	@Test
	public void testOnApplyPatchesSinglePatch() {
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(rowChanges);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1));

		InOrder inOrder = inOrder(mockGridIndexManager, manager, mockValidationRequestPublisher);
		inOrder.verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		inOrder.verify(mockGridIndexManager).applyPatch(sessionId, replicaId, patch1);
		inOrder.verify(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
		inOrder.verify(mockGridIndexManager).getClock(sessionId, replicaId);
		inOrder.verify(manager).sendClockMessage(methodId, connectionId, clock);
	}

	@Test
	public void testOnApplyMultiplePatches() {
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(rowChanges);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenReturn(changes);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));

		// one request covers every patch of the reply
		InOrder inOrder = inOrder(mockGridIndexManager, manager, mockValidationRequestPublisher);
		inOrder.verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		inOrder.verify(mockGridIndexManager).applyPatch(sessionId, replicaId, patch1);
		inOrder.verify(mockGridIndexManager).applyPatch(sessionId, replicaId, patch2);
		inOrder.verify(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
		inOrder.verify(mockGridIndexManager).getClock(sessionId, replicaId);
		inOrder.verify(manager).sendClockMessage(methodId, connectionId, clock);
		verify(mockValidationRequestPublisher, times(1)).publish(any());
	}

	@Test
	public void testOnApplyPatchesWithNoRowChanges() {
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(changes);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenReturn(Map.of());
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));

		verify(mockValidationRequestPublisher, never()).publish(any());
		verify(manager).sendClockMessage(methodId, connectionId, clock);
	}

	@Test
	public void testOnApplyPatchesWithLaterPatchFailure() {
		IllegalStateException failure = new IllegalStateException("bad patch");
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(rowChanges);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenThrow(failure);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));
		});

		assertEquals(failure, thrown);
		// the rows of the first patch are committed, so their validation is requested
		verify(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
		verify(mockGridIndexManager, never()).getClock(any(), any());
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchesWithLaterPatchFailureAndPublishFailure() {
		IllegalStateException failure = new IllegalStateException("bad patch");
		IllegalStateException publishFailure = new IllegalStateException("queue unavailable");
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(rowChanges);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenThrow(failure);
		doThrow(publishFailure).when(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));
		});

		// the patch failure is reported, with the publish failure attached
		assertEquals(failure, thrown);
		assertEquals(List.of(publishFailure), List.of(thrown.getSuppressed()));
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchesWithFirstPatchFailure() {
		IllegalStateException failure = new IllegalStateException("bad patch");
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenThrow(failure);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));
		});

		assertEquals(failure, thrown);
		verify(mockGridIndexManager, never()).applyPatch(sessionId, replicaId, patch2);
		verify(mockValidationRequestPublisher, never()).publish(any());
	}

	@Test
	public void testOnApplySnapshot() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.bin");

		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);
		Path tempFile = Files.createTempFile("test-snapshot-", ".cbor");
		try {
			doReturn(tempFile).when(manager).downloadSnapshotFile(snapshotUrl);

			// call under test
			manager.onApplySnapshot(mockCallback, connection, methodId, snapshotUrl);

			// verify interactions
			verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
			verify(mockGridIndexManager).applySnapshot(sessionId, replicaId, tempFile);
			verify(mockGridIndexManager).getClock(sessionId, replicaId);
			verify(manager).sendClockMessage(methodId, connectionId, clock);
			verify(mockValidationRequestPublisher).publish(GridValidationRequest.snapshotApplied(connection));

			// Verify cleanup occurred
			assertFalse(Files.exists(tempFile), "Temp file should be deleted after success");
		} finally {
			Files.deleteIfExists(tempFile);
		}
	}

	@Test
	public void testApplySnapshotCleansUpOnApplyFailure() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");
		Path tempFile = Files.createTempFile("test-snapshot-", ".cbor");
		assertTrue(Files.exists(tempFile), "Temp file should exist before test");

		doReturn(tempFile).when(manager).downloadSnapshotFile(snapshotUrl);
		doThrow(new RuntimeException("Import failed")).when(mockGridIndexManager).applySnapshot(sessionId, replicaId, tempFile);

		// call under test
		assertThrows(RuntimeException.class, () -> {
			manager.onApplySnapshot(mockCallback, connection, methodId, snapshotUrl);
		});

		// Verify cleanup occurred
		assertFalse(Files.exists(tempFile), "Temp file should be deleted after failure");
	}

	@Test
	public void testSynchronizeClock() {
		when(mockGridIndexManager.getNonExpiredMessageChain(sessionId, replicaId, GridReplicaManager.SYNCHRONIZE_CLOCK))
				.thenReturn(Optional.empty());
		when(mockGridIndexManager.startMessageChain(sessionId, replicaId, GridReplicaManager.SYNCHRONIZE_CLOCK))
				.thenReturn(new MessageChain().setMethod(GridReplicaManager.SYNCHRONIZE_CLOCK).setId(methodId));
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);

		// call under test
		manager.synchronizeClock(mockCallback, connection);

		verify(mockGridIndexManager).startMessageChain(sessionId, replicaId, GridReplicaManager.SYNCHRONIZE_CLOCK);
		verify(mockGridIndexManager).getClock(sessionId, replicaId);
		verify(mockPublisher).publishEvent(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId),
				new JsonRxMessage(JsonRxMessageType.RequestData).setMethod(GridReplicaManager.SYNCHRONIZE_CLOCK)
						.setId(methodId).setBody(LogicalTimestampCompactSerializable.serializeClock(clock)));
	}
	
	@Test
	public void testSynchronizeClockWithNonExpiredMessageChain() {
		when(mockGridIndexManager.getNonExpiredMessageChain(sessionId, replicaId, GridReplicaManager.SYNCHRONIZE_CLOCK))
				.thenReturn(Optional.of(new MessageChain().setId(123)));
		// call under test
		manager.synchronizeClock(mockCallback, connection);
		
		verifyNoMoreInteractions(mockGridIndexManager, mockPublisher);
	}

	@Test
	public void testDownloadSnapshotFileWithNullUrl() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.downloadSnapshotFile(null);
		}).getMessage();
		assertEquals("snapshotPresignedUrl is required.", message);
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileSuccess() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");
		Path expectedPath = Path.of("/tmp/test-snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenReturn(mockHttpResponse);
		when(mockHttpResponse.statusCode()).thenReturn(200);
		when(mockHttpResponse.body()).thenReturn(expectedPath);

		// call under test
		Path result = manager.downloadSnapshotFile(snapshotUrl);

		assertEquals(expectedPath, result);
		verify(mockHttpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithFailureDeletesTempFile() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");
		Set<Path> before = listSnapshotTempFiles();
		Set<Path> duringDownload = new HashSet<>();
		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(invocation -> {
			duringDownload.addAll(listSnapshotTempFiles());
			return mockHttpResponse;
		});
		when(mockHttpResponse.statusCode()).thenReturn(404);

		assertThrows(GridReplicaManagerImpl.DownloadNotFoundException.class, () -> {
			// call under test
			manager.downloadSnapshotFile(snapshotUrl);
		});
		duringDownload.removeAll(before);
		assertEquals(1, duringDownload.size(), "the download should have created one temp file");
		assertEquals(before, listSnapshotTempFiles());
	}

	private static Set<Path> listSnapshotTempFiles() throws IOException {
		try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
			return files.filter(f -> f.getFileName().toString().startsWith("grid-snapshot-")).collect(Collectors.toSet());
		}
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithNon200Status() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenReturn(mockHttpResponse);
		when(mockHttpResponse.statusCode()).thenReturn(404);

		// call under test
		GridReplicaManagerImpl.DownloadNotFoundException ex = assertThrows(GridReplicaManagerImpl.DownloadNotFoundException.class, () -> {
			manager.downloadSnapshotFile(snapshotUrl);
		});
		assertEquals("Download of snapshot was not found (404): https://example.com/snapshot.cbor", ex.getMessage());
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithRetry() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");
		Path expectedPath = Path.of("/tmp/test-snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenReturn(mockHttpResponse);
		when(mockHttpResponse.statusCode())
				.thenReturn(429)
				.thenReturn(503)
				.thenReturn(200);
		when(mockHttpResponse.body()).thenReturn(expectedPath);

		// call under test
		Path result = manager.downloadSnapshotFile(snapshotUrl);

		assertEquals(expectedPath, result);
		verify(mockHttpClient, times(3)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithMaxRetries() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenReturn(mockHttpResponse);
		when(mockHttpResponse.statusCode())
				.thenReturn(429);

		// call under test
		assertThrows(RuntimeException.class, () -> manager.downloadSnapshotFile(snapshotUrl));

		verify(mockHttpClient, times(5)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
	}


	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithIOException() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenThrow(new IOException("Network error"));

		// call under test
		RuntimeException ex = assertThrows(RuntimeException.class, () -> {
			manager.downloadSnapshotFile(snapshotUrl);
		});
		assertTrue(ex.getMessage().contains("Failed to download snapshot from"));
		assertTrue(ExceptionUtils.indexOfThrowable(ex, IOException.class) >= 0);
		// network errors are retried
		verify(mockHttpClient, times(GridReplicaManagerImpl.MAX_DOWNLOAD_ATTEMPTS)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadSnapshotFileWithInterruptedException() throws Exception {
		URL snapshotUrl = new URL("https://example.com/snapshot.cbor");

		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenThrow(new InterruptedException("Interrupted"));

		// call under test
		RuntimeException ex = assertThrows(RuntimeException.class, () -> {
			manager.downloadSnapshotFile(snapshotUrl);
		});
		assertTrue(ex.getMessage().contains("Interrupted while downloading snapshot"));
		assertTrue(Thread.currentThread().isInterrupted());
		// Clear the interrupted status for other tests
		Thread.interrupted();
	}



	private PatchUrl patchUrl(long rep, long seq) throws Exception {
		return new PatchUrl(new LogicalTimestamp().setReplicaId(rep).setSequenceNumber(seq),
				new URL("https://bucket.example.com/" + rep + "-" + seq + ".json?X-Amz-Signature=secret"));
	}

	private static String patchJson(long rep, long seq) {
		return String.format("[[[%d,%d]],[0,\"value-%d\"]]", rep, seq, seq);
	}

	@SuppressWarnings("unchecked")
	private void stubDownload(PatchUrl patchUrl, int status, String body, long delayMs) throws Exception {
		HttpResponse<byte[]> response = Mockito.mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(status);
		if (status == 200) {
			when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
		}
		doAnswer(invocation -> {
			Thread.sleep(delayMs);
			return response;
		}).when(mockHttpClient).send(argThat((HttpRequest r) -> {
			try {
				return r != null && r.uri().equals(patchUrl.url().toURI());
			} catch (Exception e) {
				return false;
			}
		}), any(HttpResponse.BodyHandler.class));
	}

	@SuppressWarnings("unchecked")
	private HttpResponse<byte[]> okResponse(String body) {
		HttpResponse<byte[]> response = Mockito.mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(200);
		when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
		return response;
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchesWithOutOfOrderCompletion() throws Exception {
		PatchUrl first = patchUrl(3L, 4L);
		PatchUrl second = patchUrl(5L, 6L);
		HttpResponse<byte[]> firstResponse = okResponse(patchJson(3L, 4L));
		HttpResponse<byte[]> secondResponse = okResponse(patchJson(5L, 6L));
		CountDownLatch secondDone = new CountDownLatch(1);
		doAnswer(invocation -> {
			HttpRequest request = invocation.getArgument(0);
			if (request.uri().equals(first.url().toURI())) {
				// the first download finishes only after the second, which requires them to overlap
				assertTrue(secondDone.await(10, TimeUnit.SECONDS), "the downloads did not run in parallel");
				return firstResponse;
			}
			secondDone.countDown();
			return secondResponse;
		}).when(mockHttpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

		// call under test
		List<Patch> patches = manager.downloadPatches(List.of(first, second));

		assertEquals(List.of(PatchCompactSerializable.deserialize(new JSONArray(patchJson(3L, 4L))),
				PatchCompactSerializable.deserialize(new JSONArray(patchJson(5L, 6L)))), patches);
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchesWithConcurrencyBound() throws Exception {
		List<PatchUrl> entries = new ArrayList<>();
		for (long seq = 1; seq <= GridReplicaManagerImpl.MAX_CONCURRENT_PATCH_DOWNLOADS + 4; seq++) {
			entries.add(patchUrl(3L, seq));
		}
		AtomicInteger inFlight = new AtomicInteger();
		AtomicInteger peak = new AtomicInteger();
		doAnswer(invocation -> {
			HttpRequest request = invocation.getArgument(0);
			peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
			Thread.sleep(50);
			inFlight.decrementAndGet();
			String path = request.uri().getPath();
			long seq = Long.parseLong(path.substring(path.indexOf('-') + 1, path.indexOf('.')));
			HttpResponse<byte[]> response = Mockito.mock(HttpResponse.class);
			Mockito.doReturn(200).when(response).statusCode();
			Mockito.doReturn(patchJson(3L, seq).getBytes(StandardCharsets.UTF_8)).when(response).body();
			return response;
		}).when(mockHttpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

		// call under test
		List<Patch> patches = manager.downloadPatches(entries);

		assertEquals(entries.stream().map(PatchUrl::id).toList(), patches.stream().map(Patch::getPatchId).toList());
		assertTrue(peak.get() <= GridReplicaManagerImpl.MAX_CONCURRENT_PATCH_DOWNLOADS, "peak downloads: " + peak.get());
	}

	@Test
	public void testDownloadPatchWithIdMismatch() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		stubDownload(entry, 200, patchJson(3L, 5L), 0);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.downloadPatch(entry);
		}).getMessage();
		assertEquals("Downloaded patch ID: 3.5 does not match the expected ID: 3.4", message);
	}

	@Test
	public void testDownloadPatchWithDecodeFailure() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		stubDownload(entry, 200, "<Error>not json</Error>", 0);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.downloadPatch(entry);
		}).getMessage();
		assertEquals("Downloaded patch does not decode: 3.4", message);
	}

	@Test
	public void testDownloadPatchWithNotFound() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		stubDownload(entry, 404, null, 0);

		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.downloadPatch(entry);
		});
		assertEquals("Patch not found: 3.4", e.getMessage());
		assertTrue(e.getCause() instanceof GridReplicaManagerImpl.DownloadNotFoundException);
		// the signature is not leaked into messages
		assertFalse(e.getCause().getMessage().contains("secret"));
		verify(mockHttpClient, times(1)).send(any(HttpRequest.class), any());
	}

	@Test
	public void testDownloadPatchWithForbidden() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		stubDownload(entry, 403, null, 0);

		GridReplicaManagerImpl.DownloadForbiddenException e = assertThrows(GridReplicaManagerImpl.DownloadForbiddenException.class, () -> {
			// call under test
			manager.downloadPatch(entry);
		});
		assertEquals("Download of patch was refused (403): https://bucket.example.com/3-4.json", e.getMessage());
		// a refused URL is not retried
		verify(mockHttpClient, times(1)).send(any(HttpRequest.class), any());
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchWithServerErrorRetry() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		HttpResponse<byte[]> response = Mockito.mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(500, 200);
		when(response.body()).thenReturn(patchJson(3L, 4L).getBytes(StandardCharsets.UTF_8));
		when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

		// call under test
		Patch patch = manager.downloadPatch(entry);

		assertEquals(entry.id(), patch.getPatchId());
		verify(mockHttpClient, times(2)).send(any(HttpRequest.class), any());
	}

	@Test
	public void testOnApplyPatchUrls() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L));
		doReturn(List.of(patch1, patch2)).when(manager).downloadPatches(entries);
		Map<IndexType, Set<LogicalTimestamp>> changes2 = Map.of(IndexType.vec, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(77L)));
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(changes);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenReturn(changes2);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);

		InOrder inOrder = inOrder(mockGridIndexManager, manager, mockValidationRequestPublisher);
		inOrder.verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		inOrder.verify(manager).downloadPatches(entries);
		inOrder.verify(mockGridIndexManager).applyPatch(sessionId, replicaId, patch1);
		inOrder.verify(mockGridIndexManager).applyPatch(sessionId, replicaId, patch2);
		// the second patch changed a row
		inOrder.verify(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
		inOrder.verify(mockGridIndexManager).getClock(sessionId, replicaId);
		inOrder.verify(manager).sendClockMessage(methodId, connectionId, clock);
		// the clock is sent once
		verify(manager, times(1)).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusedUrls() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L));
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatches(entries);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		for (int i = 0; i < GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS; i++) {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		}
		// each refusal re-sends the clock for fresh URLs
		verify(manager, times(GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS)).sendClockMessage(methodId, connectionId, clock);

		IllegalStateException e = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals("Patch URLs were refused 4 consecutive times for session: session456 replica: 111; giving up.", e.getMessage());
		verify(manager, times(GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS)).sendClockMessage(any(), any(), any());
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any());
		verifyNoMoreInteractions(mockValidationRequestPublisher);
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusalCountResetByApply() throws Exception {
		List<PatchUrl> refused = List.of(patchUrl(3L, 4L));
		List<PatchUrl> accepted = List.of(patchUrl(5L, 6L));
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatches(refused);
		doReturn(List.of(patch2)).when(manager).downloadPatches(accepted);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenReturn(changes);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		for (int i = 0; i < GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS; i++) {
			manager.onApplyPatchUrls(mockCallback, connection, methodId, refused);
		}
		manager.onApplyPatchUrls(mockCallback, connection, methodId, accepted);

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, refused);

		// the successful apply reset the count, so this refusal re-sends the clock instead of giving up
		verify(manager, times(GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS + 2)).sendClockMessage(methodId, connectionId, clock);
	}

	@Test
	public void testOnApplyPatchUrlsWithOneRefusedUrl() throws Exception {
		PatchUrl found = patchUrl(3L, 4L);
		PatchUrl refused = patchUrl(5L, 6L);
		stubDownload(found, 200, patchJson(3L, 4L), 0);
		stubDownload(refused, 403, null, 0);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, List.of(found, refused));

		// nothing from the reply is applied, and the clock is sent for fresh URLs
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any());
		verify(manager).sendClockMessage(methodId, connectionId, clock);
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusalsCountedPerConnection() throws Exception {
		GridConnectionInfo otherConnection = new GridConnectionInfo().setConnectionId("other").setReplicaId(replicaId)
				.setSessionId(sessionId);
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L));
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatches(entries);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(any(), any(), any());
		for (int i = 0; i < GridReplicaManager.MAX_EXPIRED_URL_ATTEMPTS; i++) {
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		}

		// call under test
		manager.onApplyPatchUrls(mockCallback, otherConnection, methodId, entries);

		// the other connection's first refusal still asks for fresh URLs
		verify(manager).sendClockMessage(methodId, "other", clock);
	}

	@Test
	public void testOnApplyPatchUrlsWithPermanentDownloadFailure() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L));
		IllegalArgumentException failure = new IllegalArgumentException("Patch not found: 5.6");
		doThrow(failure).when(manager).downloadPatches(entries);

		IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals(failure, thrown);
		verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		verifyNoMoreInteractions(mockGridIndexManager, mockValidationRequestPublisher);
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchUrlsWithNotFoundAppliesNothing() throws Exception {
		PatchUrl found = patchUrl(3L, 4L);
		PatchUrl missing = patchUrl(5L, 6L);
		stubDownload(found, 200, patchJson(3L, 4L), 0);
		stubDownload(missing, 404, null, 0);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, List.of(found, missing));
		}).getMessage();
		assertEquals("Patch not found: 5.6", message);
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any());
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchUrlsWithApplyFailure() throws Exception {
		Patch patch3 = new Patch().setPatchId(new LogicalTimestamp().setReplicaId(7L).setSequenceNumber(8L)).setOperations(List.of());
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L), patchUrl(7L, 8L));
		doReturn(List.of(patch1, patch2, patch3)).when(manager).downloadPatches(entries);
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch1)).thenReturn(rowChanges);
		IllegalStateException failure = new IllegalStateException("apply failed");
		when(mockGridIndexManager.applyPatch(sessionId, replicaId, patch2)).thenThrow(failure);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals(failure, thrown);
		// the first patch stays applied and its rows are queued for validation
		verify(mockValidationRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
		verify(mockGridIndexManager, never()).applyPatch(sessionId, replicaId, patch3);
		verifyNoMoreInteractions(mockValidationRequestPublisher);
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}
}
