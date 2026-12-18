package org.sagebionetworks.repo.manager.curation;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONObject;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.TraceParent;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.NameConflictException;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunEventRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunEventResponse;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunResponse;
import org.sagebionetworks.repo.model.curation.execution.NextTaskTemplate;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunCompleteRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskRunContext;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunOutcome;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunStatusRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionAttestation;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.auth.UserStatusDao;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.entity.EntityLookupRequest;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs curation tasks on their registered executors: a contributor's submission creates a {@link TaskRun}, the
 * invocation worker hands the executor a single-use subject token, and the executor reports through the run's access
 * token until it completes the run.
 */
@Service
public class TaskRunManager {

	private static final Logger LOG = LogManager.getLogger(TaskRunManager.class);

	static final int MAX_ATTEMPTS = 5;
	static final long BACKOFF_BASE_MS = 10_000L;
	static final long DUE_RUNS_PER_CYCLE = 10L;
	static final long SILENT_RUNS_PER_CYCLE = 10L;
	static final long MIN_HEARTBEAT_SECONDS = 600L;
	static final long DEFAULT_HEARTBEAT_SECONDS = MIN_HEARTBEAT_SECONDS;
	static final long MAX_HEARTBEAT_SECONDS = 86_400L;
	static final String HEARTBEAT_MISSED = "The executor reported no status for the run's heartbeatSeconds, %d seconds.";
	static final String CIRRO_INPUT = "synapse-run://samplesheet.csv";
	static final String ATTEMPTS_USED = "Every invocation attempt failed.";
	static final String CANCELLED_BY_ACT = "Cancelled by ACT.";
	static final String NEXT_TASK_NOT_CREATED = "The run succeeded, but its next task could not be created.";
	static final String NEXT_TASK_NOT_PERMITTED = "The run succeeded, but the run-as user can no longer create the next task in the task's project.";
	static final String NEXT_TASK_DATA_TYPE_TAKEN = "The run succeeded, but a task in the project has a dataType that differs from its next task's only by case.";
	static final BodyHandler<Void> DISCARDING_BODY_HANDLER = BodyHandlers.discarding();
	// An executor verifies and exchanges the subject token before it answers, which takes longer than a webhook's 2 s
	static final Duration INVOCATION_TIMEOUT = Duration.ofSeconds(10);

	// The size of CURATION_TASK.DATA_TYPE
	static final int MAX_DATA_TYPE_LENGTH = 256;
	static final String BATCH_ID_VARIABLE = "${batchId}";

	private static final String SOURCE_ID_VARIABLE = "${sourceId}";
	private static final int NO_ANSWER = -1;

	private final CurationTaskDao curationTaskDao;
	private final CurationTaskManager curationTaskManager;
	private final AuthorizationManager authorizationManager;
	private final TaskRunDao taskRunDao;
	private final TaskExecutorDao taskExecutorDao;
	private final OAuthClientTokenExchangePolicyDao exchangePolicyDao;
	private final OAuthClientDao oauthClientDao;
	private final UserStatusDao userStatusDao;
	private final OpenIDConnectManager openIDConnectManager;
	private final OAuthRefreshTokenDao oauthRefreshTokenDao;
	private final TaskRunNotificationManager taskRunNotificationManager;
	private final FileHandleManager fileHandleManager;
	private final EntityManager entityManager;
	private final SidecarValidator sidecarValidator;
	private final HttpClient webhookHttpClient;
	private final TransactionTemplate readCommitedTransactionTemplate;
	private final Clock clock;
	private final String userAgent;
	private final String tokenIssuer;

	public TaskRunManager(CurationTaskDao curationTaskDao, CurationTaskManager curationTaskManager,
			AuthorizationManager authorizationManager, TaskRunDao taskRunDao, TaskExecutorDao taskExecutorDao,
			OAuthClientTokenExchangePolicyDao exchangePolicyDao, OAuthClientDao oauthClientDao, UserStatusDao userStatusDao,
			OpenIDConnectManager openIDConnectManager, OAuthRefreshTokenDao oauthRefreshTokenDao,
			TaskRunNotificationManager taskRunNotificationManager, FileHandleManager fileHandleManager, EntityManager entityManager,
			SidecarValidator sidecarValidator,
			@Qualifier("webhookHttpClient") HttpClient webhookHttpClient,
			@Qualifier("readCommitedTransactionTemplate") TransactionTemplate readCommitedTransactionTemplate, Clock clock,
			StackConfiguration stackConfiguration) {
		this.curationTaskDao = curationTaskDao;
		this.curationTaskManager = curationTaskManager;
		this.authorizationManager = authorizationManager;
		this.taskRunDao = taskRunDao;
		this.taskExecutorDao = taskExecutorDao;
		this.exchangePolicyDao = exchangePolicyDao;
		this.oauthClientDao = oauthClientDao;
		this.userStatusDao = userStatusDao;
		this.openIDConnectManager = openIDConnectManager;
		this.oauthRefreshTokenDao = oauthRefreshTokenDao;
		this.taskRunNotificationManager = taskRunNotificationManager;
		this.fileHandleManager = fileHandleManager;
		this.entityManager = entityManager;
		this.sidecarValidator = sidecarValidator;
		this.webhookHttpClient = webhookHttpClient;
		this.readCommitedTransactionTemplate = readCommitedTransactionTemplate;
		this.clock = clock;
		this.userAgent = "Synapse-Executor-Invoker/" + stackConfiguration.getStackInstance();
		this.tokenIssuer = stackConfiguration.getStackIssuer();
	}

	/**
	 * A contributor's submission of a batch's sidecar to an Upload Task, which the submission job runs. The whole
	 * sidecar is validated first; then it is stored as a version of a FileEntity in the task's submissions folder, and a
	 * PENDING run of the task's executor is created. A submission that fails any check creates no run. The run keeps
	 * the traceparent of the caller's context, or starts a new trace when the context has none.
	 *
	 * @param request the submission, which names its Upload Task
	 * @throws UnauthorizedException    if the caller is not the task's assignee, did not upload the sidecar, uploaded
	 *                                  it to storage that requires entity authorization, or calls with a run's access
	 *                                  token
	 * @throws IllegalArgumentException if the attestation is not accepted or names another version than the task's
	 *                                  attestationTextVersion, the sidecar's file handle records no size or
	 *                                  one over 1 GiB, the sidecar fails {@link SidecarValidator#validate}, or its
	 *                                  batchId makes the next task's dataType too long, or one that differs only by
	 *                                  case from the dataType of a task in the project
	 */
	public TaskRun submit(UserInfo user, TaskSubmissionRequest request) {
		ValidateArgument.required(user, "user");
		// A submission starts a run, which a run's access token must not do
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot submit to a task.");
		}
		ValidateArgument.required(request, "request");
		Long taskId = request.getTaskId();
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(request.getSidecarFileHandleId(), "sidecarFileHandleId");
		TaskSubmissionAttestation attestation = request.getAttestation();
		ValidateArgument.required(attestation, "attestation");
		ValidateArgument.requirement(Boolean.TRUE.equals(attestation.getAccepted()), "The attestation must be accepted.");
		ValidateArgument.requiredNotBlank(attestation.getTextVersion(), "attestation.textVersion");

		CurationTask task = getTask(taskId);
		if (!(task.getTaskProperties() instanceof UploadTaskProperties upload)) {
			throw new IllegalArgumentException("Only an Upload Task accepts submissions.");
		}
		if (task.getAssigneePrincipalId() == null || !user.getGroups().contains(Long.valueOf(task.getAssigneePrincipalId()))) {
			throw new UnauthorizedException("Only the task's assignee may submit to it.");
		}
		ValidateArgument.requirement(upload.getAttestationTextVersion() == null
				|| upload.getAttestationTextVersion().equals(attestation.getTextVersion()),
				"The attestation must accept version " + upload.getAttestationTextVersion() + " of the attestation text.");
		FileHandle sidecar = fileHandleManager.getRawFileHandleForContentRead(user, request.getSidecarFileHandleId());
		// Refuses a sidecar before reading it; the validator also counts its decoded bytes, which the recorded size does not bound
		ValidateArgument.requirement(sidecar.getContentSize() != null && sidecar.getContentSize() <= SidecarValidator.MAX_SIDECAR_BYTES,
				"The sidecar must be at most " + SidecarValidator.MAX_SIDECAR_BYTES + " bytes.");
		// No transaction is held while the sidecar streams, which can take minutes
		String batchId = sidecarValidator.validate(upload.getSidecarSchemaId(), sidecar.getId(), sidecar.getContentSize());
		if (upload.getNextTaskTemplate() != null) {
			validateNextDataType(task, getNextDataType(upload, batchId));
		}

		return readCommitedTransactionTemplate.execute(status -> {
			FileEntity stored = storeSidecar(user, upload.getSubmissionsFolderId(), sidecar);
			return createRun(new TaskRun()
					.setTaskId(taskId)
					.setTrigger(TaskRunTrigger.SUBMISSION)
					.setSubmittedBy(user.getId().toString())
					.setRunAs(upload.getRunAsPrincipalId().toString())
					.setExecutorId(upload.getExecutorId())
					.setSubmissionEntityId(stored.getId())
					.setSubmissionVersionNumber(stored.getVersionNumber())
					.setBatchId(batchId)
					.setAttestationTextVersion(attestation.getTextVersion())
					.setHeartbeatSeconds(heartbeatOrDefault(upload.getHeartbeatSeconds()))
					.setTraceparent(getTraceparent(user)), TaskRunEventType.SUBMITTED);
		});
	}

	/**
	 * The run-as user's start of a run of an External Execution task. The run is PENDING until the invocation worker
	 * reaches the task's executor. The run keeps the traceparent of the caller's context, or starts a new trace when the
	 * context has none.
	 *
	 * @throws UnauthorizedException if the caller is not the task's run-as user, or calls with a run's access token
	 */
	@WriteTransaction
	public TaskRun start(UserInfo user, Long taskId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		CurationTask task = getTask(taskId);
		if (!(task.getTaskProperties() instanceof ExternalExecutionTaskProperties external)) {
			throw new IllegalArgumentException("Only an External Execution task can be started.");
		}
		if (!user.getId().equals(external.getRunAsPrincipalId())) {
			throw new UnauthorizedException("Only the task's run-as user may start it.");
		}
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot start a run.");
		}
		return createRun(new TaskRun()
				.setTaskId(taskId)
				.setTrigger(TaskRunTrigger.MANUAL)
				.setSubmittedBy(user.getId().toString())
				.setRunAs(user.getId().toString())
				.setExecutorId(external.getExecutorId())
				.setHeartbeatSeconds(heartbeatOrDefault(external.getHeartbeatSeconds()))
				.setTraceparent(getTraceparent(user)), TaskRunEventType.STARTED);
	}

	/**
	 * @return the traceparent of the caller's request, or a new trace for a UserInfo built outside a request
	 */
	private static String getTraceparent(UserInfo user) {
		return TraceParent.validOrNew(user.getContext().getTraceparent());
	}

	/**
	 * Moves each RUNNING run that has not changed for its heartbeatSeconds to NEEDS_ATTENTION, then invokes the executor
	 * of each run that is due. No transaction is held during an executor's HTTP request.
	 */
	public void invokeDueRuns() {
		Date now = clock.now();
		timeOutSilentRuns(now);
		for (Long runId : taskRunDao.getDueRunIds(now, DUE_RUNS_PER_CYCLE)) {
			// An interrupted send returns at once, which would use up an attempt without an invocation
			if (Thread.currentThread().isInterrupted()) {
				return;
			}
			try {
				invoke(runId);
			} catch (RuntimeException e) {
				// The class alone, as a message could carry request details.
				LOG.warn("Invocation of run {} failed with {}", runId, e.getClass().getName());
			}
		}
	}

	/**
	 * Get a run and its task. A caller with a run's access token may get only that run; any other caller needs READ on
	 * the task's project, or to be in the Access and Compliance Team.
	 */
	public TaskRunContext getRunContext(UserInfo user, Long taskId, Long runId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		if (isActingForClient(user)) {
			checkBoundTo(user, taskId, runId);
			return new TaskRunContext().setRun(getRun(runId)).setTask(getTask(taskId));
		}
		CurationTask task = getTaskForReaderOrACT(user, taskId);
		return new TaskRunContext().setRun(getRunOfTask(taskRunDao.get(runId).orElse(null), taskId, runId)).setTask(task);
	}

	/**
	 * A page of the task's runs, newest first, in the request's state if it has one. The caller needs READ on the task's
	 * project, or to be in the Access and Compliance Team.
	 *
	 * @throws IllegalArgumentException if the limit is not from 1 to 50
	 * @throws UnauthorizedException    if the caller lacks both, or calls with a run's access token, which may read
	 *                                  only its own run
	 * @throws NotFoundException        if the task does not exist
	 */
	public ListTaskRunResponse listRuns(UserInfo user, Long taskId, ListTaskRunRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(request, "request");
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot list a task's runs.");
		}
		NextPageToken token = getPageToken(request);
		// 404 for a task that does not exist
		getTaskForReaderOrACT(user, taskId);
		return listPage(taskId, request.getState(), token);
	}

	/**
	 * A page of every task's runs, newest first, in the request's state if it has one, for the Access and Compliance
	 * Team or an administrator.
	 *
	 * @throws IllegalArgumentException if the limit is not from 1 to 50
	 * @throws UnauthorizedException    if the caller is in neither, or calls with a run's access token
	 */
	public ListTaskRunResponse listAllRuns(UserInfo user, ListTaskRunRequest request) {
		TaskExecutorManager.checkACTOrAdmin(authorizationManager, user, "list every run");
		ValidateArgument.required(request, "request");
		return listPage(null, request.getState(), getPageToken(request));
	}

	private static NextPageToken getPageToken(ListTaskRunRequest request) {
		long limit = request.getLimit() == null ? NextPageToken.DEFAULT_LIMIT : request.getLimit();
		ValidateArgument.requirement(limit >= 1 && limit <= NextPageToken.MAX_LIMIT, "limit must be from 1 to " + NextPageToken.MAX_LIMIT + ".");
		return new NextPageToken(request.getNextPageToken(), limit, NextPageToken.MAX_LIMIT);
	}

	/**
	 * @param taskId the task whose runs to list, or null for every task's
	 * @param state  the state of the runs to list, or null for every state
	 */
	private ListTaskRunResponse listPage(Long taskId, TaskRunState state, NextPageToken token) {
		List<TaskRun> page = taskRunDao.list(taskId, state, token.getLimitForQuery(), token.getOffset());
		return new ListTaskRunResponse().setPage(page).setNextPageToken(token.getNextPageTokenForCurrentResults(page));
	}

	/**
	 * A page of a run's events, oldest first. The caller needs READ on the task's project, or to be in the Access and
	 * Compliance Team.
	 *
	 * @throws UnauthorizedException if the caller lacks both, or calls with a run's access token
	 * @throws NotFoundException     if the task does not exist, or the run is not one of its runs
	 */
	public ListTaskRunEventResponse listEvents(UserInfo user, Long taskId, Long runId, ListTaskRunEventRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		ValidateArgument.required(request, "request");
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot list a run's events.");
		}
		getTaskForReaderOrACT(user, taskId);
		getRunOfTask(taskRunDao.get(runId).orElse(null), taskId, runId);
		NextPageToken token = new NextPageToken(request.getNextPageToken());
		List<TaskRunEvent> page = taskRunDao.listEvents(runId, token.getLimitForQuery(), token.getOffset());
		return new ListTaskRunEventResponse().setPage(page).setNextPageToken(token.getNextPageTokenForCurrentResults(page));
	}

	/**
	 * The executor's heartbeat for a RUNNING run, authorized by the run's access token alone. A status that changes the
	 * run's progress or message is recorded as a STATUS_REPORTED event.
	 *
	 * @throws NameConflictException if the run is not RUNNING
	 */
	@WriteTransaction
	public TaskRun updateStatus(UserInfo user, Long taskId, Long runId, TaskRunStatusRequest request) {
		ValidateArgument.required(request, "request");
		Long progress = request.getProgress();
		ValidateArgument.requirement(progress == null || (progress >= 0 && progress <= 100), "progress must be from 0 to 100.");
		TaskRun run = getRunningRunForUpdate(user, taskId, runId);
		// An executor reports far more often than its progress changes, and the history keeps only the changes
		boolean changed = !Objects.equals(progress, run.getProgress()) || !Objects.equals(request.getMessage(), run.getMessage());
		TaskRun reported = taskRunDao.update(run.setProgress(progress).setMessage(request.getMessage()));
		if (changed) {
			taskRunDao.addEvent(event(runId, TaskRunEventType.STATUS_REPORTED).setPrincipalId(user.getId().toString())
					.setMessage(request.getMessage()));
		}
		return reported;
	}

	/**
	 * The executor's completion of a RUNNING run, authorized by the run's access token. The run's tokens are revoked,
	 * so a retried completion is unauthenticated. When the outcome is SUCCEEDED, an Upload Task's next task is created
	 * with a run of its own, once per batch, if the run-as user may still create in the task's project and no task there
	 * has the next task's dataType but for case. The completion commits first, so a next task that cannot be created
	 * leaves the run COMPLETED, with a NEXT_TASK_FAILED event, and the run-as user and the task's
	 * onErrorNotifyPrincipalId are messaged.
	 *
	 * @param user the run-as user, whom the run's access token authenticates
	 * @throws IllegalArgumentException if the outcome is CANCELLED
	 * @throws NameConflictException    if the run is not RUNNING
	 */
	public TaskRun complete(UserInfo user, Long taskId, Long runId, TaskRunCompleteRequest request) {
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getOutcome(), "outcome");
		ValidateArgument.requirement(TaskRunOutcome.CANCELLED != request.getOutcome(), "An executor cannot complete a run as CANCELLED.");
		TaskRun completed = readCommitedTransactionTemplate.execute(status -> commitCompletion(user, taskId, runId, request));
		if (TaskRunOutcome.SUCCEEDED == request.getOutcome()) {
			getNextTaskProblem(user, taskId, completed).ifPresent(reason -> {
				taskRunDao.addEvent(event(runId, TaskRunEventType.NEXT_TASK_FAILED).setMessage(reason));
				notifyErrorContacts(completed, reason);
			});
		}
		return completed;
	}

	/**
	 * @return why the next task of the completed run was not created, if it was not; a batch whose next task exists
	 *         already, and a task with no nextTaskTemplate, have no problem
	 */
	private Optional<String> getNextTaskProblem(UserInfo runAs, Long taskId, TaskRun completed) {
		try {
			return readCommitedTransactionTemplate.execute(status -> startNextTask(runAs, getTask(taskId), completed));
		} catch (RuntimeException e) {
			LOG.error("Run {} of task {} completed, but its next task was not created.", completed.getRunId(), taskId, e);
			return Optional.of(NEXT_TASK_NOT_CREATED);
		}
	}

	private TaskRun commitCompletion(UserInfo user, Long taskId, Long runId, TaskRunCompleteRequest request) {
		TaskRun run = getRunningRunForUpdate(user, taskId, runId);
		if (request.getResultFileHandleId() != null
				&& !run.getRunAs().equals(fileHandleManager.getRawFileHandleUnchecked(request.getResultFileHandleId()).getCreatedBy())) {
			throw new UnauthorizedException("The result file must have been uploaded by the run-as user.");
		}
		TaskRun completed = taskRunDao.update(run.setState(TaskRunState.COMPLETED).setOutcome(request.getOutcome())
				.setResultFileHandleId(request.getResultFileHandleId()));
		taskRunDao.addEvent(event(runId, TaskRunEventType.COMPLETED).setPrincipalId(user.getId().toString())
				.setMessage(request.getOutcome().name()));
		revokeTokens(runId, user.getId());
		return completed;
	}

	/**
	 * The Access and Compliance Team's cancel of a run that is not COMPLETED: the run is COMPLETED with the outcome
	 * CANCELLED, and its tokens are revoked. No next task is created, and no one is notified. An invocation in flight
	 * leaves a cancelled run as it is, and its subject token cannot be exchanged.
	 *
	 * @throws UnauthorizedException if the caller is not in the Access and Compliance Team or an administrator, or calls
	 *                               with a run's access token
	 * @throws NotFoundException     if the run is not one of the task's runs
	 * @throws NameConflictException if the run is COMPLETED
	 */
	@WriteTransaction
	public TaskRun cancel(UserInfo user, Long taskId, Long runId) {
		TaskExecutorManager.checkACTOrAdmin(authorizationManager, user, "cancel a run");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		TaskRun run = getRunOfTask(taskRunDao.getForUpdate(runId).orElse(null), taskId, runId);
		if (TaskRunState.COMPLETED == run.getState()) {
			throw new NameConflictException("The run is already COMPLETED.");
		}
		TaskRun cancelled = taskRunDao.update(run.setState(TaskRunState.COMPLETED).setOutcome(TaskRunOutcome.CANCELLED).setMessage(CANCELLED_BY_ACT));
		taskRunDao.addEvent(event(runId, TaskRunEventType.CANCELLED).setPrincipalId(user.getId().toString()));
		revokeTokens(runId, user.getId());
		return cancelled;
	}

	/**
	 * Revokes the run's refresh token, which deletes every access token it issued, whoever the caller is.
	 *
	 * @param principalId the user whose request revokes the tokens, or null when Synapse revokes them on its own
	 */
	private void revokeTokens(Long runId, Long principalId) {
		taskRunDao.getRefreshTokenId(runId).ifPresent(tokenId -> {
			oauthRefreshTokenDao.deleteToken(tokenId.toString());
			taskRunDao.addEvent(event(runId, TaskRunEventType.TOKENS_REVOKED).setPrincipalId(principalId == null ? null : principalId.toString()));
		});
	}

	/**
	 * Attempt n of a run is due BACKOFF_BASE_MS × (2^(n-1) - 1) after the run was created, and the attempt after it
	 * BACKOFF_BASE_MS × 2^(n-1) after attempt n.
	 */
	static Date getNextAttemptOn(Date createdOn, Date now) {
		// ponytail: claimAttempt takes nextAttemptOn before it returns the attempt number, so the attempt is inferred from
		// createdOn; a late worker can only lengthen a delay, never add an attempt. Let claimAttempt schedule from its
		// own count if delays must be exact.
		long elapsedSlots = Math.max(0L, now.getTime() - createdOn.getTime()) / BACKOFF_BASE_MS;
		int attempt = Math.min(MAX_ATTEMPTS, 64 - Long.numberOfLeadingZeros(elapsedSlots + 1));
		return new Date(now.getTime() + (BACKOFF_BASE_MS << (attempt - 1)));
	}

	private void invoke(Long runId) {
		Optional<TaskRun> due = taskRunDao.get(runId);
		if (due.isEmpty()) {
			return;
		}
		TaskRun run = due.get();
		Date now = clock.now();
		// Empty when another worker claimed the attempt or the run has started.
		Optional<Long> claimed = taskRunDao.claimAttempt(runId, now, getNextAttemptOn(run.getCreatedOn(), now));
		if (claimed.isEmpty()) {
			return;
		}
		long attempt = claimed.get();
		if (attempt > MAX_ATTEMPTS) {
			needsAttentionIf(runId, TaskRunManager::isPending, ATTEMPTS_USED);
			return;
		}
		TaskExecutorRegistration executor = taskExecutorDao.get(run.getExecutorId()).orElse(null);
		OAuthClientTokenExchangePolicy policy = executor == null ? null : exchangePolicyDao.get(executor.getOauthClientId()).orElse(null);
		Long runAs = Long.valueOf(run.getRunAs());
		Optional<String> problem = getInvocationProblem(executor, policy, runAs);
		if (problem.isPresent()) {
			needsAttentionIf(runId, TaskRunManager::isPending, problem.get());
			return;
		}
		String subjectToken = openIDConnectManager.createTaskRunSubjectToken(runAs, executor.getOauthClientId(), run.getTaskId(), runId,
				policy.getMaxScopes(), policy.getSubjectTokenLifetimeSeconds(), tokenIssuer);
		int status = send(buildInvocation(executor, run, subjectToken));
		LOG.info("Invocation attempt {} of run {} answered with status {}", attempt, runId, status);
		taskRunDao.addEvent(event(runId, TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(attempt)
				.setHttpStatus(status == NO_ANSWER ? null : (long) status));
		recordResponse(runId, attempt, status);
	}

	private Optional<String> getInvocationProblem(TaskExecutorRegistration executor, OAuthClientTokenExchangePolicy policy, Long runAs) {
		if (executor == null) {
			return Optional.of("The run's executor is no longer registered.");
		}
		if (!TaskExecutorManager.isClientVerified(oauthClientDao, executor.getOauthClientId())) {
			return Optional.of("The executor's OAuth client is not verified.");
		}
		Optional<String> policyProblem = getPolicyProblem(policy);
		if (policyProblem.isPresent()) {
			return policyProblem;
		}
		if (userStatusDao.isDisabled(runAs)) {
			return Optional.of("The run-as user's account is locked.");
		}
		if (!openIDConnectManager.hasExecutorConsent(runAs, executor.getOauthClientId())) {
			return Optional.of("The run-as user has not consented to the executor's scopes. Saving the task again as the run-as user records the consent.");
		}
		return Optional.empty();
	}

	/**
	 * @param policy the exchange policy of the executor's OAuth client, or null if it has none
	 * @return why the policy keeps the executor from being invoked, if it does
	 */
	static Optional<String> getPolicyProblem(OAuthClientTokenExchangePolicy policy) {
		if (policy == null) {
			return Optional.of("The executor's OAuth client has no exchange policy.");
		}
		if (!Boolean.TRUE.equals(policy.getAllowExecutionConsent())) {
			return Optional.of("The executor's exchange policy does not allow execution consent.");
		}
		return Optional.empty();
	}

	/**
	 * A Cirro launch passes through the Cirro service, so it carries no Synapse ID: the workflow reads its task and run
	 * from the subject token's claims. Either invocation carries the run's traceparent header.
	 */
	private HttpRequest buildInvocation(TaskExecutorRegistration executor, TaskRun run, String subjectToken) {
		JSONObject body = new JSONObject().put("subjectToken", subjectToken);
		if (executor.getLaunch() != null) {
			body.put("input", CIRRO_INPUT);
		} else {
			body.put("taskId", run.getTaskId()).put("runId", run.getRunId());
		}
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(TaskExecutorManager.getInvocationUrl(executor)))
				.timeout(INVOCATION_TIMEOUT)
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.header(HttpHeaders.USER_AGENT, userAgent)
				.POST(BodyPublishers.ofString(body.toString()));
		// Runs persisted without a traceparent send none
		if (run.getTraceparent() != null) {
			request.header(TraceParent.HEADER, run.getTraceparent());
		}
		return request.build();
	}

	private int send(HttpRequest request) {
		try {
			return webhookHttpClient.send(request, DISCARDING_BODY_HANDLER).statusCode();
		} catch (IOException e) {
			return NO_ANSWER;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return NO_ANSWER;
		}
	}

	/**
	 * A 409 means the executor already accepted a replay of the subject token. 429, 5xx and no answer are retried with
	 * a new subject token while attempts remain.
	 */
	private void recordResponse(Long runId, long attempt, int status) {
		if (status == HttpStatus.ACCEPTED.value() || status == HttpStatus.CONFLICT.value()) {
			moveIf(runId, TaskRunManager::isPending, TaskRunState.RUNNING, null);
		} else if (status == HttpStatus.TOO_MANY_REQUESTS.value() || status / 100 == 5 || status == NO_ANSWER) {
			if (attempt >= MAX_ATTEMPTS) {
				needsAttentionIf(runId, TaskRunManager::isPending, ATTEMPTS_USED);
			}
		} else {
			needsAttentionIf(runId, TaskRunManager::isPending, "The executor rejected the invocation with status " + status + ".");
		}
	}

	private static boolean isPending(TaskRun run) {
		return TaskRunState.PENDING == run.getState();
	}

	/**
	 * A RUNNING run's every change is a sign of life, so one that has not changed for its heartbeatSeconds has an
	 * executor that stopped.
	 */
	private void timeOutSilentRuns(Date now) {
		for (TaskRun silent : taskRunDao.getSilentRunningRuns(now, SILENT_RUNS_PER_CYCLE)) {
			try {
				// A status report that lands before the lock leaves the run RUNNING
				needsAttentionIf(silent.getRunId(), run -> isSilent(run, now), String.format(HEARTBEAT_MISSED, silent.getHeartbeatSeconds()));
			} catch (RuntimeException e) {
				LOG.warn("The heartbeat check of run {} failed with {}", silent.getRunId(), e.getClass().getName());
			}
		}
	}

	/**
	 * @return true if the run is RUNNING and has not changed for its heartbeatSeconds as of now
	 */
	static boolean isSilent(TaskRun run, Date now) {
		return TaskRunState.RUNNING == run.getState() && run.getModifiedOn().getTime() + run.getHeartbeatSeconds() * 1000L <= now.getTime();
	}

	private static long heartbeatOrDefault(Long heartbeatSeconds) {
		return heartbeatSeconds == null ? DEFAULT_HEARTBEAT_SECONDS : heartbeatSeconds;
	}

	/**
	 * The executor's token exchange, a status report or another worker can move a run at any time, so the run moves
	 * only if it still passes the check under its lock.
	 *
	 * @return the moved run, or empty if the run no longer passes the check
	 */
	private Optional<TaskRun> moveIf(Long runId, Predicate<TaskRun> expected, TaskRunState state, String message) {
		return readCommitedTransactionTemplate.execute(status -> taskRunDao.getForUpdate(runId).filter(expected).map(run -> {
			TaskRun moved = taskRunDao.update(run.setState(state).setMessage(message));
			if (TaskRunState.NEEDS_ATTENTION == state) {
				recordNeedsAttention(runId, message);
			}
			return moved;
		}));
	}

	/**
	 * Moves the run to NEEDS_ATTENTION if it still passes the check, then tells its error contacts.
	 */
	private void needsAttentionIf(Long runId, Predicate<TaskRun> expected, String reason) {
		moveIf(runId, expected, TaskRunState.NEEDS_ATTENTION, reason).ifPresent(run -> notifyErrorContacts(run, reason));
	}

	/**
	 * A run that needs attention records why, and its executor stops acting for the run-as user, in the transaction
	 * that moves the run.
	 */
	private void recordNeedsAttention(Long runId, String reason) {
		taskRunDao.addEvent(event(runId, TaskRunEventType.NEEDS_ATTENTION).setMessage(reason));
		revokeTokens(runId, null);
	}

	/**
	 * A notice reports a change that has committed, so a notice that fails is logged and changes nothing.
	 */
	private void notifyErrorContacts(TaskRun run, String reason) {
		try {
			taskRunNotificationManager.sendNotice(getTask(run.getTaskId()), run, reason);
		} catch (RuntimeException e) {
			LOG.error("The notice about run {} of task {} was not sent.", run.getRunId(), run.getTaskId(), e);
		}
	}

	/**
	 * Creates a run with the event that records who created it.
	 */
	private TaskRun createRun(TaskRun run, TaskRunEventType type) {
		TaskRun created = taskRunDao.create(run);
		taskRunDao.addEvent(event(created.getRunId(), type).setPrincipalId(created.getSubmittedBy()));
		return created;
	}

	private static TaskRunEvent event(Long runId, TaskRunEventType type) {
		return new TaskRunEvent().setRunId(runId).setType(type);
	}

	/**
	 * Each submission of a sidecar with the same file name is a new version of the same FileEntity.
	 */
	private FileEntity storeSidecar(UserInfo user, String submissionsFolderId, FileHandle sidecar) {
		String entityId;
		try {
			entityId = entityManager.lookupChild(user,
					new EntityLookupRequest().setParentId(submissionsFolderId).setEntityName(sidecar.getFileName())).getId();
		} catch (NotFoundException e) {
			String createdId = entityManager.createEntity(user, new FileEntity().setName(sidecar.getFileName())
					.setParentId(submissionsFolderId).setDataFileHandleId(sidecar.getId()), null);
			return entityManager.getEntity(user, createdId, FileEntity.class);
		}
		FileEntity existing = entityManager.getEntity(user, entityId, FileEntity.class);
		// A null label defaults to the new version's number, where the current label would collide
		entityManager.updateEntity(user, existing.setDataFileHandleId(sidecar.getId()).setVersionLabel(null), true, null);
		return entityManager.getEntity(user, entityId, FileEntity.class);
	}

	/**
	 * @return why the next task was not created, if the run-as user may no longer create it, or a task in the project
	 *         has its dataType but for case
	 */
	private Optional<String> startNextTask(UserInfo runAs, CurationTask task, TaskRun run) {
		if (!(task.getTaskProperties() instanceof UploadTaskProperties upload) || upload.getNextTaskTemplate() == null) {
			return Optional.empty();
		}
		NextTaskTemplate template = upload.getNextTaskTemplate();
		String dataType = getNextDataType(upload, run.getBatchId());
		// Completions of the task's runs take turns here, so that a batch's next task is created once
		curationTaskDao.getEtagForCurationTaskForUpdate(task.getTaskId());
		Optional<String> existing = curationTaskDao.getMatchingDataType(KeyFactory.stringToKey(task.getProjectId()), dataType);
		if (existing.isPresent()) {
			// An earlier run of the same batch already started the next task; a dataType that differs only by case is
			// another task, which the project's unique dataType would not let this one be created beside
			return existing.get().equals(dataType) ? Optional.empty() : Optional.of(NEXT_TASK_DATA_TYPE_TAKEN);
		}
		// The run-as user may have lost CREATE since saving the task
		if (!authorizationManager.canAccess(runAs, task.getProjectId(), ObjectType.ENTITY, ACCESS_TYPE.CREATE).isAuthorized()) {
			return Optional.of(NEXT_TASK_NOT_PERMITTED);
		}
		// The run-as user checked the template and consented to its executor when they saved this task; the run's own
		// access token, which authenticates this completion, must not record consent again
		CurationTask next = curationTaskDao.createCurationTask(runAs.getId(), new CurationTask()
				.setProjectId(task.getProjectId())
				.setDataType(dataType)
				.setAssigneePrincipalId(template.getAssigneePrincipalId())
				.setTaskProperties(new ExternalExecutionTaskProperties()
						.setExecutorId(template.getExecutorId())
						.setRunAsPrincipalId(runAs.getId())
						.setHeartbeatSeconds(template.getHeartbeatSeconds())
						.setOnErrorNotifyPrincipalId(template.getOnErrorNotifyPrincipalId())
						.setInputTaskId(task.getTaskId())
						.setInputRunId(run.getRunId())));
		createRun(new TaskRun()
				.setTaskId(next.getTaskId())
				.setTrigger(TaskRunTrigger.ON_COMPLETED)
				.setSubmittedBy(run.getRunAs())
				.setRunAs(run.getRunAs())
				.setExecutorId(template.getExecutorId())
				.setHeartbeatSeconds(heartbeatOrDefault(template.getHeartbeatSeconds()))
				// A batch's chain of runs is one trace
				.setTraceparent(run.getTraceparent()), TaskRunEventType.STARTED);
		return Optional.empty();
	}

	/**
	 * The completion that creates the next task must not fail on its dataType, nor find a task whose dataType differs
	 * from it only by case, which the project's unique dataType treats as the same task and so never creates it.
	 */
	private void validateNextDataType(CurationTask task, String nextDataType) {
		ValidateArgument.requirement(nextDataType.length() <= MAX_DATA_TYPE_LENGTH,
				"The batchId makes the next task's dataType longer than " + MAX_DATA_TYPE_LENGTH + " characters.");
		Optional<String> matching = curationTaskDao.getMatchingDataType(KeyFactory.stringToKey(task.getProjectId()), nextDataType);
		if (matching.isPresent() && !matching.get().equals(nextDataType)) {
			throw new IllegalArgumentException("The batchId makes the next task's dataType " + nextDataType
					+ ", which differs only by case from the dataType " + matching.get() + " of a task in the project.");
		}
	}

	private static String getNextDataType(UploadTaskProperties upload, String batchId) {
		return upload.getNextTaskTemplate().getDataType()
				.replace(SOURCE_ID_VARIABLE, upload.getSourceId())
				.replace(BATCH_ID_VARIABLE, batchId);
	}

	/**
	 * A run's access token names the executor's client in its 'act' claim, and stays delegated after its run is gone.
	 */
	static boolean isActingForClient(UserInfo user) {
		return user.getContext().getActorClientId() != null;
	}

	private TaskRun getRunningRunForUpdate(UserInfo user, Long taskId, Long runId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		if (!isActingForClient(user)) {
			throw new UnauthorizedException("Only the run's own access token may change the run.");
		}
		checkBoundTo(user, taskId, runId);
		TaskRun run = taskRunDao.getForUpdate(runId).orElseThrow(() -> new NotFoundException("Run not found: " + runId));
		if (TaskRunState.RUNNING != run.getState()) {
			throw new NameConflictException("The run is " + run.getState() + ", not RUNNING.");
		}
		return run;
	}

	/**
	 * A run's access token names its task and run in signed claims; one without them may act on no run.
	 */
	private static void checkBoundTo(UserInfo user, Long taskId, Long runId) {
		if (!taskId.equals(user.getContext().getTaskId()) || !runId.equals(user.getContext().getTaskRunId())) {
			throw new UnauthorizedException("The access token is not bound to this run.");
		}
	}

	private TaskRun getRun(Long runId) {
		return taskRunDao.get(runId).orElseThrow(() -> new NotFoundException("Run not found: " + runId));
	}

	/**
	 * @param run the run, or null if it does not exist
	 * @throws NotFoundException if the run does not exist or is not one of the task's runs
	 */
	private static TaskRun getRunOfTask(TaskRun run, Long taskId, Long runId) {
		if (run == null || !taskId.equals(run.getTaskId())) {
			throw new NotFoundException("Run " + runId + " is not a run of task " + taskId);
		}
		return run;
	}

	/**
	 * @throws UnauthorizedException if the caller is not in the Access and Compliance Team and lacks READ on the task's
	 *                               project
	 * @throws NotFoundException     if the task does not exist
	 */
	private CurationTask getTaskForReaderOrACT(UserInfo user, Long taskId) {
		return authorizationManager.isACTTeamMemberOrAdmin(user) ? getTask(taskId) : curationTaskManager.getCurationTask(user, taskId);
	}

	private CurationTask getTask(Long taskId) {
		return curationTaskDao.getCurationTask(taskId).orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
	}
}
