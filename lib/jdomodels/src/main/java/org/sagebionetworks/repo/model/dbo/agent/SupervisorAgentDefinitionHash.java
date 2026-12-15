package org.sagebionetworks.repo.model.dbo.agent;

import org.apache.commons.codec.digest.DigestUtils;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.util.ValidateArgument;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Computes the value of the AGENT_REGISTRATION.DEFINITION_HASH column: the SHA-256 (hex) of a
 * {@link SupervisorAgentDefinition} in canonical JSON form. Two definitions with equal content always produce
 * the same hash.
 */
public final class SupervisorAgentDefinitionHash {

	private static final ObjectMapper MAPPER = new ObjectMapper()
			.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

	private SupervisorAgentDefinitionHash() {
	}

	/**
	 * @param definition The definition to hash. The caller is expected to have applied all defaults and put its
	 *                   lists in canonical order already, so that equal definitions produce the same hash. List
	 *                   order is part of the hash.
	 * @return The 64-character lower-case hex SHA-256 of the canonical JSON of the definition.
	 */
	public static String compute(SupervisorAgentDefinition definition) {
		ValidateArgument.required(definition, "definition");
		return DigestUtils.sha256Hex(toCanonicalJson(definition));
	}

	static String toCanonicalJson(SupervisorAgentDefinition definition) {
		// Keys are sorted so the hash does not depend on the key order of the schema-to-pojo serializer.
		String json = JDOSecondaryPropertyUtils.createJSONFromObject(definition);
		try {
			return MAPPER.writeValueAsString(MAPPER.readValue(json, Object.class));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}
}
