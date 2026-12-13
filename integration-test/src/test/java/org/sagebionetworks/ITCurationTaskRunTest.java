package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.client.AsynchJobType;
import org.sagebionetworks.client.SynapseAdminClient;
import org.sagebionetworks.client.SynapseClient;
import org.sagebionetworks.client.SynapseClientImpl;
import org.sagebionetworks.client.exceptions.SynapseBadRequestException;
import org.sagebionetworks.client.exceptions.SynapseConflictingUpdateException;
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseForbiddenException;
import org.sagebionetworks.client.exceptions.SynapseNotFoundException;
import org.sagebionetworks.client.exceptions.SynapseResultNotReadyException;
import org.sagebionetworks.client.exceptions.SynapseUnauthorizedException;
import org.sagebionetworks.client.exceptions.UnknownSynapseServerException;
import org.sagebionetworks.reflection.model.PaginatedResults;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AccessControlList;
import org.sagebionetworks.repo.model.Folder;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.ResourceAccess;
import org.sagebionetworks.repo.model.auth.JSONWebTokenHelper;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorResponse;
import org.sagebionetworks.repo.model.curation.execution.ListTaskRunEventRequest;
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
import org.sagebionetworks.repo.model.message.MessageBundle;
import org.sagebionetworks.repo.model.message.MessageSortBy;
import org.sagebionetworks.repo.model.message.MessageStatusType;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientIdAndSecret;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthGrantType;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.schema.CreateOrganizationRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaResponse;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Type;
import org.sagebionetworks.util.Pair;
import org.sagebionetworks.util.TimeUtils;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import io.jsonwebtoken.Claims;

/**
 * Plays both executors of a curation task end to end: the intake executor that a contributor's submission to an Upload
 * Task invokes, and the Cirro executor of the task that its completion creates.
 */
@ExtendWith(ITTestExtension.class)
public class ITCurationTaskRunTest {

	private static final long MAX_WAIT_MS = 60_000L;
	private static final String ORGANIZATION_NAME = "test.curation.taskrun.organization";
	private static final String SCHEMA_NAME = "integration.test.TaskRunSidecar";
	private static final String SIDECAR_SCHEMA_ID = ORGANIZATION_NAME + "-" + SCHEMA_NAME + "-1.0.0";
	private static final List<OAuthScope> EXECUTOR_SCOPES = List.of(OAuthScope.view, OAuthScope.modify, OAuthScope.download);
	private static final Pattern NEW_TRACEPARENT = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
	// A header absent from a request is recorded as this, since a queue holds no null
	private static final String NO_HEADER = "";

	private static SynapseClient contributor;
	private static Long contributorId;

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient dataManager;

	private HttpServer executorServer;
	private BlockingQueue<String> invocations;
	private BlockingQueue<String> invocationTraceparents;
	private BlockingQueue<String> launches;
	private BlockingQueue<String> launchTraceparents;
	private BlockingQueue<String> rejections;
	private Project project;
	private final List<String> executorsToDelete = new ArrayList<>();
	private final List<String> clientsToDelete = new ArrayList<>();
	private final List<String> fileHandlesToDelete = new ArrayList<>();

	public ITCurationTaskRunTest(SynapseAdminClient adminSynapse, SynapseClient dataManager) {
		this.adminSynapse = adminSynapse;
		this.dataManager = dataManager;
	}

	@BeforeAll
	public static void beforeClass(SynapseAdminClient adminSynapse) throws Exception {
		contributor = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(contributor);
		contributorId = SynapseClientHelper.createUser(adminSynapse, contributor);
	}

	@AfterAll
	public static void afterClass(SynapseAdminClient adminSynapse) {
		try {
			if (contributorId != null) {
				adminSynapse.deleteUser(contributorId);
			}
		} catch (SynapseException e) {
			// best effort
		}
	}

	@BeforeEach
	public void before() throws Exception {
		invocations = new LinkedBlockingQueue<>();
		invocationTraceparents = new LinkedBlockingQueue<>();
		launches = new LinkedBlockingQueue<>();
		launchTraceparents = new LinkedBlockingQueue<>();
		rejections = new LinkedBlockingQueue<>();
		executorServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		executorServer.createContext("/invoke", recordTraceparent(invocationTraceparents, recordAndAnswer(invocations, 202)));
		executorServer.createContext("/launch", recordTraceparent(launchTraceparents, recordAndAnswer(launches, 202)));
		executorServer.createContext("/reject", recordAndAnswer(rejections, 400));
		executorServer.start();
		deleteSchemaAndOrganization();
	}

	@AfterEach
	public void after() throws Exception {
		executorServer.stop(0);
		if (project != null) {
			try {
				dataManager.deleteEntity(project, true);
			} catch (SynapseException e) {
				// best effort
			}
		}
		for (String executorId : executorsToDelete) {
			try {
				adminSynapse.deleteTaskExecutor(executorId);
			} catch (SynapseException e) {
				// already deleted
			}
		}
		for (String clientId : clientsToDelete) {
			try {
				dataManager.deleteOAuthClient(clientId);
			} catch (SynapseException e) {
				// best effort
			}
		}
		for (String fileHandleId : fileHandlesToDelete) {
			try {
				contributor.deleteFileHandle(fileHandleId);
			} catch (SynapseException e) {
				// best effort
			}
		}
		deleteSchemaAndOrganization();
	}

	/**
	 * An executor endpoint that records each request body and answers the invocation with the status.
	 */
	private static HttpHandler recordAndAnswer(BlockingQueue<String> bodies, int status) {
		return exchange -> {
			bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			exchange.sendResponseHeaders(status, -1);
			exchange.close();
		};
	}

	/**
	 * Records each request's traceparent header before the handler answers it.
	 */
	private static HttpHandler recordTraceparent(BlockingQueue<String> traceparents, HttpHandler handler) {
		return exchange -> {
			String traceparent = exchange.getRequestHeaders().getFirst("traceparent");
			traceparents.add(traceparent == null ? NO_HEADER : traceparent);
			handler.handle(exchange);
		};
	}

	private void deleteSchemaAndOrganization() throws SynapseException {
		try {
			adminSynapse.deleteSchema(ORGANIZATION_NAME, SCHEMA_NAME);
		} catch (SynapseNotFoundException e) {
			// nothing to clean up
		}
		try {
			adminSynapse.deleteOrganization(dataManager.getOrganizationByName(ORGANIZATION_NAME).getId());
		} catch (SynapseNotFoundException e) {
			// nothing to clean up
		}
	}

	private OAuthClient createVerifiedClient(String name) throws SynapseException {
		OAuthClient client = dataManager.createOAuthClient(new OAuthClient().setClient_name(name)
				.setRedirect_uris(List.of("https://executor.example.org/callback")));
		clientsToDelete.add(client.getClient_id());
		return adminSynapse.updateOAuthClientVerifiedStatus(client.getClient_id(), client.getEtag(), true);
	}

	/**
	 * A policy that allows the executors' scopes, refresh and execution consent, with the given lifetimes.
	 */
	private static OAuthClientTokenExchangePolicy exchangePolicy(long subjectTokenLifetimeSeconds, long accessTokenLifetimeSeconds) {
		return new OAuthClientTokenExchangePolicy()
				.setMaxScopes(EXECUTOR_SCOPES)
				.setSubjectTokenLifetimeSeconds(subjectTokenLifetimeSeconds)
				.setAccessTokenLifetimeSeconds(accessTokenLifetimeSeconds)
				.setAllowRefresh(true)
				.setMaxDelegationLifetimeSeconds(1_209_600L)
				.setAllowExecutionConsent(true);
	}

	private static SynapseClient newClient() {
		SynapseClient client = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(client);
		return client;
	}

	private static OIDCTokenResponse exchange(SynapseClient executor, OAuthClientIdAndSecret secret, String subjectToken)
			throws SynapseException {
		executor.removeAuthorizationHeader();
		executor.setBasicAuthorizationCredentials(secret.getClient_id(), secret.getClient_secret());
		return executor.getTokenResponseWithTokenExchange(subjectToken);
	}

	private Claims claimsOf(String token) throws SynapseException {
		return JSONWebTokenHelper.parseJWT(token, dataManager.getOIDCJsonWebKeySet()).getBody();
	}

	/**
	 * Submits through the asynchronous submission and waits for the run it creates.
	 */
	private static TaskRun submit(SynapseClient client, Long taskId, TaskSubmissionRequest request) throws Exception {
		return waitForSubmission(client, taskId, client.startTaskSubmission(taskId, request));
	}

	private static TaskRun waitForSubmission(SynapseClient client, Long taskId, String token) throws Exception {
		return TimeUtils.waitFor(MAX_WAIT_MS, 500L, () -> {
			try {
				return Pair.create(true, client.getTaskSubmissionResult(taskId, token).getRun());
			} catch (SynapseResultNotReadyException e) {
				return Pair.create(false, null);
			}
		});
	}

	private String uploadSidecar(String fileName, String json) throws SynapseException {
		byte[] sidecarBytes = json.getBytes(StandardCharsets.UTF_8);
		String sidecarId = contributor.multipartUpload(new ByteArrayInputStream(sidecarBytes), (long) sidecarBytes.length,
				fileName, "application/json", null, false, false).getId();
		fileHandlesToDelete.add(sidecarId);
		return sidecarId;
	}

	private JSONObject waitForBody(BlockingQueue<String> bodies) throws InterruptedException {
		String body = bodies.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS);
		assertNotNull(body, "The executor was not invoked within " + MAX_WAIT_MS + " ms");
		return new JSONObject(body);
	}

	@Test
	public void testSubmitWithIntakeAndCirroExecutors() throws Exception {
		Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());
		int port = executorServer.getAddress().getPort();

		OAuthClient intakeClient = createVerifiedClient("intake executor");
		OAuthClientIdAndSecret intakeSecret = dataManager.createOAuthClientSecret(intakeClient.getClient_id());
		OAuthClient cirroClient = createVerifiedClient("cirro executor");
		OAuthClientIdAndSecret cirroSecret = dataManager.createOAuthClientSecret(cirroClient.getClient_id());
		// each client's policy holds its executor's scopes, and must exist before the executor is registered
		OAuthClientTokenExchangePolicy intakePolicy = adminSynapse.putOAuthClientTokenExchangePolicy(intakeClient.getClient_id(),
				exchangePolicy(600L, 3600L));
		// the Cirro executor gets no refresh token, so its access token is the whole delegation
		OAuthClientTokenExchangePolicy cirroPolicy = adminSynapse.putOAuthClientTokenExchangePolicy(cirroClient.getClient_id(),
				exchangePolicy(900L, 1800L).setAllowRefresh(false).setMaxDelegationLifetimeSeconds(1800L));

		String intakeId = "it-intake-" + UUID.randomUUID();
		String cirroId = "it-cirro-" + UUID.randomUUID();
		executorsToDelete.add(intakeId);
		executorsToDelete.add(cirroId);

		// call under test - register both executors
		TaskExecutorRegistration intake = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(intakeId)
				.setOauthClientId(intakeClient.getClient_id())
				.setEndpointUrl("http://localhost:" + port + "/invoke")
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()))
				.setDescription("Registers a contributor's batch"));
		TaskExecutorRegistration cirro = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(cirroId)
				.setOauthClientId(cirroClient.getClient_id())
				.setLaunch(new CirroLaunch().setLaunchUrl("http://localhost:" + port + "/launch").setPipelineId("qc-pipeline"))
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName())));
		assertEquals(adminSynapse.getMyProfile().getOwnerId(), intake.getCreatedBy());

		// call under test - any authenticated user reads a registration
		assertEquals(cirro, dataManager.getTaskExecutor(cirroId));

		// call under test - update
		TaskExecutorRegistration updatedIntake = adminSynapse.updateTaskExecutor(intake.setDescription("Registers a batch and writes its report"));
		assertEquals("Registers a batch and writes its report", updatedIntake.getDescription());
		assertEquals(updatedIntake, dataManager.getTaskExecutor(intakeId));

		// call under test - any authenticated user lists the registrations, ordered by executorId
		List<TaskExecutorRegistration> listed = new ArrayList<>();
		String executorPageToken = null;
		do {
			ListTaskExecutorResponse executorPage = dataManager.listTaskExecutors(new ListTaskExecutorRequest().setNextPageToken(executorPageToken));
			executorPage.getPage().stream().filter(registration -> executorsToDelete.contains(registration.getExecutorId())).forEach(listed::add);
			executorPageToken = executorPage.getNextPageToken();
		} while (executorPageToken != null);
		assertEquals(List.of(cirro, updatedIntake), listed);

		project = dataManager.createEntity(new Project().setName("ITCurationTaskRunTest" + UUID.randomUUID()));
		Folder data = dataManager.createEntity(new Folder().setName("data").setParentId(project.getId()));
		Folder submissions = dataManager.createEntity(new Folder().setName("submissions").setParentId(project.getId()));
		Folder reports = dataManager.createEntity(new Folder().setName("reports").setParentId(project.getId()));
		AccessControlList acl = dataManager.getACL(project.getId());
		ResourceAccess contributorAccess = new ResourceAccess();
		contributorAccess.setPrincipalId(contributorId);
		contributorAccess.setAccessType(new HashSet<>(Set.of(ACCESS_TYPE.READ, ACCESS_TYPE.CREATE, ACCESS_TYPE.UPDATE, ACCESS_TYPE.DOWNLOAD)));
		acl.getResourceAccess().add(contributorAccess);
		dataManager.updateACL(acl);

		dataManager.createOrganization(new CreateOrganizationRequest().setOrganizationName(ORGANIZATION_NAME));
		// distribution and subjects, the per-file and per-subject arrays of an RDDC sidecar, are validated an entry at a time
		JsonSchema file = new JsonSchema().setType(Type.object).setProperties(Map.of("fileName", new JsonSchema().setType(Type.string)))
				.setRequired(List.of("fileName"));
		JsonSchema subject = new JsonSchema().setType(Type.object).setProperties(Map.of("subjectId", new JsonSchema().setType(Type.string)))
				.setRequired(List.of("subjectId"));
		AsyncJobHelper.assertAysncJobResult(dataManager, AsynchJobType.CreateJsonSchema,
				new CreateSchemaRequest().setSchema(new JsonSchema().set$id(SIDECAR_SCHEMA_ID).setType(Type.object)
						.setProperties(Map.of("batchId", new JsonSchema().setType(Type.string),
								"distribution", new JsonSchema().setType(Type.array).setItems(file),
								"subjects", new JsonSchema().setType(Type.array).setItems(subject)))
						.setRequired(List.of("batchId", "distribution"))),
				(CreateSchemaResponse response) -> assertNotNull(response.getNewVersionInfo()), MAX_WAIT_MS);

		CurationTask uploadTask = dataManager.createCurationTask(new CurationTask()
				.setProjectId(project.getId())
				.setDataType("intake:source-1")
				.setInstructions("Upload a batch, then submit its sidecar")
				.setAssigneePrincipalId(contributorId.toString())
				.setTaskProperties(new UploadTaskProperties()
						.setSourceId("source-1")
						.setDataFolderId(data.getId())
						.setSubmissionsFolderId(submissions.getId())
						.setReportFolderId(reports.getId())
						.setSidecarSchemaId(SIDECAR_SCHEMA_ID)
						.setExecutorId(intakeId)
						.setRunAsPrincipalId(dataManagerId)
						.setHeartbeatSeconds(2700L)
						.setNextTaskTemplate(new NextTaskTemplate().setDataType("qc:${sourceId}:${batchId}").setExecutorId(cirroId)
								.setHeartbeatSeconds(900L))));
		Long taskId = uploadTask.getTaskId();

		TaskSubmissionAttestation attestation = new TaskSubmissionAttestation().setAccepted(true).setTextVersion("intake-attestation-v1");

		// call under test - a sidecar whose second file is invalid fails the job, naming that file, and starts no run
		String invalidSidecarId = uploadSidecar("batch-0.sidecar.json",
				"{\"batchId\":\"batch-0\",\"distribution\":[{\"fileName\":\"a.fastq\"},{\"name\":\"b.fastq\"}],\"subjects\":[{\"subjectId\":\"s1\"}]}");
		String invalidMessage = assertThrows(SynapseBadRequestException.class, () -> submit(contributor, taskId,
				new TaskSubmissionRequest().setSidecarFileHandleId(invalidSidecarId).setAttestation(attestation))).getMessage();
		assertTrue(invalidMessage.contains("#/distribution/1: required key [fileName] not found"), invalidMessage);
		assertEquals(List.of(), dataManager.listTaskRuns(taskId, new ListTaskRunRequest()).getPage());

		String sidecarId = uploadSidecar("batch-1.sidecar.json",
				"{\"batchId\":\"batch-1\",\"distribution\":[{\"fileName\":\"a.fastq\"},{\"fileName\":\"b.fastq\"}],\"subjects\":[{\"subjectId\":\"s1\"}]}");
		TaskSubmissionRequest submission = new TaskSubmissionRequest()
				.setSidecarFileHandleId(sidecarId)
				.setAttestation(attestation);
		String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

		// call under test - submit, in the caller's trace
		TaskRun submitted = waitForSubmission(contributor, taskId, contributor.startTaskSubmission(taskId, submission, traceparent));
		Long runId = submitted.getRunId();
		assertEquals(traceparent, submitted.getTraceparent());
		assertEquals(TaskRunState.PENDING, submitted.getState());
		assertEquals(TaskRunTrigger.SUBMISSION, submitted.getTrigger());
		assertEquals(contributorId.toString(), submitted.getSubmittedBy());
		assertEquals(dataManagerId.toString(), submitted.getRunAs());
		assertEquals(intakeId, submitted.getExecutorId());
		assertEquals("batch-1", submitted.getBatchId());
		assertEquals("intake-attestation-v1", submitted.getAttestationTextVersion());
		assertEquals(2700L, submitted.getHeartbeatSeconds());
		assertEquals(1L, submitted.getSubmissionVersionNumber());
		assertEquals("batch-1.sidecar.json", dataManager.getEntityById(submitted.getSubmissionEntityId()).getName());

		JSONObject invocation = waitForBody(invocations);
		assertEquals(traceparent, invocationTraceparents.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS));
		String subjectToken = invocation.getString("subjectToken");
		assertEquals(Set.of("taskId", "runId", "subjectToken"), invocation.keySet());
		assertEquals(taskId, invocation.getLong("taskId"));
		assertEquals(runId, invocation.getLong("runId"));
		Claims subjectClaims = claimsOf(subjectToken);
		assertEquals(intakeClient.getClient_id(), subjectClaims.getAudience());
		assertEquals("TASK_RUN_SUBJECT_TOKEN", subjectClaims.get("token_type", String.class));
		assertEquals(Map.of("client_id", intakeClient.getClient_id()), subjectClaims.get("may_act"));
		assertEquals(taskId.toString(), subjectClaims.get("synapse_task_id", String.class));
		assertEquals(runId.toString(), subjectClaims.get("synapse_run_id", String.class));
		assertEquals(intakePolicy.getSubjectTokenLifetimeSeconds(),
				(subjectClaims.getExpiration().getTime() - subjectClaims.getIssuedAt().getTime()) / 1000L);

		SynapseClient executor = newClient();
		executor.setBearerAuthorizationToken(subjectToken);
		assertThrows(SynapseUnauthorizedException.class, executor::getMyProfile);

		// call under test - token exchange, which consumes the subject token
		OIDCTokenResponse runTokens = exchange(executor, intakeSecret, subjectToken);
		Claims runClaims = claimsOf(runTokens.getAccess_token());
		// a run's tokens carry the issuer of the stack's discovery document, which an executor checks
		String issuer = dataManager.getOIDConnectConfiguration().getIssuer();
		assertEquals(issuer, subjectClaims.getIssuer());
		assertEquals(issuer, runClaims.getIssuer());
		assertEquals(Map.of("sub", intakeClient.getClient_id()), runClaims.get("act"));
		assertEquals(taskId.toString(), runClaims.get("synapse_task_id", String.class));
		assertEquals(runId.toString(), runClaims.get("synapse_run_id", String.class));
		assertEquals("Bearer", runTokens.getToken_type());
		assertEquals("urn:ietf:params:oauth:token-type:access_token", runTokens.getIssued_token_type());
		assertNotNull(runTokens.getRefresh_token());
		assertEquals(intakePolicy.getAccessTokenLifetimeSeconds(), runTokens.getExpires_in());
		String replayMessage = assertThrows(SynapseBadRequestException.class, () -> exchange(executor, intakeSecret, subjectToken)).getMessage();
		assertEquals("invalid_grant. Invalid subject token.", replayMessage);

		executor.removeAuthorizationHeader();
		executor.setBearerAuthorizationToken(runTokens.getAccess_token());

		// call under test - get the run's context with the run's access token
		TaskRunContext context = executor.getTaskRunContext(taskId, runId);
		assertEquals(uploadTask, context.getTask());
		assertEquals(runId, context.getRun().getRunId());
		assertEquals(TaskRunState.RUNNING, context.getRun().getState());

		// call under test - a run's access token may read only its own run, not list the task's runs
		String listMessage = assertThrows(SynapseForbiddenException.class, () -> executor.listTaskRuns(taskId, new ListTaskRunRequest()))
				.getMessage();
		assertEquals("A run's access token cannot list a task's runs.", listMessage);

		// call under test - a caller whose token is bound to no run needs READ on the project
		assertEquals(runId, dataManager.getTaskRunContext(taskId, runId).getRun().getRunId());

		// call under test - status
		TaskRun reported = executor.updateTaskRunStatus(taskId, runId, new TaskRunStatusRequest().setProgress(50L).setMessage("Registering files"));
		assertEquals(50L, reported.getProgress());
		assertEquals("Registering files", reported.getMessage());

		// call under test - refresh; the new access token is bound to the run as well
		executor.removeAuthorizationHeader();
		executor.setBasicAuthorizationCredentials(intakeSecret.getClient_id(), intakeSecret.getClient_secret());
		OIDCTokenResponse refreshedTokens = executor.getTokenResponse(OAuthGrantType.refresh_token, null, null,
				runTokens.getRefresh_token(), null, null);
		assertEquals(issuer, claimsOf(refreshedTokens.getAccess_token()).getIssuer());
		assertEquals(intakePolicy.getAccessTokenLifetimeSeconds(), refreshedTokens.getExpires_in());
		executor.removeAuthorizationHeader();
		executor.setBearerAuthorizationToken(refreshedTokens.getAccess_token());
		assertEquals(75L, executor.updateTaskRunStatus(taskId, runId, new TaskRunStatusRequest().setProgress(75L)).getProgress());
		// a status that changes nothing is a heartbeat only, and adds no event
		assertEquals(75L, executor.updateTaskRunStatus(taskId, runId, new TaskRunStatusRequest().setProgress(75L)).getProgress());

		// the run's access token acts as the run-as user
		assertEquals(dataManagerId.toString(), executor.getMyProfile().getOwnerId());

		// a run's access token can neither record the run-as user's consent nor start a run
		CurationTask manualTask = new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:qc")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(cirroId).setRunAsPrincipalId(dataManagerId));
		String saveMessage = assertThrows(SynapseForbiddenException.class, () -> executor.createCurationTask(manualTask)).getMessage();
		assertEquals("A run's access token cannot save runAsPrincipalId; the run-as user must save the task.", saveMessage);
		Long manualTaskId = dataManager.createCurationTask(manualTask).getTaskId();
		String startMessage = assertThrows(SynapseForbiddenException.class, () -> executor.startTaskRun(manualTaskId)).getMessage();
		assertEquals("A run's access token cannot start a run.", startMessage);

		// call under test - complete
		TaskRun completed = executor.completeTaskRun(taskId, runId, new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));
		assertEquals(TaskRunState.COMPLETED, completed.getState());
		assertEquals(TaskRunOutcome.SUCCEEDED, completed.getOutcome());
		assertThrows(SynapseUnauthorizedException.class, executor::getMyProfile);
		// a retried completion is unauthenticated, which an executor treats as done
		assertThrows(SynapseUnauthorizedException.class, () -> executor.completeTaskRun(taskId, runId,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));
		executor.removeAuthorizationHeader();
		executor.setBasicAuthorizationCredentials(intakeSecret.getClient_id(), intakeSecret.getClient_secret());
		String completedRefreshMessage = assertThrows(SynapseBadRequestException.class, () -> executor.getTokenResponse(
				OAuthGrantType.refresh_token, null, null, refreshedTokens.getRefresh_token(), null, null)).getMessage();
		assertEquals("The token does not match an existing token.", completedRefreshMessage);

		// call under test - once the registration is deleted, a subject token minted before the delete cannot be exchanged
		Long runBeforeDelete = submit(contributor, taskId, submission).getRunId();
		String subjectTokenBeforeDelete = waitForBody(invocations).getString("subjectToken");
		adminSynapse.deleteTaskExecutor(intakeId);
		String deregisteredExchangeMessage = assertThrows(SynapseBadRequestException.class,
				() -> exchange(executor, intakeSecret, subjectTokenBeforeDelete)).getMessage();
		assertEquals("invalid_grant. Invalid subject token.", deregisteredExchangeMessage);
		adminSynapse.createTaskExecutor(updatedIntake);

		JSONObject launch = waitForBody(launches);
		// the next task's run, and its Cirro launch, continue the submission's trace
		assertEquals(traceparent, launchTraceparents.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS));
		// a launch passes through Cirro, so the task and run are only in the subject token's claims
		assertEquals(Set.of("subjectToken", "input"), launch.keySet());
		assertEquals("synapse-run://samplesheet.csv", launch.getString("input"));
		Claims qcSubjectClaims = claimsOf(launch.getString("subjectToken"));
		Long qcTaskId = Long.valueOf(qcSubjectClaims.get("synapse_task_id", String.class));
		Long qcRunId = Long.valueOf(qcSubjectClaims.get("synapse_run_id", String.class));
		CurationTask qcTask = dataManager.getMetadataTask(qcTaskId);
		assertEquals("qc:source-1:batch-1", qcTask.getDataType());
		assertEquals(project.getId(), qcTask.getProjectId());
		ExternalExecutionTaskProperties expectedQcProperties = new ExternalExecutionTaskProperties()
				.setExecutorId(cirroId)
				.setRunAsPrincipalId(dataManagerId)
				.setHeartbeatSeconds(900L)
				.setInputTaskId(taskId)
				.setInputRunId(runId);
		assertEquals(expectedQcProperties, qcTask.getTaskProperties());

		assertEquals(cirroPolicy.getSubjectTokenLifetimeSeconds(),
				(qcSubjectClaims.getExpiration().getTime() - qcSubjectClaims.getIssuedAt().getTime()) / 1000L);

		SynapseClient cirroExecutor = newClient();
		OIDCTokenResponse qcRunTokens = exchange(cirroExecutor, cirroSecret, launch.getString("subjectToken"));
		assertEquals(cirroPolicy.getAccessTokenLifetimeSeconds(), qcRunTokens.getExpires_in());
		assertNull(qcRunTokens.getRefresh_token());
		cirroExecutor.removeAuthorizationHeader();
		cirroExecutor.setBearerAuthorizationToken(qcRunTokens.getAccess_token());

		TaskRunContext qcContext = cirroExecutor.getTaskRunContext(qcTaskId, qcRunId);
		assertEquals(TaskRunTrigger.ON_COMPLETED, qcContext.getRun().getTrigger());
		assertEquals(traceparent, qcContext.getRun().getTraceparent());
		assertEquals(900L, qcContext.getRun().getHeartbeatSeconds());
		assertEquals(expectedQcProperties, qcContext.getTask().getTaskProperties());

		TaskRun qcCompleted = cirroExecutor.completeTaskRun(qcTaskId, qcRunId,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED_WITH_FINDINGS));
		assertEquals(TaskRunState.COMPLETED, qcCompleted.getState());
		assertEquals(TaskRunOutcome.SUCCEEDED_WITH_FINDINGS, qcCompleted.getOutcome());

		// call under test - the run-as user starts a run of an External Execution task
		TaskRun started = dataManager.startTaskRun(manualTaskId);
		assertEquals(TaskRunTrigger.MANUAL, started.getTrigger());
		assertEquals(TaskRunState.PENDING, started.getState());
		Claims manualSubjectClaims = claimsOf(waitForBody(launches).getString("subjectToken"));
		assertEquals(manualTaskId.toString(), manualSubjectClaims.get("synapse_task_id", String.class));
		assertEquals(started.getRunId().toString(), manualSubjectClaims.get("synapse_run_id", String.class));

		// a run's access token stays delegated when its task, and with it the run, is deleted
		// a resubmitted sidecar is a new version
		TaskRun resubmitted = submit(contributor, taskId, submission);
		assertEquals(3L, resubmitted.getSubmissionVersionNumber());
		OIDCTokenResponse orphanedTokens = exchange(executor, intakeSecret, waitForBody(invocations).getString("subjectToken"));

		// call under test - list the task's runs, newest first
		ListTaskRunResponse runs = dataManager.listTaskRuns(taskId, new ListTaskRunRequest());
		assertEquals(new ListTaskRunResponse().setPage(List.of(dataManager.getTaskRunContext(taskId, resubmitted.getRunId()).getRun(),
				dataManager.getTaskRunContext(taskId, runBeforeDelete).getRun(), dataManager.getTaskRunContext(taskId, runId).getRun())),
				runs);
		// call under test - a limit of 1 gets only the newest run
		assertEquals(new ListTaskRunResponse().setPage(List.of(runs.getPage().get(0))).setNextPageToken("1a1"),
				dataManager.listTaskRuns(taskId, new ListTaskRunRequest().setLimit(1L)));

		// call under test - the first run's history, oldest first
		List<TaskRunEvent> events = dataManager.listTaskRunEvents(taskId, runId, new ListTaskRunEventRequest()).getPage();
		// The executor exchanged the subject token before its answer reached Synapse, so the attempt can come either side
		// of the exchange
		List<TaskRunEvent> attempts = events.stream().filter(event -> TaskRunEventType.INVOCATION_ATTEMPTED == event.getType()).toList();
		assertEquals(1, attempts.size());
		assertEquals(1L, attempts.get(0).getAttempt());
		assertEquals(202L, attempts.get(0).getHttpStatus());
		List<TaskRunEvent> others = events.stream().filter(event -> TaskRunEventType.INVOCATION_ATTEMPTED != event.getType()).toList();
		assertEquals(List.of(TaskRunEventType.SUBMITTED, TaskRunEventType.TOKEN_EXCHANGED, TaskRunEventType.STATUS_REPORTED,
				TaskRunEventType.STATUS_REPORTED, TaskRunEventType.COMPLETED, TaskRunEventType.TOKENS_REVOKED),
				others.stream().map(TaskRunEvent::getType).toList());
		assertEquals(contributorId.toString(), others.get(0).getPrincipalId());
		assertEquals(dataManagerId.toString(), others.get(1).getPrincipalId());
		assertEquals("Registering files", others.get(2).getMessage());
		assertNull(others.get(3).getMessage());
		assertEquals("SUCCEEDED", others.get(4).getMessage());
		executor.removeAuthorizationHeader();
		executor.setBearerAuthorizationToken(orphanedTokens.getAccess_token());
		String eventsMessage = assertThrows(SynapseForbiddenException.class,
				() -> executor.listTaskRunEvents(taskId, resubmitted.getRunId(), new ListTaskRunEventRequest())).getMessage();
		assertEquals("A run's access token cannot list a run's events.", eventsMessage);

		dataManager.deleteMetadataTask(taskId);
		assertThrows(SynapseNotFoundException.class, () -> dataManager.listTaskRuns(taskId, new ListTaskRunRequest()));
		executor.removeAuthorizationHeader();
		executor.setBearerAuthorizationToken(orphanedTokens.getAccess_token());
		assertEquals(dataManagerId.toString(), executor.getMyProfile().getOwnerId());
		CurationTask afterDelete = new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:after-delete")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(cirroId).setRunAsPrincipalId(dataManagerId));
		String orphanedSaveMessage = assertThrows(SynapseForbiddenException.class, () -> executor.createCurationTask(afterDelete)).getMessage();
		assertEquals("A run's access token cannot save runAsPrincipalId; the run-as user must save the task.", orphanedSaveMessage);
		String orphanedSubmitMessage = assertThrows(SynapseForbiddenException.class,
				() -> submit(executor, taskId, submission)).getMessage();
		assertEquals("A run's access token cannot submit to a task.", orphanedSubmitMessage);
		String otherRunMessage = assertThrows(SynapseForbiddenException.class, () -> executor.getTaskRunContext(qcTaskId, qcRunId)).getMessage();
		assertEquals("The access token is not bound to this run.", otherRunMessage);
		executor.removeAuthorizationHeader();
		executor.setBasicAuthorizationCredentials(intakeSecret.getClient_id(), intakeSecret.getClient_secret());
		String orphanedRefreshMessage = assertThrows(SynapseBadRequestException.class, () -> executor.getTokenResponse(
				OAuthGrantType.refresh_token, null, null, orphanedTokens.getRefresh_token(), null, null)).getMessage();
		assertEquals("invalid_grant. The refresh token is bound to no run.", orphanedRefreshMessage);

		dataManager.deleteEntity(project, true);
		project = null;

		// call under test - delete
		adminSynapse.deleteTaskExecutor(intakeId);
		adminSynapse.deleteTaskExecutor(cirroId);
		assertThrows(SynapseNotFoundException.class, () -> dataManager.getTaskExecutor(intakeId));

		// a deregistered client's refresh tokens are gone, with the access tokens they issued
		String deregisteredRefreshMessage = assertThrows(SynapseBadRequestException.class, () -> executor.getTokenResponse(
				OAuthGrantType.refresh_token, null, null, orphanedTokens.getRefresh_token(), null, null)).getMessage();
		assertEquals("The token does not match an existing token.", deregisteredRefreshMessage);
		executor.removeAuthorizationHeader();
		executor.setBearerAuthorizationToken(orphanedTokens.getAccess_token());
		assertThrows(SynapseUnauthorizedException.class, () -> executor.getMyProfile());
	}

	@Test
	public void testExchangePolicyCRUDWithACT() throws Exception {
		String clientId = createVerifiedClient("exchange policy client").getClient_id();
		TaskExecutorRegistration registration = new TaskExecutorRegistration()
				.setExecutorId("it-policy-" + UUID.randomUUID())
				.setOauthClientId(clientId)
				.setEndpointUrl("http://localhost:" + executorServer.getAddress().getPort() + "/invoke")
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()));
		executorsToDelete.add(registration.getExecutorId());

		// a client with no policy cannot be registered
		assertThrows(SynapseNotFoundException.class, () -> adminSynapse.getOAuthClientTokenExchangePolicy(clientId));
		String unregisteredMessage = assertThrows(SynapseBadRequestException.class, () -> adminSynapse.createTaskExecutor(registration))
				.getMessage();
		assertEquals("The OAuth client " + clientId + " has no exchange policy that allows execution consent.", unregisteredMessage);

		// call under test - create, with the default subject token lifetime
		OAuthClientTokenExchangePolicy created = adminSynapse.putOAuthClientTokenExchangePolicy(clientId,
				exchangePolicy(300L, 3600L).setSubjectTokenLifetimeSeconds(null));
		assertNotNull(created.getEtag());
		assertNotNull(created.getModifiedOn());
		assertEquals(exchangePolicy(300L, 3600L).setClientId(clientId).setEtag(created.getEtag()).setModifiedOn(created.getModifiedOn())
				.setModifiedBy(adminSynapse.getMyProfile().getOwnerId()), created);

		// call under test - get
		assertEquals(created, adminSynapse.getOAuthClientTokenExchangePolicy(clientId));

		adminSynapse.createTaskExecutor(registration);

		// call under test - a create for a client with a policy is a conflict
		assertThrows(SynapseConflictingUpdateException.class,
				() -> adminSynapse.putOAuthClientTokenExchangePolicy(clientId, exchangePolicy(60L, 600L).setMaxDelegationLifetimeSeconds(600L)));

		// call under test - replace, with the current etag
		OAuthClientTokenExchangePolicy replacement = exchangePolicy(60L, 600L).setAllowRefresh(false).setMaxDelegationLifetimeSeconds(600L)
				.setAllowExecutionConsent(false);
		OAuthClientTokenExchangePolicy replaced = adminSynapse.putOAuthClientTokenExchangePolicy(clientId,
				replacement.setEtag(created.getEtag()));
		assertNotEquals(created.getEtag(), replaced.getEtag());
		assertEquals(replacement.setClientId(clientId).setEtag(replaced.getEtag()).setModifiedOn(replaced.getModifiedOn())
				.setModifiedBy(created.getModifiedBy()), replaced);
		assertEquals(replaced, adminSynapse.getOAuthClientTokenExchangePolicy(clientId));

		// a data manager cannot consent to the executor's runs once its policy disallows it
		project = dataManager.createEntity(new Project().setName("ITCurationTaskRunTest" + UUID.randomUUID()));
		Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());
		CurationTask task = new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:qc")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(registration.getExecutorId()).setRunAsPrincipalId(dataManagerId));
		String consentMessage = assertThrows(SynapseBadRequestException.class, () -> dataManager.createCurationTask(task)).getMessage();
		assertEquals("The OAuth client " + clientId + " has no exchange policy that allows execution consent.", consentMessage);

		// call under test - a replacement with a stale etag is a conflict, and changes nothing
		assertThrows(SynapseConflictingUpdateException.class,
				() -> adminSynapse.putOAuthClientTokenExchangePolicy(clientId, exchangePolicy(300L, 3600L).setEtag(created.getEtag())));
		assertEquals(replaced, adminSynapse.getOAuthClientTokenExchangePolicy(clientId));

		// call under test - any signed-in user reads a policy, but only the Access and Compliance Team changes it
		assertEquals(replaced, dataManager.getOAuthClientTokenExchangePolicy(clientId));
		assertThrows(SynapseForbiddenException.class, () -> newClient().getOAuthClientTokenExchangePolicy(clientId));
		assertThrows(SynapseForbiddenException.class, () -> dataManager.putOAuthClientTokenExchangePolicy(clientId, replaced));
		assertThrows(SynapseForbiddenException.class, () -> dataManager.deleteOAuthClientTokenExchangePolicy(clientId));

		// call under test - delete, then delete again
		adminSynapse.deleteOAuthClientTokenExchangePolicy(clientId);
		assertThrows(SynapseNotFoundException.class, () -> adminSynapse.getOAuthClientTokenExchangePolicy(clientId));
		adminSynapse.deleteOAuthClientTokenExchangePolicy(clientId);
	}

	@Test
	public void testStartTaskRunWithRejectingExecutor() throws Exception {
		Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());
		String clientId = createVerifiedClient("rejecting executor").getClient_id();
		adminSynapse.putOAuthClientTokenExchangePolicy(clientId, exchangePolicy(300L, 3600L));
		String executorId = "it-reject-" + UUID.randomUUID();
		executorsToDelete.add(executorId);
		adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(executorId)
				.setOauthClientId(clientId)
				.setEndpointUrl("http://localhost:" + executorServer.getAddress().getPort() + "/reject")
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName())));
		project = dataManager.createEntity(new Project().setName("ITCurationTaskRunTest" + UUID.randomUUID()));
		// the bootstrap group of all users is never an error contact
		CurationTask toAllUsers = new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:rejected")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(executorId).setRunAsPrincipalId(dataManagerId)
						.setOnErrorNotifyPrincipalId(BOOTSTRAP_PRINCIPAL.AUTHENTICATED_USERS_GROUP.getPrincipalId().toString()));
		String allUsersMessage = assertThrows(SynapseBadRequestException.class, () -> dataManager.createCurationTask(toAllUsers)).getMessage();
		assertEquals("The onErrorNotifyPrincipalId '273948' is a bootstrap principal.", allUsersMessage);
		Long taskId = dataManager.createCurationTask(toAllUsers.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(executorId)
				.setRunAsPrincipalId(dataManagerId).setOnErrorNotifyPrincipalId(contributorId.toString()))).getTaskId();

		// call under test - the executor answers the invocation with 400
		Long runId = dataManager.startTaskRun(taskId).getRunId();
		waitForBody(rejections);

		TaskRun run = waitForState(taskId, runId, TaskRunState.NEEDS_ATTENTION);
		assertEquals("The executor rejected the invocation with status 400.", run.getMessage());
		List<TaskRunEvent> events = dataManager.listTaskRunEvents(taskId, runId, new ListTaskRunEventRequest()).getPage();
		assertEquals(List.of(TaskRunEventType.STARTED, TaskRunEventType.INVOCATION_ATTEMPTED, TaskRunEventType.NEEDS_ATTENTION),
				events.stream().map(TaskRunEvent::getType).toList());
		assertEquals(400L, events.get(1).getHttpStatus());
		assertEquals(run.getMessage(), events.get(2).getMessage());

		// the run-as user and the task's error contact are told
		String notice = waitForNotice(dataManager, runId);
		assertTrue(notice.contains("The executor rejected the invocation with status 400."), notice);
		assertTrue(notice.contains(executorId), notice);
		waitForNotice(contributor, runId);
	}

	@Test
	public void testListAndCancelRunsWithACT() throws Exception {
		// A member of the Access and Compliance Team who is not an administrator, and has no READ on the project
		SynapseClient actMember = newClient();
		Long actMemberId = SynapseClientHelper.createUser(adminSynapse, actMember);
		String actTeamId = BOOTSTRAP_PRINCIPAL.ACCESS_AND_COMPLIANCE_GROUP.getPrincipalId().toString();
		adminSynapse.addTeamMember(actTeamId, actMemberId.toString(), null, null);
		try {
			Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());
			OAuthClient client = createVerifiedClient("cancelled executor");
			OAuthClientIdAndSecret secret = dataManager.createOAuthClientSecret(client.getClient_id());
			adminSynapse.putOAuthClientTokenExchangePolicy(client.getClient_id(), exchangePolicy(300L, 3600L));
			String executorId = "it-cancel-" + UUID.randomUUID();
			executorsToDelete.add(executorId);
			adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
					.setExecutorId(executorId)
					.setOauthClientId(client.getClient_id())
					.setEndpointUrl("http://localhost:" + executorServer.getAddress().getPort() + "/invoke")
					.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName())));
			project = dataManager.createEntity(new Project().setName("ITCurationTaskRunTest" + UUID.randomUUID()));
			Long taskId = dataManager.createCurationTask(new CurationTask()
					.setProjectId(project.getId())
					.setDataType("manual:cancelled")
					.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(executorId).setRunAsPrincipalId(dataManagerId)))
					.getTaskId();
			Long runId = dataManager.startTaskRun(taskId).getRunId();
			SynapseClient executor = newClient();
			OIDCTokenResponse runTokens = exchange(executor, secret, waitForBody(invocations).getString("subjectToken"));
			TaskRun running = waitForState(taskId, runId, TaskRunState.RUNNING);

			// call under test - ACT lists every task's RUNNING runs, newest first, and this test's run is the newest
			ListTaskRunResponse runningRuns = actMember.listAllTaskRuns(new ListTaskRunRequest().setState(TaskRunState.RUNNING));
			assertEquals(running, runningRuns.getPage().get(0));
			assertTrue(runningRuns.getPage().stream().allMatch(run -> TaskRunState.RUNNING == run.getState()));
			assertTrue(actMember.listAllTaskRuns(new ListTaskRunRequest().setState(TaskRunState.PENDING)).getPage().stream()
					.noneMatch(run -> runId.equals(run.getRunId())));
			// call under test - ACT reads the task's runs, a run and its events without READ on the project
			assertEquals(new ListTaskRunResponse().setPage(List.of(running)),
					actMember.listTaskRuns(taskId, new ListTaskRunRequest().setState(TaskRunState.RUNNING)));
			assertEquals(running, actMember.getTaskRunContext(taskId, runId).getRun());
			assertEquals(TaskRunEventType.STARTED,
					actMember.listTaskRunEvents(taskId, runId, new ListTaskRunEventRequest()).getPage().get(0).getType());

			// call under test - a user outside the Access and Compliance Team can neither list every run nor cancel one
			assertThrows(SynapseForbiddenException.class, () -> dataManager.listAllTaskRuns(new ListTaskRunRequest()));
			assertThrows(SynapseForbiddenException.class, () -> dataManager.cancelTaskRun(taskId, runId));

			// call under test - cancel
			TaskRun cancelled = actMember.cancelTaskRun(taskId, runId);
			assertEquals(TaskRunState.COMPLETED, cancelled.getState());
			assertEquals(TaskRunOutcome.CANCELLED, cancelled.getOutcome());
			assertEquals("Cancelled by ACT.", cancelled.getMessage());
			assertEquals(cancelled, dataManager.getTaskRunContext(taskId, runId).getRun());

			// the run's tokens are revoked
			executor.removeAuthorizationHeader();
			executor.setBasicAuthorizationCredentials(secret.getClient_id(), secret.getClient_secret());
			String refreshMessage = assertThrows(SynapseBadRequestException.class, () -> executor.getTokenResponse(
					OAuthGrantType.refresh_token, null, null, runTokens.getRefresh_token(), null, null)).getMessage();
			assertEquals("The token does not match an existing token.", refreshMessage);
			executor.removeAuthorizationHeader();
			executor.setBearerAuthorizationToken(runTokens.getAccess_token());
			assertThrows(SynapseUnauthorizedException.class, executor::getMyProfile);

			List<TaskRunEvent> cancelEvents = dataManager.listTaskRunEvents(taskId, runId, new ListTaskRunEventRequest()).getPage().stream()
					.filter(event -> TaskRunEventType.CANCELLED == event.getType() || TaskRunEventType.TOKENS_REVOKED == event.getType()).toList();
			assertEquals(List.of(TaskRunEventType.CANCELLED, TaskRunEventType.TOKENS_REVOKED), cancelEvents.stream().map(TaskRunEvent::getType).toList());
			assertEquals(List.of(actMemberId.toString(), actMemberId.toString()), cancelEvents.stream().map(TaskRunEvent::getPrincipalId).toList());

			// call under test - a COMPLETED run cannot be cancelled
			UnknownSynapseServerException conflict = assertThrows(UnknownSynapseServerException.class, () -> actMember.cancelTaskRun(taskId, runId));
			assertEquals(409, conflict.getStatusCode());
		} finally {
			adminSynapse.removeTeamMember(actTeamId, actMemberId.toString());
			adminSynapse.deleteUser(actMemberId);
		}
	}

	@Test
	public void testStartTaskRunWithTraceparent() throws Exception {
		Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());
		String clientId = createVerifiedClient("traced executor").getClient_id();
		adminSynapse.putOAuthClientTokenExchangePolicy(clientId, exchangePolicy(300L, 3600L));
		String executorId = "it-trace-" + UUID.randomUUID();
		executorsToDelete.add(executorId);
		TaskExecutorRegistration registration = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(executorId)
				.setOauthClientId(clientId)
				.setEndpointUrl("http://localhost:" + executorServer.getAddress().getPort() + "/invoke")
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()))
				.setTraceUrlTemplate("https://traces.example.org/trace/{traceId}"));
		assertEquals("https://traces.example.org/trace/{traceId}", registration.getTraceUrlTemplate());
		assertEquals(registration, dataManager.getTaskExecutor(executorId));
		project = dataManager.createEntity(new Project().setName("ITCurationTaskRunTest" + UUID.randomUUID()));
		Long taskId = dataManager.createCurationTask(new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:traced")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(executorId).setRunAsPrincipalId(dataManagerId)))
				.getTaskId();
		String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

		// call under test - the run and its invocation keep the caller's trace
		TaskRun traced = dataManager.startTaskRun(taskId, traceparent);
		assertEquals(traceparent, traced.getTraceparent());
		assertEquals(traced.getRunId(), waitForBody(invocations).getLong("runId"));
		assertEquals(traceparent, invocationTraceparents.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS));

		// call under test - a valid traceparent of a higher version is kept as version 00
		TaskRun downgraded = dataManager.startTaskRun(taskId, "01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-future");
		assertEquals(traceparent, downgraded.getTraceparent());
		assertEquals(downgraded.getRunId(), waitForBody(invocations).getLong("runId"));
		assertEquals(traceparent, invocationTraceparents.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS));

		// call under test - a run started without a traceparent starts a new trace
		TaskRun untraced = dataManager.startTaskRun(taskId);
		assertTrue(NEW_TRACEPARENT.matcher(untraced.getTraceparent()).matches(), untraced.getTraceparent());
		assertEquals(untraced.getRunId(), waitForBody(invocations).getLong("runId"));
		assertEquals(untraced.getTraceparent(), invocationTraceparents.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS));
		assertEquals(untraced.getTraceparent(), dataManager.getTaskRunContext(taskId, untraced.getRunId()).getRun().getTraceparent());
	}

	private TaskRun waitForState(Long taskId, Long runId, TaskRunState state) throws Exception {
		long start = System.currentTimeMillis();
		while (true) {
			TaskRun run = dataManager.getTaskRunContext(taskId, runId).getRun();
			if (state == run.getState()) {
				return run;
			}
			assertTrue(System.currentTimeMillis() - start < MAX_WAIT_MS, "Run " + runId + " did not reach " + state + " within " + MAX_WAIT_MS + " ms");
			Thread.sleep(1000);
		}
	}

	/**
	 * @return the body of the notice about the run in the user's inbox
	 */
	private static String waitForNotice(SynapseClient user, Long runId) throws Exception {
		long start = System.currentTimeMillis();
		while (true) {
			PaginatedResults<MessageBundle> inbox = user.getInbox(List.of(MessageStatusType.UNREAD), MessageSortBy.SEND_DATE, true, 10L, 0L);
			for (MessageBundle bundle : inbox.getResults()) {
				if ("A curation task run needs attention".equals(bundle.getMessage().getSubject())) {
					String body = user.downloadMessage(bundle.getMessage().getId());
					if (body.contains("Run: " + runId + "<")) {
						return body;
					}
				}
			}
			assertTrue(System.currentTimeMillis() - start < MAX_WAIT_MS, "No notice about run " + runId + " within " + MAX_WAIT_MS + " ms");
			Thread.sleep(1000);
		}
	}
}
