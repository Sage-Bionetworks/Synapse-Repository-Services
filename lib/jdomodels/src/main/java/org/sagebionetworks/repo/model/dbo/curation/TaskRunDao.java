package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Optional;

import org.sagebionetworks.repo.model.curation.execution.TaskRun;

/**
 * Persists each TaskRun with the scheduling and token-binding state that never leaves Synapse: the number of
 * invocation attempts, when the next attempt is due, and the refresh token the run's access tokens hang off.
 */
public interface TaskRunDao {

	/**
	 * Creates a PENDING run that is due at once, with no attempts and no refresh token.
	 * 
	 * @return the run with its runId, state, createdOn and modifiedOn set
	 */
	TaskRun create(TaskRun run);

	Optional<TaskRun> get(Long runId);

	/**
	 * Like {@link #get(Long)}, holding the run's row lock until the transaction ends.
	 */
	Optional<TaskRun> getForUpdate(Long runId);

	/**
	 * Writes the run's state, resultFileHandleId and every other field but runId, taskId and createdOn, and sets
	 * modifiedOn.
	 */
	TaskRun update(TaskRun run);

}
