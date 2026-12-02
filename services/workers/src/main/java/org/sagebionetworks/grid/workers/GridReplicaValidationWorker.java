package org.sagebionetworks.grid.workers;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequest;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.GridReplicaValidationManager;
import org.sagebionetworks.util.progress.ProgressCallback;
import org.sagebionetworks.workers.util.aws.message.MessageDrivenRunner;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.sagebionetworks.workers.util.semaphore.LockUnavilableException;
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

	private final GridReplicaValidationManager manager;

	public GridReplicaValidationWorker(GridReplicaValidationManager manager) {
		this.manager = manager;
	}

	@Override
	public void run(ProgressCallback progressCallback, Message message) throws RecoverableMessageException, Exception {
		GridValidationRequest request = GridValidationRequest.fromJson(message.getBody());
		log.info("Received grid validation request: {}", request);
		try {
			switch (request.reason()) {
			case ROWS_CHANGED -> validatePendingRows(request);
			case SNAPSHOT_APPLIED -> manager.validateAllRows(request.sessionId(), request.replicaId());
			case SCHEMA_CHANGED -> manager.validateAfterSchemaChange(request.sessionId());
			}
		} catch (RecoverableMessageException e) {
			log.info("Recoverable message: '{}' request: {}", e.getMessage(), request);
			throw e;
		} catch (LockUnavilableException e) {
			log.info("LockUnavilable message: '{}' request: {}", e.getMessage(), request);
			throw new RecoverableMessageException(e);
		} catch (Exception e) {
			// Rows left pending by a failure are validated with the session's next request.
			log.error("Failed to validate: {}", request, e);
		}
	}

	private void validatePendingRows(GridValidationRequest request) {
		// Rows that change while a batch is validated stay pending, so a later batch picks them up.
		int batches = 0;
		while (manager.validateNextPendingBatch(request.sessionId(), request.replicaId())) {
			batches++;
		}
		log.info("Validated {} batches of pending rows for request: {}", batches, request);
	}

}
