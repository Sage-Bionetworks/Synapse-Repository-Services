package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import java.nio.ByteBuffer;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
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
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.grid.db.GridIndexManager;
import org.sagebionetworks.grid.db.MessageChain;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaManagerImpl.PatchFile;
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
	private GridReplicaConnectionManager mockGridReplicaConnectionManager;

	private GridConnectionInfo connection;
	private String sessionId;
	private String connectionId;
	private Long replicaId;
	private Integer methodId;
	private List<LogicalTimestamp> clock;
	private Patch patch1;
	private Patch patch2;
	private Map<IndexType, Set<LogicalTimestamp>> changes;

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

	/**
	 * Stub applying the patch so its transaction commits and passes the changes to the after-commit callback.
	 */
	private void stubApplyPatchToCommit(Patch patch, Map<IndexType, Set<LogicalTimestamp>> patchChanges) {
		doAnswer(invocation -> {
			Consumer<Map<IndexType, Set<LogicalTimestamp>>> afterCommit = invocation.getArgument(3);
			afterCommit.accept(patchChanges);
			return null;
		}).when(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch), any());
	}

	@Test
	public void testOnApplyPatchesSinglePatch() {
		stubApplyPatchToCommit(patch1, changes);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1));

		verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		verify(mockGridIndexManager).getClock(sessionId, replicaId);
		verify(manager).sendClockMessage(methodId, connectionId, clock);
	}

	@Test
	public void testOnApplyPatchesMultiplePatches() {
		Map<IndexType, Set<LogicalTimestamp>> changes2 = Map.of(IndexType.arr, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(77L)));
		stubApplyPatchToCommit(patch1, changes);
		stubApplyPatchToCommit(patch2, changes2);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));

		// each patch sends its own changes once it commits
		InOrder inOrder = inOrder(mockGridIndexManager, manager, mockGridReplicaConnectionManager);
		inOrder.verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch1), any());
		inOrder.verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch2), any());
		inOrder.verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes2));
		inOrder.verify(mockGridIndexManager).getClock(sessionId, replicaId);
		inOrder.verify(manager).sendClockMessage(methodId, connectionId, clock);
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testOnApplyPatchesWithLaterPatchFailure() {
		stubApplyPatchToCommit(patch1, changes);
		IllegalStateException failure = new IllegalStateException("apply failed");
		doThrow(failure).when(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch2), any());

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1, patch2));
		});
		assertEquals(failure, thrown);

		// the first patch committed, so its changes were sent
		verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
		verify(mockGridIndexManager, never()).getClock(any(), any());
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchesWithNoChanges() {
		// the index manager does not call back for a patch that changes nothing
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatches(mockCallback, connection, methodId, List.of(patch1));

		verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch1), any());
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
		verify(manager).sendClockMessage(methodId, connectionId, clock);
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
			verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromSnapshot(connection));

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

	private PatchFile patchFile(PatchUrl source, String content) throws IOException {
		Path path = Files.createTempFile("grid-patch-", ".json");
		Files.writeString(path, content, StandardCharsets.UTF_8);
		return new PatchFile(source, path);
	}

	private static Set<Path> listPatchTempFiles() throws IOException {
		try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
			return files.filter(f -> f.getFileName().toString().startsWith("grid-patch-")).collect(Collectors.toSet());
		}
	}

	/**
	 * Answers an {@link HttpClient#send} with the given status and body, written through the request's own body
	 * handler, so a file download writes its file as it would for a real response.
	 */
	@SuppressWarnings("unchecked")
	private static <T> HttpResponse<T> respond(InvocationOnMock invocation, int status, String body) throws Exception {
		HttpResponse.BodyHandler<T> handler = invocation.getArgument(1);
		HttpResponse.BodySubscriber<T> subscriber = handler.apply(new HttpResponse.ResponseInfo() {
			@Override
			public int statusCode() {
				return status;
			}

			@Override
			public HttpHeaders headers() {
				return HttpHeaders.of(Map.of(), (name, value) -> true);
			}

			@Override
			public HttpClient.Version version() {
				return HttpClient.Version.HTTP_1_1;
			}
		});
		subscriber.onSubscribe(new Flow.Subscription() {
			@Override
			public void request(long n) {
			}

			@Override
			public void cancel() {
			}
		});
		if (body != null) {
			subscriber.onNext(List.of(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8))));
		}
		subscriber.onComplete();
		T result = subscriber.getBody().toCompletableFuture().get(10, TimeUnit.SECONDS);
		HttpResponse<T> response = Mockito.mock(HttpResponse.class);
		Mockito.doReturn(status).when(response).statusCode();
		if (status == 200) {
			Mockito.doReturn(result).when(response).body();
		}
		return response;
	}

	private static boolean isRequestFor(HttpRequest request, PatchUrl patchUrl) {
		try {
			return request != null && request.uri().equals(patchUrl.url().toURI());
		} catch (Exception e) {
			return false;
		}
	}

	@SuppressWarnings("unchecked")
	private void stubDownload(PatchUrl patchUrl, int status, String body) throws Exception {
		doAnswer(invocation -> respond(invocation, status, body)).when(mockHttpClient)
				.send(argThat((HttpRequest r) -> isRequestFor(r, patchUrl)), any(HttpResponse.BodyHandler.class));
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchFilesWithOutOfOrderCompletion() throws Exception {
		PatchUrl first = patchUrl(3L, 4L);
		PatchUrl second = patchUrl(5L, 6L);
		CountDownLatch secondDone = new CountDownLatch(1);
		doAnswer(invocation -> {
			HttpRequest request = invocation.getArgument(0);
			if (isRequestFor(request, first)) {
				// the first download finishes only after the second, which requires them to overlap
				assertTrue(secondDone.await(10, TimeUnit.SECONDS), "the downloads did not run in parallel");
				return respond(invocation, 200, patchJson(3L, 4L));
			}
			HttpResponse<Path> response = respond(invocation, 200, patchJson(5L, 6L));
			secondDone.countDown();
			return response;
		}).when(mockHttpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

		// call under test
		List<PatchFile> files = manager.downloadPatchFiles(List.of(first, second));

		try {
			assertEquals(List.of(first, second), files.stream().map(PatchFile::source).toList());
			assertEquals(patchJson(3L, 4L), Files.readString(files.get(0).path()));
			assertEquals(patchJson(5L, 6L), Files.readString(files.get(1).path()));
		} finally {
			for (PatchFile file : files) {
				Files.deleteIfExists(file.path());
			}
		}
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchFilesWithConcurrencyBound() throws Exception {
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
			return respond(invocation, 200, patchJson(3L, seq));
		}).when(mockHttpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

		// call under test
		List<PatchFile> files = manager.downloadPatchFiles(entries);

		try {
			assertEquals(entries, files.stream().map(PatchFile::source).toList());
			assertTrue(peak.get() <= GridReplicaManagerImpl.MAX_CONCURRENT_PATCH_DOWNLOADS, "peak downloads: " + peak.get());
		} finally {
			for (PatchFile file : files) {
				Files.deleteIfExists(file.path());
			}
		}
	}

	@Test
	public void testDownloadPatchFilesWithNotFoundDeletesEveryFile() throws Exception {
		PatchUrl found = patchUrl(3L, 4L);
		PatchUrl missing = patchUrl(5L, 6L);
		stubDownload(found, 200, patchJson(3L, 4L));
		stubDownload(missing, 404, null);
		Set<Path> before = listPatchTempFiles();

		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.downloadPatchFiles(List.of(found, missing));
		});
		assertEquals("Patch not found: 5.6", e.getMessage());
		assertTrue(e.getCause() instanceof GridReplicaManagerImpl.DownloadNotFoundException);
		// the signature is not leaked into messages
		assertFalse(e.getCause().getMessage().contains("secret"));
		assertEquals(before, listPatchTempFiles());
	}

	@Test
	public void testDownloadPatchFilesWithForbiddenDeletesEveryFile() throws Exception {
		PatchUrl found = patchUrl(3L, 4L);
		PatchUrl refused = patchUrl(5L, 6L);
		stubDownload(found, 200, patchJson(3L, 4L));
		stubDownload(refused, 403, null);
		Set<Path> before = listPatchTempFiles();

		GridReplicaManagerImpl.DownloadForbiddenException e = assertThrows(GridReplicaManagerImpl.DownloadForbiddenException.class, () -> {
			// call under test
			manager.downloadPatchFiles(List.of(found, refused));
		});
		assertEquals("Download of patch was refused (403): https://bucket.example.com/5-6.json", e.getMessage());
		// a refused URL is not retried
		verify(mockHttpClient, times(1)).send(argThat((HttpRequest r) -> isRequestFor(r, refused)), any());
		assertEquals(before, listPatchTempFiles());
	}

	@SuppressWarnings("unchecked")
	@Test
	public void testDownloadPatchFileWithServerErrorRetry() throws Exception {
		PatchUrl entry = patchUrl(3L, 4L);
		PatchFile file = new PatchFile(entry, Files.createTempFile("grid-patch-", ".json"));
		// the error body is longer than the patch, so leftover bytes would corrupt the file
		String errorBody = "<Error><Code>InternalError</Code><Message>" + "x".repeat(200) + "</Message></Error>";
		AtomicInteger attempts = new AtomicInteger();
		doAnswer(invocation -> attempts.incrementAndGet() == 1 ? respond(invocation, 500, errorBody)
				: respond(invocation, 200, patchJson(3L, 4L))).when(mockHttpClient)
				.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

		try {
			// call under test
			manager.downloadPatchFile(file);

			assertEquals(patchJson(3L, 4L), Files.readString(file.path()));
			verify(mockHttpClient, times(2)).send(any(HttpRequest.class), any());
		} finally {
			Files.deleteIfExists(file.path());
		}
	}

	@Test
	public void testReadPatch() throws Exception {
		PatchFile file = patchFile(patchUrl(3L, 4L), patchJson(3L, 4L));
		try {
			// call under test
			Patch patch = manager.readPatch(file);

			assertEquals(PatchCompactSerializable.deserialize(new JSONArray(patchJson(3L, 4L))), patch);
		} finally {
			Files.deleteIfExists(file.path());
		}
	}

	@Test
	public void testReadPatchWithIdMismatch() throws Exception {
		PatchFile file = patchFile(patchUrl(3L, 4L), patchJson(3L, 5L));
		try {
			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				manager.readPatch(file);
			}).getMessage();
			assertEquals("Downloaded patch ID: 3.5 does not match the expected ID: 3.4", message);
		} finally {
			Files.deleteIfExists(file.path());
		}
	}

	@Test
	public void testReadPatchWithDecodeFailure() throws Exception {
		PatchFile file = patchFile(patchUrl(3L, 4L), "<Error>not json</Error>");
		try {
			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				manager.readPatch(file);
			}).getMessage();
			assertEquals("Downloaded patch does not decode: 3.4", message);
		} finally {
			Files.deleteIfExists(file.path());
		}
	}

	@Test
	public void testReadPatchWithTruncatedJson() throws Exception {
		String json = patchJson(3L, 4L);
		PatchFile file = patchFile(patchUrl(3L, 4L), json.substring(0, json.length() - 3));
		try {
			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				manager.readPatch(file);
			}).getMessage();
			assertEquals("Downloaded patch does not decode: 3.4", message);
		} finally {
			Files.deleteIfExists(file.path());
		}
	}

	@Test
	public void testOnApplyPatchUrls() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L));
		PatchFile file1 = patchFile(entries.get(0), "one");
		PatchFile file2 = patchFile(entries.get(1), "two");
		doReturn(List.of(file1, file2)).when(manager).downloadPatchFiles(entries);
		doReturn(patch1).when(manager).readPatch(file1);
		doReturn(patch2).when(manager).readPatch(file2);
		Map<IndexType, Set<LogicalTimestamp>> changes2 = Map.of(IndexType.vec, Set.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(77L)));
		stubApplyPatchToCommit(patch1, changes);
		stubApplyPatchToCommit(patch2, changes2);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);

		// each patch is decoded only after the one before it is applied
		InOrder inOrder = inOrder(mockGridIndexManager, manager, mockGridReplicaConnectionManager);
		inOrder.verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		inOrder.verify(manager).downloadPatchFiles(entries);
		inOrder.verify(manager).readPatch(file1);
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch1), any());
		inOrder.verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		inOrder.verify(manager).readPatch(file2);
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch2), any());
		inOrder.verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes2));
		inOrder.verify(mockGridIndexManager).getClock(sessionId, replicaId);
		inOrder.verify(manager).sendClockMessage(methodId, connectionId, clock);
		// the clock is sent once
		verify(manager, times(1)).sendClockMessage(any(), any(), any());
		assertFalse(Files.exists(file1.path()));
		assertFalse(Files.exists(file2.path()));
	}

	@Test
	public void testOnApplyPatchUrlsWithDownloadedPatches() throws Exception {
		PatchUrl first = patchUrl(3L, 4L);
		PatchUrl second = patchUrl(5L, 6L);
		stubDownload(first, 200, patchJson(3L, 4L));
		stubDownload(second, 200, patchJson(5L, 6L));
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);
		Set<Path> before = listPatchTempFiles();

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, List.of(first, second));

		InOrder inOrder = inOrder(mockGridIndexManager);
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId),
				eq(PatchCompactSerializable.deserialize(new JSONArray(patchJson(3L, 4L)))), any());
		inOrder.verify(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId),
				eq(PatchCompactSerializable.deserialize(new JSONArray(patchJson(5L, 6L)))), any());
		verify(manager).sendClockMessage(methodId, connectionId, clock);
		assertEquals(before, listPatchTempFiles());
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusedUrls() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L));
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatchFiles(entries);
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
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any(), any());
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusalCountResetByApply() throws Exception {
		List<PatchUrl> refused = List.of(patchUrl(3L, 4L));
		List<PatchUrl> accepted = List.of(patchUrl(5L, 6L));
		PatchFile acceptedFile = patchFile(accepted.get(0), "two");
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatchFiles(refused);
		doReturn(List.of(acceptedFile)).when(manager).downloadPatchFiles(accepted);
		doReturn(patch2).when(manager).readPatch(acceptedFile);
		stubApplyPatchToCommit(patch2, changes);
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
		stubDownload(found, 200, patchJson(3L, 4L));
		stubDownload(refused, 403, null);
		when(mockGridIndexManager.getClock(sessionId, replicaId)).thenReturn(clock);
		doNothing().when(manager).sendClockMessage(methodId, connectionId, clock);
		Set<Path> before = listPatchTempFiles();

		// call under test
		manager.onApplyPatchUrls(mockCallback, connection, methodId, List.of(found, refused));

		// nothing from the reply is applied, and the clock is sent for fresh URLs
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any(), any());
		verify(manager).sendClockMessage(methodId, connectionId, clock);
		assertEquals(before, listPatchTempFiles());
	}

	@Test
	public void testOnApplyPatchUrlsWithRefusalsCountedPerConnection() throws Exception {
		GridConnectionInfo otherConnection = new GridConnectionInfo().setConnectionId("other").setReplicaId(replicaId)
				.setSessionId(sessionId);
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L));
		doThrow(new GridReplicaManagerImpl.DownloadForbiddenException("expired")).when(manager).downloadPatchFiles(entries);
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
		doThrow(failure).when(manager).downloadPatchFiles(entries);

		IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals(failure, thrown);
		verify(mockGridIndexManager).refreshMessageChain(sessionId, replicaId, methodId);
		verifyNoMoreInteractions(mockGridIndexManager, mockGridReplicaConnectionManager);
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchUrlsWithNotFoundAppliesNothing() throws Exception {
		PatchUrl found = patchUrl(3L, 4L);
		PatchUrl missing = patchUrl(5L, 6L);
		stubDownload(found, 200, patchJson(3L, 4L));
		stubDownload(missing, 404, null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, List.of(found, missing));
		}).getMessage();
		assertEquals("Patch not found: 5.6", message);
		verify(mockGridIndexManager, never()).applyPatch(any(), any(), any(), any());
		verify(manager, never()).sendClockMessage(any(), any(), any());
	}

	@Test
	public void testOnApplyPatchUrlsWithDecodeFailure() throws Exception {
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L), patchUrl(7L, 8L));
		PatchFile file1 = patchFile(entries.get(0), "one");
		PatchFile file2 = patchFile(entries.get(1), "two");
		PatchFile file3 = patchFile(entries.get(2), "three");
		doReturn(List.of(file1, file2, file3)).when(manager).downloadPatchFiles(entries);
		doReturn(patch1).when(manager).readPatch(file1);
		IllegalArgumentException failure = new IllegalArgumentException("Downloaded patch does not decode: 5.6");
		doThrow(failure).when(manager).readPatch(file2);
		stubApplyPatchToCommit(patch1, changes);

		IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals(failure, thrown);
		// the patch before the one that did not decode stays applied, and its changes were sent
		verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		verify(mockGridIndexManager, times(1)).applyPatch(any(), any(), any(), any());
		verify(manager, never()).readPatch(file3);
		verify(manager, never()).sendClockMessage(any(), any(), any());
		assertFalse(Files.exists(file1.path()));
		assertFalse(Files.exists(file2.path()));
		assertFalse(Files.exists(file3.path()));
	}

	@Test
	public void testOnApplyPatchUrlsWithApplyFailure() throws Exception {
		Patch patch3 = new Patch().setPatchId(new LogicalTimestamp().setReplicaId(7L).setSequenceNumber(8L)).setOperations(List.of());
		List<PatchUrl> entries = List.of(patchUrl(3L, 4L), patchUrl(5L, 6L), patchUrl(7L, 8L));
		PatchFile file1 = patchFile(entries.get(0), "one");
		PatchFile file2 = patchFile(entries.get(1), "two");
		PatchFile file3 = patchFile(entries.get(2), "three");
		doReturn(List.of(file1, file2, file3)).when(manager).downloadPatchFiles(entries);
		doReturn(patch1).when(manager).readPatch(file1);
		doReturn(patch2).when(manager).readPatch(file2);
		stubApplyPatchToCommit(patch1, changes);
		IllegalStateException failure = new IllegalStateException("apply failed");
		doThrow(failure).when(mockGridIndexManager).applyPatch(eq(sessionId), eq(replicaId), eq(patch2), any());

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			manager.onApplyPatchUrls(mockCallback, connection, methodId, entries);
		});
		assertEquals(failure, thrown);
		// the first patch committed, so its changes were sent
		verify(mockGridReplicaConnectionManager).sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes));
		verify(mockGridIndexManager, never()).applyPatch(eq(sessionId), eq(replicaId), eq(patch3), any());
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
		verify(manager, never()).sendClockMessage(any(), any(), any());
		assertFalse(Files.exists(file1.path()));
		assertFalse(Files.exists(file2.path()));
		assertFalse(Files.exists(file3.path()));
	}
}
