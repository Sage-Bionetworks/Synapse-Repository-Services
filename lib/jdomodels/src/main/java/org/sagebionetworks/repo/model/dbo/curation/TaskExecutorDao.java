package org.sagebionetworks.repo.model.dbo.curation;

import java.util.List;
import java.util.Optional;

import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;

public interface TaskExecutorDao {

	/**
	 * @throws IllegalArgumentException if the executorId, or a registration for the same OAuth client, already exists
	 */
	TaskExecutorRegistration create(Long createdBy, TaskExecutorRegistration registration);

	Optional<TaskExecutorRegistration> get(String executorId);

	/**
	 * @return a page of every registration, ordered by executorId
	 */
	List<TaskExecutorRegistration> list(long limit, long offset);

	/**
	 * @return true if the OAuth client is registered as an executor
	 */
	boolean isExecutorClient(String oauthClientId);

	/**
	 * @return the ID of the executor the OAuth client is registered as, holding a shared lock on the registration until
	 *         the transaction ends, so that a delete of the registration waits for the transaction to end
	 */
	Optional<String> getExecutorIdForShare(String oauthClientId);

	/**
	 * Replaces every field but executorId, oauthClientId, createdBy and createdOn.
	 * 
	 * @throws org.sagebionetworks.repo.web.NotFoundException if the executor does not exist
	 */
	TaskExecutorRegistration update(TaskExecutorRegistration registration);

	void delete(String executorId);

}
