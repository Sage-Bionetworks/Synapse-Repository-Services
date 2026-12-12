package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Date;
import java.util.Optional;
import java.util.Set;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.JsonObjectSubject;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManager;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.EntityId;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunContext;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionAttestation;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.curation.metadata.RecordBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.entity.EntityLookupRequest;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
public class TaskRunManagerTest {

	@Mock
	private CurationTaskDao mockCurationTaskDao;
	@Mock
	private CurationTaskManager mockCurationTaskManager;
	@Mock
	private TaskRunDao mockTaskRunDao;
	@Mock
	private FileHandleManager mockFileHandleManager;
	@Mock
	private EntityManager mockEntityManager;
	@Mock
	private JsonSchemaManager mockJsonSchemaManager;
	@Mock
	private JsonSchemaValidationManager mockJsonSchemaValidationManager;
	@Mock
	private TransactionTemplate mockTransactionTemplate;

	private TaskRunManager manager;

	private static final Long TASK_ID = 987L;
	private static final Long RUN_ID = 444L;
	private static final Long RUN_AS_ID = 101L;
	private static final Long CONTRIBUTOR_ID = 201L;
	private static final Long ASSIGNEE_TEAM_ID = 301L;
	private static final String SIDECAR_JSON = "{\"batchId\":\"batch-1\",\"files\":[\"a.fastq\",\"b.fastq\"]}";

	private final Date createdOn = new Date(1_700_000_000_000L);
	private UserInfo contributor;
	private CurationTask uploadTask;
	private JsonSchema sidecarSchema;
	private FileHandle sidecar;

	@BeforeEach
	public void before() {
		manager = new TaskRunManager(mockCurationTaskDao, mockCurationTaskManager, mockTaskRunDao, mockFileHandleManager,
				mockEntityManager, mockJsonSchemaManager, mockJsonSchemaValidationManager, mockTransactionTemplate);

		contributor = new UserInfo(false, CONTRIBUTOR_ID, AuthorizationConstants.DEFAULT_REALM_ID, Set.of(CONTRIBUTOR_ID, ASSIGNEE_TEAM_ID));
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
						.setRunAsPrincipalId(RUN_AS_ID));
		sidecarSchema = new JsonSchema().set$id("org.sage-sidecar-1.0.0");
		// The largest sidecar accepted
		sidecar = new S3FileHandle().setId("fh-1").setFileName("batch-1.sidecar.json").setCreatedBy(CONTRIBUTOR_ID.toString())
				.setContentSize((long) TaskRunManager.MAX_SIDECAR_BYTES);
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
				.setCreatedOn(createdOn)
				.setModifiedOn(createdOn);
	}

	private TaskSubmissionRequest submission() {
		return new TaskSubmissionRequest().setSidecarFileHandleId("fh-1")
				.setAttestation(new TaskSubmissionAttestation().setAccepted(true).setTextVersion("v1"));
	}

	private void stubTransactionToRunCallback() {
		doAnswer(invocation -> invocation.<TransactionCallback<?>>getArgument(0).doInTransaction(null))
				.when(mockTransactionTemplate).execute(any(TransactionCallback.class));
	}

	private void stubSidecar(String json, boolean valid) throws IOException {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandle(contributor, "fh-1")).thenReturn(sidecar);
		when(mockFileHandleManager.downloadFileToString("fh-1", TaskRunManager.MAX_SIDECAR_BYTES)).thenReturn(json);
		when(mockJsonSchemaManager.getValidationSchema("org.sage-sidecar-1.0.0")).thenReturn(sidecarSchema);
		when(mockJsonSchemaValidationManager.validate(sidecarSchema, new JsonObjectSubject(new JSONObject(json))))
				.thenReturn(new ValidationResults().setIsValid(valid).setValidationErrorMessage(valid ? null : "#: required key [batchId] not found"));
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
				.setAttestationTextVersion("v1");
	}

	@Test
	public void testSubmitWithNewSidecar() throws IOException {
		stubSidecar(SIDECAR_JSON, true);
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
		TaskRun result = manager.submit(contributor, TASK_ID, submission());

		assertEquals(created, result);
	}

	@Test
	public void testSubmitWithExistingSidecarName() throws IOException {
		stubSidecar(SIDECAR_JSON, true);
		stubTransactionToRunCallback();
		EntityLookupRequest lookup = new EntityLookupRequest().setParentId("syn12").setEntityName("batch-1.sidecar.json");
		when(mockEntityManager.lookupChild(contributor, lookup)).thenReturn(new EntityId().setId("syn99"));
		when(mockEntityManager.getEntity(contributor, "syn99", FileEntity.class)).thenReturn(
				new FileEntity().setId("syn99").setDataFileHandleId("fh-0").setVersionNumber(1L).setVersionLabel("1"),
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(2L));
		TaskRun created = expectedSubmissionRun(2L).setRunId(RUN_ID).setState(TaskRunState.PENDING);
		when(mockTaskRunDao.create(expectedSubmissionRun(2L))).thenReturn(created);

		// call under test
		TaskRun result = manager.submit(contributor, TASK_ID, submission());

		assertEquals(created, result);
		verify(mockEntityManager).updateEntity(contributor,
				new FileEntity().setId("syn99").setDataFileHandleId("fh-1").setVersionNumber(1L), true, null);
		verify(mockEntityManager, never()).createEntity(any(), any(), any());
	}

	@Test
	public void testSubmitWithNotAssignee() {
		UserInfo stranger = new UserInfo(false, 999L, AuthorizationConstants.DEFAULT_REALM_ID, Set.of(999L));
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(stranger, TASK_ID, submission()));

		verifyNoInteractions(mockFileHandleManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithTaskWithoutAssignee() {
		uploadTask.setAssigneePrincipalId(null);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(contributor, TASK_ID, submission()));

		verifyNoInteractions(mockFileHandleManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithAttestationNotAccepted() {
		TaskSubmissionRequest request = submission();
		request.getAttestation().setAccepted(false);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, request)).getMessage();

		assertEquals("The attestation must be accepted.", message);
		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithMissingAttestationTextVersion() {
		TaskSubmissionRequest request = submission();
		request.getAttestation().setTextVersion(null);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, request));

		verifyNoInteractions(mockCurationTaskDao, mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithNotUploadTask() {
		CurationTask qcTask = new CurationTask().setTaskId(TASK_ID).setProjectId("syn123")
				.setAssigneePrincipalId(ASSIGNEE_TEAM_ID.toString())
				.setTaskProperties(new RecordBasedMetadataTaskProperties());
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(qcTask));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("Only an Upload Task accepts submissions.", message);
		verifyNoInteractions(mockFileHandleManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithSidecarUploadedByAnotherUser() {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandle(contributor, "fh-1")).thenThrow(new UnauthorizedException("not the creator"));

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.submit(contributor, TASK_ID, submission()));

		verifyNoInteractions(mockJsonSchemaValidationManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithSidecarNotJsonObject() throws IOException {
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandle(contributor, "fh-1")).thenReturn(sidecar);
		when(mockFileHandleManager.downloadFileToString("fh-1", TaskRunManager.MAX_SIDECAR_BYTES)).thenReturn("[\"batch-1\"]");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("The sidecar must be a JSON object.", message);
		verifyNoInteractions(mockJsonSchemaValidationManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithSidecarNotMatchingSchema() throws IOException {
		String json = "{\"files\":[\"a.fastq\"]}";
		stubSidecar(json, false);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #: required key [batchId] not found", message);
		verifyNoInteractions(mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(longs = { TaskRunManager.MAX_SIDECAR_BYTES + 1 })
	public void testSubmitWithSidecarSizeUnknownOrTooLarge(Long contentSize) throws IOException {
		sidecar.setContentSize(contentSize);
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandle(contributor, "fh-1")).thenReturn(sidecar);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("The sidecar must be at most 1048576 bytes.", message);
		verify(mockFileHandleManager, never()).downloadFileToString(any(), anyInt());
		verifyNoInteractions(mockJsonSchemaValidationManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@Test
	public void testSubmitWithSidecarPastLimitOnceRead() throws IOException {
		// The recorded size passes, as it can on an external handle or a gzipped object, but the read stops at the limit
		when(mockCurationTaskDao.getCurationTask(TASK_ID)).thenReturn(Optional.of(uploadTask));
		when(mockFileHandleManager.getRawFileHandle(contributor, "fh-1")).thenReturn(sidecar);
		when(mockFileHandleManager.downloadFileToString("fh-1", TaskRunManager.MAX_SIDECAR_BYTES))
				.thenThrow(new IllegalArgumentException("The file is larger than 1048576 bytes."));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("The file is larger than 1048576 bytes.", message);
		verifyNoInteractions(mockJsonSchemaValidationManager, mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"batchId\":7}", "{\"batchId\":\" \"}", "{\"files\":[]}" })
	public void testSubmitWithSidecarWithoutStringBatchId(String json) throws IOException {
		stubSidecar(json, true);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.submit(contributor, TASK_ID, submission())).getMessage();

		assertEquals("The sidecar must have a string batchId.", message);
		verifyNoInteractions(mockEntityManager, mockTaskRunDao, mockTransactionTemplate);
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
}
