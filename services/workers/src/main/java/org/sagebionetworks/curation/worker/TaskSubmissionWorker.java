package org.sagebionetworks.curation.worker;

import org.sagebionetworks.repo.manager.curation.TaskRunManager;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionResponse;
import org.sagebionetworks.repo.model.dao.asynch.AsyncJobProgressCallback;
import org.sagebionetworks.worker.AsyncJobRunner;
import org.springframework.stereotype.Service;

/**
 * Runs a contributor's submission to an Upload Task, which validates the whole sidecar before it creates the run.
 */
@Service
public class TaskSubmissionWorker implements AsyncJobRunner<TaskSubmissionRequest, TaskSubmissionResponse> {

	private final TaskRunManager taskRunManager;

	public TaskSubmissionWorker(TaskRunManager taskRunManager) {
		this.taskRunManager = taskRunManager;
	}

	@Override
	public Class<TaskSubmissionRequest> getRequestType() {
		return TaskSubmissionRequest.class;
	}

	@Override
	public Class<TaskSubmissionResponse> getResponseType() {
		return TaskSubmissionResponse.class;
	}

	@Override
	public TaskSubmissionResponse run(String jobId, UserInfo user, TaskSubmissionRequest request, AsyncJobProgressCallback jobProgressCallback) {
		// The user carries the start request's CallersContext, in which submit finds a run's access token and the
		// request's traceparent
		return new TaskSubmissionResponse().setRun(taskRunManager.submit(user, request));
	}
}
