package org.sagebionetworks.repo.manager.grid.internal.replica.validation;

import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;

public interface GridReplicaValidationManager {

	/**
	 * Validate the next batch of the replica's rows pending validation, and record
	 * that they were validated. A row that changes while it is validated gets no
	 * result from its older data and stays pending. Call until it returns false to
	 * validate every pending row.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @return false if no rows were pending
	 * @throws RecoverableMessageException if the session's VALIDATION replica
	 *                                     connection is still being established;
	 *                                     the rows stay pending
	 */
	boolean validateNextPendingBatch(String sessionId, Long replicaId) throws RecoverableMessageException;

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
