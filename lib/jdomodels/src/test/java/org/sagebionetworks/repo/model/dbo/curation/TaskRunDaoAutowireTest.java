package org.sagebionetworks.repo.model.dbo.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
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
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.auth.SectorIdentifier;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunOutcome;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.execution.TaskRunTrigger;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthRefreshTokenInformation;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCClaimsRequest;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each test runs in a transaction that rolls back, so a run dispatcher on the same database, such as a local stack's
 * TaskRunManager.invokeDueRuns, never sees a test's due runs and cannot claim them.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:jdomodels-test-context.xml" })
@Transactional("txManager")
class TaskRunDaoAutowireTest {

	/**
	 * Long before any run created by the clock, so the due runs of a test are the ones it scheduled there.
	 */
	private static final Instant SCHEDULE_BASE = Instant.parse("2001-01-01T00:00:00Z");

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

	@Autowired
	private OAuthClientDao oauthClientDao;

	@Autowired
	private OAuthRefreshTokenDao oauthRefreshTokenDao;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private Long userId;
	private String projectId;
	private Long taskOne;
	private Long taskTwo;
	private String sectorIdentifierUri;
	private String clientId;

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

		sectorIdentifierUri = "https://" + UUID.randomUUID() + ".org";
		SectorIdentifier sectorIdentifier = new SectorIdentifier();
		sectorIdentifier.setSectorIdentifierUri(sectorIdentifierUri);
		sectorIdentifier.setSecret(UUID.randomUUID().toString());
		sectorIdentifier.setCreatedBy(userId);
		sectorIdentifier.setCreatedOn(new Date().getTime());
		oauthClientDao.createSectorIdentifier(sectorIdentifier);

		clientId = oauthClientDao.createOAuthClient(new OAuthClient()
				.setClient_name("executor client " + UUID.randomUUID())
				.setCreatedBy(userId.toString())
				.setSector_identifier(sectorIdentifierUri)
				.setSector_identifier_uri("https://client.uri.com/path/to/json/file")
				.setVerified(true)
				.setEtag(UUID.randomUUID().toString())).getClient_id();
	}

	@AfterEach
	void after() {
		// Deleting the client cascades to its refresh tokens, and deleting the project to its tasks and their runs
		oauthClientDao.deleteOAuthClient(clientId);
		oauthClientDao.deleteSectorIdentifer(sectorIdentifierUri);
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
				.setAttestationTextVersion("v1")
				.setTraceparent("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
				.setHeartbeatSeconds(600L);
	}

	private Long createRefreshToken() {
		OAuthRefreshTokenInformation metadata = new OAuthRefreshTokenInformation()
				.setName(UUID.randomUUID().toString())
				.setPrincipalId(userId.toString())
				.setClientId(clientId)
				.setScopes(List.of(OAuthScope.view))
				.setClaims(new OIDCClaimsRequest())
				.setAuthorizedOn(new Date())
				.setModifiedOn(new Date())
				.setLastUsed(new Date())
				.setEtag(UUID.randomUUID().toString());
		return Long.valueOf(oauthRefreshTokenDao.createRefreshToken("abcdef", metadata).getTokenId());
	}

	private static Date scheduled(long seconds) {
		return Date.from(SCHEDULE_BASE.plusSeconds(seconds));
	}

	/**
	 * Creates a PENDING run whose next attempt is due at the given time.
	 */
	private Long createRunDueAt(Long taskId, Date dueAt) {
		Long runId = dao.create(newRun(taskId)).getRunId();
		assertTrue(dao.claimAttempt(runId, new Date(), dueAt).isPresent());
		return runId;
	}

	private TaskRun setState(Long runId, TaskRunState state) {
		return dao.update(dao.get(runId).get().setState(state));
	}

	/**
	 * Creates a run in the given state, with the given heartbeatSeconds, that last changed at the given time.
	 */
	private TaskRun createRunChangedAt(Long taskId, TaskRunState state, long heartbeatSeconds, Date modifiedOn) {
		Long runId = dao.create(newRun(taskId).setHeartbeatSeconds(heartbeatSeconds)).getRunId();
		setState(runId, state);
		// The DAO stamps each change with the database's time, so a run's age is set here
		jdbcTemplate.update("UPDATE CURATION_TASK_RUN SET MODIFIED_ON = ? WHERE ID = ?", new Timestamp(modifiedOn.getTime()), runId);
		return dao.get(runId).get();
	}

	/**
	 * The TaskRun model has no etag, which migration compares.
	 */
	private String getEtag(Long runId) {
		return jdbcTemplate.queryForObject("SELECT ETAG FROM CURATION_TASK_RUN WHERE ID = ?", String.class, runId);
	}

	private static TaskRunEvent attemptEvent(Long runId, long attempt, Long httpStatus) {
		return new TaskRunEvent().setRunId(runId).setType(TaskRunEventType.INVOCATION_ATTEMPTED).setAttempt(attempt).setHttpStatus(httpStatus);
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
		assertEquals(Optional.empty(), dao.getRefreshTokenId(created.getRunId()));
		// Due at once, with no attempt claimed yet
		assertEquals(Optional.of(1L), dao.claimAttempt(created.getRunId(), new Date(), scheduled(0)));
	}

	@Test
	void testGetWithNonExistentRun() {
		// call under test
		assertEquals(Optional.empty(), dao.get(NON_EXISTENT_RUN_ID));
	}

	@Test
	void testGetForUpdateWithTransaction() {
		TaskRun created = dao.create(newRun(taskOne));

		// call under test
		assertEquals(Optional.of(created), dao.getForUpdate(created.getRunId()));
	}

	@Transactional(propagation = Propagation.NOT_SUPPORTED)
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
	void testUpdateWithBoundRun() {
		Long runId = createRunDueAt(taskOne, scheduled(5));
		Long tokenId = createRefreshToken();
		assertTrue(dao.bindRefreshToken(runId, tokenId));

		// call under test
		dao.update(dao.get(runId).get().setMessage("Exchanging the subject token"));

		// The binding, the attempt count and the next attempt's time have their own columns, which update leaves alone
		assertEquals(Optional.of(tokenId), dao.getRefreshTokenId(runId));
		assertEquals(List.of(), dao.getDueRunIds(scheduled(4), 10));
		assertEquals(List.of(runId), dao.getDueRunIds(scheduled(5), 10));
		assertEquals(Optional.of(2L), dao.claimAttempt(runId, scheduled(5), scheduled(15)));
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
	void testGetDueRunIdsWithNonPendingAndNotDueRuns() {
		Long oneDueThird = createRunDueAt(taskOne, scheduled(3));
		Long oneDueFirst = createRunDueAt(taskOne, scheduled(1));
		createRunDueAt(taskOne, scheduled(3600));
		Long twoDueSecond = createRunDueAt(taskTwo, scheduled(2));
		setState(createRunDueAt(taskTwo, scheduled(0)), TaskRunState.RUNNING);
		Long twoDueFourth = createRunDueAt(taskTwo, scheduled(4));

		// call under test
		List<Long> due = dao.getDueRunIds(scheduled(600), 10);

		assertEquals(List.of(oneDueFirst, twoDueSecond, oneDueThird, twoDueFourth), due);
	}

	@Test
	void testGetDueRunIdsWithLimit() {
		createRunDueAt(taskOne, scheduled(3));
		Long oneDueFirst = createRunDueAt(taskOne, scheduled(1));
		Long twoDueSecond = createRunDueAt(taskTwo, scheduled(2));
		createRunDueAt(taskTwo, scheduled(4));

		// call under test
		List<Long> due = dao.getDueRunIds(scheduled(600), 2);

		assertEquals(List.of(oneDueFirst, twoDueSecond), due);
	}

	@Test
	void testClaimAttemptWithDueRun() {
		TaskRun created = dao.create(newRun(taskOne));

		// call under test
		Optional<Long> attempt = dao.claimAttempt(created.getRunId(), new Date(), scheduled(5));

		assertEquals(Optional.of(1L), attempt);
		assertEquals(List.of(created.getRunId()), dao.getDueRunIds(scheduled(5), 10));
		assertEquals(Optional.of(created), dao.get(created.getRunId()));
	}

	@Test
	void testClaimAttemptWithNotDueRun() {
		TaskRun created = dao.create(newRun(taskOne));
		Date beforeDue = new Date(created.getCreatedOn().getTime() - 1);

		// call under test
		Optional<Long> attempt = dao.claimAttempt(created.getRunId(), beforeDue, scheduled(5));

		assertEquals(Optional.empty(), attempt);
		assertEquals(Optional.of(1L), dao.claimAttempt(created.getRunId(), new Date(), scheduled(5)));
	}

	@Test
	void testClaimAttemptWithNonPendingRun() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		setState(runId, TaskRunState.RUNNING);

		// call under test
		Optional<Long> attempt = dao.claimAttempt(runId, new Date(), scheduled(5));

		assertEquals(Optional.empty(), attempt);
	}

	@Test
	void testClaimAttemptWithSecondClaim() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		Date now = new Date();
		Date nextAttemptOn = Date.from(now.toInstant().plusSeconds(10));
		assertEquals(Optional.of(1L), dao.claimAttempt(runId, now, nextAttemptOn));

		// call under test
		Optional<Long> second = dao.claimAttempt(runId, now, nextAttemptOn);

		assertEquals(Optional.empty(), second);
		assertEquals(Optional.of(2L), dao.claimAttempt(runId, nextAttemptOn, Date.from(nextAttemptOn.toInstant().plusSeconds(20))));
	}

	@Test
	void testBindRefreshTokenWithUnboundRun() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		Long otherRunId = dao.create(newRun(taskTwo)).getRunId();
		Long tokenId = createRefreshToken();

		// call under test
		boolean bound = dao.bindRefreshToken(runId, tokenId);

		assertTrue(bound);
		assertEquals(Optional.of(tokenId), dao.getRefreshTokenId(runId));
		assertEquals(Optional.of(runId), dao.getRunIdForRefreshToken(tokenId));
		assertEquals(Optional.empty(), dao.getRefreshTokenId(otherRunId));
	}

	@Test
	void testBindRefreshTokenWithBoundRun() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		Long firstTokenId = createRefreshToken();
		Long secondTokenId = createRefreshToken();
		assertTrue(dao.bindRefreshToken(runId, firstTokenId));

		// call under test
		boolean bound = dao.bindRefreshToken(runId, secondTokenId);

		assertFalse(bound);
		assertEquals(Optional.of(firstTokenId), dao.getRefreshTokenId(runId));
		assertEquals(Optional.of(runId), dao.getRunIdForRefreshToken(firstTokenId));
		assertEquals(Optional.empty(), dao.getRunIdForRefreshToken(secondTokenId));
	}

	@Test
	void testListWithRunsOfSeveralTasks() {
		Long taskThree = createTask("batch-three");
		TaskRun oneFirst = dao.create(newRun(taskOne));
		dao.create(newRun(taskTwo));
		TaskRun oneSecond = dao.create(newRun(taskOne));
		dao.create(newRun(taskThree));
		TaskRun oneThird = dao.create(newRun(taskOne));
		TaskRun oneFourth = dao.create(newRun(taskOne));
		dao.create(newRun(taskTwo));

		// call under test
		List<TaskRun> firstPage = dao.list(taskOne, null, 2, 0);
		List<TaskRun> secondPage = dao.list(taskOne, null, 2, 2);
		List<TaskRun> pastTheEnd = dao.list(taskOne, null, 2, 4);

		assertEquals(List.of(oneFourth, oneThird), firstPage);
		assertEquals(List.of(oneSecond, oneFirst), secondPage);
		assertEquals(List.of(), pastTheEnd);
	}

	@Test
	void testListWithTaskWithoutRuns() {
		dao.create(newRun(taskTwo));

		// call under test
		assertEquals(List.of(), dao.list(taskOne, null, 10, 0));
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

	@Test
	void testDeleteTokenWithBoundRun() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		Long tokenId = createRefreshToken();
		assertTrue(dao.bindRefreshToken(runId, tokenId));
		TaskRun bound = dao.get(runId).get();

		// call under test
		oauthRefreshTokenDao.deleteToken(tokenId.toString());

		assertEquals(Optional.empty(), dao.getRefreshTokenId(runId));
		assertEquals(Optional.empty(), dao.getRunIdForRefreshToken(tokenId));
		assertEquals(Optional.of(bound), dao.get(runId));
	}

	@Test
	void testDeleteAllTokensForClientWithBoundRuns() {
		Long runOne = dao.create(newRun(taskOne)).getRunId();
		Long runTwo = dao.create(newRun(taskTwo)).getRunId();
		assertTrue(dao.bindRefreshToken(runOne, createRefreshToken()));
		assertTrue(dao.bindRefreshToken(runTwo, createRefreshToken()));
		TaskRun one = dao.get(runOne).get();
		TaskRun two = dao.get(runTwo).get();

		// call under test
		oauthRefreshTokenDao.deleteAllTokensForClient(clientId);

		assertEquals(Optional.empty(), dao.getRefreshTokenId(one.getRunId()));
		assertEquals(Optional.empty(), dao.getRefreshTokenId(two.getRunId()));
		assertEquals(Optional.of(one), dao.get(one.getRunId()));
		assertEquals(Optional.of(two), dao.get(two.getRunId()));
	}

	@Test
	void testAddEventWithEveryField() {
		TaskRun run = dao.create(newRun(taskOne));
		String etagBefore = getEtag(run.getRunId());
		Date before = new Date(System.currentTimeMillis() - 1000L);
		TaskRunEvent event = new TaskRunEvent()
				.setRunId(run.getRunId())
				.setType(TaskRunEventType.INVOCATION_ATTEMPTED)
				.setPrincipalId(userId.toString())
				.setAttempt(2L)
				.setHttpStatus(503L)
				.setMessage("The executor is unavailable");

		// call under test
		TaskRunEvent added = dao.addEvent(event);

		assertNotNull(added.getEventId());
		assertFalse(added.getOccurredOn().before(before));
		TaskRunEvent expected = new TaskRunEvent()
				.setEventId(added.getEventId())
				.setRunId(run.getRunId())
				.setType(TaskRunEventType.INVOCATION_ATTEMPTED)
				.setOccurredOn(added.getOccurredOn())
				.setPrincipalId(userId.toString())
				.setAttempt(2L)
				.setHttpStatus(503L)
				.setMessage("The executor is unavailable");
		assertEquals(expected, added);
		assertEquals(List.of(expected), dao.listEvents(run.getRunId(), 10, 0));
		// Only the etag changes, so migration copies the event while the run's last change stays put
		assertNotEquals(etagBefore, getEtag(run.getRunId()));
		assertEquals(Optional.of(run), dao.get(run.getRunId()));
	}

	@Test
	void testAddEventWithOnlyRequiredFields() {
		Long runId = dao.create(newRun(taskOne)).getRunId();

		// call under test
		TaskRunEvent added = dao.addEvent(new TaskRunEvent().setRunId(runId).setType(TaskRunEventType.TOKENS_REVOKED));

		assertEquals(new TaskRunEvent().setEventId(added.getEventId()).setRunId(runId).setType(TaskRunEventType.TOKENS_REVOKED)
				.setOccurredOn(added.getOccurredOn()), added);
		assertEquals(List.of(added), dao.listEvents(runId, 10, 0));
	}

	@Test
	void testAddEventWithMessageOverMaxLength() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		// Each emoji is one character of MESSAGE and two of a Java String
		String longest = "\uD83D\uDE00".repeat(TaskRunDao.MAX_EVENT_MESSAGE_LENGTH);

		// call under test
		TaskRunEvent added = dao.addEvent(new TaskRunEvent().setRunId(runId).setType(TaskRunEventType.STATUS_REPORTED)
				.setMessage(longest + "and more"));

		assertEquals(longest, added.getMessage());
		assertEquals(List.of(added), dao.listEvents(runId, 10, 0));
	}

	@Test
	void testListEventsWithEventsOfSeveralRuns() {
		Long runOne = dao.create(newRun(taskOne)).getRunId();
		Long runTwo = dao.create(newRun(taskTwo)).getRunId();
		TaskRunEvent oneFirst = dao.addEvent(attemptEvent(runOne, 1L, 503L));
		dao.addEvent(attemptEvent(runTwo, 1L, 202L));
		TaskRunEvent oneSecond = dao.addEvent(attemptEvent(runOne, 2L, null));
		TaskRunEvent oneThird = dao.addEvent(attemptEvent(runOne, 3L, 202L));
		dao.addEvent(new TaskRunEvent().setRunId(runTwo).setType(TaskRunEventType.TOKEN_EXCHANGED));
		TaskRunEvent oneFourth = dao.addEvent(new TaskRunEvent().setRunId(runOne).setType(TaskRunEventType.TOKEN_EXCHANGED));

		// call under test
		List<TaskRunEvent> firstPage = dao.listEvents(runOne, 2, 0);
		List<TaskRunEvent> secondPage = dao.listEvents(runOne, 2, 2);
		List<TaskRunEvent> pastTheEnd = dao.listEvents(runOne, 2, 4);

		assertEquals(List.of(oneFirst, oneSecond), firstPage);
		assertEquals(List.of(oneThird, oneFourth), secondPage);
		assertEquals(List.of(), pastTheEnd);
	}

	@Test
	void testListEventsWithRunWithoutEvents() {
		Long runOne = dao.create(newRun(taskOne)).getRunId();
		Long runTwo = dao.create(newRun(taskTwo)).getRunId();
		dao.addEvent(attemptEvent(runTwo, 1L, 202L));

		// call under test
		assertEquals(List.of(), dao.listEvents(runOne, 10, 0));
	}

	@Test
	void testDeleteCurationTaskWithRunEvents() {
		Long runId = dao.create(newRun(taskOne)).getRunId();
		dao.addEvent(attemptEvent(runId, 1L, 202L));
		Long otherRunId = dao.create(newRun(taskTwo)).getRunId();
		TaskRunEvent otherEvent = dao.addEvent(attemptEvent(otherRunId, 1L, 202L));

		// call under test
		curationTaskDao.deleteCurationTask(taskOne);

		assertEquals(List.of(), dao.listEvents(runId, 10, 0));
		assertEquals(List.of(otherEvent), dao.listEvents(otherRunId, 10, 0));
	}

	@Test
	void testUpdateWithSilentRun() {
		TaskRun silent = createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(0));
		assertEquals(List.of(silent), dao.getSilentRunningRuns(scheduled(600), 10));
		Date beforeUpdate = new Date(System.currentTimeMillis() - 1000L);

		// call under test
		TaskRun updated = dao.update(silent.setProgress(40L).setMessage("Registering files"));

		assertFalse(updated.getModifiedOn().before(beforeUpdate));
		assertEquals(600L, updated.getHeartbeatSeconds());
		assertEquals(List.of(), dao.getSilentRunningRuns(scheduled(600), 10));
	}

	@Test
	void testBindRefreshTokenWithSilentRun() {
		TaskRun silent = createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(0));
		Date beforeBind = new Date(System.currentTimeMillis() - 1000L);

		// call under test
		assertTrue(dao.bindRefreshToken(silent.getRunId(), createRefreshToken()));

		assertFalse(dao.get(silent.getRunId()).get().getModifiedOn().before(beforeBind));
		assertEquals(List.of(), dao.getSilentRunningRuns(scheduled(600), 10));
	}

	@Test
	void testGetSilentRunningRunsWithOwnHeartbeats() {
		// Silent past their own heartbeat at 3600 s
		TaskRun oneChangedThird = createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(3));
		TaskRun oneChangedFirst = createRunChangedAt(taskOne, TaskRunState.RUNNING, 3000L, scheduled(1));
		TaskRun twoChangedSecond = createRunChangedAt(taskTwo, TaskRunState.RUNNING, 3598L, scheduled(2));
		TaskRun twoAtItsDeadline = createRunChangedAt(taskTwo, TaskRunState.RUNNING, 3600L, scheduled(0));
		// Within their own heartbeat, or not RUNNING
		createRunChangedAt(taskOne, TaskRunState.RUNNING, 3600L, scheduled(1));
		createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(3001));
		createRunChangedAt(taskOne, TaskRunState.PENDING, 600L, scheduled(0));
		createRunChangedAt(taskTwo, TaskRunState.NEEDS_ATTENTION, 600L, scheduled(0));
		createRunChangedAt(taskTwo, TaskRunState.COMPLETED, 600L, scheduled(0));
		createRunChangedAt(taskTwo, TaskRunState.RUNNING, 86_400L, scheduled(0));

		// call under test
		List<TaskRun> silent = dao.getSilentRunningRuns(scheduled(3600), 10);

		assertEquals(List.of(twoAtItsDeadline, oneChangedFirst, twoChangedSecond, oneChangedThird), silent);
	}

	@Test
	void testGetSilentRunningRunsWithLimit() {
		createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(3));
		TaskRun oneChangedFirst = createRunChangedAt(taskOne, TaskRunState.RUNNING, 600L, scheduled(1));
		TaskRun twoChangedSecond = createRunChangedAt(taskTwo, TaskRunState.RUNNING, 600L, scheduled(2));
		createRunChangedAt(taskTwo, TaskRunState.RUNNING, 600L, scheduled(4));

		// call under test
		List<TaskRun> silent = dao.getSilentRunningRuns(scheduled(3600), 2);

		assertEquals(List.of(oneChangedFirst, twoChangedSecond), silent);
	}

	private TaskRun createRunIn(Long taskId, TaskRunState state) {
		return setState(dao.create(newRun(taskId)).getRunId(), state);
	}

	@Test
	void testListWithStateAndTask() {
		TaskRun oneRunningFirst = createRunIn(taskOne, TaskRunState.RUNNING);
		TaskRun twoCompletedFirst = createRunIn(taskTwo, TaskRunState.COMPLETED);
		TaskRun oneCompletedFirst = createRunIn(taskOne, TaskRunState.COMPLETED);
		TaskRun twoRunningFirst = createRunIn(taskTwo, TaskRunState.RUNNING);
		TaskRun oneRunningSecond = createRunIn(taskOne, TaskRunState.RUNNING);
		TaskRun twoCompletedSecond = createRunIn(taskTwo, TaskRunState.COMPLETED);
		TaskRun oneCompletedSecond = createRunIn(taskOne, TaskRunState.COMPLETED);
		TaskRun twoRunningSecond = createRunIn(taskTwo, TaskRunState.RUNNING);

		// call under test - every task's runs in a state; this test's runs are the newest on the database
		assertEquals(List.of(twoRunningSecond, oneRunningSecond, twoRunningFirst, oneRunningFirst), dao.list(null, TaskRunState.RUNNING, 4, 0));
		assertEquals(List.of(twoRunningFirst, oneRunningFirst), dao.list(null, TaskRunState.RUNNING, 2, 2));
		assertEquals(List.of(oneCompletedSecond, twoCompletedSecond, oneCompletedFirst, twoCompletedFirst),
				dao.list(null, TaskRunState.COMPLETED, 4, 0));
		// call under test - a task's runs in a state
		assertEquals(List.of(oneRunningSecond, oneRunningFirst), dao.list(taskOne, TaskRunState.RUNNING, 10, 0));
		assertEquals(List.of(twoCompletedSecond, twoCompletedFirst), dao.list(taskTwo, TaskRunState.COMPLETED, 10, 0));
		assertEquals(List.of(oneRunningFirst), dao.list(taskOne, TaskRunState.RUNNING, 1, 1));
		assertEquals(List.of(), dao.list(taskOne, TaskRunState.PENDING, 10, 0));
		// call under test - every run
		assertEquals(List.of(twoRunningSecond, oneCompletedSecond, twoCompletedSecond, oneRunningSecond, twoRunningFirst, oneCompletedFirst,
				twoCompletedFirst, oneRunningFirst), dao.list(null, null, 8, 0));
	}
}
