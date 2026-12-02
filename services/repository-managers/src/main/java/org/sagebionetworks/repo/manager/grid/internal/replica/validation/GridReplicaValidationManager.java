package org.sagebionetworks.repo.manager.grid.internal.replica.validation;

import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;

public interface GridReplicaValidationManager {

	/**
	 * Validate the next batch of the replica's rows pending validation, and remove
	 * them from the pending rows. A row changed while it is validated stays
	 * pending. Call until it returns false to validate every pending row.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @return false if no rows were pending
	 */
	boolean validateNextPendingBatch(String sessionId, Long replicaId);

	/**
	 * Validates the changes across all rows.
	 * @param sessionId
	 * @param replicaId
	 */
	void validateAllRows(String sessionId, Long replicaId);

	/**
	 * Force a full revalidation of every row in the session. Used when the
	 * session's bound JSON schema changed.
	 *
	 * @param sessionId
	 * @throws RecoverableMessageException if the session's VALIDATION replica
	 *             connection is still being established; the caller should retry.
	 */
	void validateAfterSchemaChange(String sessionId) throws RecoverableMessageException;

}
