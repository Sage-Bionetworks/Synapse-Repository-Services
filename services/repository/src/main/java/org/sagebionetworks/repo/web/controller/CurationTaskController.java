package org.sagebionetworks.repo.web.controller;

import static org.sagebionetworks.repo.model.oauth.OAuthScope.modify;
import static org.sagebionetworks.repo.model.oauth.OAuthScope.view;

import java.io.IOException;

import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.DatastoreException;
import org.sagebionetworks.repo.model.InvalidModelException;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.asynch.AsyncJobId;
import org.sagebionetworks.repo.model.asynch.AsynchronousJobStatus;
import org.sagebionetworks.repo.model.curation.ComputeTaskExecutionRequest;
import org.sagebionetworks.repo.model.curation.ComputeTaskExecutionResponse;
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
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionResponse;
import org.sagebionetworks.repo.service.AsynchronousJobServices;
import org.sagebionetworks.repo.service.CurationTaskService;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.repo.web.RequiredScope;
import org.sagebionetworks.repo.web.UrlHelpers;
import org.sagebionetworks.repo.web.rest.doc.ControllerInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The Curation Task services are used to manage <a href="${org.sagebionetworks.repo.model.curation.CurationTask}">Curation Tasks</a>.
 * Curation tasks are used to guide data contributors through the process of contributing data or metadata in Synapse.
 */
@ControllerInfo(displayName = "Curation Task Services", path = "repo/v1")
@Controller
@RequestMapping(UrlHelpers.REPO_PATH)
public class CurationTaskController {

    @Autowired
    CurationTaskService service;

    @Autowired
    AsynchronousJobServices asynchronousJobServices;

    /**
     * Create a CurationTask associated with a project.
     *
     * @param userId
     * @param curationTask the CurationTask to create
     * @return
     * @throws DatastoreException
     * @throws UnauthorizedException
     * @throws NotFoundException
     * @throws InvalidModelException
     * @throws IOException
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.CREATED)
    @RequestMapping(value = UrlHelpers.CURATION_TASK, method = RequestMethod.POST)
    public @ResponseBody
    CurationTask createCurationTask(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @RequestBody CurationTask curationTask) throws DatastoreException, UnauthorizedException, NotFoundException, InvalidModelException, IOException {
        return service.createCurationTask(userId, curationTask);
    }

    /**
     * Get a CurationTask by its ID.
     *
     * @param userId
     * @param taskId the CurationTask to retrieve
     * @return
     * @throws DatastoreException
     * @throws UnauthorizedException
     * @throws NotFoundException
     * @throws InvalidModelException
     * @throws IOException
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_ID, method = RequestMethod.GET)
    public @ResponseBody
    CurationTask getCurationTask(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId) throws DatastoreException, UnauthorizedException, NotFoundException, InvalidModelException, IOException {
        return service.getCurationTask(userId, taskId);
    }

    /**
     * Update a CurationTask.
     *
     * @param userId
     * @param curationTask the CurationTask to update
     * @return
     * @throws DatastoreException
     * @throws UnauthorizedException
     * @throws NotFoundException
     * @throws InvalidModelException
     * @throws IOException
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_ID, method = RequestMethod.PUT)
    public @ResponseBody
    CurationTask updateCurationTask(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId, @RequestBody CurationTask curationTask) throws DatastoreException, UnauthorizedException, NotFoundException, InvalidModelException, IOException {
        return service.updateCurationTask(userId, curationTask);
    }

    /**
     * Delete a CurationTask.
     *
     * @param userId
     * @param taskId the CurationTask to delete
     * @return
     * @throws DatastoreException
     * @throws UnauthorizedException
     * @throws NotFoundException
     * @throws InvalidModelException
     * @throws IOException
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_ID, method = RequestMethod.DELETE)
    public @ResponseBody
    void deleteCurationTask(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId) throws DatastoreException, UnauthorizedException, NotFoundException, InvalidModelException {
        service.deleteCurationTask(userId, taskId);
    }



    /**
     * Get a list of CurationTasks.
     *
     * @param userId
     * @param request the request to specify which CurationTasks to retrieve
     * @return
     * @throws DatastoreException
     * @throws UnauthorizedException
     * @throws NotFoundException
     * @throws InvalidModelException
     * @throws IOException
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_LIST, method = RequestMethod.POST)
    public @ResponseBody
    ListCurationTaskResponse getListOfCurationTasks(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @RequestBody ListCurationTaskRequest request) throws DatastoreException, UnauthorizedException, NotFoundException, InvalidModelException, IOException {
        return service.getCurationTasks(userId, request);
    }

    /**
     * Get the current status of a CurationTask. This is useful for fetching a fresh etag after
     * a conflicting update (409).
     *
     * @param userId
     * @param taskId the ID of the CurationTask
     * @return the current TaskStatus
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_STATUS, method = RequestMethod.GET)
    public @ResponseBody
    TaskStatus getTaskStatus(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId) {
        return service.getTaskStatus(userId, taskId);
    }

    /**
     * Update the status of a CurationTask. The caller must have UPDATE access on the task's project
     * or be an assignee of the task.
     *
     * @param userId
     * @param taskId the ID of the CurationTask
     * @param taskStatus the updated TaskStatus including the new state and etag
     * @return the updated TaskStatus
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_STATUS, method = RequestMethod.PUT)
    public @ResponseBody
    TaskStatus updateTaskStatus(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @RequestBody TaskStatus taskStatus) {
        return service.updateTaskStatus(userId, taskId, taskStatus);
    }

    /**
     * Start an asynchronous job to execute the automated computation for a curation task.
     * The task must be in NOT_STARTED state and have ExecutableTaskExecutionDetails.
     * The caller must be an assignee of the task or have UPDATE access on the task's project.
     *
     * @param userId
     * @param taskId the ID of the CurationTask to execute
     * @return an AsyncJobId token to poll for results
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.CREATED)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_EXECUTE_ASYNC_START, method = RequestMethod.POST)
    public @ResponseBody
    AsyncJobId startTaskExecution(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId) {
        ComputeTaskExecutionRequest request = new ComputeTaskExecutionRequest();
        request.setTaskId(taskId);
        AsynchronousJobStatus job = asynchronousJobServices.startJob(userId, request);
        AsyncJobId asyncJobId = new AsyncJobId();
        asyncJobId.setToken(job.getJobId());
        return asyncJobId;
    }

    /**
     * Get the result of a task execution job.
     *
     * @param userId
     * @param taskId the ID of the CurationTask
     * @param asyncToken the token returned by startTaskExecution
     * @return the execution response
     * @throws Throwable
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_EXECUTE_ASYNC_GET, method = RequestMethod.GET)
    public @ResponseBody
    ComputeTaskExecutionResponse getTaskExecutionResult(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable String asyncToken) throws Throwable {
        AsynchronousJobStatus jobStatus = asynchronousJobServices.getJobStatusAndThrow(userId, asyncToken);
        return (ComputeTaskExecutionResponse) jobStatus.getResponseBody();
    }

    /**
     * Register an executor: a verified OAuth client that runs curation tasks. Synapse invokes the executor with a
     * single-use subject token, which the executor exchanges at the OAuth token endpoint for an access token bound to
     * one <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a>. The client must have an
     * <a href="${org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy}">OAuthClientTokenExchangePolicy</a>
     * that allows execution consent; its maxScopes are the scopes of the run's tokens. Only the Access and Compliance
     * Team or an administrator may register an executor.
     *
     * @param userId
     * @param registration the executor's registration. Exactly one of endpointUrl and launch is set.
     * @return the created registration
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.CREATED)
    @RequestMapping(value = UrlHelpers.CURATION_EXECUTOR, method = RequestMethod.POST)
    public @ResponseBody
    TaskExecutorRegistration createTaskExecutor(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @RequestBody TaskExecutorRegistration registration) {
        return service.createTaskExecutor(userId, registration);
    }

    /**
     * Get an executor's registration. Any authenticated user may get it.
     *
     * @param userId
     * @param executorId the ID of the executor
     * @return the registration
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_EXECUTOR_ID, method = RequestMethod.GET)
    public @ResponseBody
    TaskExecutorRegistration getTaskExecutor(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable String executorId) {
        return service.getTaskExecutor(userId, executorId);
    }

    /**
     * List every executor registration, a page at a time, ordered by executorId. Any authenticated user may list
     * them; an anonymous caller gets 403.
     *
     * @param userId
     * @param request the nextPageToken of the previous page, or none for the first page
     * @return a page of registrations and the token for the next page, absent on the last page
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_EXECUTOR_LIST, method = RequestMethod.POST)
    public @ResponseBody
    ListTaskExecutorResponse listTaskExecutors(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @RequestBody ListTaskExecutorRequest request) {
        return service.listTaskExecutors(userId, request);
    }

    /**
     * Replace an executor's registration. The executor's OAuth client cannot change, and must still have an
     * <a href="${org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy}">OAuthClientTokenExchangePolicy</a>
     * that allows execution consent. Only the Access and Compliance Team or an administrator may update a
     * registration.
     *
     * @param userId
     * @param executorId the ID of the executor
     * @param registration the new registration
     * @return the updated registration
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_EXECUTOR_ID, method = RequestMethod.PUT)
    public @ResponseBody
    TaskExecutorRegistration updateTaskExecutor(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable String executorId,
            @RequestBody TaskExecutorRegistration registration) {
        registration.setExecutorId(executorId);
        return service.updateTaskExecutor(userId, registration);
    }

    /**
     * Delete an executor's registration and revoke every refresh token of its OAuth client, with the access tokens
     * they issued. Runs of the executor that have not started then need attention, and runs that have started can no
     * longer report their status or complete. Only the Access and Compliance Team or an administrator may delete a
     * registration.
     *
     * @param userId
     * @param executorId the ID of the executor
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequestMapping(value = UrlHelpers.CURATION_EXECUTOR_ID, method = RequestMethod.DELETE)
    public void deleteTaskExecutor(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable String executorId) {
        service.deleteTaskExecutor(userId, executorId);
    }

    /**
     * Start an asynchronous job that submits a batch's sidecar to an Upload Task. The caller must be the task's
     * assignee, or a member of the assignee team, and must have uploaded the sidecar. The sidecar, decoded by its
     * Content-Encoding, must be a JSON object of at most 1 GiB (2^30 bytes), and at most 100 times its recorded size,
     * that has a batchId that matches ^[A-Za-z0-9._:-]+$. The job validates the whole sidecar against the task's
     * sidecarSchemaId before any run starts, and a failed job names the first invalid entry by its JSON pointer. Each
     * entry of a top-level array the schema's properties declare with items, and that no other keyword constrains as a
     * whole, is validated on its own and must be at most 1 MiB, as must the rest of the sidecar. A batchId whose next
     * task's dataType differs only by case from that of a task in the project is refused. A valid sidecar is stored as
     * a FileEntity, named by the sidecar's file name, in the task's submissions folder; a sidecar with the same name is
     * stored as a new version. When the task has an attestationTextVersion, the attestation must accept that version.
     * A valid submission creates a PENDING
     * <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> of the task's executor,
     * which Synapse then invokes. A submission that fails any check creates no run. The run's traceparent is the start
     * request's <a href="https://www.w3.org/TR/trace-context/#traceparent-header">W3C traceparent</a> header,
     * downgraded to version 00; an absent or invalid header starts a new trace, and is never an error. Get the result
     * with
     * <a href="${GET.curation.task.taskId.submission.async.get.asyncToken}">GET /curation/task/{taskId}/submission/async/get/{asyncToken}</a>.
     *
     * @param userId
     * @param taskId the ID of the Upload Task
     * @param request the sidecar's file handle and the contributor's attestation
     * @return an AsyncJobId token to poll for the result
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.CREATED)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_SUBMISSION_ASYNC_START, method = RequestMethod.POST)
    public @ResponseBody
    AsyncJobId startTaskSubmission(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @RequestBody TaskSubmissionRequest request) {
        request.setTaskId(taskId);
        AsynchronousJobStatus job = asynchronousJobServices.startJob(userId, request);
        AsyncJobId asyncJobId = new AsyncJobId();
        asyncJobId.setToken(job.getJobId());
        return asyncJobId;
    }

    /**
     * Get the result of a submission job: the PENDING
     * <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> that the submission created.
     *
     * @param userId
     * @param taskId the ID of the Upload Task
     * @param asyncToken the token returned by the start of the submission
     * @return the submission's run
     * @throws Throwable
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_SUBMISSION_ASYNC_GET, method = RequestMethod.GET)
    public @ResponseBody
    TaskSubmissionResponse getTaskSubmissionResult(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable String asyncToken) throws Throwable {
        AsynchronousJobStatus jobStatus = asynchronousJobServices.getJobStatusAndThrow(userId, asyncToken);
        return (TaskSubmissionResponse) jobStatus.getResponseBody();
    }

    /**
     * Start a run of an External Execution task. Only the task's run-as user may start it, with their own credentials
     * rather than a run's access token. The new
     * <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> has trigger MANUAL and is
     * PENDING until Synapse invokes the task's executor.
     * The run's traceparent is the request's
     * <a href="https://www.w3.org/TR/trace-context/#traceparent-header">W3C traceparent</a> header, downgraded to
     * version 00; an absent or invalid header starts a new trace, and is never an error.
     *
     * @param userId
     * @param taskId the ID of the External Execution task
     * @return the PENDING run
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.CREATED)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN, method = RequestMethod.POST)
    public @ResponseBody
    TaskRun startTaskRun(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId) {
        return service.startTaskRun(userId, taskId);
    }

    /**
     * Get a <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> and its task. An
     * access token bound to a run may get only that run. Any other caller needs READ on the task's project, or to be a
     * member of the Access and Compliance Team.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param runId the ID of the run
     * @return the run and its task
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_ID, method = RequestMethod.GET)
    public @ResponseBody
    TaskRunContext getTaskRunContext(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable Long runId) {
        return service.getTaskRunContext(userId, taskId, runId);
    }

    /**
     * List a task's <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRuns</a>, a page at a
     * time, newest first, optionally only those in one state. The caller needs READ on the task's project, or to be a
     * member of the Access and Compliance Team. An access token bound to a run may read only that run, so it gets 403
     * here, as does any other caller without READ. A task that does not exist gets 404.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param request the state to list, or none for every state; the limit of the first page; and the nextPageToken
     *                of the previous page, or none for the first page
     * @return a page of the task's runs and the token for the next page, absent on the last page
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_LIST, method = RequestMethod.POST)
    public @ResponseBody
    ListTaskRunResponse listTaskRuns(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @RequestBody ListTaskRunRequest request) {
        return service.listTaskRuns(userId, taskId, request);
    }

    /**
     * List every task's <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRuns</a>, a page at
     * a time, newest first, optionally only those in one state. Only the Access and Compliance Team or an administrator
     * may list them; any other caller, and an access token bound to a run, gets 403.
     *
     * @param userId
     * @param request the state to list, or none for every state; the limit of the first page; and the nextPageToken
     *                of the previous page, or none for the first page
     * @return a page of runs and the token for the next page, absent on the last page
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_RUN_LIST, method = RequestMethod.POST)
    public @ResponseBody
    ListTaskRunResponse listAllTaskRuns(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @RequestBody ListTaskRunRequest request) {
        return service.listAllTaskRuns(userId, request);
    }

    /**
     * Report the progress of a RUNNING <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a>.
     * Only the run's own access token may call this; any other caller gets 403, and a run that is not RUNNING gets 409.
     * A RUNNING run that does not change for its heartbeatSeconds, 600 by default, goes to NEEDS_ATTENTION and loses
     * its tokens, so an executor reports at least that often; a report that changes neither the progress nor the message
     * still counts.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param runId the ID of the run
     * @param request the run's progress, from 0 to 100, and a short message
     * @return the updated run
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_STATUS, method = RequestMethod.PUT)
    public @ResponseBody
    TaskRun updateTaskRunStatus(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable Long runId,
            @RequestBody TaskRunStatusRequest request) {
        return service.updateTaskRunStatus(userId, taskId, runId, request);
    }

    /**
     * Complete a RUNNING <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> with its
     * outcome. Only the run's own access token may call this; any other caller gets 403, and a run that is not RUNNING
     * gets 409. The outcome cannot be CANCELLED, which only the Access and Compliance Team's cancel sets. A
     * resultFileHandleId must name a file uploaded by the run-as user. Completion revokes the run's tokens, so a
     * retried completion gets 401, which an executor treats as done. When the outcome is SUCCEEDED, the
     * nextTaskTemplate of an Upload Task creates the next task, with a run of its own, once per batch; a next task that
     * cannot be created leaves the run COMPLETED with a NEXT_TASK_FAILED event, and the run-as user and the task's
     * onErrorNotifyPrincipalId are messaged.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param runId the ID of the run
     * @param request the run's outcome and optional result file
     * @return the COMPLETED run
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_COMPLETE, method = RequestMethod.POST)
    public @ResponseBody
    TaskRun completeTaskRun(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable Long runId,
            @RequestBody TaskRunCompleteRequest request) {
        return service.completeTaskRun(userId, taskId, runId, request);
    }

    /**
     * Cancel a <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a> that is not
     * COMPLETED: the run becomes COMPLETED with the outcome CANCELLED, and its tokens are revoked, so its executor can
     * no longer act for the run-as user. A cancelled run starts no next task. Only the Access and Compliance Team or an
     * administrator may cancel a run; any other caller, and an access token bound to a run, gets 403. A run that is not
     * one of the task's runs gets 404, and a COMPLETED run gets 409.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param runId the ID of the run
     * @return the cancelled run
     */
    @RequiredScope({view, modify})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_CANCEL, method = RequestMethod.POST)
    public @ResponseBody
    TaskRun cancelTaskRun(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable Long runId) {
        return service.cancelTaskRun(userId, taskId, runId);
    }

    /**
     * List the <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRunEvent}">TaskRunEvents</a> of a
     * <a href="${org.sagebionetworks.repo.model.curation.execution.TaskRun}">TaskRun</a>, a page at a time, oldest
     * first: its creation, each invocation attempt with the executor's HTTP status, the token exchange, each status
     * report that changed the run's progress or message, a move to NEEDS_ATTENTION with its reason, the completion with
     * its outcome or the Access and Compliance Team's cancel, a next task that could not be created, and the revocation
     * of its tokens. The history is append-only, and is deleted with the run's task.
     * The caller needs READ on the task's project, or to be a member of the Access and Compliance Team. An access
     * token bound to a run gets 403, as does any other caller without READ. A task that does not exist, or a run that
     * is not one of the task's runs, gets 404.
     *
     * @param userId
     * @param taskId the ID of the task
     * @param runId the ID of the run
     * @param request the nextPageToken of the previous page, or none for the first page
     * @return a page of the run's events and the token for the next page, absent on the last page
     */
    @RequiredScope({view})
    @ResponseStatus(HttpStatus.OK)
    @RequestMapping(value = UrlHelpers.CURATION_TASK_RUN_EVENT_LIST, method = RequestMethod.POST)
    public @ResponseBody
    ListTaskRunEventResponse listTaskRunEvents(
            @RequestParam(value = AuthorizationConstants.USER_ID_PARAM) Long userId,
            @PathVariable Long taskId,
            @PathVariable Long runId,
            @RequestBody ListTaskRunEventRequest request) {
        return service.listTaskRunEvents(userId, taskId, runId, request);
    }
}
