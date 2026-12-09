package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONTokener;
import org.sagebionetworks.grid.db.GridIndexManager;
import org.sagebionetworks.grid.db.MessageChain;
import org.sagebionetworks.repo.manager.grid.response.InternalReplicaToHubEventPublisher;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessage;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.util.RetryException;
import org.sagebionetworks.util.TimeUtils;
import org.sagebionetworks.util.ValidateArgument;
import org.sagebionetworks.util.progress.ProgressCallback;
import org.springframework.stereotype.Component;

@Component
public class GridReplicaManagerImpl implements GridReplicaManager {

	private static final Logger log = LogManager.getLogger(GridReplicaManagerImpl.class);

	static final int MAX_CONCURRENT_PATCH_DOWNLOADS = 8;
	static final int MAX_DOWNLOAD_ATTEMPTS = 5;
	static final long DOWNLOAD_RETRY_INITIAL_DELAY_MS = 1000L;
	/**
	 * How long one download attempt may wait for a response before it is retried.
	 */
	static final Duration DOWNLOAD_ATTEMPT_TIMEOUT = Duration.ofMinutes(2);

	private final GridIndexManager gridIndexManager;
	private final InternalReplicaToHubEventPublisher publisher;
	private final HttpClient httpClient;
	private final GridReplicaConnectionManager gridReplicaConnectionManager;
	/**
	 * Consecutive refused-URL attempts per connection. A connection's messages are
	 * handled one at a time, so a count only races with itself on another worker,
	 * which at most adds attempts per worker.
	 */
	private final Map<String, Integer> expiredUrlAttempts = new ConcurrentHashMap<>();

	public GridReplicaManagerImpl(GridIndexManager gridIndexManager,
			InternalReplicaToHubEventPublisher publisher,
			HttpClient httpClient,
			GridReplicaConnectionManager gridReplicaConnectionManager) {
		this.gridIndexManager = gridIndexManager;
		this.publisher = publisher;
		this.httpClient = httpClient;
		this.gridReplicaConnectionManager = gridReplicaConnectionManager;
	}

	void synchronizeClock(ProgressCallback callback, GridConnectionInfo connection) {
		// Ignore this request if an active 'synchronize-clock' is in progress.
		Optional<MessageChain> mo = gridIndexManager.getNonExpiredMessageChain(connection.getSessionId(),
				connection.getReplicaId(), SYNCHRONIZE_CLOCK);
		if (mo.isPresent()) {
			log.info("Non-expired message chain already exists for session: {} replica: {} method: {}",
					connection.getSessionId(), connection.getReplicaId(), SYNCHRONIZE_CLOCK);
			return;
		}
		MessageChain chain = gridIndexManager.startMessageChain(connection.getSessionId(), connection.getReplicaId(),
				SYNCHRONIZE_CLOCK);
		List<LogicalTimestamp> clock = gridIndexManager.getClock(connection.getSessionId(), connection.getReplicaId());
		sendClockMessage(chain.getId(), connection.getConnectionId(), clock);
	}

	void sendClockMessage(Integer methodId, String connectionId, List<LogicalTimestamp> clock) {
		publisher.publishEvent(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId),
				new JsonRxMessage(JsonRxMessageType.RequestData).setMethod(SYNCHRONIZE_CLOCK).setId(methodId)
						.setBody(LogicalTimestampCompactSerializable.serializeClock(clock)));
	}

	private void sendCurrentClock(GridConnectionInfo connection, Integer messageId) {
		List<LogicalTimestamp> clock = gridIndexManager.getClock(connection.getSessionId(), connection.getReplicaId());
		sendClockMessage(messageId, connection.getConnectionId(), clock);
	}

	@Override
	public void onResponseComplete(ProgressCallback callback, GridConnectionInfo connection, Integer methodId) {
		gridIndexManager.completeMessageChain(connection.getSessionId(), connection.getReplicaId(), methodId);
	}

	@Override
	public void onApplyPatches(ProgressCallback callback, GridConnectionInfo connection, Integer messageId, List<Patch> patches) {
		gridIndexManager.refreshMessageChain(connection.getSessionId(), connection.getReplicaId(), messageId);
		patches.forEach(patch -> applyPatch(connection, patch));
		finishApply(connection, messageId);
	}

	@Override
	public void onApplyPatchUrls(ProgressCallback callback, GridConnectionInfo connection, Integer messageId,
			List<PatchUrl> patchUrls) {
		ValidateArgument.required(patchUrls, "patchUrls");
		gridIndexManager.refreshMessageChain(connection.getSessionId(), connection.getReplicaId(), messageId);
		List<PatchFile> patchFiles;
		try {
			patchFiles = downloadPatchFiles(patchUrls);
		} catch (DownloadForbiddenException e) {
			requestFreshPatchUrls(connection, messageId, e);
			return;
		}
		try {
			// A reply can reference up to PatchUtils.MAX_PATCH_BYTES of patches, so they wait on disk and only one is
			// decoded at a time.
			for (PatchFile patchFile : patchFiles) {
				applyPatch(connection, readPatch(patchFile));
				deleteTempFile(patchFile.path());
			}
		} finally {
			deleteTempFiles(patchFiles);
		}
		finishApply(connection, messageId);
	}

	private void applyPatch(GridConnectionInfo connection, Patch patch) {
		// Each patch commits in its own transaction and sends its changes once it does, so a later patch that fails
		// cannot drop the changes of the patches committed before it.
		gridIndexManager.applyPatch(connection.getSessionId(), connection.getReplicaId(), patch,
				changes -> gridReplicaConnectionManager.sendChangesToTopic(ReplicaChangeSet.fromPatch(connection, changes)));
	}

	private void finishApply(GridConnectionInfo connection, Integer messageId) {
		expiredUrlAttempts.remove(connection.getConnectionId());
		sendCurrentClock(connection, messageId);
	}

	/**
	 * A refused URL has usually expired, for example while the message waited in the queue. Re-sending the clock gets
	 * a reply with fresh URLs, bounded so a URL that is refused for another reason does not loop forever.
	 */
	private void requestFreshPatchUrls(GridConnectionInfo connection, Integer messageId, DownloadForbiddenException cause) {
		int attempts = expiredUrlAttempts.merge(connection.getConnectionId(), 1, Integer::sum);
		if (attempts > MAX_EXPIRED_URL_ATTEMPTS) {
			expiredUrlAttempts.remove(connection.getConnectionId());
			throw new IllegalStateException(String.format(
					"Patch URLs were refused %d consecutive times for session: %s replica: %d; giving up.",
					attempts, connection.getSessionId(), connection.getReplicaId()), cause);
		}
		log.warn("A patch URL was refused for session: {} replica: {}; requesting fresh URLs (attempt {} of {}): {}",
				connection.getSessionId(), connection.getReplicaId(), attempts, MAX_EXPIRED_URL_ATTEMPTS, cause.getMessage());
		sendCurrentClock(connection, messageId);
	}

	/**
	 * A downloaded patch, waiting on disk to be decoded and applied.
	 */
	record PatchFile(PatchUrl source, Path path) {
	}

	/**
	 * Download every patch, in parallel, to its own temp file.
	 *
	 * @return the files in the order of the URLs; the caller deletes them
	 * @throws DownloadForbiddenException if any URL is refused
	 * @throws IllegalArgumentException   if any URL is not found
	 */
	List<PatchFile> downloadPatchFiles(List<PatchUrl> patchUrls) {
		List<PatchFile> patchFiles = new ArrayList<>(patchUrls.size());
		try {
			for (PatchUrl patchUrl : patchUrls) {
				patchFiles.add(new PatchFile(patchUrl, createTempFile("grid-patch-", ".json")));
			}
			downloadAll(patchFiles);
			return patchFiles;
		} catch (RuntimeException e) {
			deleteTempFiles(patchFiles);
			throw e;
		}
	}

	private void downloadAll(List<PatchFile> patchFiles) {
		ExecutorService executor = Executors.newFixedThreadPool(Math.max(1, Math.min(MAX_CONCURRENT_PATCH_DOWNLOADS, patchFiles.size())));
		try {
			List<Future<?>> futures = new ArrayList<>(patchFiles.size());
			for (PatchFile patchFile : patchFiles) {
				futures.add(executor.submit(() -> downloadPatchFile(patchFile)));
			}
			for (Future<?> future : futures) {
				future.get();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new RuntimeException("Interrupted while downloading patches", e);
		} catch (ExecutionException e) {
			if (e.getCause() instanceof RuntimeException runtimeException) {
				throw runtimeException;
			}
			throw new RuntimeException(e.getCause());
		} finally {
			executor.shutdownNow();
			// The caller deletes the files once this returns, so no download may still be writing to one.
			awaitTermination(executor);
		}
	}

	private static void awaitTermination(ExecutorService executor) {
		try {
			if (!executor.awaitTermination(DOWNLOAD_ATTEMPT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
				log.warn("Patch downloads did not stop within {}", DOWNLOAD_ATTEMPT_TIMEOUT);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	void downloadPatchFile(PatchFile patchFile) {
		try {
			downloadToFile(patchFile.source().url(), patchFile.path(), "patch");
		} catch (DownloadNotFoundException e) {
			throw new IllegalArgumentException("Patch not found: " + patchFile.source().id().toCompact(), e);
		}
	}

	/**
	 * Decode a downloaded patch.
	 *
	 * @throws IllegalArgumentException if the file is not a compact patch, or holds a patch whose ID does not match
	 *                                  its entry
	 */
	Patch readPatch(PatchFile patchFile) {
		LogicalTimestamp expectedId = patchFile.source().id();
		Patch patch;
		// The reader replaces malformed UTF-8 instead of throwing, so a bad encoding fails as a patch that does not
		// decode.
		try (Reader reader = new BufferedReader(
				new InputStreamReader(Files.newInputStream(patchFile.path()), StandardCharsets.UTF_8))) {
			patch = PatchCompactSerializable.deserialize(new JSONArray(new JSONTokener(reader)));
		} catch (IOException e) {
			throw new RuntimeException("Failed to read downloaded patch: " + expectedId.toCompact(), e);
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("Downloaded patch does not decode: " + expectedId.toCompact(), e);
		}
		if (!expectedId.equals(patch.getPatchId())) {
			throw new IllegalArgumentException(String.format("Downloaded patch ID: %s does not match the expected ID: %s",
					patch.getPatchId() == null ? null : patch.getPatchId().toCompact(), expectedId.toCompact()));
		}
		return patch;
	}

	private static Path createTempFile(String prefix, String suffix) {
		try {
			return Files.createTempFile(prefix, suffix);
		} catch (IOException e) {
			throw new RuntimeException("Failed to create a temp file for a download", e);
		}
	}

	private static void deleteTempFiles(List<PatchFile> patchFiles) {
		patchFiles.forEach(patchFile -> deleteTempFile(patchFile.path()));
	}

	private static void deleteTempFile(Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			log.warn("Failed to delete temp file: {}", file, e);
		}
	}

	@Override
	public void onApplySnapshot(ProgressCallback callback, GridConnectionInfo connection, Integer messageId, URL snapshotPresignedUrl) {
		gridIndexManager.refreshMessageChain(connection.getSessionId(), connection.getReplicaId(), messageId);

		Path snapshotFile = null;
		try {
			snapshotFile = downloadSnapshotFile(snapshotPresignedUrl);
			gridIndexManager.applySnapshot(connection.getSessionId(), connection.getReplicaId(), snapshotFile);
		} finally {
			if (snapshotFile != null) {
				deleteTempFile(snapshotFile);
			}
		}
		expiredUrlAttempts.remove(connection.getConnectionId());
		sendCurrentClock(connection, messageId);
		gridReplicaConnectionManager.sendChangesToTopic(ReplicaChangeSet.fromSnapshot(connection));
	}

	Path downloadSnapshotFile(URL snapshotPresignedUrl) {
		ValidateArgument.required(snapshotPresignedUrl, "snapshotPresignedUrl");
		Path tempFile = createTempFile("grid-snapshot-", ".cbor");
		try {
			return downloadToFile(snapshotPresignedUrl, tempFile, "snapshot");
		} catch (RuntimeException e) {
			deleteTempFile(tempFile);
			throw e;
		}
	}

	/**
	 * GET a presigned URL into an existing file, with the retries of
	 * {@link #download(URL, HttpResponse.BodyHandler, String)}.
	 */
	Path downloadToFile(URL presignedUrl, Path file, String what) {
		// Each attempt truncates the file, so a retried download never keeps bytes of an earlier error body. Without
		// CREATE, a download that outlives its caller cannot recreate a file the caller has deleted.
		return download(presignedUrl,
				HttpResponse.BodyHandlers.ofFile(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING), what);
	}

	/**
	 * GET a presigned URL, retrying with backoff on network errors, timeouts, 429
	 * and 5xx.
	 *
	 * @param what names the download in error messages
	 * @throws DownloadForbiddenException on 403
	 * @throws DownloadNotFoundException  on 404
	 * @throws RuntimeException           on any other failure, or when the retries
	 *                                    run out
	 */
	<T> T download(URL presignedUrl, HttpResponse.BodyHandler<T> bodyHandler, String what) {
		// The query string holds the signature, so it is left out of messages and logs.
		String safeUrl = presignedUrl.getProtocol() + "://" + presignedUrl.getHost() + presignedUrl.getPath();
		try {
			HttpRequest request = HttpRequest.newBuilder().uri(presignedUrl.toURI()).timeout(DOWNLOAD_ATTEMPT_TIMEOUT).GET().build();
			return TimeUtils.waitForExponentialMaxRetry(MAX_DOWNLOAD_ATTEMPTS, DOWNLOAD_RETRY_INITIAL_DELAY_MS, () -> {
				HttpResponse<T> response;
				try {
					response = httpClient.send(request, bodyHandler);
				} catch (IOException e) {
					throw new RetryException(e);
				}
				int statusCode = response.statusCode();
				if (statusCode == 429 || statusCode >= 500) {
					throw new RetryException(String.format("Failed to download %s. Status: %d", what, statusCode));
				} else if (statusCode == 403) {
					throw new DownloadForbiddenException(String.format("Download of %s was refused (403): %s", what, safeUrl));
				} else if (statusCode == 404) {
					throw new DownloadNotFoundException(String.format("Download of %s was not found (404): %s", what, safeUrl));
				} else if (statusCode >= 300) {
					throw new RuntimeException(String.format("Failed to download %s. Status: %d", what, statusCode));
				}
				return response.body();
			});
		} catch (DownloadForbiddenException | DownloadNotFoundException e) {
			throw e;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new RuntimeException(String.format("Interrupted while downloading %s from: %s", what, safeUrl), e);
		} catch (URISyntaxException e) {
			throw new IllegalArgumentException(String.format("Invalid %s URL: %s", what, safeUrl), e);
		} catch (Exception e) {
			throw new RuntimeException(String.format("Failed to download %s from: %s", what, safeUrl), e);
		}
	}

	/**
	 * A presigned URL was refused (403), typically because it expired.
	 */
	public static class DownloadForbiddenException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public DownloadForbiddenException(String message) {
			super(message);
		}
	}

	/**
	 * A presigned URL's object does not exist (404).
	 */
	public static class DownloadNotFoundException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public DownloadNotFoundException(String message) {
			super(message);
		}
	}

	@Override
	public void onConnected(ProgressCallback callback, GridConnectionInfo connection) {
		synchronizeClock(callback, connection);
	}

	@Override
	public void onNewPatch(ProgressCallback callback, GridConnectionInfo connection) {
		synchronizeClock(callback, connection);
	}
}
