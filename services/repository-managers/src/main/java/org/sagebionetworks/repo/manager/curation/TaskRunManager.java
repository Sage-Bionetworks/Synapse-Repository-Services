package org.sagebionetworks.repo.manager.curation;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.json.JSONException;
import org.json.JSONObject;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.JsonObjectSubject;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManager;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunContext;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionAttestation;
import org.sagebionetworks.repo.model.curation.execution.TaskSubmissionRequest;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.entity.EntityLookupRequest;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs curation tasks on their registered executors: a contributor's submission creates a {@link TaskRun}.
 */
@Service
public class TaskRunManager {

	// The sidecar is read into memory on a request thread
	static final int MAX_SIDECAR_BYTES = 1_048_576;

	private static final String BATCH_ID = "batchId";

	private final CurationTaskDao curationTaskDao;
	private final CurationTaskManager curationTaskManager;
	private final TaskRunDao taskRunDao;
	private final FileHandleManager fileHandleManager;
	private final EntityManager entityManager;
	private final JsonSchemaManager jsonSchemaManager;
	private final JsonSchemaValidationManager jsonSchemaValidationManager;
	private final TransactionTemplate readCommitedTransactionTemplate;

	public TaskRunManager(CurationTaskDao curationTaskDao, CurationTaskManager curationTaskManager, TaskRunDao taskRunDao,
			FileHandleManager fileHandleManager, EntityManager entityManager, JsonSchemaManager jsonSchemaManager,
			JsonSchemaValidationManager jsonSchemaValidationManager,
			@Qualifier("readCommitedTransactionTemplate") TransactionTemplate readCommitedTransactionTemplate) {
		this.curationTaskDao = curationTaskDao;
		this.curationTaskManager = curationTaskManager;
		this.taskRunDao = taskRunDao;
		this.fileHandleManager = fileHandleManager;
		this.entityManager = entityManager;
		this.jsonSchemaManager = jsonSchemaManager;
		this.jsonSchemaValidationManager = jsonSchemaValidationManager;
		this.readCommitedTransactionTemplate = readCommitedTransactionTemplate;
	}

	/**
	 * A contributor's submission of a batch's sidecar to an Upload Task. The sidecar is stored as a version of a
	 * FileEntity in the task's submissions folder, and a PENDING run of the task's executor is created. A submission
	 * that fails any check creates no run.
	 *
	 * @throws UnauthorizedException    if the caller is not the task's assignee or did not upload the sidecar
	 * @throws IllegalArgumentException if the attestation is not accepted, the sidecar is over 1 MiB or is not a JSON
	 *                                  object that matches the task's sidecar schema and has a string batchId
	 */
	public TaskRun submit(UserInfo user, Long taskId, TaskSubmissionRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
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

		return readCommitedTransactionTemplate.execute(status -> {
			FileEntity stored = storeSidecar(user, upload.getSubmissionsFolderId(), sidecar);
			return taskRunDao.create(new TaskRun()
					.setTaskId(taskId)
					.setTrigger(TaskRunTrigger.SUBMISSION)
					.setSubmittedBy(user.getId().toString())
					.setRunAs(upload.getRunAsPrincipalId().toString())
					.setExecutorId(upload.getExecutorId())
					.setSubmissionEntityId(stored.getId())
					.setSubmissionVersionNumber(stored.getVersionNumber())
					.setBatchId(batchId)
					.setAttestationTextVersion(attestation.getTextVersion()));
		});
	}

	/**
	 * Get a run and its task. The caller needs READ on the task's project.
	 */
	public TaskRunContext getRunContext(UserInfo user, Long taskId, Long runId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		CurationTask task = curationTaskManager.getCurationTask(user, taskId);
		TaskRun run = getRun(runId);
		if (!taskId.equals(run.getTaskId())) {
			throw new NotFoundException("Run " + runId + " is not a run of task " + taskId);
		}
		return new TaskRunContext().setRun(run).setTask(task);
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

	private TaskRun getRun(Long runId) {
		return taskRunDao.get(runId).orElseThrow(() -> new NotFoundException("Run not found: " + runId));
	}

	private CurationTask getTask(Long taskId) {
		return curationTaskDao.getCurationTask(taskId).orElseThrow(() -> new NotFoundException("Task not found: " + taskId));
	}
}
