package org.sagebionetworks.grid.workers;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequest;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequestPublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.GridReplicaValidationManager;
import org.sagebionetworks.util.progress.ProgressCallback;
import org.sagebionetworks.workers.util.aws.message.MessageDrivenRunner;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.springframework.stereotype.Service;

import com.amazonaws.services.sqs.model.Message;

/**
 * Validates rows of a session's internal replica for each
 * {@link GridValidationRequest} on {@code GRID_REPLICA_VALIDATION.fifo}. The
 * queue groups requests by session, so one worker at a time validates a
 * session.
 */
@Service
public class GridReplicaValidationWorker implements MessageDrivenRunner {

	private static final Logger log = LogManager.getLogger(GridReplicaValidationWorker.class);

	/**
	 * The most batches one request validates. A session with more pending rows
	 * queues another request and releases this worker, so a session that keeps
	 * changing cannot hold a worker indefinitely.
	 */
	public static final int MAX_BATCHES_PER_REQUEST = 10;

	private final GridReplicaValidationManager manager;
	private final GridValidationRequestPublisher requestPublisher;

	public GridReplicaValidationWorker(GridReplicaValidationManager manager,
			GridValidationRequestPublisher requestPublisher) {
		this.manager = manager;
		this.requestPublisher = requestPublisher;
	}

	@Override
	public void run(ProgressCallback progressCallback, Message message) throws RecoverableMessageException, Exception {
		GridValidationRequest request = GridValidationRequest.fromJson(message.getBody());
		log.info("Received grid validation request: {}", request);
		switch (request.reason()) {
		case ROWS_CHANGED -> validatePendingRows(request);
		case SNAPSHOT_APPLIED -> manager.validateAllRows(request.sessionId(), request.replicaId());
		case SCHEMA_CHANGED -> manager.validateAfterSchemaChange(request.sessionId());
		}
	}

	void validatePendingRows(GridValidationRequest request) throws RecoverableMessageException {
		try {
			for (int batch = 0; batch < MAX_BATCHES_PER_REQUEST; batch++) {
				if (!manager.validateNextPendingBatch(request.sessionId(), request.replicaId())) {
					return;
				}
			}
		} catch (RecoverableMessageException e) {
			log.info("Recoverable message: '{}' request: {}", e.getMessage(), request);
			throw e;
		} catch (RuntimeException e) {
			// The rows stay pending, so retrying is safe. The queue's dead-letter queue caps the retries.
			log.error("Failed to validate pending rows, will retry: {}", request, e);
			throw new RecoverableMessageException(e);
		}
		log.info("Validated {} batches; queuing the rest of the pending rows: {}", MAX_BATCHES_PER_REQUEST, request);
		requestPublisher.publish(request);
	}

}
