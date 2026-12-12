package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseNotFoundException;
import org.sagebionetworks.client.exceptions.SynapseUnauthorizedException;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AccessControlList;
import org.sagebionetworks.repo.model.Folder;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.ResourceAccess;
import org.sagebionetworks.repo.model.auth.JSONWebTokenHelper;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionAttestation;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.curation.metadata.RecordBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.schema.CreateOrganizationRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaResponse;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Type;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import io.jsonwebtoken.Claims;

/**
 * Plays the intake executor of a curation task end to end: the executor that a contributor's submission to an Upload
 * Task invokes.
 */
@ExtendWith(ITTestExtension.class)
public class ITCurationTaskRunTest {

	private static final long MAX_WAIT_MS = 60_000L;
	private static final String ORGANIZATION_NAME = "test.curation.taskrun.organization";
	private static final String SCHEMA_NAME = "integration.test.TaskRunSidecar";
	private static final String SIDECAR_SCHEMA_ID = ORGANIZATION_NAME + "-" + SCHEMA_NAME + "-1.0.0";
	private static final List<OAuthScope> EXECUTOR_SCOPES = List.of(OAuthScope.view, OAuthScope.modify, OAuthScope.download);

	private static SynapseClient contributor;
	private static Long contributorId;

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient dataManager;

	private HttpServer executorServer;
	private BlockingQueue<String> invocations;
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
		executorServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		executorServer.createContext("/invoke", recordAndAccept(invocations));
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
	 * An executor endpoint that records each request body and accepts the invocation.
	 */
	private static HttpHandler recordAndAccept(BlockingQueue<String> bodies) {
		return exchange -> {
			bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			exchange.sendResponseHeaders(202, -1);
			exchange.close();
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

	private static SynapseClient newClient() {
		SynapseClient client = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(client);
		return client;
	}

	private Claims claimsOf(String token) throws SynapseException {
		return JSONWebTokenHelper.parseJWT(token, dataManager.getOIDCJsonWebKeySet()).getBody();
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
		OAuthClient cirroClient = createVerifiedClient("cirro executor");

		String intakeId = "it-intake-" + UUID.randomUUID();
		String cirroId = "it-cirro-" + UUID.randomUUID();
		executorsToDelete.add(intakeId);
		executorsToDelete.add(cirroId);

		// call under test - register both executors
		TaskExecutorRegistration intake = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(intakeId)
				.setOauthClientId(intakeClient.getClient_id())
				.setEndpointUrl("http://localhost:" + port + "/invoke")
				.setScopes(EXECUTOR_SCOPES)
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()))
				.setDescription("Registers a contributor's batch"));
		TaskExecutorRegistration cirro = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(cirroId)
				.setOauthClientId(cirroClient.getClient_id())
				.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch").setPipelineId("qc-pipeline"))
				.setScopes(EXECUTOR_SCOPES)
				.setSupportedTaskProperties(List.of(RecordBasedMetadataTaskProperties.class.getName())));
		assertEquals(adminSynapse.getMyProfile().getOwnerId(), intake.getCreatedBy());

		// call under test - any authenticated user reads a registration
		assertEquals(cirro, dataManager.getTaskExecutor(cirroId));

		// call under test - update
		TaskExecutorRegistration updatedIntake = adminSynapse.updateTaskExecutor(intake.setDescription("Registers a batch and writes its report"));
		assertEquals("Registers a batch and writes its report", updatedIntake.getDescription());
		assertEquals(updatedIntake, dataManager.getTaskExecutor(intakeId));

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
		AsyncJobHelper.assertAysncJobResult(dataManager, AsynchJobType.CreateJsonSchema,
				new CreateSchemaRequest().setSchema(new JsonSchema().set$id(SIDECAR_SCHEMA_ID).setType(Type.object)
						.setProperties(Map.of("batchId", new JsonSchema().setType(Type.string)))
						.setRequired(List.of("batchId"))),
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
						.setRunAsPrincipalId(dataManagerId)));
		Long taskId = uploadTask.getTaskId();

		byte[] sidecarBytes = "{\"batchId\":\"batch-1\",\"files\":[\"a.fastq\",\"b.fastq\"]}".getBytes(StandardCharsets.UTF_8);
		String sidecarId = contributor.multipartUpload(new ByteArrayInputStream(sidecarBytes), (long) sidecarBytes.length,
				"batch-1.sidecar.json", "application/json", null, false, false).getId();
		fileHandlesToDelete.add(sidecarId);

		TaskSubmissionRequest submission = new TaskSubmissionRequest()
				.setSidecarFileHandleId(sidecarId)
				.setAttestation(new TaskSubmissionAttestation().setAccepted(true).setTextVersion("intake-attestation-v1"));

		// call under test - submit
		TaskRun submitted = contributor.submitToCurationTask(taskId, submission);
		Long runId = submitted.getRunId();
		assertEquals(TaskRunState.PENDING, submitted.getState());
		assertEquals(TaskRunTrigger.SUBMISSION, submitted.getTrigger());
		assertEquals(contributorId.toString(), submitted.getSubmittedBy());
		assertEquals(dataManagerId.toString(), submitted.getRunAs());
		assertEquals(intakeId, submitted.getExecutorId());
		assertEquals("batch-1", submitted.getBatchId());
		assertEquals("intake-attestation-v1", submitted.getAttestationTextVersion());
		assertEquals(1L, submitted.getSubmissionVersionNumber());
		assertEquals("batch-1.sidecar.json", dataManager.getEntityById(submitted.getSubmissionEntityId()).getName());

		JSONObject invocation = waitForBody(invocations);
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

		SynapseClient executor = newClient();
		executor.setBearerAuthorizationToken(subjectToken);
		assertThrows(SynapseUnauthorizedException.class, executor::getMyProfile);

		// call under test - get the run and its task, which needs READ on the project
		assertEquals(runId, dataManager.getTaskRunContext(taskId, runId).getRun().getRunId());

		// a resubmitted sidecar is a new version
		assertEquals(2L, contributor.submitToCurationTask(taskId, submission).getSubmissionVersionNumber());

		dataManager.deleteEntity(project, true);
		project = null;

		// call under test - delete
		adminSynapse.deleteTaskExecutor(intakeId);
		adminSynapse.deleteTaskExecutor(cirroId);
		assertThrows(SynapseNotFoundException.class, () -> dataManager.getTaskExecutor(intakeId));
	}
}
