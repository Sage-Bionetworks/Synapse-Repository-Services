package org.sagebionetworks.repo.model.dbo.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.agent.AgentAccessLevel;
import org.sagebionetworks.repo.model.agent.AgentModel;
import org.sagebionetworks.repo.model.agent.AgentChatRequest;
import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettings;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.GridAgentSessionContext;
import org.sagebionetworks.repo.model.agent.KnowledgeBaseReference;
import org.sagebionetworks.repo.model.agent.SessionContext;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.repo.model.agent.TraceEvent;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;
import org.sagebionetworks.repo.model.asynch.AsynchronousJobStatus;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.dao.asynch.AsynchronousJobStatusDAO;
import org.sagebionetworks.repo.model.dbo.DBOBasicDao;
import org.sagebionetworks.repo.model.dbo.SinglePrimaryKeySqlParameterSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:jdomodels-test-context.xml" })
public class AgentDaoImplTest {

	@Autowired
	private AgentDao agentDao;

	@Autowired
	private AsynchronousJobStatusDAO asyncDao;

	@Autowired
	private DBOBasicDao basicDao;

	private Long adminUserId = BOOTSTRAP_PRINCIPAL.THE_ADMIN_USER.getPrincipalId();
	private UserInfo admin;

	private String sessionId;
	private AgentAccessLevel accessLevel;
	private AgentRegistrationRequest registrationRequest;

	private AgentChatRequest request;
	private String registrationId;
	private SessionContext context;

	@BeforeEach
	public void before() {
		this.sessionId = "sessionId";
		this.accessLevel = AgentAccessLevel.PUBLICLY_ACCESSIBLE;
		this.registrationId = "123";
		this.admin = new UserInfo(true, adminUserId, AuthorizationConstants.DEFAULT_REALM_ID);
		this.admin.setContext(new CallersContext().setSessionId("abc"));
		this.request = new AgentChatRequest().setSessionId(sessionId).setChatText("hello");
		this.registrationRequest = new AgentRegistrationRequest().setAwsAgentId("awsId").setAwsAliasId("awsAlias");
		this.context = null;
	}

	@AfterEach
	public void after() {
		agentDao.truncateAll();
	}

	@Test
	public void testCreateSession() {

		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.BASELINE, registrationRequest);
		// call under test
		AgentSession session = agentDao.createSession(adminUserId, accessLevel, registration.getAgentRegistrationId(), context);
		assertNotNull(session);
		assertNotNull(session.getSessionId());
		assertNotNull(session.getEtag());
		assertNotEquals(session.getEtag(), session.getSessionId());
		assertNotNull(session.getStartedOn());
		assertNotNull(session.getModifiedOn());
		assertEquals(session.getStartedOn(), session.getModifiedOn());
		assertEquals(adminUserId, session.getStartedBy());
		assertEquals(AgentAccessLevel.PUBLICLY_ACCESSIBLE, session.getAgentAccessLevel());
		assertEquals(registration.getAgentRegistrationId(), session.getAgentRegistrationId());

		assertEquals(Optional.of(session), agentDao.getAgentSession(session.getSessionId()));

	}
	
	@Test
	public void testCreateSessionWithContext() {
		context = new GridAgentSessionContext().setGridSessionId("session123").setUsersReplicaId(987L)
				.setExperimental(true);

		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.BASELINE, registrationRequest);
		// call under test
		AgentSession session = agentDao.createSession(adminUserId, accessLevel, registration.getAgentRegistrationId(), context);
		assertNotNull(session);
		assertNotNull(session.getSessionId());
		assertNotNull(session.getEtag());
		assertNotEquals(session.getEtag(), session.getSessionId());
		assertNotNull(session.getStartedOn());
		assertNotNull(session.getModifiedOn());
		assertEquals(session.getStartedOn(), session.getModifiedOn());
		assertEquals(adminUserId, session.getStartedBy());
		assertEquals(AgentAccessLevel.PUBLICLY_ACCESSIBLE, session.getAgentAccessLevel());
		assertEquals(registration.getAgentRegistrationId(), session.getAgentRegistrationId());
		assertEquals(context, session.getSessionContext());

		assertEquals(Optional.of(session), agentDao.getAgentSession(session.getSessionId()));

	}

	@Test
	public void testGetSessionWithNotFound() {
		// call under test
		assertEquals(Optional.empty(), agentDao.getAgentSession("does not exist"));
	}

	@Test
	public void testUpdateSession() throws InterruptedException {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.BASELINE, registrationRequest);
		AgentSession session = agentDao.createSession(adminUserId, accessLevel, registration.getAgentRegistrationId(), context);
		assertNotNull(session);

		Thread.sleep(1001L);

		// call under test
		AgentSession updated = agentDao.updateSession(session.getSessionId(), AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA);
		assertNotNull(updated);

		assertEquals(session.getSessionId(), updated.getSessionId());
		assertEquals(session.getStartedBy(), updated.getStartedBy());
		assertEquals(session.getAgentRegistrationId(), registration.getAgentRegistrationId());
		assertEquals(session.getStartedOn(), updated.getStartedOn());
		assertTrue(updated.getModifiedOn().getTime() > session.getStartedOn().getTime());
		assertNotEquals(session.getEtag(), updated.getEtag());
		assertEquals(AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA, updated.getAgentAccessLevel());

		assertEquals(Optional.of(updated), agentDao.getAgentSession(session.getSessionId()));
	}

	@Test
	public void testMultipleSessions() {
		AgentRegistration reg = agentDao.createOrGetRegistration(AgentType.BASELINE, registrationRequest);
		AgentSession one = agentDao.createSession(adminUserId, AgentAccessLevel.PUBLICLY_ACCESSIBLE,
				reg.getAgentRegistrationId(),context);
		AgentSession two = agentDao.createSession(adminUserId, AgentAccessLevel.PUBLICLY_ACCESSIBLE,
				reg.getAgentRegistrationId(),context);

		assertNotEquals(one.getSessionId(), two.getSessionId());

		AgentSession oneUp = agentDao.updateSession(one.getSessionId(), AgentAccessLevel.READ_YOUR_PRIVATE_DATA);
		AgentSession twoUp = agentDao.updateSession(two.getSessionId(), AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA);

		assertEquals(AgentAccessLevel.READ_YOUR_PRIVATE_DATA, oneUp.getAgentAccessLevel());
		assertEquals(AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA, twoUp.getAgentAccessLevel());

	}

	@Test
	public void testCreateSessionWithNullUserId() {
		adminUserId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createSession(adminUserId, accessLevel, registrationId, context);
		}).getMessage();
		assertEquals("userId is required.", message);
	}

	@Test
	public void testCreateSessionWithNullAccessLevel() {
		accessLevel = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createSession(adminUserId, accessLevel, registrationId, context);
		}).getMessage();
		assertEquals("accessLevel is required.", message);
	}

	@Test
	public void testCreateSessionWithNullRegistrationId() {
		registrationId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createSession(adminUserId, accessLevel, registrationId, context);
		}).getMessage();
		assertEquals("registrationId is required.", message);
		;
	}

	@Test
	public void testUpdateSessionWithNullSessionId() {
		sessionId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.updateSession(sessionId, accessLevel);
		}).getMessage();
		assertEquals("sessionId is required.", message);
	}

	@Test
	public void testUpdateSessionWithNullAccessLevel() {
		accessLevel = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.updateSession(sessionId, accessLevel);
		}).getMessage();
		assertEquals("accessLevel is required.", message);
	}

	@Test
	public void testAddMessageWithMultipleJobs() {
		String one = "one";
		String two = "two";
		String three = "three";
		String four = "four";
		AsynchronousJobStatus jobOne = asyncDao.startJob(admin, request);
		AsynchronousJobStatus jobTwo = asyncDao.startJob(admin, request);

		long timeOne = 1;
		long timeTwo = 2;

		// call under test
		agentDao.addTraceToJob(jobOne.getJobId(), timeOne, one);
		agentDao.addTraceToJob(jobTwo.getJobId(), timeOne, three);

		agentDao.addTraceToJob(jobOne.getJobId(), timeTwo, two);
		agentDao.addTraceToJob(jobTwo.getJobId(), timeTwo, four);

		// job one with null filter
		assertEquals(
				List.of(new TraceEvent().setMessage(one).setTimestamp(timeOne),
						new TraceEvent().setMessage(two).setTimestamp(timeTwo)),
				agentDao.listTraceEvents(jobOne.getJobId(), null));

		// job one with non-null filter
		assertEquals(List.of(new TraceEvent().setMessage(two).setTimestamp(timeTwo)),
				agentDao.listTraceEvents(jobOne.getJobId(), timeOne));

		// job two with null filter
		assertEquals(
				List.of(new TraceEvent().setMessage(three).setTimestamp(timeOne),
						new TraceEvent().setMessage(four).setTimestamp(timeTwo)),
				agentDao.listTraceEvents(jobTwo.getJobId(), null));

		// job two with non-null filter
		assertEquals(List.of(new TraceEvent().setMessage(four).setTimestamp(timeTwo)),
				agentDao.listTraceEvents(jobTwo.getJobId(), timeOne));

	}

	@Test
	public void testAddMessageWithDuplicate() {
		String one = "one";
		String two = "two";
		AsynchronousJobStatus jobOne = asyncDao.startJob(admin, request);

		long timeOne = 1;

		// call under test
		agentDao.addTraceToJob(jobOne.getJobId(), timeOne, one);
		agentDao.addTraceToJob(jobOne.getJobId(), timeOne, two);

		// null filter
		assertEquals(List.of(new TraceEvent().setMessage(two).setTimestamp(timeOne)),
				agentDao.listTraceEvents(jobOne.getJobId(), null));

		// job one with non-null filter
		assertEquals(List.of(), agentDao.listTraceEvents(jobOne.getJobId(), timeOne));

	}

	@Test
	public void testAddTraceWithNullJobId() {
		String job = null;
		long now = 1L;
		String eventMessage = "hi";
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.addTraceToJob(job, now, eventMessage);
		}).getMessage();
		assertEquals("jobId is required.", message);
	}

	@Test
	public void testAddTraceWithJobNotNumber() {
		String job = "abc";
		long now = 1L;
		String eventMessage = "hi";
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.addTraceToJob(job, now, eventMessage);
		}).getMessage();
		assertEquals("For input string: \"abc\"", message);
	}

	@Test
	public void testAddTraceWithNullMessage() {
		AsynchronousJobStatus job = asyncDao.startJob(admin, request);
		long now = 1L;
		String eventMessage = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.addTraceToJob(job.getJobId(), now, eventMessage);
		}).getMessage();
		assertEquals("message is required.", message);
	}

	@Test
	public void testListTraceEventWithNullJobId() {
		String job = null;
		long now = 1L;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.listTraceEvents(job, now);
		}).getMessage();
		assertEquals("jobId is required.", message);
	}

	@Test
	public void testListTraceEventWithJobNotNumber() {
		String job = "abc";
		long now = 1L;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.listTraceEvents(job, now);
		}).getMessage();
		assertEquals("For input string: \"abc\"", message);
	}


	@ParameterizedTest
	@EnumSource(value = AgentType.class, names = { "BASELINE", "CUSTOM" })
	public void testCreateOrGetRegistration(AgentType type) {
		registrationRequest.setAwsAgentId("agentId" + type.ordinal());

		// call under test
		AgentRegistration resp = agentDao.createOrGetRegistration(type, registrationRequest);
		assertNotNull(resp);
		assertNotNull(resp.getAgentRegistrationId());
		assertEquals(registrationRequest.getAwsAgentId(), resp.getAwsAgentId());
		assertEquals(registrationRequest.getAwsAliasId(), resp.getAwsAliasId());
		assertNotNull(resp.getRegisteredOn());
		assertEquals(type, resp.getType());

		// additional call should return the same object
		assertEquals(resp, agentDao.createOrGetRegistration(type, registrationRequest));
		assertEquals(resp, agentDao.createOrGetRegistration(type, registrationRequest));

		// call under test
		assertEquals(Optional.of(resp), agentDao.getRegeistration(resp.getAgentRegistrationId()));
	}

	/**
	 * Test created for PLFM-8696
	 */
	@Test
	public void testGetDboRegistration() {

		AgentRegistration resp = agentDao.createOrGetRegistration(AgentType.BASELINE, registrationRequest);

		DBOAgentRegistration expected = new DBOAgentRegistration()
				.setRegistrationId(Long.parseLong(resp.getAgentRegistrationId())).setAwsAgentId(resp.getAwsAgentId())
				.setAwsAliasId(resp.getAwsAliasId()).setCreatedOn(new Timestamp(resp.getRegisteredOn().getTime()))
				.setType(resp.getType().name());

		// call under test
		assertEquals(Optional.of(expected), basicDao.getObjectByPrimaryKeyIfExists(DBOAgentRegistration.class,
				new SinglePrimaryKeySqlParameterSource(resp.getAgentRegistrationId())));
	}

	@Test
	public void testGetRegistrationDoesNotExit() {
		// call under test
		assertEquals(Optional.empty(), agentDao.getRegeistration("0"));
	}

	@Test
	public void testGetRegistrationDoesWithNull() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.getRegeistration(null);
		}).getMessage();
		assertEquals("registrationId is required.", message);
	}

	@Test
	public void testCreateOrGetRegistrationWithNullType() {
		AgentType type = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetRegistration(type, registrationRequest);
		}).getMessage();
		assertEquals("type is required.", message);
	}

	@Test
	public void testCreateOrGetRegistrationWithSupervisorType() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetRegistration(AgentType.SUPERVISOR, registrationRequest);
		}).getMessage();
		assertEquals("Use createOrGetSupervisorRegistration() for a SUPERVISOR registration.", message);
	}

	@Test
	public void testCreateOrGetSupervisorRegistration() {
		SupervisorAgentDefinition definition = createSupervisorDefinition("Portal assistant");

		// call under test
		AgentRegistration resp = agentDao.createOrGetSupervisorRegistration(adminUserId, definition);

		AgentRegistration expected = new AgentRegistration().setAgentRegistrationId(resp.getAgentRegistrationId())
				.setType(AgentType.SUPERVISOR).setRegisteredOn(resp.getRegisteredOn()).setRegisteredBy(adminUserId)
				.setName(definition.getName()).setDescription(definition.getDescription())
				.setInstructions(definition.getInstructions()).setModel(definition.getModel())
				.setDelegatedSpecialists(definition.getDelegatedSpecialists())
				.setKnowledgeBases(definition.getKnowledgeBases())
				.setResponseMetadataSchemaId(definition.getResponseMetadataSchemaId());
		assertNotNull(resp.getAgentRegistrationId());
		assertNotNull(resp.getRegisteredOn());
		assertEquals(expected, resp);
		assertEquals(Optional.of(expected), agentDao.getRegeistration(resp.getAgentRegistrationId()));
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithIdenticalDefinition() {
		AgentRegistration first = agentDao.createOrGetSupervisorRegistration(adminUserId,
				createSupervisorDefinition("Portal assistant"));

		// call under test
		AgentRegistration second = agentDao.createOrGetSupervisorRegistration(adminUserId,
				createSupervisorDefinition("Portal assistant"));

		assertEquals(first, second);
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithIdenticalDefinitionFromAnotherUser() {
		AgentRegistration first = agentDao.createOrGetSupervisorRegistration(adminUserId,
				createSupervisorDefinition("Portal assistant"));
		Long otherUserId = BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();

		// call under test
		AgentRegistration second = agentDao.createOrGetSupervisorRegistration(otherUserId,
				createSupervisorDefinition("Portal assistant"));

		assertEquals(first, second);
		assertEquals(adminUserId, second.getRegisteredBy());
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithDifferentDefinitions() {
		SupervisorAgentDefinition one = createSupervisorDefinition("Portal assistant");
		SupervisorAgentDefinition two = createSupervisorDefinition("Portal assistant");
		two.setInstructions(one.getInstructions() + "!");

		// call under test
		AgentRegistration regOne = agentDao.createOrGetSupervisorRegistration(adminUserId, one);
		AgentRegistration regTwo = agentDao.createOrGetSupervisorRegistration(adminUserId, two);

		assertNotEquals(regOne.getAgentRegistrationId(), regTwo.getAgentRegistrationId());
		assertEquals(one.getInstructions(),
				agentDao.getRegeistration(regOne.getAgentRegistrationId()).get().getInstructions());
		assertEquals(two.getInstructions(),
				agentDao.getRegeistration(regTwo.getAgentRegistrationId()).get().getInstructions());
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithLegacyRegistration() {
		AgentRegistration legacy = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);

		// call under test
		AgentRegistration supervisor = agentDao.createOrGetSupervisorRegistration(adminUserId,
				createSupervisorDefinition("Portal assistant"));

		assertNotEquals(legacy.getAgentRegistrationId(), supervisor.getAgentRegistrationId());
		AgentRegistration legacyAfter = agentDao.getRegeistration(legacy.getAgentRegistrationId()).get();
		assertEquals(legacy, legacyAfter);
		assertNull(legacyAfter.getRegisteredBy());
		assertNull(legacyAfter.getInstructions());
		assertNull(supervisor.getAwsAgentId());
		assertNull(supervisor.getAwsAliasId());
	}

	@Test
	public void testGetDboSupervisorRegistration() {
		SupervisorAgentDefinition definition = createSupervisorDefinition("Portal assistant");
		AgentRegistration resp = agentDao.createOrGetSupervisorRegistration(adminUserId, definition);

		// call under test
		DBOAgentRegistration dbo = basicDao.getObjectByPrimaryKey(DBOAgentRegistration.class,
				new SinglePrimaryKeySqlParameterSource(resp.getAgentRegistrationId())).get();

		assertEquals(AgentType.SUPERVISOR.name(), dbo.getType());
		assertEquals(SupervisorAgentDefinitionHash.compute(definition), dbo.getDefinitionHash());
		assertEquals(adminUserId, dbo.getRegisteredBy());
		assertNotNull(dbo.getDefinition());
		assertNull(dbo.getAwsAgentId());
		assertNull(dbo.getAwsAliasId());
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithNullRegisteredBy() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetSupervisorRegistration(null, createSupervisorDefinition("Portal assistant"));
		}).getMessage();
		assertEquals("registeredBy is required.", message);
	}

	@Test
	public void testCreateOrGetSupervisorRegistrationWithNullDefinition() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetSupervisorRegistration(adminUserId, null);
		}).getMessage();
		assertEquals("definition is required.", message);
	}

	private static SupervisorAgentDefinition createSupervisorDefinition(String name) {
		return new SupervisorAgentDefinition().setName(name).setDescription("Answers questions about the portal.")
				.setInstructions("You help portal users find and understand data. Use the table specialist for counts.")
				.setModel(AgentModel.CLAUDE_HAIKU)
				.setDelegatedSpecialists(List.of(new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY),
						new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA)))
				.setKnowledgeBases(List.of(new KnowledgeBaseReference().setKnowledgeBaseId("ABCDE12345")
						.setName("portal_docs").setDescription("Portal documentation.").setNumberOfResults(7L)))
				.setResponseMetadataSchemaId("myorg.portal-chatResponse-1.0.0");
	}

	@Test
	public void testCreateOrGetRegistrationWithNullRequest() {
		AgentType type = AgentType.BASELINE;
		registrationRequest = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetRegistration(type, registrationRequest);
		}).getMessage();
		assertEquals("request is required.", message);
	}

	@Test
	public void testCreateOrGetRegistrationWithNullRequestAgentId() {
		AgentType type = AgentType.BASELINE;
		registrationRequest.setAwsAgentId(null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetRegistration(type, registrationRequest);
		}).getMessage();
		assertEquals("request.awsAgentId is required.", message);
	}

	@Test
	public void testCreateOrGetRegistrationWithNullRequestAliasId() {
		AgentType type = AgentType.BASELINE;
		registrationRequest.setAwsAliasId(null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.createOrGetRegistration(type, registrationRequest);
		}).getMessage();
		assertEquals("request.awsAliasId is required.", message);
	}

	@Test
	public void testSetAndGetAgentRegistrationActSettings() {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);
		String regId = registration.getAgentRegistrationId();
		AgentRegistrationActSettings settings = new AgentRegistrationActSettings().setAllowAnonymousChatSession(true);

		// call under test
		AgentRegistrationActSettingsBundle bundle = agentDao.setAgentRegistrationActSettings(regId, adminUserId, null,
				settings);

		assertNotNull(bundle);
		assertEquals(regId, bundle.getAgentRegistrationId());
		assertNotNull(bundle.getEtag());
		assertNotNull(bundle.getModifiedOn());
		assertEquals(adminUserId.toString(), bundle.getModifiedBy());
		assertEquals(settings, bundle.getSettings());

		// the get returns the same bundle
		assertEquals(Optional.of(bundle), agentDao.getAgentRegistrationActSettings(regId));
	}

	@Test
	public void testSetAgentRegistrationActSettingsUpdate() throws InterruptedException {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);
		String regId = registration.getAgentRegistrationId();
		AgentRegistrationActSettingsBundle first = agentDao.setAgentRegistrationActSettings(regId, adminUserId, null,
				new AgentRegistrationActSettings().setAllowAnonymousChatSession(true));

		Thread.sleep(10L);
		AgentRegistrationActSettings changed = new AgentRegistrationActSettings().setAllowAnonymousChatSession(false);
		Long otherModifiedBy = 456L;

		// call under test: update using the current etag
		AgentRegistrationActSettingsBundle updated = agentDao.setAgentRegistrationActSettings(regId, otherModifiedBy,
				first.getEtag(), changed);

		assertEquals(regId, updated.getAgentRegistrationId());
		assertNotEquals(first.getEtag(), updated.getEtag());
		assertEquals(otherModifiedBy.toString(), updated.getModifiedBy());
		assertEquals(changed, updated.getSettings());
		assertEquals(Optional.of(updated), agentDao.getAgentRegistrationActSettings(regId));
	}

	@Test
	public void testSetAgentRegistrationActSettingsWithStaleEtag() {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);
		String regId = registration.getAgentRegistrationId();
		agentDao.setAgentRegistrationActSettings(regId, adminUserId, null,
				new AgentRegistrationActSettings().setAllowAnonymousChatSession(true));

		// call under test: a stale etag must be rejected
		assertThrows(ConflictingUpdateException.class, () -> {
			agentDao.setAgentRegistrationActSettings(regId, adminUserId, "stale-etag",
					new AgentRegistrationActSettings().setAllowAnonymousChatSession(false));
		});
	}

	@Test
	public void testGetAgentRegistrationActSettingsWithNotFound() {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);
		// call under test
		assertEquals(Optional.empty(),
				agentDao.getAgentRegistrationActSettings(registration.getAgentRegistrationId()));
	}

	@Test
	public void testTruncateAllClearsActSettings() {
		AgentRegistration registration = agentDao.createOrGetRegistration(AgentType.CUSTOM, registrationRequest);
		String regId = registration.getAgentRegistrationId();
		agentDao.setAgentRegistrationActSettings(regId, adminUserId, null,
				new AgentRegistrationActSettings().setAllowAnonymousChatSession(true));

		// call under test
		agentDao.truncateAll();

		assertEquals(Optional.empty(), agentDao.getAgentRegistrationActSettings(regId));
	}

	@Test
	public void testSetAgentRegistrationActSettingsWithNullRegistrationId() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.setAgentRegistrationActSettings(null, adminUserId, null, new AgentRegistrationActSettings());
		}).getMessage();
		assertEquals("registrationId is required.", message);
	}

	@Test
	public void testSetAgentRegistrationActSettingsWithNullModifiedBy() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.setAgentRegistrationActSettings("123", null, null, new AgentRegistrationActSettings());
		}).getMessage();
		assertEquals("modifiedBy is required.", message);
	}

	@Test
	public void testSetAgentRegistrationActSettingsWithNullSettings() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.setAgentRegistrationActSettings("123", adminUserId, null, null);
		}).getMessage();
		assertEquals("settings is required.", message);
	}

	@Test
	public void testGetAgentRegistrationActSettingsWithNullRegistrationId() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			agentDao.getAgentRegistrationActSettings(null);
		}).getMessage();
		assertEquals("registrationId is required.", message);
	}
}
