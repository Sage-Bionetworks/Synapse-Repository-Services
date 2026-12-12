package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Date;
import java.util.List;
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
	 * @return a page of the task's runs, newest first
	 */
	List<TaskRun> list(Long taskId, long limit, long offset);

	/**
	 * Writes the run's state, resultFileHandleId and every other field but runId, taskId and createdOn, and sets
	 * modifiedOn.
	 */
	TaskRun update(TaskRun run);

	/**
	 * @return the IDs of PENDING runs whose next attempt is due at or before now, oldest first
	 */
	List<Long> getDueRunIds(Date now, long limit);

	/**
	 * Claims the next invocation attempt of a PENDING run that is due at or before now, and schedules the attempt
	 * after it for nextAttemptOn. Of two workers that claim the same run, only one succeeds.
	 * 
	 * @return the number of the claimed attempt, starting at 1, or empty if the run was not PENDING and due
	 */
	Optional<Long> claimAttempt(Long runId, Date now, Date nextAttemptOn);

	/**
	 * Binds a refresh token to a run that has none.
	 * 
	 * @return false if the run already has a refresh token
	 */
	boolean bindRefreshToken(Long runId, Long refreshTokenId);

	/**
	 * @return the ID of the run the refresh token is bound to
	 */
	Optional<Long> getRunIdForRefreshToken(Long refreshTokenId);

	/**
	 * @return the ID of the refresh token bound to the run
	 */
	Optional<Long> getRefreshTokenId(Long runId);

}
