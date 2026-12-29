package org.sagebionetworks.repo.model.dbo.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.agent.AgentModel;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.KnowledgeBaseReference;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;

public class SupervisorAgentDefinitionHashTest {

	@Test
	public void testComputeWithEqualDefinitions() {
		// call under test
		String one = SupervisorAgentDefinitionHash.compute(createDefinition());
		String two = SupervisorAgentDefinitionHash.compute(createDefinition());

		assertEquals(one, two);
		assertEquals(64, one.length());
	}

	@Test
	public void testComputeWithDifferentInstructions() {
		SupervisorAgentDefinition changed = createDefinition();
		changed.setInstructions(changed.getInstructions() + "!");

		// call under test
		assertNotEquals(SupervisorAgentDefinitionHash.compute(createDefinition()),
				SupervisorAgentDefinitionHash.compute(changed));
	}

	@Test
	public void testComputeWithReorderedSpecialists() {
		SupervisorAgentDefinition reordered = createDefinition()
				.setDelegatedSpecialists(List.of(new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA),
						new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY)));

		// call under test
		assertNotEquals(SupervisorAgentDefinitionHash.compute(createDefinition()),
				SupervisorAgentDefinitionHash.compute(reordered));
	}

	@Test
	public void testToCanonicalJsonWithSortedKeys() {
		SupervisorAgentDefinition definition = new SupervisorAgentDefinition().setName("n").setInstructions("i")
				.setModel(AgentModel.CLAUDE_SONNET).setKnowledgeBases(List.of(new KnowledgeBaseReference()
						.setName("kb").setKnowledgeBaseId("ABCDE12345").setDescription("d").setNumberOfResults(5L)));

		// call under test
		String json = SupervisorAgentDefinitionHash.toCanonicalJson(definition);

		assertEquals("{\"instructions\":\"i\",\"knowledgeBases\":[{\"description\":\"d\",\"knowledgeBaseId\":\"ABCDE12345\","
				+ "\"name\":\"kb\",\"numberOfResults\":5}],\"model\":\"CLAUDE_SONNET\",\"name\":\"n\"}", json);
	}

	@Test
	public void testComputeWithNullDefinition() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			SupervisorAgentDefinitionHash.compute(null);
		}).getMessage();
		assertEquals("definition is required.", message);
	}

	private static SupervisorAgentDefinition createDefinition() {
		return new SupervisorAgentDefinition().setName("Portal assistant").setDescription("Answers portal questions.")
				.setInstructions("You help portal users find data.").setModel(AgentModel.CLAUDE_SONNET)
				.setDelegatedSpecialists(List.of(new DelegatedSpecialist().setSpecialistType(SpecialistType.TABLE_QUERY),
						new DelegatedSpecialist().setSpecialistType(SpecialistType.ENTITY_METADATA)))
				.setKnowledgeBases(List.of(new KnowledgeBaseReference().setKnowledgeBaseId("ABCDE12345")
						.setName("portal_docs").setDescription("Portal documentation.").setNumberOfResults(5L)))
				.setResponseMetadataSchemaId("myorg.portal-chatResponse");
	}
}
