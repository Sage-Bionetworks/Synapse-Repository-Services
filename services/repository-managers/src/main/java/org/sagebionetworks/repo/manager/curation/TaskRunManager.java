package org.sagebionetworks.repo.manager.curation;

import java.io.IOException;
import java.io.UncheckedIOException;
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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONException;
import org.json.JSONObject;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.JsonObjectSubject;
import org.sagebionetworks.repo.manager.oauth.OAuthRefreshTokenManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManager;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.NameConflictException;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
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
import org.sagebionetworks.repo.model.schema.ValidationResults;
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
	static final String CIRRO_INPUT = "synapse-run://samplesheet.csv";
	static final String ATTEMPTS_USED = "Every invocation attempt failed.";
	static final BodyHandler<Void> DISCARDING_BODY_HANDLER = BodyHandlers.discarding();
	// An executor verifies and exchanges the subject token before it answers, which takes longer than a webhook's 2 s
	static final Duration INVOCATION_TIMEOUT = Duration.ofSeconds(10);

	// The sidecar is read into memory on a request thread
	static final int MAX_SIDECAR_BYTES = 1_048_576;
	// The size of CURATION_TASK.DATA_TYPE
	static final int MAX_DATA_TYPE_LENGTH = 256;
	static final String BATCH_ID_VARIABLE = "${batchId}";

	private static final String BATCH_ID = "batchId";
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
	private final OAuthRefreshTokenManager oauthRefreshTokenManager;
	private final FileHandleManager fileHandleManager;
	private final EntityManager entityManager;
	private final JsonSchemaManager jsonSchemaManager;
	private final JsonSchemaValidationManager jsonSchemaValidationManager;
	private final HttpClient webhookHttpClient;
	private final TransactionTemplate readCommitedTransactionTemplate;
	private final Clock clock;
	private final String userAgent;
	private final String tokenIssuer;

	public TaskRunManager(CurationTaskDao curationTaskDao, CurationTaskManager curationTaskManager,
			AuthorizationManager authorizationManager, TaskRunDao taskRunDao, TaskExecutorDao taskExecutorDao,
			OAuthClientTokenExchangePolicyDao exchangePolicyDao, OAuthClientDao oauthClientDao, UserStatusDao userStatusDao,
			OpenIDConnectManager openIDConnectManager, OAuthRefreshTokenManager oauthRefreshTokenManager,
			FileHandleManager fileHandleManager, EntityManager entityManager, JsonSchemaManager jsonSchemaManager,
			JsonSchemaValidationManager jsonSchemaValidationManager,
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
		this.oauthRefreshTokenManager = oauthRefreshTokenManager;
		this.fileHandleManager = fileHandleManager;
		this.entityManager = entityManager;
		this.jsonSchemaManager = jsonSchemaManager;
		this.jsonSchemaValidationManager = jsonSchemaValidationManager;
		this.webhookHttpClient = webhookHttpClient;
		this.readCommitedTransactionTemplate = readCommitedTransactionTemplate;
		this.clock = clock;
		this.userAgent = "Synapse-Executor-Invoker/" + stackConfiguration.getStackInstance();
		this.tokenIssuer = stackConfiguration.getStackIssuer();
	}

	/**
	 * A contributor's submission of a batch's sidecar to an Upload Task. The sidecar is stored as a version of a
	 * FileEntity in the task's submissions folder, and a PENDING run of the task's executor is created. A submission
	 * that fails any check creates no run.
	 *
	 * @throws UnauthorizedException    if the caller is not the task's assignee, did not upload the sidecar, or calls
	 *                                  with a run's access token
	 * @throws IllegalArgumentException if the attestation is not accepted, the sidecar is over 1 MiB or is not a JSON
	 *                                  object that matches the task's sidecar schema and has a string batchId, or the
	 *                                  batchId makes the next task's dataType too long
	 */
	public TaskRun submit(UserInfo user, Long taskId, TaskSubmissionRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		// A submission starts a run, which a run's access token must not do
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot submit to a task.");
		}
		ValidateArgument.required(request, "request");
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
		FileHandle sidecar = fileHandleManager.getRawFileHandle(user, request.getSidecarFileHandleId());
		ValidateArgument.requirement(sidecar.getContentSize() != null && sidecar.getContentSize() <= MAX_SIDECAR_BYTES,
				"The sidecar must be at most " + MAX_SIDECAR_BYTES + " bytes.");
		String batchId = validateSidecar(upload.getSidecarSchemaId(), sidecar.getId());
		// The completion that creates the next task must not fail on its dataType
		if (upload.getNextTaskTemplate() != null) {
			ValidateArgument.requirement(getNextDataType(upload, batchId).length() <= MAX_DATA_TYPE_LENGTH,
					"The batchId makes the next task's dataType longer than " + MAX_DATA_TYPE_LENGTH + " characters.");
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
					.setAttestationTextVersion(attestation.getTextVersion()), TaskRunEventType.SUBMITTED);
		});
	}

	/**
	 * The run-as user's start of a run of an External Execution task. The run is PENDING until the invocation worker
	 * reaches the task's executor.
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
				.setExecutorId(external.getExecutorId()), TaskRunEventType.STARTED);
	}

	/**
	 * Invokes the executor of each run that is due. No transaction is held during an executor's HTTP request.
	 */
	public void invokeDueRuns() {
		// ponytail: nothing moves a RUNNING run whose heartbeat stopped to NEEDS_ATTENTION, so a run whose executor died
		// stays RUNNING; a sweep here needs the last heartbeat as an indexed column
		for (Long runId : taskRunDao.getDueRunIds(clock.now(), DUE_RUNS_PER_CYCLE)) {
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
	 * the task's project.
	 */
	public TaskRunContext getRunContext(UserInfo user, Long taskId, Long runId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		if (isActingForClient(user)) {
			checkBoundTo(user, taskId, runId);
			return new TaskRunContext().setRun(getRun(runId)).setTask(getTask(taskId));
		}
		CurationTask task = curationTaskManager.getCurationTask(user, taskId);
		return new TaskRunContext().setRun(getRunOfTask(taskRunDao.get(runId).orElse(null), taskId, runId)).setTask(task);
	}

	/**
	 * A page of the task's runs, newest first. The caller needs READ on the task's project.
	 *
	 * @throws IllegalArgumentException if the limit is not from 1 to 50
	 * @throws UnauthorizedException    if the caller lacks READ on the task's project, or calls with a run's access
	 *                                  token, which may read only its own run
	 * @throws NotFoundException        if the task does not exist
	 */
	public ListTaskRunResponse listRuns(UserInfo user, Long taskId, ListTaskRunRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(request, "request");
		if (isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot list a task's runs.");
		}
		long limit = request.getLimit() == null ? NextPageToken.DEFAULT_LIMIT : request.getLimit();
		ValidateArgument.requirement(limit >= 1 && limit <= NextPageToken.MAX_LIMIT, "limit must be from 1 to " + NextPageToken.MAX_LIMIT + ".");
		// READ on the task's project, and 404 for a task that does not exist
		curationTaskManager.getCurationTask(user, taskId);
		NextPageToken token = new NextPageToken(request.getNextPageToken(), limit, NextPageToken.MAX_LIMIT);
		List<TaskRun> page = taskRunDao.list(taskId, token.getLimitForQuery(), token.getOffset());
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
	 * with a run of its own, once per batch, if the run-as user may still create in the task's project. The completion
	 * commits first, so a next task that cannot be created leaves the run COMPLETED.
	 *
	 * @param user the run-as user, whom the run's access token authenticates
	 * @throws NameConflictException if the run is not RUNNING
	 */
	public TaskRun complete(UserInfo user, Long taskId, Long runId, TaskRunCompleteRequest request) {
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getOutcome(), "outcome");
		TaskRun completed = readCommitedTransactionTemplate.execute(status -> commitCompletion(user, taskId, runId, request));
		if (TaskRunOutcome.SUCCEEDED == request.getOutcome()) {
			try {
				readCommitedTransactionTemplate.execute(status -> {
					startNextTask(user, getTask(taskId), completed);
					return null;
				});
			} catch (RuntimeException e) {
				LOG.error("Run {} of task {} completed, but its next task was not created.", runId, taskId, e);
			}
		}
		return completed;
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
		taskRunDao.getRefreshTokenId(runId).ifPresent(tokenId -> {
			oauthRefreshTokenManager.revokeRefreshToken(user, tokenId.toString());
			taskRunDao.addEvent(event(runId, TaskRunEventType.TOKENS_REVOKED).setPrincipalId(user.getId().toString()));
		});
		return completed;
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
			setStateIfPending(runId, TaskRunState.NEEDS_ATTENTION, ATTEMPTS_USED);
			return;
		}
		TaskExecutorRegistration executor = taskExecutorDao.get(run.getExecutorId()).orElse(null);
		OAuthClientTokenExchangePolicy policy = executor == null ? null : exchangePolicyDao.get(executor.getOauthClientId()).orElse(null);
		Long runAs = Long.valueOf(run.getRunAs());
		Optional<String> problem = getInvocationProblem(executor, policy, runAs);
		if (problem.isPresent()) {
			setStateIfPending(runId, TaskRunState.NEEDS_ATTENTION, problem.get());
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
	 * from the subject token's claims.
	 */
	private HttpRequest buildInvocation(TaskExecutorRegistration executor, TaskRun run, String subjectToken) {
		JSONObject body = new JSONObject().put("subjectToken", subjectToken);
		if (executor.getLaunch() != null) {
			body.put("input", CIRRO_INPUT);
		} else {
			body.put("taskId", run.getTaskId()).put("runId", run.getRunId());
		}
		return HttpRequest.newBuilder(URI.create(TaskExecutorManager.getInvocationUrl(executor)))
				.timeout(INVOCATION_TIMEOUT)
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
				.header(HttpHeaders.USER_AGENT, userAgent)
				.POST(BodyPublishers.ofString(body.toString()))
				.build();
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
			setStateIfPending(runId, TaskRunState.RUNNING, null);
		} else if (status == HttpStatus.TOO_MANY_REQUESTS.value() || status / 100 == 5 || status == NO_ANSWER) {
			if (attempt >= MAX_ATTEMPTS) {
				setStateIfPending(runId, TaskRunState.NEEDS_ATTENTION, ATTEMPTS_USED);
			}
		} else {
			setStateIfPending(runId, TaskRunState.NEEDS_ATTENTION, "The executor rejected the invocation with status " + status + ".");
		}
	}

	/**
	 * The executor's token exchange can start a run at any time, so a run leaves PENDING only if no one else moved it.
	 * A move to NEEDS_ATTENTION is recorded as an event with its reason.
	 */
	private void setStateIfPending(Long runId, TaskRunState state, String message) {
		readCommitedTransactionTemplate.execute(status -> taskRunDao.getForUpdate(runId)
				.filter(run -> TaskRunState.PENDING == run.getState())
				.map(run -> {
					TaskRun moved = taskRunDao.update(run.setState(state).setMessage(message));
					if (TaskRunState.NEEDS_ATTENTION == state) {
						taskRunDao.addEvent(event(runId, TaskRunEventType.NEEDS_ATTENTION).setMessage(message));
					}
					return moved;
				}));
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

	private String validateSidecar(String sidecarSchemaId, String fileHandleId) {
		JSONObject sidecar;
		try {
			sidecar = new JSONObject(fileHandleManager.downloadFileToString(fileHandleId, MAX_SIDECAR_BYTES));
		} catch (JSONException e) {
			throw new IllegalArgumentException("The sidecar must be a JSON object.");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		ValidationResults results = jsonSchemaValidationManager.validate(jsonSchemaManager.getValidationSchema(sidecarSchemaId),
				new JsonObjectSubject(sidecar));
		if (!Boolean.TRUE.equals(results.getIsValid())) {
			throw new IllegalArgumentException("The sidecar does not match " + sidecarSchemaId + ": " + results.getValidationErrorMessage());
		}
		if (!(sidecar.opt(BATCH_ID) instanceof String batchId) || batchId.isBlank()) {
			throw new IllegalArgumentException("The sidecar must have a string batchId.");
		}
		return batchId;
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

	private void startNextTask(UserInfo runAs, CurationTask task, TaskRun run) {
		if (!(task.getTaskProperties() instanceof UploadTaskProperties upload) || upload.getNextTaskTemplate() == null) {
			return;
		}
		NextTaskTemplate template = upload.getNextTaskTemplate();
		String dataType = getNextDataType(upload, run.getBatchId());
		// Completions of the task's runs take turns here, so that a batch's next task is created once
		curationTaskDao.getEtagForCurationTaskForUpdate(task.getTaskId());
		if (curationTaskDao.doesDataTypeExist(KeyFactory.stringToKey(task.getProjectId()), dataType)) {
			// An earlier run of the same batch already started the next task.
			return;
		}
		// The run-as user may have lost CREATE since saving the task
		if (!authorizationManager.canAccess(runAs, task.getProjectId(), ObjectType.ENTITY, ACCESS_TYPE.CREATE).isAuthorized()) {
			return;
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
						.setInputTaskId(task.getTaskId())
						.setInputRunId(run.getRunId())));
		createRun(new TaskRun()
				.setTaskId(next.getTaskId())
				.setTrigger(TaskRunTrigger.ON_COMPLETED)
				.setSubmittedBy(run.getRunAs())
				.setRunAs(run.getRunAs())
				.setExecutorId(template.getExecutorId()), TaskRunEventType.STARTED);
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
