package org.sagebionetworks.repo.manager.agent;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.sagebionetworks.repo.manager.agent.specialist.SpecialistCatalog;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.model.agent.AgentModel;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.KnowledgeBaseReference;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Type;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Validates a SUPERVISOR {@link AgentRegistrationRequest} and converts it into the
 * {@link SupervisorAgentDefinition} that is stored and hashed. Every rule violation is reported as an
 * {@link IllegalArgumentException} (HTTP 400).
 */
@Service
public class SupervisorRegistrationValidator {

	public static final int MAX_NAME_LENGTH = 256;
	public static final int MAX_DESCRIPTION_LENGTH = 1_000;
	public static final int MAX_INSTRUCTIONS_LENGTH = 50_000;
	public static final int MAX_KNOWLEDGE_BASES = 5;
	public static final int MAX_KNOWLEDGE_BASE_DESCRIPTION_LENGTH = 1_000;
	public static final long MIN_NUMBER_OF_RESULTS = 1;
	public static final long MAX_NUMBER_OF_RESULTS = 20;
	public static final long DEFAULT_NUMBER_OF_RESULTS = 5;
	public static final AgentModel DEFAULT_MODEL = AgentModel.CLAUDE_SONNET;

	private static final Pattern KNOWLEDGE_BASE_ID_PATTERN = Pattern.compile("^[A-Z0-9]{10}$");
	private static final Pattern KNOWLEDGE_BASE_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{1,40}$");

	private final JsonSchemaManager jsonSchemaManager;
	private final SpecialistCatalog specialistCatalog;

	@Autowired
	public SupervisorRegistrationValidator(JsonSchemaManager jsonSchemaManager, SpecialistCatalog specialistCatalog) {
		this.jsonSchemaManager = jsonSchemaManager;
		this.specialistCatalog = specialistCatalog;
	}

	/**
	 * Validate a SUPERVISOR registration request.
	 *
	 * @param request A request with agentType SUPERVISOR. It is not modified.
	 * @return A new definition built from the request, with all defaults applied (model, and numberOfResults on
	 *         each knowledge base) and delegatedSpecialists and knowledgeBases in canonical order, so that equal
	 *         definitions are stored and hashed identically.
	 * @throws IllegalArgumentException when the request breaks any SUPERVISOR registration rule.
	 */
	public SupervisorAgentDefinition toValidDefinition(AgentRegistrationRequest request) {
		ValidateArgument.required(request, "request");
		ValidateArgument.requirement(request.getAwsAgentId() == null && request.getAwsAliasId() == null,
				"awsAgentId and awsAliasId must be omitted for a SUPERVISOR registration.");
		ValidateArgument.requiredNotBlank(request.getName(), "name");
		validateLength(request.getName(), MAX_NAME_LENGTH, "name");
		if (request.getDescription() != null) {
			validateLength(request.getDescription(), MAX_DESCRIPTION_LENGTH, "description");
		}
		ValidateArgument.requiredNotBlank(request.getInstructions(), "instructions");
		validateLength(request.getInstructions(), MAX_INSTRUCTIONS_LENGTH, "instructions");
		validateDelegatedSpecialists(request.getDelegatedSpecialists());
		List<KnowledgeBaseReference> knowledgeBases = toValidKnowledgeBases(request.getKnowledgeBases());
		if (request.getResponseMetadataSchemaId() != null) {
			validateResponseMetadataSchemaId(request.getResponseMetadataSchemaId());
		}

		return new SupervisorAgentDefinition().setName(request.getName()).setDescription(request.getDescription())
				.setInstructions(request.getInstructions())
				.setModel(request.getModel() == null ? DEFAULT_MODEL : request.getModel())
				.setDelegatedSpecialists(toCanonicalOrder(request.getDelegatedSpecialists()))
				.setKnowledgeBases(knowledgeBases)
				.setResponseMetadataSchemaId(request.getResponseMetadataSchemaId());
	}

	static void validateLength(String value, int maxLength, String fieldName) {
		ValidateArgument.requirement(value.length() <= maxLength,
				fieldName + " must be " + maxLength + " characters or fewer.");
	}

	/**
	 * @return The specialists sorted by the name of their type.
	 */
	static List<DelegatedSpecialist> toCanonicalOrder(List<DelegatedSpecialist> delegatedSpecialists) {
		// Two agents with the same specialists and knowledge bases are the same agent regardless of list order, so
		// both lists are stored sorted: equal agents get the same definition hash and the same prompt. Sorting by
		// name rather than ordinal keeps the order stable when new SpecialistType values are added.
		return delegatedSpecialists.stream()
				.sorted(Comparator.comparing((DelegatedSpecialist s) -> s.getSpecialistType().name())).toList();
	}

	void validateDelegatedSpecialists(List<DelegatedSpecialist> delegatedSpecialists) {
		ValidateArgument.requiredNotEmpty(delegatedSpecialists, "delegatedSpecialists");
		Set<SpecialistType> seen = new HashSet<>();
		for (DelegatedSpecialist specialist : delegatedSpecialists) {
			ValidateArgument.required(specialist, "delegatedSpecialists[]");
			ValidateArgument.required(specialist.getSpecialistType(), "delegatedSpecialists[].specialistType");
			ValidateArgument.requirement(seen.add(specialist.getSpecialistType()),
					"delegatedSpecialists contains a duplicate: " + specialist.getSpecialistType());
			specialistCatalog.validateNotRetired(specialist.getSpecialistType());
		}
	}

	/**
	 * @return New knowledge base references with numberOfResults defaulted, sorted by name (see
	 *         {@link #toCanonicalOrder(List)}), or null when none were provided.
	 */
	static List<KnowledgeBaseReference> toValidKnowledgeBases(List<KnowledgeBaseReference> knowledgeBases) {
		// An empty list is stored as null, so that omitting knowledgeBases and sending [] are the same definition.
		if (knowledgeBases == null || knowledgeBases.isEmpty()) {
			return null;
		}
		ValidateArgument.requirement(knowledgeBases.size() <= MAX_KNOWLEDGE_BASES,
				"knowledgeBases must contain " + MAX_KNOWLEDGE_BASES + " or fewer entries.");
		// Only static checks are made here. The check that Synapse can search each knowledge base comes with
		// knowledge base search (PLFM-10209).
		Set<String> names = new HashSet<>();
		return knowledgeBases.stream().map(kb -> {
			KnowledgeBaseReference valid = toValidKnowledgeBase(kb);
			ValidateArgument.requirement(names.add(valid.getName()),
					"knowledgeBases contains a duplicate name: " + valid.getName());
			return valid;
		}).sorted(Comparator.comparing(KnowledgeBaseReference::getName)).toList();
	}

	static KnowledgeBaseReference toValidKnowledgeBase(KnowledgeBaseReference knowledgeBase) {
		ValidateArgument.required(knowledgeBase, "knowledgeBases[]");
		String id = knowledgeBase.getKnowledgeBaseId();
		ValidateArgument.requiredNotBlank(id, "knowledgeBases[].knowledgeBaseId");
		ValidateArgument.requirement(KNOWLEDGE_BASE_ID_PATTERN.matcher(id).matches(),
				"knowledgeBases[].knowledgeBaseId must be 10 upper-case letters or digits: " + id);
		String name = knowledgeBase.getName();
		ValidateArgument.requiredNotBlank(name, "knowledgeBases[].name");
		ValidateArgument.requirement(KNOWLEDGE_BASE_NAME_PATTERN.matcher(name).matches(),
				"knowledgeBases[].name must be 1-40 letters, digits, or underscores: " + name);
		String description = knowledgeBase.getDescription();
		ValidateArgument.requiredNotBlank(description, "knowledgeBases[].description");
		validateLength(description, MAX_KNOWLEDGE_BASE_DESCRIPTION_LENGTH, "knowledgeBases[].description");
		Long numberOfResults = knowledgeBase.getNumberOfResults() == null ? DEFAULT_NUMBER_OF_RESULTS
				: knowledgeBase.getNumberOfResults();
		ValidateArgument.requirement(numberOfResults >= MIN_NUMBER_OF_RESULTS && numberOfResults <= MAX_NUMBER_OF_RESULTS,
				"knowledgeBases[].numberOfResults must be between " + MIN_NUMBER_OF_RESULTS + " and "
						+ MAX_NUMBER_OF_RESULTS + ".");
		return new KnowledgeBaseReference().setKnowledgeBaseId(id).setName(name).setDescription(description)
				.setNumberOfResults(numberOfResults);
	}

	void validateResponseMetadataSchemaId(String $id) {
		JsonSchema schema;
		try {
			schema = jsonSchemaManager.getSchema($id, false);
		} catch (NotFoundException e) {
			throw new IllegalArgumentException("responseMetadataSchemaId does not name a registered JSON schema: " + $id, e);
		}
		// "type": "object" must be explicit: JSON Schema treats a schema with no type as allowing any value, and the
		// response metadata must always be an object.
		ValidateArgument.requirement(Type.object.equals(schema.getType()),
				"The top level of the responseMetadataSchemaId schema must be \"type\": \"object\": " + $id);
	}
}
