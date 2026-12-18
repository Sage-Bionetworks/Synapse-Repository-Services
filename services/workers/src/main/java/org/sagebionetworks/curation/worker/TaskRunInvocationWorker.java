package org.sagebionetworks.curation.worker;

import org.sagebionetworks.repo.manager.curation.TaskRunManager;
import org.sagebionetworks.util.progress.ProgressCallback;
import org.sagebionetworks.util.progress.ProgressingRunner;
import org.springframework.stereotype.Service;

/**
 * Invokes the executors of the curation task runs that are due.
 */
@Service
public class TaskRunInvocationWorker implements ProgressingRunner {

	private final TaskRunManager taskRunManager;

	public TaskRunInvocationWorker(TaskRunManager taskRunManager) {
		this.taskRunManager = taskRunManager;
	}

	@Override
	public void run(ProgressCallback progressCallback) {
		taskRunManager.invokeDueRuns();
	}

}
