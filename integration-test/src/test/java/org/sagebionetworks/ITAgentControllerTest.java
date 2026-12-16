package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.client.AsynchJobType;
import org.sagebionetworks.client.SynapseAdminClient;
import org.sagebionetworks.client.SynapseClient;
import org.sagebionetworks.client.SynapseClientImpl;
import org.sagebionetworks.client.exceptions.SynapseBadRequestException;
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseForbiddenException;
import org.sagebionetworks.client.exceptions.SynapseNotFoundException;
import org.sagebionetworks.repo.model.agent.AgentAccessLevel;
import org.sagebionetworks.repo.model.agent.AgentChatRequest;
import org.sagebionetworks.repo.model.agent.AgentChatResponse;
import org.sagebionetworks.repo.model.agent.AgentModel;
import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettings;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsRequest;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.CreateAgentSessionRequest;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.KnowledgeBaseReference;
import org.sagebionetworks.repo.model.agent.ListSpecialistsResponse;
import org.sagebionetworks.repo.model.agent.SpecialistCard;
import org.sagebionetworks.repo.model.agent.SpecialistLifecycleState;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.repo.model.agent.TraceEventsRequest;
import org.sagebionetworks.repo.model.agent.TraceEventsResponse;
import org.sagebionetworks.repo.model.agent.UpdateAgentSessionRequest;
import org.sagebionetworks.repo.model.schema.CreateOrganizationRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaResponse;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Type;

@ExtendWith(ITTestExtension.class)
public class ITAgentControllerTest {

	private static final long MAX_WAIT_MS = 30_000;
	private static final int MAX_RETIES = 3;

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient synapse;
	private final StackConfiguration config;

	public ITAgentControllerTest(SynapseAdminClient adminSynapse, SynapseClient synapse, StackConfiguration config) {
		this.adminSynapse = adminSynapse;
		this.synapse = synapse;
		this.config = config;
	}

	@Test
	public void testChat() throws SynapseException {

		AgentSession session = synapse.createAgentSession(
				new CreateAgentSessionRequest().setAgentAccessLevel(AgentAccessLevel.PUBLICLY_ACCESSIBLE));
		assertNotNull(session);
		assertEquals(AgentAccessLevel.PUBLICLY_ACCESSIBLE, session.getAgentAccessLevel());

		AgentSession fromGet = synapse.getAgentSession(session.getSessionId());
		assertEquals(session, fromGet);

		AgentSession updated = synapse.updateAgentSession(new UpdateAgentSessionRequest()
				.setSessionId(session.getSessionId()).setAgentAccessLevel(AgentAccessLevel.READ_YOUR_PRIVATE_DATA));
		assertNotNull(updated);
		assertEquals(session.getSessionId(), updated.getSessionId());
		assertEquals(AgentAccessLevel.READ_YOUR_PRIVATE_DATA, updated.getAgentAccessLevel());

		// call under test, empty input should result in empty response.
		var jobResult = AsyncJobHelper.assertAysncJobResult(synapse, AsynchJobType.AgentChat,
				new AgentChatRequest().setEnableTrace(true).setChatText("hello").setSessionId(session.getSessionId()),
				body -> {
					assertTrue(body instanceof AgentChatResponse);
					AgentChatResponse r = (AgentChatResponse) body;
					assertEquals(session.getSessionId(), r.getSessionId());
					assertNotNull(r.getResponseText());
				}, MAX_WAIT_MS, MAX_RETIES);

		// call under test
		TraceEventsResponse trace = synapse.getAgentTrace(new TraceEventsRequest().setJobId(jobResult.getJobToken()));
		assertNotNull(trace);
		assertEquals(jobResult.getJobToken(), trace.getJobId());
	}

	@Test
	public void testAgentRegistrationActSettingsAndAnonymousSession() throws SynapseException {
		// Register a custom agent (registration is just metadata; no model invocation needed here).
		AgentRegistration reg = adminSynapse.createOrGetAgentRegistration(
				new AgentRegistrationRequest().setAwsAgentId(config.getCustomHelloWorldBedrockAgentId()));
		assertNotNull(reg.getAgentRegistrationId());

		// An admin is a member of the ACT, so they may set the ACT-managed settings. First write has no etag.
		AgentRegistrationActSettingsBundle bundle = adminSynapse
				.updateAgentRegistrationActSettings(new AgentRegistrationActSettingsRequest()
						.setAgentRegistrationId(reg.getAgentRegistrationId())
						.setSettings(new AgentRegistrationActSettings().setAllowAnonymousChatSession(true)));
		assertEquals(reg.getAgentRegistrationId(), bundle.getAgentRegistrationId());
		assertNotNull(bundle.getEtag());
		assertNotNull(bundle.getModifiedOn());
		assertNotNull(bundle.getModifiedBy());
		assertEquals(Boolean.TRUE, bundle.getSettings().getAllowAnonymousChatSession());

		// The GET returns the stored settings.
		AgentRegistrationActSettingsBundle fromGet = adminSynapse
				.getAgentRegistrationActSettings(reg.getAgentRegistrationId());
		assertEquals(bundle, fromGet);

		// A non-ACT user may neither read nor write the settings.
		assertThrows(SynapseForbiddenException.class, () -> synapse
				.getAgentRegistrationActSettings(reg.getAgentRegistrationId()));
		assertThrows(SynapseForbiddenException.class,
				() -> synapse.updateAgentRegistrationActSettings(new AgentRegistrationActSettingsRequest()
						.setAgentRegistrationId(reg.getAgentRegistrationId())
						.setSettings(new AgentRegistrationActSettings().setAllowAnonymousChatSession(false))));

		// An anonymous client may now start a session against this registration; the session is forced to public.
		SynapseClient anonymousSynapse = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(anonymousSynapse);
		AgentSession anonymousSession = anonymousSynapse
				.createAgentSession(new CreateAgentSessionRequest().setAgentRegistrationId(reg.getAgentRegistrationId())
						.setAgentAccessLevel(AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA));
		assertNotNull(anonymousSession.getSessionId());
		assertEquals(AgentAccessLevel.PUBLICLY_ACCESSIBLE, anonymousSession.getAgentAccessLevel());
	}

	@Test
	public void testCRUDWithSupervisorRegistration() throws Exception {
		String organizationName = "test.integration.agent";
		String schemaName = "supervisor.ChatResponse";
		String schemaId = organizationName + "-" + schemaName + "-1.0.0";
		deleteSchemaAndOrganization(organizationName, schemaName);
		adminSynapse.createOrganization(new CreateOrganizationRequest().setOrganizationName(organizationName));
		try {
			AsyncJobHelper.assertAysncJobResult(adminSynapse, AsynchJobType.CreateJsonSchema,
					new CreateSchemaRequest().setSchema(new JsonSchema().set$id(schemaId).setType(Type.object)
							.setDescription("Links an agent may attach to a chat response.")),
					(CreateSchemaResponse response) -> assertNotNull(response.getNewVersionInfo()), MAX_WAIT_MS);

			AgentRegistrationRequest request = new AgentRegistrationRequest().setAgentType(AgentType.SUPERVISOR)
					.setName("Integration test portal assistant").setDescription("Answers portal questions.")
					.setInstructions("You help portal users find data. Use the table specialist for counts.")
					.setModel(AgentModel.CLAUDE_HAIKU)
					.setDelegatedSpecialists(List.of(
							new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY),
							new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA)))
					.setKnowledgeBases(List.of(new KnowledgeBaseReference().setKnowledgeBaseId("ABCDE12345")
							.setName("portal_docs").setDescription("Portal documentation.")))
					.setResponseMetadataSchemaId(schemaId);

			// call under test
			AgentRegistration reg = adminSynapse.createOrGetAgentRegistration(request);

			AgentRegistration expected = new AgentRegistration().setAgentRegistrationId(reg.getAgentRegistrationId())
					.setType(AgentType.SUPERVISOR).setRegisteredOn(reg.getRegisteredOn())
					.setRegisteredBy(Long.parseLong(adminSynapse.getMyProfile().getOwnerId()))
					.setName(request.getName()).setDescription(request.getDescription())
					.setInstructions(request.getInstructions()).setModel(AgentModel.CLAUDE_HAIKU)
					.setDelegatedSpecialists(List.of(
							new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA),
							new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY)))
					.setKnowledgeBases(List.of(new KnowledgeBaseReference().setKnowledgeBaseId("ABCDE12345")
							.setName("portal_docs").setDescription("Portal documentation.").setNumberOfResults(5L)))
					.setResponseMetadataSchemaId(schemaId);
			assertNotNull(reg.getAgentRegistrationId());
			assertNotNull(reg.getRegisteredOn());
			assertEquals(expected, reg);

			// call under test: registering the identical definition again returns the same registration.
			assertEquals(reg, adminSynapse.createOrGetAgentRegistration(request));

			// call under test: the same specialists in a different order are the same agent.
			assertEquals(reg, adminSynapse.createOrGetAgentRegistration(new AgentRegistrationRequest()
					.setAgentType(AgentType.SUPERVISOR).setName(request.getName())
					.setDescription(request.getDescription()).setInstructions(request.getInstructions())
					.setModel(request.getModel())
					.setDelegatedSpecialists(List.of(
							new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA),
							new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY)))
					.setKnowledgeBases(request.getKnowledgeBases())
					.setResponseMetadataSchemaId(request.getResponseMetadataSchemaId())));

			// call under test
			assertEquals(reg, synapse.getAgentRegistration(reg.getAgentRegistrationId()));

			// call under test: sessions cannot be started for a SUPERVISOR yet.
			assertThrows(SynapseBadRequestException.class,
					() -> synapse.createAgentSession(new CreateAgentSessionRequest()
							.setAgentAccessLevel(AgentAccessLevel.PUBLICLY_ACCESSIBLE)
							.setAgentRegistrationId(reg.getAgentRegistrationId())));

			// call under test: a SUPERVISOR must not name an AWS agent.
			assertThrows(SynapseBadRequestException.class,
					() -> adminSynapse.createOrGetAgentRegistration(request.setAwsAgentId("ABCDEFGHIJ")));
		} finally {
			deleteSchemaAndOrganization(organizationName, schemaName);
		}
	}

	@Test
	public void testListSpecialists() throws SynapseException {
		SynapseClient anonymousSynapse = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(anonymousSynapse);

		// call under test: no authentication is required.
		ListSpecialistsResponse response = anonymousSynapse.listSpecialists(null);

		assertNull(response.getNextPageToken());
		List<SpecialistType> expectedTypes = Arrays.stream(SpecialistType.values())
				.sorted(Comparator.comparing(SpecialistType::name)).toList();
		assertEquals(expectedTypes, response.getPage().stream().map(SpecialistCard::getSpecialistType).toList());
		SpecialistCard tableQuery = response.getPage().stream()
				.filter(c -> SpecialistType.TABLE_QUERY.equals(c.getSpecialistType())).findFirst().orElseThrow();
		assertEquals("Synapse Table Query Specialist", tableQuery.getDisplayName());
		assertEquals(SpecialistLifecycleState.ACTIVE, tableQuery.getLifecycleState());
		assertEquals(AgentAccessLevel.PUBLICLY_ACCESSIBLE, tableQuery.getRequiredAccessLevel());
		assertFalse(tableQuery.getExampleInvocations().isEmpty());

		// call under test: an authenticated user gets the same cards.
		assertEquals(response, synapse.listSpecialists(null));

		// call under test: one card per page.
		List<SpecialistCard> paged = new ArrayList<>();
		// A token for pages of one card, starting with the first.
		String nextPageToken = "1a0";
		do {
			ListSpecialistsResponse page = synapse.listSpecialists(nextPageToken);
			assertEquals(1, page.getPage().size());
			paged.addAll(page.getPage());
			nextPageToken = page.getNextPageToken();
		} while (nextPageToken != null);
		assertEquals(response.getPage(), paged);
	}

	private void deleteSchemaAndOrganization(String organizationName, String schemaName) throws SynapseException {
		try {
			adminSynapse.deleteSchema(organizationName, schemaName);
		} catch (SynapseNotFoundException e) {
			// does not exist
		}
		try {
			adminSynapse.deleteOrganization(adminSynapse.getOrganizationByName(organizationName).getId());
		} catch (SynapseNotFoundException e) {
			// does not exist
		}
	}

	@Disabled // We disabled this test as the custom agent (id= 0O3IDUIR36 ) uses a model that has "reached the end of its life".
	@Test
	public void testChatCustomAgent() throws SynapseException {

		// call under test
		AgentRegistration reg = adminSynapse.createOrGetAgentRegistration(
				new AgentRegistrationRequest().setAwsAgentId(config.getCustomHelloWorldBedrockAgentId()));
		assertNotNull(reg);
		assertNotNull(reg.getAgentRegistrationId());
		assertNotNull(reg.getAwsAliasId());
		assertEquals(config.getCustomHelloWorldBedrockAgentId(), reg.getAwsAgentId());
		// call under test
		AgentRegistration reg2 = synapse.getAgentRegistration(reg.getAgentRegistrationId());
		assertNotNull(reg2);
		assertEquals(reg, reg2);

		AgentSession session = synapse.createAgentSession(
				new CreateAgentSessionRequest().setAgentAccessLevel(AgentAccessLevel.PUBLICLY_ACCESSIBLE)
						.setAgentRegistrationId(reg.getAgentRegistrationId()));
		assertNotNull(session);

		// call under test, empty input should result in empty response.
		var jobResult = AsyncJobHelper.assertAysncJobResult(synapse, AsynchJobType.AgentChat,
				new AgentChatRequest().setEnableTrace(true).setChatText("hello").setSessionId(session.getSessionId()),
				body -> {
					assertTrue(body instanceof AgentChatResponse);
					AgentChatResponse r = (AgentChatResponse) body;
					assertEquals(session.getSessionId(), r.getSessionId());
					assertTrue(r.getResponseText().toLowerCase().contains("world"));
					assertNotNull(r.getResponseText());
				}, MAX_WAIT_MS, MAX_RETIES);

	}

}
