package org.sagebionetworks.repo.service;

import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.curation.CurationTaskManager;
import org.sagebionetworks.repo.manager.curation.TaskExecutorManager;
import org.sagebionetworks.repo.manager.curation.TaskRunManager;
import org.sagebionetworks.repo.model.UserInfo;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class CurationTaskServiceImpl implements CurationTaskService {

    private final CurationTaskManager curationTaskManager;
    private final TaskExecutorManager taskExecutorManager;
    private final TaskRunManager taskRunManager;
    private final UserManager userManager;

    @Autowired
    public CurationTaskServiceImpl(
            CurationTaskManager curationTaskManager,
            TaskExecutorManager taskExecutorManager,
            TaskRunManager taskRunManager,
            UserManager userManager
    ) {
        this.curationTaskManager = curationTaskManager;
        this.taskExecutorManager = taskExecutorManager;
        this.taskRunManager = taskRunManager;
        this.userManager = userManager;
    }

    @Override
    public CurationTask createCurationTask(Long userId, CurationTask toCreate) {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.createCurationTask(userInfo, toCreate);
    }

    @Override
    public CurationTask updateCurationTask(Long userId, CurationTask toUpdate) throws NotFoundException {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.updateCurationTask(userInfo, toUpdate);
    }

    @Override
    public CurationTask getCurationTask(Long userId, Long taskId) {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.getCurationTask(userInfo, taskId);
    }

    @Override
    public void deleteCurationTask(Long userId, Long taskId) throws NotFoundException {
        UserInfo userInfo = userManager.getUserInfo(userId);
        curationTaskManager.deleteCurationTask(userInfo, taskId);
    }

    @Override
    public ListCurationTaskResponse getCurationTasks(Long userId, ListCurationTaskRequest request) {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.getCurationTasks(userInfo, request);
    }

    @Override
    public TaskStatus getTaskStatus(Long userId, Long taskId) {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.getTaskStatus(userInfo, taskId);
    }

    @Override
    public TaskStatus updateTaskStatus(Long userId, Long taskId, TaskStatus statusUpdate) {
        UserInfo userInfo = userManager.getUserInfo(userId);
        return curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate);
    }

    @Override
    public TaskExecutorRegistration createTaskExecutor(Long userId, TaskExecutorRegistration registration) {
        return taskExecutorManager.create(userManager.getUserInfo(userId), registration);
    }

    @Override
    public TaskExecutorRegistration getTaskExecutor(Long userId, String executorId) {
        return taskExecutorManager.get(userManager.getUserInfo(userId), executorId);
    }

    @Override
    public ListTaskExecutorResponse listTaskExecutors(Long userId, ListTaskExecutorRequest request) {
        return taskExecutorManager.list(userManager.getUserInfo(userId), request);
    }

    @Override
    public TaskExecutorRegistration updateTaskExecutor(Long userId, TaskExecutorRegistration registration) {
        return taskExecutorManager.update(userManager.getUserInfo(userId), registration);
    }

    @Override
    public void deleteTaskExecutor(Long userId, String executorId) {
        taskExecutorManager.delete(userManager.getUserInfo(userId), executorId);
    }

    @Override
    public TaskRun submitToCurationTask(Long userId, Long taskId, TaskSubmissionRequest request) {
        return taskRunManager.submit(userManager.getUserInfo(userId), taskId, request);
    }

    @Override
    public TaskRun startTaskRun(Long userId, Long taskId) {
        return taskRunManager.start(userManager.getUserInfo(userId), taskId);
    }

    @Override
    public TaskRunContext getTaskRunContext(Long userId, Long taskId, Long runId) {
        return taskRunManager.getRunContext(userManager.getUserInfo(userId), taskId, runId);
    }

    @Override
    public ListTaskRunResponse listTaskRuns(Long userId, Long taskId, ListTaskRunRequest request) {
        return taskRunManager.listRuns(userManager.getUserInfo(userId), taskId, request);
    }

    @Override
    public TaskRun updateTaskRunStatus(Long userId, Long taskId, Long runId, TaskRunStatusRequest request) {
        return taskRunManager.updateStatus(userManager.getUserInfo(userId), taskId, runId, request);
    }

    @Override
    public TaskRun completeTaskRun(Long userId, Long taskId, Long runId, TaskRunCompleteRequest request) {
        return taskRunManager.complete(userManager.getUserInfo(userId), taskId, runId, request);
    }

    @Override
    public ListTaskRunEventResponse listTaskRunEvents(Long userId, Long taskId, Long runId, ListTaskRunEventRequest request) {
        return taskRunManager.listEvents(userManager.getUserInfo(userId), taskId, runId, request);
    }

    @Override
    public ListTaskRunResponse listAllTaskRuns(Long userId, ListTaskRunRequest request) {
        return taskRunManager.listAllRuns(userManager.getUserInfo(userId), request);
    }

    @Override
    public TaskRun cancelTaskRun(Long userId, Long taskId, Long runId) {
        return taskRunManager.cancel(userManager.getUserInfo(userId), taskId, runId);
    }
}
