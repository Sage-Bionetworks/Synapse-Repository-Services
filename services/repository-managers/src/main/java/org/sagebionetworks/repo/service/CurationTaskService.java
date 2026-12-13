package org.sagebionetworks.repo.service;

import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.ListCurationTaskRequest;
import org.sagebionetworks.repo.model.curation.ListCurationTaskResponse;
import org.sagebionetworks.repo.model.curation.TaskStatus;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorResponse;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunEventRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunEventResponse;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunResponse;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunCompleteRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskRunContext;
import org.sagebionetworks.repo.model.curation.execution.TaskRunStatusRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.web.NotFoundException;

public interface CurationTaskService {

    CurationTask createCurationTask(Long userId, CurationTask toCreate);

    CurationTask updateCurationTask(Long userId, CurationTask toUpdate)
            throws NotFoundException;

    CurationTask getCurationTask(Long userId, Long taskId);

    void deleteCurationTask(Long userId, Long taskId) throws NotFoundException;

    ListCurationTaskResponse getCurationTasks(Long userId, ListCurationTaskRequest request);

    TaskStatus getTaskStatus(Long userId, Long taskId);

    TaskStatus updateTaskStatus(Long userId, Long taskId, TaskStatus statusUpdate);

    TaskExecutorRegistration createTaskExecutor(Long userId, TaskExecutorRegistration registration);

    TaskExecutorRegistration getTaskExecutor(Long userId, String executorId);

    ListTaskExecutorResponse listTaskExecutors(Long userId, ListTaskExecutorRequest request);

    TaskExecutorRegistration updateTaskExecutor(Long userId, TaskExecutorRegistration registration);

    void deleteTaskExecutor(Long userId, String executorId);

    TaskRun submitToCurationTask(Long userId, Long taskId, TaskSubmissionRequest request);

    TaskRun startTaskRun(Long userId, Long taskId);

    TaskRunContext getTaskRunContext(Long userId, Long taskId, Long runId);

    ListTaskRunResponse listTaskRuns(Long userId, Long taskId, ListTaskRunRequest request);

    TaskRun updateTaskRunStatus(Long userId, Long taskId, Long runId, TaskRunStatusRequest request);

    TaskRun completeTaskRun(Long userId, Long taskId, Long runId, TaskRunCompleteRequest request);

    ListTaskRunEventResponse listTaskRunEvents(Long userId, Long taskId, Long runId, ListTaskRunEventRequest request);

    ListTaskRunResponse listAllTaskRuns(Long userId, ListTaskRunRequest request);

    TaskRun cancelTaskRun(Long userId, Long taskId, Long runId);
}
