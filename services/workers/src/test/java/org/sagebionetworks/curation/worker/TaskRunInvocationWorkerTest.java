package org.sagebionetworks.curation.worker;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.curation.TaskRunManager;
import org.sagebionetworks.util.progress.ProgressCallback;

@ExtendWith(MockitoExtension.class)
public class TaskRunInvocationWorkerTest {

	@Mock
	private TaskRunManager mockTaskRunManager;
	@Mock
	private ProgressCallback mockProgressCallback;

	@InjectMocks
	private TaskRunInvocationWorker worker;

	@Test
	public void testRunWithProgressCallback() {
		// call under test
		worker.run(mockProgressCallback);

		verify(mockTaskRunManager).invokeDueRuns();
		verifyNoInteractions(mockProgressCallback);
	}
}
