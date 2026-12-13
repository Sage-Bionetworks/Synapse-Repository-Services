package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;

/**
 * Persists each TaskRun with the scheduling and token-binding state that never leaves Synapse: the number of
 * invocation attempts, when the next attempt is due, and the refresh token the run's access tokens hang off. Each run
 * keeps an append-only history of events, which goes with the run when it is deleted.
 */
public interface TaskRunDao {

	/**
	 * The size of CURATION_TASK_RUN_EVENT.MESSAGE.
	 */
	int MAX_EVENT_MESSAGE_LENGTH = 1024;

	/**
	 * Creates a PENDING run that is due at once, with no attempts and no refresh token. The run's heartbeatSeconds is
	 * required, and never changes.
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
	 * @param taskId only the runs of this task, or every task's runs when null
	 * @param state  only the runs in this state, or runs in every state when null
	 * @return a page of the runs, newest first
	 */
	List<TaskRun> list(Long taskId, TaskRunState state, long limit, long offset);

	/**
	 * Writes the run's state, resultFileHandleId and every other field but runId, taskId, createdOn and
	 * heartbeatSeconds, and sets modifiedOn.
	 */
	TaskRun update(TaskRun run);

	/**
	 * @return the RUNNING runs whose modifiedOn is at least their heartbeatSeconds before now, longest unchanged first
	 */
	List<TaskRun> getSilentRunningRuns(Date now, long limit);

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
	 * Binds a refresh token to a run that has none, and sets the run's modifiedOn.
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

	/**
	 * Appends an event to its run's history, and gives the run a new etag. A message longer than
	 * {@link #MAX_EVENT_MESSAGE_LENGTH} characters is cut to that length.
	 * 
	 * @return the event with its eventId and occurredOn set
	 */
	TaskRunEvent addEvent(TaskRunEvent event);

	/**
	 * @return a page of the run's events, oldest first
	 */
	List<TaskRunEvent> listEvents(Long runId, long limit, long offset);

}
