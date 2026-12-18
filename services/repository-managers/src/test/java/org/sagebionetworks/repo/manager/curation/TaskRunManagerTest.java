package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.regex.Pattern;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.EntityId;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.NameConflictException;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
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
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.Clock;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
public class TaskRunManagerTest {

	@Mock
	private CurationTaskDao mockCurationTaskDao;
	@Mock
	private CurationTaskManager mockCurationTaskManager;
	@Mock
	private AuthorizationManager mockAuthorizationManager;
	@Mock
	private TaskRunDao mockTaskRunDao;
	@Mock
	private TaskExecutorDao mockTaskExecutorDao;
	@Mock
	private OAuthClientTokenExchangePolicyDao mockExchangePolicyDao;
	@Mock
	private OAuthClientDao mockOAuthClientDao;
	@Mock
	private UserStatusDao mockUserStatusDao;
	@Mock
	private OpenIDConnectManager mockOpenIDConnectManager;
	@Mock
	private OAuthRefreshTokenDao mockRefreshTokenDao;
	@Mock
	private TaskRunNotificationManager mockNotificationManager;
	@Mock
	private FileHandleManager mockFileHandleManager;
	@Mock
	private EntityManager mockEntityManager;
	@Mock
	private SidecarValidator mockSidecarValidator;
	@Mock
	private HttpClient mockHttpClient;
	@Mock
	private TransactionTemplate mockTransactionTemplate;
	@Mock
	private Clock mockClock;
	@Mock
	private StackConfiguration mockStackConfiguration;
	@Mock
	private HttpResponse<Void> mockResponse;
	@Captor
	private ArgumentCaptor<HttpRequest> requestCaptor;

	private TaskRunManager manager;

	private static final Long TASK_ID = 987L;
	private static final Long RUN_ID = 444L;
	private static final Long RUN_AS_ID = 101L;
	private static final Long CONTRIBUTOR_ID = 201L;
	private static final Long ASSIGNEE_TEAM_ID = 301L;
	private static final String SUBJECT_TOKEN = "the-subject-token";
	private static final long SUBJECT_TOKEN_LIFETIME_SECONDS = 900L;
	private static final List<OAuthScope> EXECUTOR_SCOPES = List.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify);
	// The example of https://www.w3.org/TR/trace-context/#examples-of-http-traceparent-headers
	private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
	private static final Pattern NEW_TRACEPARENT = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-01");

	private final Date createdOn = new Date(1_700_000_000_000L);
	private UserInfo runAsUser;
	private UserInfo contributor;
	private UserInfo boundRunToken;
	private CurationTask uploadTask;
	private TaskExecutorRegistration intake;
	private TaskExecutorRegistration cirro;
	private FileHandle sidecar;

	@BeforeEach
	public void before() {
		when(mockStackConfiguration.getStackIssuer()).thenReturn("https://repo-prod.dev.sagebase.org/auth/v1");
		when(mockStackConfiguration.getStackInstance()).thenReturn("123");
		manager = new TaskRunManager(mockCurationTaskDao, mockCurationTaskManager, mockAuthorizationManager, mockTaskRunDao, mockTaskExecutorDao,
				mockExchangePolicyDao, mockOAuthClientDao, mockUserStatusDao, mockOpenIDConnectManager, mockRefreshTokenDao, mockNotificationManager,
				mockFileHandleManager,
				mockEntityManager, mockSidecarValidator, mockHttpClient,
				mockTransactionTemplate, mockClock, mockStackConfiguration);

		runAsUser = new UserInfo(false, RUN_AS_ID, AuthorizationConstants.DEFAULT_REALM_ID);
		runAsUser.setContext(new CallersContext().setTraceparent(TRACEPARENT));
		contributor = new UserInfo(false, CONTRIBUTOR_ID, AuthorizationConstants.DEFAULT_REALM_ID, Set.of(CONTRIBUTOR_ID, ASSIGNEE_TEAM_ID));
		contributor.setContext(new CallersContext().setTraceparent(TRACEPARENT));
		boundRunToken = runToken(TASK_ID, RUN_ID);
		uploadTask = new CurationTask()
				.setTaskId(TASK_ID)
				.setProjectId("syn123")
				.setDataType("intake:source-1")
				.setAssigneePrincipalId(ASSIGNEE_TEAM_ID.toString())
				.setTaskProperties(new UploadTaskProperties()
						.setSourceId("source-1")
						.setDataFolderId("syn11")
						.setSubmissionsFolderId("syn12")
						.setReportFolderId("syn13")
						.setSidecarSchemaId("org.sage-sidecar-1.0.0")
						.setExecutorId("intake")
						.setRunAsPrincipalId(RUN_AS_ID)
						.setNextTaskTemplate(new NextTaskTemplate()
								.setDataType("qc:${sourceId}:${batchId}")
								.setAssigneePrincipalId("401")
								.setExecutorId("cirro")
								.setHeartbeatSeconds(2700L)
								.setOnErrorNotifyPrincipalId("402")));
		intake = new TaskExecutorRegistration()
				.setExecutorId("intake")
				.setOauthClientId("555")
				.setEndpointUrl("https://abc123.execute-api.us-east-1.amazonaws.com/prod/invoke")
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()));
		cirro = new TaskExecutorRegistration()
				.setExecutorId("cirro")
				.setOauthClientId("666")
				.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch"))
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()));
		// The largest sidecar accepted
		sidecar = new S3FileHandle().setId("fh-1").setFileName("batch-1.sidecar.json").setCreatedBy(CONTRIBUTOR_ID.toString())
				.setContentSize(SidecarValidator.MAX_SIDECAR_BYTES);
	}

	/**
	 * The run-as user, authenticated by an access token of the intake executor whose run claims name the given task and
	 * run, or none.
	 */
	private UserInfo runToken(Long taskId, Long taskRunId) {
		UserInfo user = new UserInfo(false, RUN_AS_ID, AuthorizationConstants.DEFAULT_REALM_ID);
		user.setContext(new CallersContext().setActorClientId("555").setTaskId(taskId).setTaskRunId(taskRunId));
		return user;
	}

	private TaskRun pendingRun() {
		return new TaskRun()
				.setRunId(RUN_ID)
				.setTaskId(TASK_ID)
				.setTrigger(TaskRunTrigger.SUBMISSION)
				.setSubmittedBy(CONTRIBUTOR_ID.toString())
				.setRunAs(RUN_AS_ID.toString())
				.setExecutorId("intake")
				.setState(TaskRunState.PENDING)
				.setSubmissionEntityId("syn99")
				.setSubmissionVersionNumber(1L)
				.setBatchId("batch-1")
				.setAttestationTextVersion("v1")
				.setTraceparent(TRACEPARENT)
				.setCreatedOn(createdOn)
				.setModifiedOn(createdOn)
				.setHeartbeatSeconds(600L);
	}

	private TaskRun runInState(TaskRunState state) {
		return pendingRun().setState(state);
	}

	private static TaskRunEvent event(Long runId, TaskRunEventType type) {
		return new TaskRunEvent().setRunId(runId).setType(type);
	}

	/**
	 * A member of the Access and Compliance Team, with no READ on the task's project.
	 */
	private UserInfo actMember() {
		UserInfo user = new UserInfo(false, 501L, AuthorizationConstants.DEFAULT_REALM_ID);
		user.setContext(new CallersContext());
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(user)).thenReturn(true);
		return user;
	}

	private TaskRun cancelledRun() {
		return runInState(TaskRunState.COMPLETED).setOutcome(TaskRunOutcome.CANCELLED).setMessage(TaskRunManager.CANCELLED_BY_ACT);
	}

	private TaskSubmissionRequest submission() {
		return new TaskSubmissionRequest().setTaskId(TASK_ID).setSidecarFileHandleId("fh-1")
				.setAttestation(new TaskSubmissionAttestation().setAccepted(true).setTextVersion("v1"));
	}

	private void stubTransactionToRunCallback() {
		doAnswer(invocation -> invocation.<TransactionCallback<?>>getArgument(0).doInTransaction(null))
				.when(mockTransactionTemplate).execute(any(TransactionCallback.class));
	}

	private void stubSidecar(String batchId) {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandleForContentRead(contributor, "fh-1")).thenReturn(sidecar);
		when(mockSidecarValidator.validate("org.sage-sidecar-1.0.0", "fh-1", SidecarValidator.MAX_SIDECAR_BYTES)).thenReturn(batchId);
	}

	private TaskRun expectedSubmissionRun(Long versionNumber) {
		return new TaskRun()
				.setTaskId(TASK_ID)
				.setTrigger(TaskRunTrigger.SUBMISSION)
				.setSubmittedBy(CONTRIBUTOR_ID.toString())
				.setRunAs(RUN_AS_ID.toString())
				.setExecutorId("intake")
				.setSubmissionEntityId("syn99")
				.setSubmissionVersionNumber(versionNumber)
				.setBatchId("batch-1")
				.setAttestationTextVersion("v1")
				.setTraceparent(TRACEPARENT)
				.setHeartbeatSeconds(600L);
	}

	/**
	 * Matches the expected run with a traceparent that starts a new, sampled trace in place of its own.
	 */
	private static ArgumentMatcher<TaskRun> withNewTrace(TaskRun expected) {
		return run -> run.getTraceparent() != null && !TRACEPARENT.equals(run.getTraceparent())
				&& NEW_TRACEPARENT.matcher(run.getTraceparent()).matches() && expected.setTraceparent(run.getTraceparent()).equals(run);
	}

	@Test
	public void testSubmitWithNewSidecar() {
		stubSidecar("batch-1");
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenThrow(new NotFoundException("no child"));
		FileEntity toCreate = new FileEntity().setName("batch-1.sidecar.json").setParentId("syn12").setDataFileHandleId("fh-1");
		when(mockEntityManager.createEntity(contributor, toCreate, null)).thenReturn("syn99");
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class))
				.thenReturn(new FileEntity().setId("syn99").setVersionNumber(1L));
		TaskRun created = expectedSubmissionRun(1L).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(expectedSubmissionRun(1L))).thenReturn(created);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.SUBMITTED).setPrincipalId(CONTRIBUTOR_ID.toString()));
	}

	@Test
	public void testSubmitWithNoTraceparent() {
		// A UserInfo built outside a request has no traceparent
		contributor.setContext(new CallersContext());
		stubSidecar("batch-1");
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenReturn(new EntityId().setId("syn99"));
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class)).thenReturn(
				new FileEntity().setId("syn99").setDataFileHandleId("fh-0").setVersionNumber(1L),
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(2L));
		TaskRun created = expectedSubmissionRun(2L).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(argThat(withNewTrace(expectedSubmissionRun(2L))))).thenReturn(created);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
	}

	@Test
	public void testSubmitWithExistingSidecarName() {
		stubSidecar("batch-1");
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenReturn(new EntityId().setId("syn99"));
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class)).thenReturn(
				new FileEntity().setId("syn99").setDataFileHandleId("fh-0").setVersionNumber(1L).setVersionLabel("1"),
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(2L));
		TaskRun created = expectedSubmissionRun(2L).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(expectedSubmissionRun(2L))).thenReturn(created);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
		verify(mockEntityManager).updateEntity(contributor,
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(1L), true, null);
		verify(mockEntityManager, never()).createEntity(any(), any(), any());
	}

	@Test
	public void testSubmitWithNotAssignee() {
		UserInfo stranger = new UserInfo(false, 999L, AuthorizationConstants.DEFAULT_REALM_ID, Set.of(999L));
		stranger.setContext(new CallersContext());
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(stranger, submission()));

		verifyNoInteractions(mockFileHandleManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithRunAccessToken() {
		UserInfo assignee = runToken(TASK_ID, RUN_ID);

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.submit(assignee, submission())).getMessage();

		assertEquals("A run's access token cannot submit to a task.", message);
		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithTaskWithoutAssignee() {
		uploadTask.setAssigneePrincipalId(null);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(contributor, submission()));

		verifyNoInteractions(mockFileHandleManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithAttestationNotAccepted() {
		TaskSubmissionRequest request = submission();
		request.getAttestation().setAccepted(false);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, request)).getMessage();

		assertEquals("The attestation must be accepted.", message);
		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithMissingTaskId() {
		TaskSubmissionRequest request = submission().setTaskId(null);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, request)).getMessage();

		assertEquals("taskId is required.", message);
		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithMissingAttestationTextVersion() {
		TaskSubmissionRequest request = submission();
		request.getAttestation().setTextVersion(null);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, request));

		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithTasksAttestationTextVersion() {
		((UploadTaskProperties) uploadTask.getTaskProperties()).setAttestationTextVersion("v1");
		stubSidecar("batch-1");
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenThrow(new NotFoundException("no child"));
		FileEntity toCreate = new FileEntity().setName("batch-1.sidecar.json").setParentId("syn12").setDataFileHandleId("fh-1");
		when(mockEntityManager.createEntity(contributor, toCreate, null)).thenReturn("syn99");
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class))
				.thenReturn(new FileEntity().setId("syn99").setVersionNumber(1L));
		TaskRun created = expectedSubmissionRun(1L).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(expectedSubmissionRun(1L))).thenReturn(created);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
	}

	@Test
	public void testSubmitWithOtherAttestationTextVersion() {
		((UploadTaskProperties) uploadTask.getTaskProperties()).setAttestationTextVersion("v2");
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("The attestation must accept version v2 of the attestation text.", message);
		verifyNoInteractions(mockFileHandleManager, mockSidecarValidator, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithNotUploadTask() {
		CurationTask qcTask = new CurationTask().setTaskId(TASK_ID).setProjectId("syn123")
				.setAssigneePrincipalId(ASSIGNEE_TEAM_ID.toString())
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId("cirro"));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(qcTask));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("Only an Upload Task accepts submissions.", message);
		verifyNoInteractions(mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithSidecarUploadedByAnotherUser() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandleForContentRead(contributor, "fh-1")).thenThrow(new UnauthorizedException("not the creator"));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(contributor, submission()));

		verifyNoInteractions(mockSidecarValidator, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithInvalidSidecar() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandleForContentRead(contributor, "fh-1")).thenReturn(sidecar);
		when(mockSidecarValidator.validate("org.sage-sidecar-1.0.0", "fh-1", SidecarValidator.MAX_SIDECAR_BYTES))
				.thenThrow(new IllegalArgumentException("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1: required key [fileName] not found"));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1: required key [fileName] not found", message);
		verifyNoInteractions(mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(longs = { SidecarValidator.MAX_SIDECAR_BYTES + 1 })
	public void testSubmitWithSidecarSizeUnknownOrTooLarge(Long contentSize) {
		sidecar.setContentSize(contentSize);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandleForContentRead(contributor, "fh-1")).thenReturn(sidecar);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("The sidecar must be at most 1073741824 bytes.", message);
		verifyNoInteractions(mockSidecarValidator, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithBatchIdMakingNextDataTypeTooLong() {
		// qc:source-1: and 245 characters is one more than CURATION_TASK.DATA_TYPE holds
		stubSidecar("b".repeat(245));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("The batchId makes the next task's dataType longer than 256 characters.", message);
		verifyNoInteractions(mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
		verify(mockCurationTaskDao, never()).getMatchingDataType(any(Long.class), any(String.class));
	}

	/**
	 * Stubs the creation of the submission's run, with the given batchId, after the sidecar is stored as a new version.
	 */
	private TaskRun stubRunCreation(String batchId) {
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenReturn(new EntityId().setId("syn99"));
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class)).thenReturn(
				new FileEntity().setId("syn99").setDataFileHandleId("fh-0").setVersionNumber(1L),
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(2L));
		TaskRun created = expectedSubmissionRun(2L).setBatchId(batchId).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(expectedSubmissionRun(2L).setBatchId(batchId))).thenReturn(created);
		return created;
	}

	@Test
	public void testSubmitWithBatchIdMakingNextDataTypeOfMaxLength() {
		// qc:source-1: and 244 characters is as long as CURATION_TASK.DATA_TYPE holds
		String batchId = "b".repeat(244);
		stubSidecar(batchId);
		TaskRun created = stubRunCreation(batchId);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
		verify(mockCurationTaskDao).getMatchingDataType(123L, "qc:source-1:" + batchId);
	}

	@Test
	public void testSubmitWithLongBatchIdAndNoNextTaskTemplate() {
		((UploadTaskProperties) uploadTask.getTaskProperties()).setNextTaskTemplate(null);
		// No next task, so no dataType bounds the batchId
		String batchId = "b".repeat(300);
		stubSidecar(batchId);
		TaskRun created = stubRunCreation(batchId);

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
		verify(mockCurationTaskDao, never()).getMatchingDataType(any(Long.class), any(String.class));
	}

	@Test
	public void testSubmitWithBatchIdOfExistingNextTask() {
		stubSidecar("batch-1");
		// A resubmission of the batch, whose earlier run already started the next task
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.of("qc:source-1:batch-1"));
		TaskRun created = stubRunCreation("batch-1");

		// call under test
		TaskRun result = manager.submit(contributor, submission());

		assertEquals(created, result);
	}

	@Test
	public void testSubmitWithBatchIdDifferingOnlyByCase() {
		stubSidecar("Batch-1");
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:Batch-1")).thenReturn(Optional.of("qc:source-1:batch-1"));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, submission())).getMessage();

		assertEquals("The batchId makes the next task's dataType qc:source-1:Batch-1, which differs only by case from the dataType"
				+ " qc:source-1:batch-1 of a task in the project.", message);
		verifyNoInteractions(mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	/**
	 * A policy that allows execution consent, with every scope a run may have.
	 */
	private static OAuthClientTokenExchangePolicy policy(String clientId) {
		return new OAuthClientTokenExchangePolicy()
				.setClientId(clientId)
				.setMaxScopes(EXECUTOR_SCOPES)
				.setSubjectTokenLifetimeSeconds(SUBJECT_TOKEN_LIFETIME_SECONDS)
				.setAccessTokenLifetimeSeconds(3600L)
				.setAllowRefresh(true)
				.setMaxDelegationLifetimeSeconds(1_209_600L)
				.setAllowExecutionConsent(true);
	}

	/**
	 * Stubs a due PENDING run of the given executor whose claim succeeds as the given attempt, and whose executor
	 * passes every check before an invocation.
	 */
	private void stubClaimedRun(TaskRun run, TaskExecutorRegistration executor, long attempt) {
		Date now = new Date(createdOn.getTime() + 1_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of(RUN_ID));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(run));
		when(mockTaskRunDao.claimAttempt(RUN_ID, now, new Date(now.getTime() + 10_000L))).thenReturn(Optional.of(attempt));
		when(mockTaskExecutorDao.get(executor.getExecutorId())).thenReturn(Optional.of(executor));
		when(mockExchangePolicyDao.get(executor.getOauthClientId())).thenReturn(Optional.of(policy(executor.getOauthClientId())));
		when(mockOAuthClientDao.isOauthClientVerified(executor.getOauthClientId())).thenReturn(true);
		when(mockUserStatusDao.isDisabled(RUN_AS_ID)).thenReturn(false);
		when(mockOpenIDConnectManager.hasExecutorConsent(RUN_AS_ID, executor.getOauthClientId())).thenReturn(true);
		// The subject token lives as long as the executor's exchange policy says
		when(mockOpenIDConnectManager.createTaskRunSubjectToken(RUN_AS_ID, executor.getOauthClientId(), TASK_ID, RUN_ID,
				EXECUTOR_SCOPES, SUBJECT_TOKEN_LIFETIME_SECONDS, "https://repo-prod.dev.sagebase.org/auth/v1")).thenReturn(SUBJECT_TOKEN);
	}

	private void stubResponse(int status) throws Exception {
		when(mockHttpClient.send(requestCaptor.capture(), eq(TaskRunManager.DISCARDING_BODY_HANDLER))).thenReturn(mockResponse);
		when(mockResponse.statusCode()).thenReturn(status);
	}

	private void stubPendingRunForUpdate() {
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(pendingRun()));
	}

	private static String bodyOf(HttpRequest request) throws Exception {
		CompletableFuture<String> body = new CompletableFuture<>();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
			@Override
			public void onSubscribe(Flow.Subscription subscription) {
				subscription.request(Long.MAX_VALUE);
			}

			@Override
			public void onNext(ByteBuffer item) {
				byte[] chunk = new byte[item.remaining()];
				item.get(chunk);
				bytes.writeBytes(chunk);
			}

			@Override
			public void onError(Throwable throwable) {
				body.completeExceptionally(throwable);
			}

			@Override
			public void onComplete() {
				body.complete(bytes.toString(StandardCharsets.UTF_8));
			}
		});
		return body.get();
	}

	@Test
	public void testInvokeDueRunsWithAcceptedHttpsInvocation() throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(202);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		HttpRequest request = requestCaptor.getValue();
		assertEquals(URI.create("https://abc123.execute-api.us-east-1.amazonaws.com/prod/invoke"), request.uri());
		assertEquals("POST", request.method());
		assertEquals(Optional.of(Duration.ofSeconds(10)), request.timeout());
		assertEquals(Optional.of("application/json"), request.headers().firstValue("Content-Type"));
		assertEquals(Optional.of("Synapse-Executor-Invoker/123"), request.headers().firstValue("User-Agent"));
		assertEquals(Optional.of(TRACEPARENT), request.headers().firstValue("traceparent"));
		assertEquals(Map.of("taskId", TASK_ID.intValue(), "runId", RUN_ID.intValue(), "subjectToken", SUBJECT_TOKEN),
				new JSONObject(bodyOf(request)).toMap());
		verify(mockTaskRunDao).update(runInState(TaskRunState.RUNNING).setMessage(null));
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(1L).setHttpStatus(202L));
	}

	@Test
	public void testInvokeDueRunsWithAcceptedCirroLaunch() throws Exception {
		TaskRun qcRun = pendingRun().setExecutorId("cirro").setTrigger(TaskRunTrigger.ON_COMPLETED);
		stubClaimedRun(qcRun, cirro, 1L);
		stubResponse(202);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		HttpRequest request = requestCaptor.getValue();
		assertEquals(URI.create("https://xyz789.lambda-url.us-east-1.on.aws/launch"), request.uri());
		// A launch passes through Cirro, so it carries no Synapse ID
		assertEquals(Map.of("subjectToken", SUBJECT_TOKEN, "input", "synapse-run://samplesheet.csv"), new JSONObject(bodyOf(request)).toMap());
		assertEquals(Optional.of(TRACEPARENT), request.headers().firstValue("traceparent"));
		verify(mockTaskRunDao).update(runInState(TaskRunState.RUNNING).setMessage(null));
	}

	@Test
	public void testInvokeDueRunsWithRunWithoutTraceparent() throws Exception {
		stubClaimedRun(pendingRun().setTraceparent(null), intake, 1L);
		stubResponse(202);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		assertEquals(Optional.empty(), requestCaptor.getValue().headers().firstValue("traceparent"));
		verify(mockTaskRunDao).update(runInState(TaskRunState.RUNNING).setMessage(null));
	}

	@Test
	public void testInvokeDueRunsWithConflict() throws Exception {
		stubClaimedRun(pendingRun(), intake, 2L);
		stubResponse(409);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.RUNNING).setMessage(null));
	}

	@Test
	public void testInvokeDueRunsWithAcceptedAfterTokenExchangeStartedRun() throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(202);
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao, never()).update(any());
	}

	@ParameterizedTest
	@ValueSource(ints = { 429, 500, 502, 503, 599 })
	public void testInvokeDueRunsWithRetryableStatus(int status) throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(status);

		// call under test
		manager.invokeDueRuns();

		verifyNoInteractions(mockTransactionTemplate);
		verify(mockTaskRunDao, never()).update(any());
	}

	@Test
	public void testInvokeDueRunsWithTimeout() throws Exception {
		stubClaimedRun(pendingRun(), intake, 3L);
		when(mockHttpClient.send(requestCaptor.capture(), eq(TaskRunManager.DISCARDING_BODY_HANDLER)))
				.thenThrow(new HttpTimeoutException("request timed out"));

		// call under test
		manager.invokeDueRuns();

		verifyNoInteractions(mockTransactionTemplate);
		verify(mockTaskRunDao, never()).update(any());
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(3L));
	}

	/**
	 * Stubs the move of the locked PENDING run to NEEDS_ATTENTION for the reason, with a refresh token bound to it.
	 *
	 * @return the moved run
	 */
	private TaskRun stubNeedsAttention(String reason) {
		stubPendingRunForUpdate();
		TaskRun moved = runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason);
		when(mockTaskRunDao.update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason))).thenReturn(moved);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		return moved;
	}

	@ParameterizedTest
	@ValueSource(ints = { 200, 204, 301, 400, 401, 403, 404 })
	public void testInvokeDueRunsWithRejectingStatus(int status) throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(status);
		String reason = "The executor rejected the invocation with status " + status + ".";
		TaskRun moved = stubNeedsAttention(reason);

		// call under test
		manager.invokeDueRuns();

		InOrder inOrder = inOrder(mockTaskRunDao, mockRefreshTokenDao, mockNotificationManager);
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(1L).setHttpStatus((long) status));
		inOrder.verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason));
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEEDS_ATTENTION).setMessage(reason));
		inOrder.verify(mockRefreshTokenDao).deleteToken("777");
		// Synapse revokes the tokens on its own
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.TOKENS_REVOKED));
		inOrder.verify(mockNotificationManager).sendNotice(uploadTask, moved, reason);
	}

	@Test
	public void testInvokeDueRunsWithNoticeFailing() throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		when(mockTaskRunDao.getDueRunIds(new Date(createdOn.getTime() + 1_000L), TaskRunManager.DUE_RUNS_PER_CYCLE))
				.thenReturn(List.of(RUN_ID, RUN_ID + 1));
		when(mockTaskRunDao.get(RUN_ID + 1)).thenReturn(Optional.empty());
		stubResponse(400);
		String reason = "The executor rejected the invocation with status 400.";
		TaskRun moved = stubNeedsAttention(reason);
		doThrow(new IllegalStateException("S3 is unavailable")).when(mockNotificationManager).sendNotice(uploadTask, moved, reason);

		// call under test
		manager.invokeDueRuns();

		// The move committed before the notice, which changes nothing, and the cycle goes on to the next run
		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason));
		verify(mockRefreshTokenDao).deleteToken("777");
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.TOKENS_REVOKED));
		verify(mockTaskRunDao).get(RUN_ID + 1);
	}

	@Test
	public void testInvokeDueRunsWithRejectingStatusAfterTokenExchangeStartedRun() throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(400);
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));

		// call under test
		manager.invokeDueRuns();

		// The run moved on before the answer reached Synapse, so it keeps its tokens and no one is told
		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockRefreshTokenDao, mockNotificationManager);
	}

	@Test
	public void testInvokeDueRunsWithRetryableStatusOnLastAttempt() throws Exception {
		stubClaimedRun(pendingRun(), intake, 5L);
		stubResponse(503);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(TaskRunManager.ATTEMPTS_USED));
	}

	@Test
	public void testInvokeDueRunsWithTimeoutOnLastAttempt() throws Exception {
		stubClaimedRun(pendingRun(), intake, 5L);
		when(mockHttpClient.send(requestCaptor.capture(), eq(TaskRunManager.DISCARDING_BODY_HANDLER)))
				.thenThrow(new HttpTimeoutException("request timed out"));
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(TaskRunManager.ATTEMPTS_USED));
	}

	/**
	 * Stubs a due run whose claim succeeds as the given attempt, leaving the checks before an invocation unstubbed.
	 */
	private void stubClaim(long attempt) {
		Date now = new Date(createdOn.getTime() + 1_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of(RUN_ID));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		when(mockTaskRunDao.claimAttempt(RUN_ID, now, new Date(now.getTime() + 10_000L))).thenReturn(Optional.of(attempt));
	}

	@Test
	public void testInvokeDueRunsWithAttemptsUsed() {
		stubClaim(6L);
		stubPendingRunForUpdate();
		TaskRun moved = runInState(TaskRunState.NEEDS_ATTENTION).setMessage(TaskRunManager.ATTEMPTS_USED);
		when(mockTaskRunDao.update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(TaskRunManager.ATTEMPTS_USED))).thenReturn(moved);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.empty());
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEEDS_ATTENTION).setMessage(TaskRunManager.ATTEMPTS_USED));
		// A run that never exchanged its subject token has no tokens to revoke
		verifyNoInteractions(mockRefreshTokenDao, mockTaskExecutorDao, mockOpenIDConnectManager, mockHttpClient);
		verify(mockTaskRunDao, never()).addEvent(event(RUN_ID, TaskRunEventType.TOKENS_REVOKED));
		verify(mockNotificationManager).sendNotice(uploadTask, moved, TaskRunManager.ATTEMPTS_USED);
	}

	@Test
	public void testInvokeDueRunsWithClaimLost() {
		Date now = new Date(createdOn.getTime() + 1_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of(RUN_ID));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		when(mockTaskRunDao.claimAttempt(RUN_ID, now, new Date(now.getTime() + 10_000L))).thenReturn(Optional.empty());

		// call under test
		manager.invokeDueRuns();

		verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockHttpClient, mockTransactionTemplate);
	}

	@Test
	public void testInvokeDueRunsWithExecutorNoLongerRegistered() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.empty());
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage("The run's executor is no longer registered."));
		verifyNoInteractions(mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithClientNotVerified() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(false);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage("The executor's OAuth client is not verified."));
		verifyNoInteractions(mockUserStatusDao, mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithClientDeleted() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenThrow(new NotFoundException("no such client"));
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage("The executor's OAuth client is not verified."));
		verifyNoInteractions(mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithNoExchangePolicy() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.empty());
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(true);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage("The executor's OAuth client has no exchange policy."));
		verifyNoInteractions(mockUserStatusDao, mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testGetPolicyProblemWithNoPolicy() {
		// call under test
		assertEquals(Optional.of("The executor's OAuth client has no exchange policy."), TaskRunManager.getPolicyProblem(null));
	}

	@Test
	public void testGetPolicyProblemWithExecutionConsentDisallowed() {
		// call under test
		assertEquals(Optional.of("The executor's exchange policy does not allow execution consent."),
				TaskRunManager.getPolicyProblem(policy("555").setAllowExecutionConsent(false)));
	}

	@Test
	public void testGetPolicyProblemWithExecutionConsentAllowed() {
		// call under test
		assertEquals(Optional.empty(), TaskRunManager.getPolicyProblem(policy("555")));
	}

	@Test
	public void testInvokeDueRunsWithRunAsUserLocked() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.of(policy("555")));
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(true);
		when(mockUserStatusDao.isDisabled(RUN_AS_ID)).thenReturn(true);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage("The run-as user's account is locked."));
		verifyNoInteractions(mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithConsentRevoked() {
		stubClaim(1L);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.of(policy("555")));
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(true);
		when(mockUserStatusDao.isDisabled(RUN_AS_ID)).thenReturn(false);
		when(mockOpenIDConnectManager.hasExecutorConsent(RUN_AS_ID, "555")).thenReturn(false);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(
				"The run-as user has not consented to the executor's scopes. Saving the task again as the run-as user records the consent."));
		verify(mockOpenIDConnectManager, never()).createTaskRunSubjectToken(any(), any(), any(), any(), any(), anyLong(), any());
		verifyNoInteractions(mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithFailedRunContinuesWithNextRun() throws Exception {
		Long brokenRunId = 443L;
		Date now = new Date(createdOn.getTime() + 1_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of(brokenRunId, RUN_ID));
		when(mockTaskRunDao.get(brokenRunId)).thenThrow(new IllegalStateException("database unavailable"));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		when(mockTaskRunDao.claimAttempt(RUN_ID, now, new Date(now.getTime() + 10_000L))).thenReturn(Optional.of(1L));
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intake));
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.of(policy("555")));
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(true);
		when(mockUserStatusDao.isDisabled(RUN_AS_ID)).thenReturn(false);
		when(mockOpenIDConnectManager.hasExecutorConsent(RUN_AS_ID, "555")).thenReturn(true);
		when(mockOpenIDConnectManager.createTaskRunSubjectToken(RUN_AS_ID, "555", TASK_ID, RUN_ID, EXECUTOR_SCOPES,
				SUBJECT_TOKEN_LIFETIME_SECONDS, "https://repo-prod.dev.sagebase.org/auth/v1")).thenReturn(SUBJECT_TOKEN);
		stubResponse(202);
		stubPendingRunForUpdate();

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).update(runInState(TaskRunState.RUNNING).setMessage(null));
		verify(mockTaskRunDao, never()).claimAttempt(eq(brokenRunId), any(), any());
	}

	@Test
	public void testInvokeDueRunsWithInterruptedThread() {
		Date now = new Date(createdOn.getTime() + 1_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of(RUN_ID));
		Thread.currentThread().interrupt();

		try {
			// call under test
			manager.invokeDueRuns();
		} finally {
			assertTrue(Thread.interrupted());
		}

		verify(mockTaskRunDao).getSilentRunningRuns(now, TaskRunManager.SILENT_RUNS_PER_CYCLE);
		verify(mockTaskRunDao).getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(mockOpenIDConnectManager, mockHttpClient);
	}

	@Test
	public void testInvokeDueRunsWithNoDueRuns() {
		Date now = new Date(createdOn.getTime());
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE)).thenReturn(List.of());

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao, never()).claimAttempt(anyLong(), any(), any());
		verifyNoInteractions(mockHttpClient);
	}

	@ParameterizedTest
	@CsvSource({
			// the run's heartbeatSeconds, the time since it last changed (ms), whether it is silent
			"600, 599999, false",
			"600, 600000, true",
			"2700, 2699999, false",
			"2700, 2700000, true",
			"86400, 86400000, true" })
	public void testIsSilentWithRunningRun(long heartbeatSeconds, long sinceChangeMs, boolean expected) {
		Date now = new Date(createdOn.getTime() + sinceChangeMs);

		// call under test
		assertEquals(expected, TaskRunManager.isSilent(runInState(TaskRunState.RUNNING).setHeartbeatSeconds(heartbeatSeconds), now));
	}

	@ParameterizedTest
	@EnumSource(value = TaskRunState.class, names = { "PENDING", "COMPLETED", "NEEDS_ATTENTION" })
	public void testIsSilentWithRunNotRunning(TaskRunState state) {
		Date now = new Date(createdOn.getTime() + 86_400_000L);

		// call under test
		assertFalse(TaskRunManager.isSilent(runInState(state), now));
	}

	/**
	 * Stubs one RUNNING run that has been silent for its heartbeat at now, and whose move to NEEDS_ATTENTION finds it
	 * as locked.
	 */
	private Date stubSilentRun(TaskRun locked) {
		Date now = new Date(createdOn.getTime() + 600_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getSilentRunningRuns(now, TaskRunManager.SILENT_RUNS_PER_CYCLE)).thenReturn(List.of(runInState(TaskRunState.RUNNING)));
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(locked));
		return now;
	}

	@Test
	public void testInvokeDueRunsWithSilentRun() {
		Date now = stubSilentRun(runInState(TaskRunState.RUNNING));
		String reason = "The executor reported no status for the run's heartbeatSeconds, 600 seconds.";
		TaskRun moved = runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason);
		when(mockTaskRunDao.update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason))).thenReturn(moved);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		manager.invokeDueRuns();

		InOrder inOrder = inOrder(mockTaskRunDao, mockRefreshTokenDao, mockNotificationManager);
		inOrder.verify(mockTaskRunDao).update(runInState(TaskRunState.NEEDS_ATTENTION).setMessage(reason));
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEEDS_ATTENTION).setMessage(reason));
		inOrder.verify(mockRefreshTokenDao).deleteToken("777");
		inOrder.verify(mockNotificationManager).sendNotice(uploadTask, moved, reason);
		// The sweep comes before the cycle's invocations
		inOrder.verify(mockTaskRunDao).getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE);
	}

	@Test
	public void testInvokeDueRunsWithSilentRunReportingBeforeTheLock() {
		// The executor's status report changed the run after the sweep's query
		Date now = stubSilentRun(runInState(TaskRunState.RUNNING).setModifiedOn(new Date(createdOn.getTime() + 1_000L)));

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockRefreshTokenDao, mockNotificationManager);
		verify(mockTaskRunDao).getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE);
	}

	@Test
	public void testInvokeDueRunsWithSilentRunCompletedBeforeTheLock() {
		stubSilentRun(runInState(TaskRunState.COMPLETED).setOutcome(TaskRunOutcome.SUCCEEDED));

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockRefreshTokenDao, mockNotificationManager);
	}

	@Test
	public void testInvokeDueRunsWithSilentRunFailing() {
		Date now = new Date(createdOn.getTime() + 600_000L);
		when(mockClock.now()).thenReturn(now);
		when(mockTaskRunDao.getSilentRunningRuns(now, TaskRunManager.SILENT_RUNS_PER_CYCLE)).thenReturn(List.of(runInState(TaskRunState.RUNNING)));
		when(mockTransactionTemplate.execute(any(TransactionCallback.class))).thenThrow(new IllegalStateException("deadlock"));

		// call under test
		manager.invokeDueRuns();

		// The cycle goes on, and the next sweep tries again
		verify(mockTaskRunDao).getDueRunIds(now, TaskRunManager.DUE_RUNS_PER_CYCLE);
		verifyNoInteractions(mockRefreshTokenDao, mockNotificationManager);
	}

	@ParameterizedTest
	@CsvSource({
			// elapsed since createdOn (ms), expected delay to the next attempt (ms)
			"0, 10000",
			"1999, 10000",
			"10000, 20000",
			"11500, 20000",
			"30000, 40000",
			"70000, 80000",
			"150000, 160000",
			"3600000, 160000" })
	public void testGetNextAttemptOnWithElapsedTime(long elapsedMs, long expectedDelayMs) {
		Date now = new Date(createdOn.getTime() + elapsedMs);

		// call under test
		Date next = TaskRunManager.getNextAttemptOn(createdOn, now);

		assertEquals(new Date(now.getTime() + expectedDelayMs), next);
	}

	@Test
	public void testGetRunContextWithRunAccessToken() {
		TaskRun run = runInState(TaskRunState.RUNNING);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(run));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		TaskRunContext context = manager.getRunContext(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID);

		assertEquals(new TaskRunContext().setRun(runInState(TaskRunState.RUNNING)).setTask(uploadTask), context);
		verifyNoInteractions(mockCurationTaskManager);
	}

	@Test
	public void testGetRunContextWithTokenBoundToAnotherRun() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.getRunContext(runToken(TASK_ID, RUN_ID + 1), TASK_ID, RUN_ID))
				.getMessage();

		assertEquals("The access token is not bound to this run.", message);
		verifyNoInteractions(mockTaskRunDao, mockCurationTaskDao, mockCurationTaskManager);
	}

	@Test
	public void testGetRunContextWithActorAndNoRunClaims() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.getRunContext(runToken(null, null), TASK_ID, RUN_ID))
				.getMessage();

		assertEquals("The access token is not bound to this run.", message);
		verifyNoInteractions(mockTaskRunDao, mockCurationTaskDao, mockCurationTaskManager);
	}

	@Test
	public void testGetRunContextWithRunAccessTokenAndAnotherTask() {
		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.getRunContext(runToken(TASK_ID, RUN_ID), TASK_ID + 1, RUN_ID));

		verifyNoInteractions(mockTaskRunDao, mockCurationTaskDao, mockCurationTaskManager);
	}

	@Test
	public void testGetRunContextWithReadAccess() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));

		// call under test
		TaskRunContext context = manager.getRunContext(contributor, TASK_ID, RUN_ID);

		assertEquals(new TaskRunContext().setRun(pendingRun()).setTask(uploadTask), context);
	}

	@Test
	public void testGetRunContextWithNoReadAccess() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenThrow(new UnauthorizedException("no READ"));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.getRunContext(contributor, TASK_ID, RUN_ID));

		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testGetRunContextWithReadAccessAndRunOfAnotherTask() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun().setTaskId(TASK_ID + 1)));

		// call under test
		assertThrows(NotFoundException.class, () -> manager.getRunContext(contributor, TASK_ID, RUN_ID));
	}

	@ParameterizedTest
	@ValueSource(ints = { 202, 400 })
	public void testInvokeDueRunsWithRunCancelledDuringInvocation(int status) throws Exception {
		stubClaimedRun(pendingRun(), intake, 1L);
		stubResponse(status);
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(cancelledRun()));

		// call under test
		manager.invokeDueRuns();

		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(1L).setHttpStatus((long) status));
		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockNotificationManager, mockRefreshTokenDao);
	}

	@Test
	public void testGetRunContextWithACT() {
		UserInfo actMember = actMember();
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));

		// call under test
		TaskRunContext context = manager.getRunContext(actMember, TASK_ID, RUN_ID);

		assertEquals(new TaskRunContext().setRun(pendingRun()).setTask(uploadTask), context);
		// ACT needs no READ on the task's project
		verifyNoInteractions(mockCurationTaskManager);
	}

	@Test
	public void testGetRunContextWithACTAndNonExistentTask() {
		UserInfo actMember = actMember();
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.empty());

		// call under test
		assertThrows(NotFoundException.class, () -> manager.getRunContext(actMember, TASK_ID, RUN_ID));

		verifyNoInteractions(mockTaskRunDao, mockCurationTaskManager);
	}

	@Test
	public void testListRunsWithState() {
		TaskRun newer = runInState(TaskRunState.NEEDS_ATTENTION).setRunId(RUN_ID + 1);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.list(TASK_ID, TaskRunState.NEEDS_ATTENTION, 51L, 0L))
				.thenReturn(new ArrayList<>(List.of(newer, runInState(TaskRunState.NEEDS_ATTENTION))));

		// call under test
		ListTaskRunResponse response = manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest().setState(TaskRunState.NEEDS_ATTENTION));

		assertEquals(new ListTaskRunResponse().setPage(List.of(newer, runInState(TaskRunState.NEEDS_ATTENTION))), response);
	}

	@Test
	public void testListRunsWithACTAndNoReadAccess() {
		UserInfo actMember = actMember();
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockTaskRunDao.list(TASK_ID, TaskRunState.RUNNING, 51L, 0L)).thenReturn(new ArrayList<>(List.of(runInState(TaskRunState.RUNNING))));

		// call under test
		ListTaskRunResponse response = manager.listRuns(actMember, TASK_ID, new ListTaskRunRequest().setState(TaskRunState.RUNNING));

		assertEquals(new ListTaskRunResponse().setPage(List.of(runInState(TaskRunState.RUNNING))), response);
		verifyNoInteractions(mockCurationTaskManager);
	}

	@Test
	public void testListAllRunsWithACT() {
		UserInfo actMember = actMember();
		TaskRun otherTasksRun = runInState(TaskRunState.RUNNING).setRunId(RUN_ID + 1).setTaskId(TASK_ID + 1);
		when(mockTaskRunDao.list(null, TaskRunState.RUNNING, 51L, 0L))
				.thenReturn(new ArrayList<>(List.of(otherTasksRun, runInState(TaskRunState.RUNNING))));

		// call under test
		ListTaskRunResponse response = manager.listAllRuns(actMember, new ListTaskRunRequest().setState(TaskRunState.RUNNING));

		assertEquals(new ListTaskRunResponse().setPage(List.of(otherTasksRun, runInState(TaskRunState.RUNNING))), response);
		verifyNoInteractions(mockCurationTaskManager, mockCurationTaskDao);
	}

	@Test
	public void testListAllRunsWithACTAndNoState() {
		UserInfo actMember = actMember();
		when(mockTaskRunDao.list(null, null, 51L, 0L)).thenReturn(new ArrayList<>(List.of(runInState(TaskRunState.COMPLETED), pendingRun())));

		// call under test
		ListTaskRunResponse response = manager.listAllRuns(actMember, new ListTaskRunRequest());

		assertEquals(new ListTaskRunResponse().setPage(List.of(runInState(TaskRunState.COMPLETED), pendingRun())), response);
	}

	@Test
	public void testListAllRunsWithNextPage() {
		UserInfo actMember = actMember();
		TaskRun newer = runInState(TaskRunState.RUNNING).setRunId(RUN_ID + 1);
		when(mockTaskRunDao.list(null, null, 2L, 3L)).thenReturn(new ArrayList<>(List.of(newer, pendingRun())));

		// call under test
		ListTaskRunResponse response = manager.listAllRuns(actMember, new ListTaskRunRequest().setNextPageToken("1a3"));

		assertEquals(new ListTaskRunResponse().setPage(List.of(newer)).setNextPageToken("1a4"), response);
	}

	@ParameterizedTest
	@ValueSource(longs = { 0L, 51L })
	public void testListAllRunsWithLimitOutOfRange(long limit) {
		UserInfo actMember = actMember();

		// call under test
		String message = assertThrows(IllegalArgumentException.class,
				() -> manager.listAllRuns(actMember, new ListTaskRunRequest().setLimit(limit))).getMessage();

		assertEquals("limit must be from 1 to 50.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testListAllRunsWithNonACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(false);

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.listAllRuns(contributor, new ListTaskRunRequest()))
				.getMessage();

		assertEquals("Only the Access and Compliance Team or an administrator may list every run.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testListAllRunsWithRunAccessToken() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.listAllRuns(boundRunToken, new ListTaskRunRequest()))
				.getMessage();

		assertEquals("A run's access token cannot list every run.", message);
		verifyNoInteractions(mockAuthorizationManager, mockTaskRunDao);
	}

	@Test
	public void testCompleteWithCancelledOutcome() {
		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.CANCELLED))).getMessage();

		assertEquals("An executor cannot complete a run as CANCELLED.", message);
		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao, mockTransactionTemplate);
	}

	@Test
	public void testCancelWithRunningRun() {
		UserInfo actMember = actMember();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));
		when(mockTaskRunDao.update(cancelledRun())).thenReturn(cancelledRun());
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));

		// call under test
		TaskRun result = manager.cancel(actMember, TASK_ID, RUN_ID);

		assertEquals(cancelledRun(), result);
		InOrder inOrder = inOrder(mockTaskRunDao, mockRefreshTokenDao);
		inOrder.verify(mockTaskRunDao).update(cancelledRun());
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.CANCELLED).setPrincipalId("501"));
		inOrder.verify(mockRefreshTokenDao).deleteToken("777");
		inOrder.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.TOKENS_REVOKED).setPrincipalId("501"));
		// A cancelled run starts no next task, and ACT, who cancelled it, is not told
		verify(mockTaskRunDao, never()).create(any());
		verifyNoInteractions(mockCurationTaskDao, mockNotificationManager);
	}

	/**
	 * A PENDING run has no tokens yet, and a run that needs attention has lost them.
	 */
	@ParameterizedTest
	@EnumSource(value = TaskRunState.class, names = { "PENDING", "NEEDS_ATTENTION" })
	public void testCancelWithRunWithoutTokens(TaskRunState state) {
		UserInfo actMember = actMember();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(state)));
		when(mockTaskRunDao.update(cancelledRun())).thenReturn(cancelledRun());
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.empty());

		// call under test
		TaskRun result = manager.cancel(actMember, TASK_ID, RUN_ID);

		assertEquals(cancelledRun(), result);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.CANCELLED).setPrincipalId("501"));
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(mockRefreshTokenDao, mockCurationTaskDao, mockNotificationManager);
	}

	@Test
	public void testCancelWithCompletedRun() {
		UserInfo actMember = actMember();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.COMPLETED).setOutcome(TaskRunOutcome.SUCCEEDED)));

		// call under test
		String message = assertThrows(NameConflictException.class, () -> manager.cancel(actMember, TASK_ID, RUN_ID)).getMessage();

		assertEquals("The run is already COMPLETED.", message);
		verify(mockTaskRunDao, never()).update(any());
		verify(mockTaskRunDao, never()).addEvent(any());
		verifyNoInteractions(mockRefreshTokenDao);
	}

	@Test
	public void testCancelWithRunOfAnotherTask() {
		UserInfo actMember = actMember();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING).setTaskId(TASK_ID + 1)));

		// call under test
		String message = assertThrows(NotFoundException.class, () -> manager.cancel(actMember, TASK_ID, RUN_ID)).getMessage();

		assertEquals("Run 444 is not a run of task 987", message);
		verify(mockTaskRunDao, never()).update(any());
		verify(mockTaskRunDao, never()).addEvent(any());
		verifyNoInteractions(mockRefreshTokenDao);
	}

	@Test
	public void testCancelWithNonACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(runAsUser)).thenReturn(false);

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.cancel(runAsUser, TASK_ID, RUN_ID)).getMessage();

		assertEquals("Only the Access and Compliance Team or an administrator may cancel a run.", message);
		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao);
	}

	@Test
	public void testCancelWithRunAccessToken() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.cancel(boundRunToken, TASK_ID, RUN_ID)).getMessage();

		assertEquals("A run's access token cannot cancel a run.", message);
		verifyNoInteractions(mockAuthorizationManager, mockTaskRunDao, mockRefreshTokenDao);
	}

	@Test
	public void testGetRunContextWithReadAccessAndNoRun() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.empty());

		// call under test
		String message = assertThrows(NotFoundException.class, () -> manager.getRunContext(contributor, TASK_ID, RUN_ID)).getMessage();

		assertEquals("Run 444 is not a run of task 987", message);
	}

	private List<TaskRunEvent> events() {
		return new ArrayList<>(List.of(
				event(RUN_ID, TaskRunEventType.SUBMITTED).setEventId(1L).setPrincipalId(CONTRIBUTOR_ID.toString()).setOccurredOn(createdOn),
				event(RUN_ID, TaskRunEventType.INVOCATION_ATTEMPTED).setEventId(2L).setAttempt(1L).setHttpStatus(202L).setOccurredOn(createdOn)));
	}

	@Test
	public void testListEventsWithReadAccess() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(false);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		when(mockTaskRunDao.listEvents(RUN_ID, 51L, 0L)).thenReturn(events());

		// call under test
		ListTaskRunEventResponse response = manager.listEvents(contributor, TASK_ID, RUN_ID, new ListTaskRunEventRequest());

		assertEquals(new ListTaskRunEventResponse().setPage(events()), response);
	}

	@Test
	public void testListEventsWithACTAndNoReadAccess() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(true);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		when(mockTaskRunDao.listEvents(RUN_ID, 51L, 0L)).thenReturn(events());

		// call under test
		ListTaskRunEventResponse response = manager.listEvents(contributor, TASK_ID, RUN_ID, new ListTaskRunEventRequest());

		assertEquals(new ListTaskRunEventResponse().setPage(events()), response);
		verifyNoInteractions(mockCurationTaskManager);
	}

	@Test
	public void testListEventsWithNextPage() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(false);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun()));
		List<TaskRunEvent> pageAndOneMore = events();
		pageAndOneMore.add(event(RUN_ID, TaskRunEventType.TOKEN_EXCHANGED).setEventId(3L).setOccurredOn(createdOn));
		when(mockTaskRunDao.listEvents(RUN_ID, 3L, 2L)).thenReturn(pageAndOneMore);

		// call under test
		ListTaskRunEventResponse response = manager.listEvents(contributor, TASK_ID, RUN_ID, new ListTaskRunEventRequest().setNextPageToken("2a2"));

		assertEquals(new ListTaskRunEventResponse().setPage(events()).setNextPageToken("2a4"), response);
	}

	@Test
	public void testListEventsWithRunAccessToken() {
		// call under test
		String message = assertThrows(UnauthorizedException.class,
				() -> manager.listEvents(boundRunToken, TASK_ID, RUN_ID, new ListTaskRunEventRequest())).getMessage();

		assertEquals("A run's access token cannot list a run's events.", message);
		verifyNoInteractions(mockAuthorizationManager, mockCurationTaskManager, mockTaskRunDao);
	}

	@Test
	public void testListEventsWithNoReadAccess() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(false);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenThrow(new UnauthorizedException("no READ"));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.listEvents(contributor, TASK_ID, RUN_ID, new ListTaskRunEventRequest()));

		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testListEventsWithRunOfAnotherTask() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(contributor)).thenReturn(false);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(pendingRun().setTaskId(TASK_ID + 1)));

		// call under test
		String message = assertThrows(NotFoundException.class,
				() -> manager.listEvents(contributor, TASK_ID, RUN_ID, new ListTaskRunEventRequest())).getMessage();

		assertEquals("Run 444 is not a run of task 987", message);
		verify(mockTaskRunDao, never()).listEvents(RUN_ID, 51L, 0L);
	}

	@Test
	public void testListRunsWithReadAccess() {
		TaskRun newer = runInState(TaskRunState.COMPLETED).setRunId(RUN_ID + 1).setOutcome(TaskRunOutcome.SUCCEEDED);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.list(TASK_ID, null, 51L, 0L)).thenReturn(new ArrayList<>(List.of(newer, pendingRun())));

		// call under test
		ListTaskRunResponse response = manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest());

		assertEquals(new ListTaskRunResponse().setPage(List.of(newer, pendingRun())), response);
	}

	@Test
	public void testListRunsWithNextPage() {
		TaskRun newer = runInState(TaskRunState.RUNNING).setRunId(RUN_ID + 1);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.list(TASK_ID, null, 2L, 3L)).thenReturn(new ArrayList<>(List.of(newer, pendingRun())));

		// call under test
		ListTaskRunResponse response = manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest().setNextPageToken("1a3"));

		assertEquals(new ListTaskRunResponse().setPage(List.of(newer)).setNextPageToken("1a4"), response);
	}

	@Test
	public void testListRunsWithLimit() {
		TaskRun newer = runInState(TaskRunState.RUNNING).setRunId(RUN_ID + 1);
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenReturn(uploadTask);
		when(mockTaskRunDao.list(TASK_ID, null, 2L, 0L)).thenReturn(new ArrayList<>(List.of(newer, pendingRun())));

		// call under test
		ListTaskRunResponse response = manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest().setLimit(1L));

		assertEquals(new ListTaskRunResponse().setPage(List.of(newer)).setNextPageToken("1a1"), response);
	}

	@ParameterizedTest
	@ValueSource(longs = { 0L, 51L })
	public void testListRunsWithLimitOutOfRange(long limit) {
		// call under test
		String message = assertThrows(IllegalArgumentException.class,
				() -> manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest().setLimit(limit))).getMessage();

		assertEquals("limit must be from 1 to 50.", message);
		verifyNoInteractions(mockCurationTaskManager, mockTaskRunDao);
	}

	@Test
	public void testListRunsWithActorAndNoRunClaims() {
		// call under test
		String message = assertThrows(UnauthorizedException.class,
				() -> manager.listRuns(runToken(null, null), TASK_ID, new ListTaskRunRequest())).getMessage();

		assertEquals("A run's access token cannot list a task's runs.", message);
		verifyNoInteractions(mockCurationTaskManager, mockTaskRunDao);
	}

	@Test
	public void testListRunsWithRunAccessToken() {
		// call under test
		String message = assertThrows(UnauthorizedException.class,
				() -> manager.listRuns(runToken(TASK_ID, RUN_ID), TASK_ID, new ListTaskRunRequest())).getMessage();

		assertEquals("A run's access token cannot list a task's runs.", message);
		verifyNoInteractions(mockCurationTaskManager, mockTaskRunDao);
	}

	@Test
	public void testListRunsWithNoReadAccess() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenThrow(new UnauthorizedException("no READ"));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest()));

		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testListRunsWithNonExistentTask() {
		when(mockCurationTaskManager.getCurationTask(contributor, TASK_ID)).thenThrow(new NotFoundException("Task not found: " + TASK_ID));

		// call under test
		assertThrows(NotFoundException.class, () -> manager.listRuns(contributor, TASK_ID, new ListTaskRunRequest()));

		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testUpdateStatusWithRunningRun() {
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));
		TaskRun expected = runInState(TaskRunState.RUNNING).setProgress(40L).setMessage("Registering file 4 of 10");
		when(mockTaskRunDao.update(expected)).thenReturn(expected);

		// call under test
		TaskRun result = manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L).setMessage("Registering file 4 of 10"));

		assertEquals(expected, result);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.STATUS_REPORTED).setPrincipalId(RUN_AS_ID.toString())
				.setMessage("Registering file 4 of 10"));
	}

	@ParameterizedTest
	@CsvSource(value = { "40, Registering file 4 of 10, 40, Registering file 5 of 10", "40, Registering files, 50, Registering files",
			"NULL, Registering files, 0, Registering files", "40, NULL, 40, Registering files" }, nullValues = "NULL")
	public void testUpdateStatusWithChangedProgressOrMessage(Long progress, String message, Long newProgress, String newMessage) {
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING).setProgress(progress).setMessage(message)));
		TaskRun expected = runInState(TaskRunState.RUNNING).setProgress(newProgress).setMessage(newMessage);
		when(mockTaskRunDao.update(expected)).thenReturn(expected);

		// call under test
		manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID, new TaskRunStatusRequest().setProgress(newProgress).setMessage(newMessage));

		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.STATUS_REPORTED).setPrincipalId(RUN_AS_ID.toString()).setMessage(newMessage));
	}

	@Test
	public void testUpdateStatusWithUnchangedProgressAndMessage() {
		when(mockTaskRunDao.getForUpdate(RUN_ID))
				.thenReturn(Optional.of(runInState(TaskRunState.RUNNING).setProgress(40L).setMessage("Registering file 4 of 10")));
		TaskRun expected = runInState(TaskRunState.RUNNING).setProgress(40L).setMessage("Registering file 4 of 10");
		when(mockTaskRunDao.update(expected)).thenReturn(expected);

		// call under test
		TaskRun result = manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L).setMessage("Registering file 4 of 10"));

		// The update alone is the heartbeat
		assertEquals(expected, result);
		verify(mockTaskRunDao, never()).addEvent(any());
	}

	@Test
	public void testUpdateStatusWithActorAndNoRunClaims() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.updateStatus(runToken(null, null), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L))).getMessage();

		assertEquals("The access token is not bound to this run.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testUpdateStatusWithUserCredentials() {
		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.updateStatus(runAsUser, TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L))).getMessage();

		assertEquals("Only the run's own access token may change the run.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testUpdateStatusWithTokenBoundToAnotherRun() {
		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.updateStatus(runToken(TASK_ID, RUN_ID + 1), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L)));

		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testUpdateStatusWithAnotherTask() {
		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID + 1, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L)));

		verifyNoInteractions(mockTaskRunDao);
	}

	@ParameterizedTest
	@EnumSource(value = TaskRunState.class, names = { "PENDING", "COMPLETED", "NEEDS_ATTENTION" })
	public void testUpdateStatusWithRunNotRunning(TaskRunState state) {
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(state)));

		// call under test
		String message = assertThrows(NameConflictException.class, () -> manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(40L))).getMessage();

		assertEquals("The run is " + state + ", not RUNNING.", message);
		verify(mockTaskRunDao, never()).update(any());
	}

	@ParameterizedTest
	@ValueSource(longs = { -1L, 101L })
	public void testUpdateStatusWithProgressOutOfRange(long progress) {
		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID,
				new TaskRunStatusRequest().setProgress(progress)));

		verifyNoInteractions(mockTaskRunDao);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(longs = { 0L, 100L })
	public void testUpdateStatusWithProgressAtBounds(Long progress) {
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));
		TaskRun expected = runInState(TaskRunState.RUNNING).setProgress(progress);
		when(mockTaskRunDao.update(expected)).thenReturn(expected);

		// call under test
		TaskRun result = manager.updateStatus(runToken(TASK_ID, RUN_ID), TASK_ID, RUN_ID, new TaskRunStatusRequest().setProgress(progress));

		assertEquals(expected, result);
	}

	private void stubRunningRunForCompletion() {
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(TaskRunState.RUNNING)));
	}

	private TaskRun completedRun(TaskRunOutcome outcome, String resultFileHandleId) {
		return runInState(TaskRunState.COMPLETED).setOutcome(outcome).setResultFileHandleId(resultFileHandleId);
	}

	@Test
	public void testCompleteWithSucceededOutcome() {
		stubRunningRunForCompletion();
		when(mockFileHandleManager.getRawFileHandleUnchecked("fh-report"))
				.thenReturn(new S3FileHandle().setId("fh-report").setCreatedBy(RUN_AS_ID.toString()));
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, "fh-report");
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, "fh-report"))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.empty());
		when(mockAuthorizationManager.canAccess(boundRunToken, "syn123", ObjectType.ENTITY, ACCESS_TYPE.CREATE))
				.thenReturn(AuthorizationStatus.authorized());
		when(mockCurationTaskDao.createCurationTask(RUN_AS_ID, nextTask()))
				.thenReturn(new CurationTask().setTaskId(988L));
		when(mockTaskRunDao.create(nextRun())).thenReturn(nextRun().setRunId(RUN_ID + 1));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED).setResultFileHandleId("fh-report"));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		InOrder events = inOrder(mockTaskRunDao);
		events.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.COMPLETED).setPrincipalId(RUN_AS_ID.toString()).setMessage("SUCCEEDED"));
		events.verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.TOKENS_REVOKED).setPrincipalId(RUN_AS_ID.toString()));
		events.verify(mockTaskRunDao).addEvent(event(RUN_ID + 1, TaskRunEventType.STARTED).setPrincipalId(RUN_AS_ID.toString()));
		verifyNoInteractions(mockNotificationManager);
		// The completion commits before the next task is created in a transaction of its own
		verify(mockTransactionTemplate, times(2)).execute(any(TransactionCallback.class));
		// The run's access token completes the run, so it records no consent
		verifyNoInteractions(mockCurationTaskManager, mockOpenIDConnectManager);
		InOrder inOrder = inOrder(mockCurationTaskDao);
		inOrder.verify(mockCurationTaskDao).getEtagForCurationTaskForUpdate(TASK_ID);
		inOrder.verify(mockCurationTaskDao).getMatchingDataType(123L, "qc:source-1:batch-1");
	}

	private static TaskRun nextRun() {
		return new TaskRun()
				.setTaskId(988L)
				.setTrigger(TaskRunTrigger.ON_COMPLETED)
				.setSubmittedBy(RUN_AS_ID.toString())
				.setRunAs(RUN_AS_ID.toString())
				.setExecutorId("cirro")
				.setHeartbeatSeconds(2700L)
				// The completed run's trace
				.setTraceparent(TRACEPARENT);
	}

	private static CurationTask nextTask() {
		return new CurationTask()
				.setProjectId("syn123")
				.setDataType("qc:source-1:batch-1")
				.setAssigneePrincipalId("401")
				.setTaskProperties(new ExternalExecutionTaskProperties()
						.setExecutorId("cirro")
						.setRunAsPrincipalId(RUN_AS_ID)
						.setHeartbeatSeconds(2700L)
						.setOnErrorNotifyPrincipalId("402")
						.setInputTaskId(TASK_ID)
						.setInputRunId(RUN_ID));
	}

	@Test
	public void testCompleteWithNextTaskCreationFailing() {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.empty());
		when(mockAuthorizationManager.canAccess(boundRunToken, "syn123", ObjectType.ENTITY, ACCESS_TYPE.CREATE))
				.thenReturn(AuthorizationStatus.authorized());
		// e.g. the next task's assignee was deleted
		when(mockCurationTaskDao.createCurationTask(RUN_AS_ID, nextTask()))
				.thenThrow(new IllegalArgumentException("The assignee does not exist."));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID, new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		verify(mockTransactionTemplate, times(2)).execute(any(TransactionCallback.class));
		verify(mockTaskRunDao, never()).create(any());
		// The exception's message stays in the log
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEXT_TASK_FAILED).setMessage(TaskRunManager.NEXT_TASK_NOT_CREATED));
		verify(mockNotificationManager).sendNotice(uploadTask, completed, TaskRunManager.NEXT_TASK_NOT_CREATED);
	}

	private CurationTask externalExecutionTask() {
		return new CurationTask().setTaskId(TASK_ID).setProjectId("syn123").setDataType("config:bucket-1")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId("apply").setRunAsPrincipalId(RUN_AS_ID));
	}

	private TaskRun manualRun() {
		return new TaskRun()
				.setTaskId(TASK_ID)
				.setTrigger(TaskRunTrigger.MANUAL)
				.setSubmittedBy(RUN_AS_ID.toString())
				.setRunAs(RUN_AS_ID.toString())
				.setExecutorId("apply")
				.setHeartbeatSeconds(600L)
				.setTraceparent(TRACEPARENT);
	}

	@Test
	public void testStartWithExternalExecutionTask() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(externalExecutionTask()));
		TaskRun created = manualRun().setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(manualRun())).thenReturn(created);

		// call under test
		TaskRun result = manager.start(runAsUser, TASK_ID);

		assertEquals(created, result);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.STARTED).setPrincipalId(RUN_AS_ID.toString()));
	}

	@Test
	public void testStartWithNoTraceparent() {
		// A UserInfo built outside a request has no traceparent
		runAsUser.setContext(new CallersContext());
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(externalExecutionTask()));
		TaskRun created = manualRun().setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(argThat(withNewTrace(manualRun())))).thenReturn(created);

		// call under test
		TaskRun result = manager.start(runAsUser, TASK_ID);

		assertEquals(created, result);
	}

	@Test
	public void testStartWithUploadTask() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.start(runAsUser, TASK_ID)).getMessage();

		assertEquals("Only an External Execution task can be started.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testStartWithOtherUser() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(externalExecutionTask()));

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.start(contributor, TASK_ID)).getMessage();

		assertEquals("Only the task's run-as user may start it.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testStartWithRunAccessToken() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(externalExecutionTask()));

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.start(boundRunToken, TASK_ID)).getMessage();

		assertEquals("A run's access token cannot start a run.", message);
		verifyNoInteractions(mockTaskRunDao);
	}

	@ParameterizedTest
	@EnumSource(value = TaskRunOutcome.class, mode = EnumSource.Mode.EXCLUDE, names = { "SUCCEEDED", "CANCELLED" })
	public void testCompleteWithOutcomeOtherThanSucceeded(TaskRunOutcome outcome) {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(outcome, null);
		when(mockTaskRunDao.update(completedRun(outcome, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(outcome));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		verifyNoInteractions(mockCurationTaskManager, mockFileHandleManager);
		verify(mockCurationTaskDao, never()).getMatchingDataType(any(Long.class), any(String.class));
		verify(mockTaskRunDao, never()).create(any());
	}

	@Test
	public void testCompleteWithNextTaskDataTypeAlreadyInProject() {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.of("qc:source-1:batch-1"));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		verifyNoInteractions(mockCurationTaskManager, mockNotificationManager);
		verify(mockTaskRunDao, never()).create(any());
	}

	@Test
	public void testCompleteWithNextTaskDataTypeInProjectDifferingByCase() {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.of("qc:source-1:Batch-1"));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
		verify(mockTaskRunDao, never()).create(any());
		verifyNoInteractions(mockAuthorizationManager);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEXT_TASK_FAILED).setMessage(TaskRunManager.NEXT_TASK_DATA_TYPE_TAKEN));
		verify(mockNotificationManager).sendNotice(uploadTask, completed, TaskRunManager.NEXT_TASK_DATA_TYPE_TAKEN);
	}

	@Test
	public void testCompleteWithRunAsLackingCreate() {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.empty());
		when(mockAuthorizationManager.canAccess(boundRunToken, "syn123", ObjectType.ENTITY, ACCESS_TYPE.CREATE))
				.thenReturn(AuthorizationStatus.accessDenied("no CREATE"));

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(completed, result);
		verify(mockRefreshTokenDao).deleteToken("777");
		verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
		verify(mockTaskRunDao, never()).create(any());
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEXT_TASK_FAILED).setMessage(TaskRunManager.NEXT_TASK_NOT_PERMITTED));
		verify(mockNotificationManager).sendNotice(uploadTask, completed, TaskRunManager.NEXT_TASK_NOT_PERMITTED);
	}

	@Test
	public void testCompleteWithRunAsLackingCreateAndNoticeFailing() {
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockCurationTaskDao.getMatchingDataType(123L, "qc:source-1:batch-1")).thenReturn(Optional.empty());
		when(mockAuthorizationManager.canAccess(boundRunToken, "syn123", ObjectType.ENTITY, ACCESS_TYPE.CREATE))
				.thenReturn(AuthorizationStatus.accessDenied("no CREATE"));
		doThrow(new IllegalStateException("S3 is unavailable")).when(mockNotificationManager).sendNotice(uploadTask, completed,
				TaskRunManager.NEXT_TASK_NOT_PERMITTED);

		// call under test
		TaskRun result = manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		// The completion committed, so the executor still gets it
		assertEquals(completed, result);
		verify(mockTaskRunDao).addEvent(event(RUN_ID, TaskRunEventType.NEXT_TASK_FAILED).setMessage(TaskRunManager.NEXT_TASK_NOT_PERMITTED));
	}

	@Test
	public void testCompleteWithNoNextTaskTemplate() {
		((UploadTaskProperties) uploadTask.getTaskProperties()).setNextTaskTemplate(null);
		stubRunningRunForCompletion();
		TaskRun completed = completedRun(TaskRunOutcome.SUCCEEDED, null);
		when(mockTaskRunDao.update(completedRun(TaskRunOutcome.SUCCEEDED, null))).thenReturn(completed);
		when(mockTaskRunDao.getRefreshTokenId(RUN_ID)).thenReturn(Optional.of(777L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		manager.complete(boundRunToken, TASK_ID, RUN_ID, new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		verifyNoInteractions(mockCurationTaskManager);
		verify(mockCurationTaskDao, never()).getMatchingDataType(any(Long.class), any(String.class));
		verify(mockTaskRunDao, never()).create(any());
	}

	@Test
	public void testCompleteWithResultFileNotUploadedByRunAs() {
		stubRunningRunForCompletion();
		when(mockFileHandleManager.getRawFileHandleUnchecked("fh-report"))
				.thenReturn(new S3FileHandle().setId("fh-report").setCreatedBy(CONTRIBUTOR_ID.toString()));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED).setResultFileHandleId("fh-report")));

		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockRefreshTokenDao, mockCurationTaskManager);
	}

	@ParameterizedTest
	@EnumSource(value = TaskRunState.class, names = { "PENDING", "COMPLETED", "NEEDS_ATTENTION" })
	public void testCompleteWithRunNotRunning(TaskRunState state) {
		stubTransactionToRunCallback();
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(runInState(state)));

		// call under test
		assertThrows(NameConflictException.class, () -> manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));

		verify(mockTaskRunDao, never()).update(any());
		verifyNoInteractions(mockRefreshTokenDao, mockCurationTaskManager);
	}

	@Test
	public void testCompleteWithActorAndNoRunClaims() {
		stubTransactionToRunCallback();

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.complete(runToken(null, null), TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));

		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao, mockCurationTaskManager);
	}

	@Test
	public void testCompleteWithUserCredentials() {
		stubTransactionToRunCallback();

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.complete(runAsUser, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));

		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao, mockCurationTaskManager);
	}

	@Test
	public void testCompleteWithTokenBoundToAnotherRun() {
		stubTransactionToRunCallback();

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.complete(runToken(TASK_ID, RUN_ID + 1), TASK_ID, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));

		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao, mockCurationTaskManager);
	}

	@Test
	public void testCompleteWithAnotherTask() {
		stubTransactionToRunCallback();

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.complete(boundRunToken, TASK_ID + 1, RUN_ID,
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED)));

		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao, mockCurationTaskManager);
	}

	@Test
	public void testCompleteWithMissingOutcome() {
		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.complete(boundRunToken, TASK_ID, RUN_ID,
				new TaskRunCompleteRequest()));

		verifyNoInteractions(mockTaskRunDao, mockRefreshTokenDao);
	}
}
