package org.sagebionetworks.curation.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.curation.TaskRunManager;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionAttestation;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionResponse;
import org.sagebionetworks.repo.model.dao.asynch.AsyncJobProgressCallback;

@ExtendWith(MockitoExtension.class)
public class TaskSubmissionWorkerTest {

	@Mock
	private TaskRunManager mockTaskRunManager;
	@Mock
	private AsyncJobProgressCallback mockCallback;
	@InjectMocks
	private TaskSubmissionWorker worker;

	private final UserInfo user = new UserInfo(false, 201L, AuthorizationConstants.DEFAULT_REALM_ID);
	private final TaskSubmissionRequest request = new TaskSubmissionRequest().setTaskId(987L).setSidecarFileHandleId("fh-1")
			.setAttestation(new TaskSubmissionAttestation().setAccepted(true).setTextVersion("v1"));

	@Test
	public void testGetRequestTypeWithSubmissionWorker() {
		// call under test
		assertEquals(TaskSubmissionRequest.class, worker.getRequestType());
	}

	@Test
	public void testGetResponseTypeWithSubmissionWorker() {
		// call under test
		assertEquals(TaskSubmissionResponse.class, worker.getResponseType());
	}

	@Test
	public void testRunWithValidSubmission() {
		TaskRun run = new TaskRun().setRunId(444L).setTaskId(987L).setState(TaskRunState.PENDING).setBatchId("batch-1");
		when(mockTaskRunManager.submit(user, request)).thenReturn(run);

		// call under test
		TaskSubmissionResponse response = worker.run("job-1", user, request, mockCallback);

		assertEquals(new TaskSubmissionResponse().setRun(run), response);
	}

	@Test
	public void testRunWithInvalidSidecar() {
		when(mockTaskRunManager.submit(user, request))
				.thenThrow(new IllegalArgumentException("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1: required key [fileName] not found"));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> worker.run("job-1", user, request, mockCallback)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1: required key [fileName] not found", message);
	}
}
