package org.sagebionetworks.repo.model.dbo.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.EntityType;
import org.sagebionetworks.repo.model.Node;
import org.sagebionetworks.repo.model.NodeDAO;
import org.sagebionetworks.repo.model.UserGroup;
import org.sagebionetworks.repo.model.UserGroupDAO;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunOutcome;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:jdomodels-test-context.xml" })
class TaskRunDaoAutowireTest {

	/**
	 * Out of reach of the ID generator, so no run can ever occupy it.
	 */
	private static final long NON_EXISTENT_RUN_ID = Long.MAX_VALUE;

	@Autowired
	private TaskRunDao dao;

	@Autowired
	private CurationTaskDao curationTaskDao;

	@Autowired
	private NodeDAO nodeDao;

	@Autowired
	private UserGroupDAO userGroupDao;

	private Long userId;
	private String projectId;
	private Long taskOne;
	private Long taskTwo;

	@BeforeEach
	void before() {
		UserGroup user = new UserGroup();
		user.setIsIndividual(true);
		user.setCreationDate(new Date());
		user.setRealmId(AuthorizationConstants.DEFAULT_REALM_ID);
		userId = userGroupDao.create(user);

		Node project = new Node();
		project.setName("project-" + UUID.randomUUID());
		project.setNodeType(EntityType.project);
		project.setCreatedByPrincipalId(userId);
		project.setCreatedOn(new Date());
		project.setModifiedByPrincipalId(userId);
		project.setModifiedOn(new Date());
		projectId = nodeDao.createNewNode(project).getId();

		taskOne = createTask("batch-one");
		taskTwo = createTask("batch-two");
	}

	@AfterEach
	void after() {
		// Deleting the project cascades to its tasks and their runs
		nodeDao.delete(projectId);
		userGroupDao.delete(userId.toString());
	}

	private Long createTask(String dataType) {
		CurationTask task = new CurationTask()
				.setProjectId(projectId)
				.setDataType(dataType)
				.setInstructions("Upload the batch")
				.setTaskProperties(new UploadTaskProperties()
						.setSourceId("source-1")
						.setSubmissionsFolderId("syn123")
						.setSidecarSchemaId("org.sage-sidecar-1.0.0")
						.setExecutorId("executor-1")
						.setRunAsPrincipalId(userId));
		return curationTaskDao.createCurationTask(userId, task).getTaskId();
	}

	private TaskRun newRun(Long taskId) {
		return new TaskRun()
				.setTaskId(taskId)
				.setTrigger(TaskRunTrigger.SUBMISSION)
				.setSubmittedBy(userId.toString())
				.setRunAs(userId.toString())
				.setExecutorId("executor-1")
				.setSubmissionEntityId("syn456")
				.setSubmissionVersionNumber(2L)
				.setBatchId("batch-2026-12-12")
				.setAttestationTextVersion("v1");
	}

	@Test
	void testCreateWithSubmission() {
		TaskRun run = newRun(taskOne);

		// call under test
		TaskRun created = dao.create(run);

		assertNotNull(created.getRunId());
		assertNotNull(created.getCreatedOn());
		TaskRun expected = newRun(taskOne)
				.setRunId(created.getRunId())
				.setState(TaskRunState.PENDING)
				.setCreatedOn(created.getCreatedOn())
				.setModifiedOn(created.getCreatedOn());
		assertEquals(expected, created);
		assertEquals(Optional.of(created), dao.get(created.getRunId()));
	}

	@Test
	void testGetWithNonExistentRun() {
		// call under test
		assertEquals(Optional.empty(), dao.get(NON_EXISTENT_RUN_ID));
	}

	@Transactional("txManager")
	@Test
	void testGetForUpdateWithTransaction() {
		TaskRun created = dao.create(newRun(taskOne));

		// call under test
		assertEquals(Optional.of(created), dao.getForUpdate(created.getRunId()));
	}

	@Test
	void testGetForUpdateWithoutTransaction() {
		Long runId = dao.create(newRun(taskOne)).getRunId();

		assertThrows(IllegalTransactionStateException.class, () -> {
			// call under test
			dao.getForUpdate(runId);
		});
	}

	@Test
	void testUpdateWithImmutableFieldsChanged() {
		TaskRun created = dao.create(newRun(taskOne));
		TaskRun toUpdate = newRun(taskTwo)
				.setRunId(created.getRunId())
				.setState(TaskRunState.COMPLETED)
				.setOutcome(TaskRunOutcome.SUCCEEDED_WITH_FINDINGS)
				.setResultFileHandleId("789")
				.setProgress(100L)
				.setMessage("Registered 12 files, 2 findings")
				.setCreatedOn(new Date(0));

		// call under test
		TaskRun updated = dao.update(toUpdate);

		assertFalse(updated.getModifiedOn().before(created.getModifiedOn()));
		TaskRun expected = newRun(taskOne)
				.setRunId(created.getRunId())
				.setState(TaskRunState.COMPLETED)
				.setOutcome(TaskRunOutcome.SUCCEEDED_WITH_FINDINGS)
				.setResultFileHandleId("789")
				.setProgress(100L)
				.setMessage("Registered 12 files, 2 findings")
				.setCreatedOn(created.getCreatedOn())
				.setModifiedOn(updated.getModifiedOn());
		assertEquals(expected, updated);
		assertEquals(Optional.of(updated), dao.get(created.getRunId()));
	}

	@Test
	void testUpdateWithNonExistentRun() {
		TaskRun toUpdate = newRun(taskOne).setRunId(NON_EXISTENT_RUN_ID).setState(TaskRunState.RUNNING);

		assertThrows(NotFoundException.class, () -> {
			// call under test
			dao.update(toUpdate);
		});

		assertEquals(Optional.empty(), dao.get(toUpdate.getRunId()));
	}

	@Test
	void testDeleteCurationTaskWithRun() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		TaskRun other = dao.create(newRun(taskTwo));

		// call under test
		curationTaskDao.deleteCurationTask(taskOne);

		assertEquals(Optional.empty(), dao.get(runId));
		assertEquals(Optional.of(other), dao.get(other.getRunId()));
	}

}
