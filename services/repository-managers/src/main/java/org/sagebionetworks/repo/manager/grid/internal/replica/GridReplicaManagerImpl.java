package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.io.IOException;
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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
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
	private final GridValidationRequestPublisher validationRequestPublisher;
	/**
	 * Consecutive refused-URL attempts per connection. A connection's messages are
	 * handled one at a time, so a count only races with itself on another worker,
	 * which at most adds attempts per worker.
	 */
	private final Map<String, Integer> expiredUrlAttempts = new ConcurrentHashMap<>();

	public GridReplicaManagerImpl(GridIndexManager gridIndexManager,
			InternalReplicaToHubEventPublisher publisher,
			HttpClient httpClient,
			GridValidationRequestPublisher validationRequestPublisher) {
		this.gridIndexManager = gridIndexManager;
		this.publisher = publisher;
		this.httpClient = httpClient;
		this.validationRequestPublisher = validationRequestPublisher;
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
		applyPatchesAndSendClock(connection, messageId, patches);
	}

	@Override
	public void onApplyPatchUrls(ProgressCallback callback, GridConnectionInfo connection, Integer messageId,
			List<PatchUrl> patchUrls) {
		ValidateArgument.required(patchUrls, "patchUrls");
		gridIndexManager.refreshMessageChain(connection.getSessionId(), connection.getReplicaId(), messageId);
		List<Patch> patches;
		try {
			patches = downloadPatches(patchUrls);
		} catch (DownloadForbiddenException e) {
			requestFreshPatchUrls(connection, messageId, e);
			return;
		}
		applyPatchesAndSendClock(connection, messageId, patches);
	}

	private void applyPatchesAndSendClock(GridConnectionInfo connection, Integer messageId, List<Patch> patches) {
		boolean rowsChanged = false;
		try {
			for (Patch patch : patches) {
				Map<IndexType, Set<LogicalTimestamp>> changes = gridIndexManager.applyPatch(connection.getSessionId(),
						connection.getReplicaId(), patch);
				boolean patchChangedRows = !changes.getOrDefault(IndexType.vec, Collections.emptySet()).isEmpty();
				rowsChanged |= patchChangedRows;
			}
		} catch (RuntimeException e) {
			// Each patch commits on its own, with its changed rows pending validation, so the rows of the patches
			// applied before the failure are validated now rather than at the session's next change.
			if (rowsChanged) {
				requestValidationAfterFailure(connection, e);
			}
			throw e;
		}
		if (rowsChanged) {
			validationRequestPublisher.publish(GridValidationRequest.rowsChanged(connection));
		}
		expiredUrlAttempts.remove(connection.getConnectionId());
		sendCurrentClock(connection, messageId);
	}

	private void requestValidationAfterFailure(GridConnectionInfo connection, RuntimeException applyFailure) {
		try {
			validationRequestPublisher.publish(GridValidationRequest.rowsChanged(connection));
		} catch (RuntimeException e) {
			applyFailure.addSuppressed(e);
		}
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
	 * Download and decode every patch, in parallel, before any is applied.
	 *
	 * @return the patches in the order of the URLs
	 * @throws DownloadForbiddenException if any URL is refused
	 * @throws IllegalArgumentException   if any URL is not found, does not decode
	 *                                    as a compact patch, or holds a patch whose
	 *                                    ID does not match its entry
	 */
	List<Patch> downloadPatches(List<PatchUrl> patchUrls) {
		ExecutorService executor = Executors.newFixedThreadPool(Math.max(1, Math.min(MAX_CONCURRENT_PATCH_DOWNLOADS, patchUrls.size())));
		try {
			List<Future<Patch>> futures = new ArrayList<>(patchUrls.size());
			for (PatchUrl patchUrl : patchUrls) {
				futures.add(executor.submit(() -> downloadPatch(patchUrl)));
			}
			List<Patch> patches = new ArrayList<>(patchUrls.size());
			for (Future<Patch> future : futures) {
				patches.add(future.get());
			}
			return patches;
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
		}
	}

	Patch downloadPatch(PatchUrl patchUrl) {
		byte[] bytes;
		try {
			bytes = download(patchUrl.url(), HttpResponse.BodyHandlers.ofByteArray(), "patch");
		} catch (DownloadNotFoundException e) {
			throw new IllegalArgumentException("Patch not found: " + patchUrl.id().toCompact(), e);
		}
		Patch patch;
		try {
			patch = PatchCompactSerializable.deserialize(new JSONArray(new String(bytes, StandardCharsets.UTF_8)));
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("Downloaded patch does not decode: " + patchUrl.id().toCompact(), e);
		}
		if (!patchUrl.id().equals(patch.getPatchId())) {
			throw new IllegalArgumentException(String.format("Downloaded patch ID: %s does not match the expected ID: %s",
					patch.getPatchId() == null ? null : patch.getPatchId().toCompact(), patchUrl.id().toCompact()));
		}
		return patch;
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
				try {
					Files.deleteIfExists(snapshotFile);
				} catch (IOException e) {
					log.warn("Failed to delete temp file: {}", snapshotFile, e);
				}
			}
		}
		expiredUrlAttempts.remove(connection.getConnectionId());
		sendCurrentClock(connection, messageId);
		validationRequestPublisher.publish(GridValidationRequest.snapshotApplied(connection));
	}

	Path downloadSnapshotFile(URL snapshotPresignedUrl) {
		ValidateArgument.required(snapshotPresignedUrl, "snapshotPresignedUrl");
		Path tempFile;
		try {
			tempFile = Files.createTempFile("grid-snapshot-", ".cbor");
		} catch (IOException e) {
			throw new RuntimeException("Failed to create a temp file for a snapshot", e);
		}
		try {
			return download(snapshotPresignedUrl,
					HttpResponse.BodyHandlers.ofFile(tempFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE), "snapshot");
		} catch (RuntimeException e) {
			try {
				Files.deleteIfExists(tempFile);
			} catch (IOException deleteFailure) {
				e.addSuppressed(deleteFailure);
			}
			throw e;
		}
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
