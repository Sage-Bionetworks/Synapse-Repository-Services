package org.sagebionetworks.repo.manager.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.agent.specialist.SpecialistCatalog;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.model.agent.AgentModel;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.KnowledgeBaseReference;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Type;
import org.sagebionetworks.repo.web.NotFoundException;

@ExtendWith(MockitoExtension.class)
public class SupervisorRegistrationValidatorTest {

	@Mock
	private JsonSchemaManager mockJsonSchemaManager;
	@Mock
	private SpecialistCatalog mockSpecialistCatalog;

	@InjectMocks
	private SupervisorRegistrationValidator validator;

	private AgentRegistrationRequest request;
	private String schemaId;

	@BeforeEach
	public void before() {
		schemaId = "myorg.portal-chatResponse-1.0.0";
		request = new AgentRegistrationRequest().setAgentType(AgentType.SUPERVISOR).setName("Portal assistant")
				.setDescription("Answers questions about the portal.")
				.setInstructions("You help portal users find data. Use the table specialist for counts.")
				.setDelegatedSpecialists(List.of(specialist(SpecialistType.TABLE_QUERY),
						specialist(SpecialistType.ENTITY_METADATA)))
				.setKnowledgeBases(List.of(
						knowledgeBase("ABCDE12345", "portal_docs").setNumberOfResults(7L),
						knowledgeBase("FGHIJ67890", "data_dictionary")))
				.setResponseMetadataSchemaId(schemaId);
	}

	@Test
	public void testToValidDefinition() {
		when(mockJsonSchemaManager.getSchema(schemaId, false)).thenReturn(new JsonSchema().setType(Type.object));
		String requestJsonBefore = request.toString();

		// call under test
		SupervisorAgentDefinition definition = validator.toValidDefinition(request);

		SupervisorAgentDefinition expected = new SupervisorAgentDefinition().setName("Portal assistant")
				.setDescription("Answers questions about the portal.")
				.setInstructions("You help portal users find data. Use the table specialist for counts.")
				.setModel(AgentModel.CLAUDE_SONNET)
				.setDelegatedSpecialists(List.of(specialist(SpecialistType.ENTITY_METADATA),
						specialist(SpecialistType.TABLE_QUERY)))
				.setKnowledgeBases(List.of(
						knowledgeBase("FGHIJ67890", "data_dictionary").setNumberOfResults(5L),
						knowledgeBase("ABCDE12345", "portal_docs").setNumberOfResults(7L)))
				.setResponseMetadataSchemaId(schemaId);
		assertEquals(expected, definition);
		assertEquals(requestJsonBefore, request.toString());
		verify(mockSpecialistCatalog).validateNotRetired(SpecialistType.TABLE_QUERY);
		verify(mockSpecialistCatalog).validateNotRetired(SpecialistType.ENTITY_METADATA);
	}

	@Test
	public void testToValidDefinitionWithReorderedLists() {
		request.setResponseMetadataSchemaId(null);
		AgentRegistrationRequest reordered = new AgentRegistrationRequest().setAgentType(AgentType.SUPERVISOR)
				.setName(request.getName()).setDescription(request.getDescription())
				.setInstructions(request.getInstructions())
				.setDelegatedSpecialists(List.of(specialist(SpecialistType.ENTITY_METADATA),
						specialist(SpecialistType.TABLE_QUERY)))
				.setKnowledgeBases(List.of(knowledgeBase("FGHIJ67890", "data_dictionary"),
						knowledgeBase("ABCDE12345", "portal_docs").setNumberOfResults(7L)));

		// call under test
		assertEquals(validator.toValidDefinition(request), validator.toValidDefinition(reordered));
	}

	@Test
	public void testToValidDefinitionWithExplicitModel() {
		request.setModel(AgentModel.CLAUDE_HAIKU).setResponseMetadataSchemaId(null);

		// call under test
		SupervisorAgentDefinition definition = validator.toValidDefinition(request);

		assertEquals(AgentModel.CLAUDE_HAIKU, definition.getModel());
		verifyNoInteractions(mockJsonSchemaManager);
	}

	@Test
	public void testToValidDefinitionWithOptionalFieldsOmitted() {
		request.setDescription(null).setKnowledgeBases(null).setResponseMetadataSchemaId(null);

		// call under test
		SupervisorAgentDefinition definition = validator.toValidDefinition(request);

		assertNull(definition.getDescription());
		assertNull(definition.getKnowledgeBases());
		assertNull(definition.getResponseMetadataSchemaId());
		verifyNoInteractions(mockJsonSchemaManager);
	}

	@Test
	public void testToValidDefinitionWithEmptyKnowledgeBases() {
		request.setKnowledgeBases(List.of()).setResponseMetadataSchemaId(null);

		// call under test
		assertNull(validator.toValidDefinition(request).getKnowledgeBases());
	}

	@Test
	public void testToValidDefinitionWithMaxLengths() {
		request.setName("n".repeat(SupervisorRegistrationValidator.MAX_NAME_LENGTH))
				.setDescription("d".repeat(SupervisorRegistrationValidator.MAX_DESCRIPTION_LENGTH))
				.setInstructions("i".repeat(SupervisorRegistrationValidator.MAX_INSTRUCTIONS_LENGTH))
				.setResponseMetadataSchemaId(null);

		// call under test
		SupervisorAgentDefinition definition = validator.toValidDefinition(request);

		assertEquals(request.getInstructions(), definition.getInstructions());
	}

	@Test
	public void testToValidDefinitionWithNullRequest() {
		assertInvalid(null, "request is required.");
	}

	@Test
	public void testToValidDefinitionWithAwsAgentId() {
		request.setAwsAgentId("ABCDEFGHIJ");
		assertInvalid(request, "awsAgentId and awsAliasId must be omitted for a SUPERVISOR registration.");
	}

	@Test
	public void testToValidDefinitionWithAwsAliasId() {
		request.setAwsAliasId("TSTALIASID");
		assertInvalid(request, "awsAgentId and awsAliasId must be omitted for a SUPERVISOR registration.");
	}

	@Test
	public void testToValidDefinitionWithNullName() {
		request.setName(null);
		assertInvalid(request, "name is required and must not be the empty string.");
	}

	@Test
	public void testToValidDefinitionWithBlankName() {
		request.setName(" \t");
		assertInvalid(request, "name is required and must not be a blank string.");
	}

	@Test
	public void testToValidDefinitionWithNameTooLong() {
		request.setName("n".repeat(SupervisorRegistrationValidator.MAX_NAME_LENGTH + 1));
		assertInvalid(request, "name must be 256 characters or fewer.");
	}

	@Test
	public void testToValidDefinitionWithDescriptionTooLong() {
		request.setDescription("d".repeat(SupervisorRegistrationValidator.MAX_DESCRIPTION_LENGTH + 1));
		assertInvalid(request, "description must be 1000 characters or fewer.");
	}

	@Test
	public void testToValidDefinitionWithNullInstructions() {
		request.setInstructions(null);
		assertInvalid(request, "instructions is required and must not be the empty string.");
	}

	@Test
	public void testToValidDefinitionWithBlankInstructions() {
		request.setInstructions("\n");
		assertInvalid(request, "instructions is required and must not be a blank string.");
	}

	@Test
	public void testToValidDefinitionWithInstructionsTooLong() {
		request.setInstructions("i".repeat(SupervisorRegistrationValidator.MAX_INSTRUCTIONS_LENGTH + 1));
		assertInvalid(request, "instructions must be 50000 characters or fewer.");
	}

	@Test
	public void testToValidDefinitionWithNullSpecialists() {
		request.setDelegatedSpecialists(null);
		assertInvalid(request, "delegatedSpecialists is required and must not be empty.");
	}

	@Test
	public void testToValidDefinitionWithEmptySpecialists() {
		request.setDelegatedSpecialists(List.of());
		assertInvalid(request, "delegatedSpecialists is required and must not be empty.");
	}

	@Test
	public void testToValidDefinitionWithNullSpecialist() {
		List<DelegatedSpecialist> specialists = new ArrayList<>();
		specialists.add(null);
		request.setDelegatedSpecialists(specialists);
		assertInvalid(request, "delegatedSpecialists[] is required.");
	}

	@Test
	public void testToValidDefinitionWithNullSpecialistType() {
		request.setDelegatedSpecialists(List.of(new DelegatedSpecialist()));
		assertInvalid(request, "delegatedSpecialists[].specialistType is required.");
	}

	@Test
	public void testToValidDefinitionWithDuplicateSpecialist() {
		request.setDelegatedSpecialists(List.of(specialist(SpecialistType.TABLE_QUERY),
				specialist(SpecialistType.ENTITY_METADATA), specialist(SpecialistType.TABLE_QUERY)));
		assertInvalid(request, "delegatedSpecialists contains a duplicate: TABLE_QUERY");
	}

	@Test
	public void testToValidDefinitionWithRetiredSpecialist() {
		doThrow(new IllegalArgumentException("The specialist TABLE_QUERY is retired. Use ENTITY_METADATA instead."))
				.when(mockSpecialistCatalog).validateNotRetired(SpecialistType.TABLE_QUERY);
		assertInvalid(request, "The specialist TABLE_QUERY is retired. Use ENTITY_METADATA instead.");
		verify(mockSpecialistCatalog, never()).validateNotRetired(SpecialistType.ENTITY_METADATA);
		verifyNoInteractions(mockJsonSchemaManager);
	}

	@Test
	public void testToValidDefinitionWithTooManyKnowledgeBases() {
		request.setKnowledgeBases(List.of(knowledgeBase("AAAAAAAAA1", "kb1"), knowledgeBase("AAAAAAAAA2", "kb2"),
				knowledgeBase("AAAAAAAAA3", "kb3"), knowledgeBase("AAAAAAAAA4", "kb4"),
				knowledgeBase("AAAAAAAAA5", "kb5"), knowledgeBase("AAAAAAAAA6", "kb6")));
		assertInvalid(request, "knowledgeBases must contain 5 or fewer entries.");
	}

	@Test
	public void testToValidDefinitionWithDuplicateKnowledgeBaseName() {
		request.setKnowledgeBases(List.of(knowledgeBase("AAAAAAAAA1", "docs"), knowledgeBase("AAAAAAAAA2", "docs")));
		assertInvalid(request, "knowledgeBases contains a duplicate name: docs");
	}

	@Test
	public void testToValidDefinitionWithNullKnowledgeBase() {
		List<KnowledgeBaseReference> knowledgeBases = new ArrayList<>();
		knowledgeBases.add(null);
		request.setKnowledgeBases(knowledgeBases);
		assertInvalid(request, "knowledgeBases[] is required.");
	}

	@Test
	public void testToValidDefinitionWithNullKnowledgeBaseId() {
		request.setKnowledgeBases(List.of(knowledgeBase(null, "docs")));
		assertInvalid(request, "knowledgeBases[].knowledgeBaseId is required and must not be the empty string.");
	}

	@Test
	public void testToValidDefinitionWithLowerCaseKnowledgeBaseId() {
		request.setKnowledgeBases(List.of(knowledgeBase("abcde12345", "docs")));
		assertInvalid(request, "knowledgeBases[].knowledgeBaseId must be 10 upper-case letters or digits: abcde12345");
	}

	@Test
	public void testToValidDefinitionWithShortKnowledgeBaseId() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE1234", "docs")));
		assertInvalid(request, "knowledgeBases[].knowledgeBaseId must be 10 upper-case letters or digits: ABCDE1234");
	}

	@Test
	public void testToValidDefinitionWithNullKnowledgeBaseName() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", null)));
		assertInvalid(request, "knowledgeBases[].name is required and must not be the empty string.");
	}

	@Test
	public void testToValidDefinitionWithInvalidKnowledgeBaseName() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "portal-docs")));
		assertInvalid(request, "knowledgeBases[].name must be 1-40 letters, digits, or underscores: portal-docs");
	}

	@Test
	public void testToValidDefinitionWithKnowledgeBaseNameTooLong() {
		String name = "n".repeat(41);
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", name)));
		assertInvalid(request, "knowledgeBases[].name must be 1-40 letters, digits, or underscores: " + name);
	}

	@Test
	public void testToValidDefinitionWithBlankKnowledgeBaseDescription() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "docs").setDescription(" ")));
		assertInvalid(request, "knowledgeBases[].description is required and must not be a blank string.");
	}

	@Test
	public void testToValidDefinitionWithKnowledgeBaseDescriptionTooLong() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "docs").setDescription("d".repeat(1001))));
		assertInvalid(request, "knowledgeBases[].description must be 1000 characters or fewer.");
	}

	@Test
	public void testToValidDefinitionWithNumberOfResultsTooSmall() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "docs").setNumberOfResults(0L)));
		assertInvalid(request, "knowledgeBases[].numberOfResults must be between 1 and 20.");
	}

	@Test
	public void testToValidDefinitionWithNumberOfResultsTooLarge() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "docs").setNumberOfResults(21L)));
		assertInvalid(request, "knowledgeBases[].numberOfResults must be between 1 and 20.");
	}

	@Test
	public void testToValidDefinitionWithNumberOfResultsLimits() {
		request.setKnowledgeBases(List.of(knowledgeBase("ABCDE12345", "low").setNumberOfResults(1L),
				knowledgeBase("FGHIJ67890", "high").setNumberOfResults(20L))).setResponseMetadataSchemaId(null);

		// call under test
		List<KnowledgeBaseReference> knowledgeBases = validator.toValidDefinition(request).getKnowledgeBases();

		assertEquals(20L, knowledgeBases.get(0).getNumberOfResults());
		assertEquals(1L, knowledgeBases.get(1).getNumberOfResults());
	}

	@Test
	public void testToValidDefinitionWithUnversionedSchemaId() {
		request.setResponseMetadataSchemaId("myorg.portal-chatResponse");
		when(mockJsonSchemaManager.getSchema("myorg.portal-chatResponse", false))
				.thenReturn(new JsonSchema().setType(Type.object));

		// call under test
		SupervisorAgentDefinition definition = validator.toValidDefinition(request);

		assertEquals("myorg.portal-chatResponse", definition.getResponseMetadataSchemaId());
		verify(mockJsonSchemaManager).getSchema("myorg.portal-chatResponse", false);
	}

	@Test
	public void testToValidDefinitionWithUnregisteredSchemaId() {
		when(mockJsonSchemaManager.getSchema(schemaId, false)).thenThrow(new NotFoundException("not found"));
		assertInvalid(request, "responseMetadataSchemaId does not name a registered JSON schema: " + schemaId);
	}

	@Test
	public void testToValidDefinitionWithMalformedSchemaId() {
		request.setResponseMetadataSchemaId("not a schema id");
		when(mockJsonSchemaManager.getSchema("not a schema id", false))
				.thenThrow(new IllegalArgumentException("Invalid $id"));
		assertInvalid(request, "Invalid $id");
	}

	@Test
	public void testToValidDefinitionWithNonObjectSchema() {
		when(mockJsonSchemaManager.getSchema(schemaId, false)).thenReturn(new JsonSchema().setType(Type.array));
		assertInvalid(request,
				"The top level of the responseMetadataSchemaId schema must be \"type\": \"object\": " + schemaId);
	}

	@Test
	public void testToValidDefinitionWithSchemaWithoutType() {
		when(mockJsonSchemaManager.getSchema(schemaId, false)).thenReturn(new JsonSchema());
		assertInvalid(request,
				"The top level of the responseMetadataSchemaId schema must be \"type\": \"object\": " + schemaId);
	}

	private void assertInvalid(AgentRegistrationRequest invalidRequest, String expectedMessage) {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			validator.toValidDefinition(invalidRequest);
		}).getMessage();
		assertEquals(expectedMessage, message);
	}

	private static DelegatedSpecialist specialist(SpecialistType type) {
		return new DelegatedSpecialist().setSpecialistType(type);
	}

	private static KnowledgeBaseReference knowledgeBase(String id, String name) {
		return new KnowledgeBaseReference().setKnowledgeBaseId(id).setName(name)
				.setDescription("Documentation for " + name + ".");
	}
}
