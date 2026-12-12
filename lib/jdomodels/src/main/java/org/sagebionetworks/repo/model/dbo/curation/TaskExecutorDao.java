package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Optional;

import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;

public interface TaskExecutorDao {

	/**
	 * @throws IllegalArgumentException if the executorId, or a registration for the same OAuth client, already exists
	 */
	TaskExecutorRegistration create(Long createdBy, TaskExecutorRegistration registration);

	Optional<TaskExecutorRegistration> get(String executorId);

	/**
	 * Replaces every field but executorId, oauthClientId, createdBy and createdOn.
	 * 
	 * @throws org.sagebionetworks.repo.web.NotFoundException if the executor does not exist
	 */
	TaskExecutorRegistration update(TaskExecutorRegistration registration);

	void delete(String executorId);

}
