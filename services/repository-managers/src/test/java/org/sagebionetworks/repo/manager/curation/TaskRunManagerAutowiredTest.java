package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.NodeManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.NewUser;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.NextTaskTemplate;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunCompleteRequest;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunOutcome;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:test-context.xml" })
public class TaskRunManagerAutowiredTest {

	private static final String NEXT_DATA_TYPE = "qc:source-1:batch-1";

	@Autowired
	private TaskRunManager taskRunManager;
	@Autowired
	private CurationTaskDao curationTaskDao;
	@Autowired
	private TaskRunDao taskRunDao;
	@Autowired
	private UserManager userManager;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private NodeManager nodeManager;

	private UserInfo admin;
	private UserInfo runAs;
	private String projectId;

	@BeforeEach
	public void before() {
		admin = userManager.getUserInfo(BOOTSTRAP_PRINCIPAL.THE_ADMIN_USER.getPrincipalId());
		NewUser newUser = new NewUser();
		newUser.setEmail(UUID.randomUUID() + "@test.com");
		newUser.setUserName(UUID.randomUUID().toString());
		runAs = userManager.createOrGetTestUser(admin, newUser);
		runAs.setCertified(true);
		projectId = entityManager.createEntity(runAs, new Project().setName("TaskRunManagerAutowiredTest " + UUID.randomUUID()), null);
	}

	@AfterEach
	public void after() {
		// Deleting the project deletes its tasks and their runs
		nodeManager.delete(admin, projectId);
		userManager.deletePrincipal(admin, runAs.getId());
	}

	/**
	 * A RUNNING run of batch-1 of an Upload Task whose next task is assigned to the given principal.
	 */
	private TaskRun createRunningRun(String nextAssigneePrincipalId) {
		CurationTask uploadTask = curationTaskDao.createCurationTask(runAs.getId(), new CurationTask()
				.setProjectId(projectId)
				.setDataType("upload:source-1")
				.setTaskProperties(new UploadTaskProperties()
						.setSourceId("source-1")
						.setNextTaskTemplate(new NextTaskTemplate().setDataType("qc:${sourceId}:${batchId}").setExecutorId("cirro")
								.setAssigneePrincipalId(nextAssigneePrincipalId))));
		TaskRun run = taskRunDao.create(new TaskRun()
				.setTaskId(uploadTask.getTaskId())
				.setTrigger(TaskRunTrigger.SUBMISSION)
				.setSubmittedBy(runAs.getId().toString())
				.setRunAs(runAs.getId().toString())
				.setExecutorId("intake")
				.setBatchId("batch-1")
				.setHeartbeatSeconds(600L));
		return taskRunDao.update(run.setState(TaskRunState.RUNNING));
	}

	/**
	 * The run-as user, authenticated by the run's access token.
	 */
	private UserInfo runToken(TaskRun run) {
		UserInfo runToken = userManager.getUserInfo(runAs.getId());
		runToken.setCertified(true);
		runToken.setContext(new CallersContext().setActorClientId("555").setTaskId(run.getTaskId()).setTaskRunId(run.getRunId()));
		return runToken;
	}

	@Test
	public void testCompleteWithNextTaskCreated() {
		TaskRun run = createRunningRun(runAs.getId().toString());

		// call under test
		TaskRun completed = taskRunManager.complete(runToken(run), run.getTaskId(), run.getRunId(),
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(completed, taskRunDao.get(run.getRunId()).get());
		assertTrue(curationTaskDao.doesDataTypeExist(KeyFactory.stringToKey(projectId), NEXT_DATA_TYPE));
	}

	@Test
	public void testCompleteWithNextTaskCreationFailing() {
		// The template's assignee no longer exists, so the next task violates its foreign key
		TaskRun run = createRunningRun("-1");

		// call under test
		TaskRun completed = taskRunManager.complete(runToken(run), run.getTaskId(), run.getRunId(),
				new TaskRunCompleteRequest().setOutcome(TaskRunOutcome.SUCCEEDED));

		assertEquals(TaskRunState.COMPLETED, completed.getState());
		assertEquals(TaskRunOutcome.SUCCEEDED, completed.getOutcome());
		// The completion committed on its own, and the next task's transaction rolled back
		assertEquals(completed, taskRunDao.get(run.getRunId()).get());
		assertFalse(curationTaskDao.doesDataTypeExist(KeyFactory.stringToKey(projectId), NEXT_DATA_TYPE));
		List<TaskRunEvent> events = taskRunDao.listEvents(run.getRunId(), 10, 0);
		TaskRunEvent last = events.get(events.size() - 1);
		assertEquals(TaskRunEventType.NEXT_TASK_FAILED, last.getType());
		assertEquals(TaskRunManager.NEXT_TASK_NOT_CREATED, last.getMessage());
	}
}
