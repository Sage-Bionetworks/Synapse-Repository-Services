package org.sagebionetworks.repo.manager.schema;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.json.JSONObject;
import org.sagebionetworks.repo.model.annotation.v2.Annotations;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.ValidationResults;

public interface JsonSchemaValidationManager {

	/**
	 * Validate the given subject against the given schema.
	 * 
	 * @param schema
	 * @param subject
	 * @return
	 */
	ValidationResults validate(JsonSchema schema, JsonSubject subject);

	/**
	 * Validates the given batch of subjects against the given schema.
	 * 
	 * @param schema
	 * @param subjects
	 * @return
	 */
	List<ValidationResults> validateBatch(JsonSchema schema, List<JsonSubject> subjects);

	/**
	 * Builds the given schema's validator once, for validating many batches of subjects against it.
	 * 
	 * @param schema
	 * @return a function that validates a batch of subjects against the schema, as
	 *         {@link #validateBatch(JsonSchema, List)} does
	 */
	Function<List<JsonSubject>, List<ValidationResults>> getBatchValidator(JsonSchema schema);
	
	/**
	 * Derived annotation are value-key-pairs that are derived from a combination of
	 * existing annotations combined with a {@link JsonSchema} that defines one or
	 * more 'default' or 'const' properties. 
	 * 
	 * @param schema
	 * @param subject
	 * @return
	 */
	Optional<Annotations> calculateDerivedAnnotations(JsonSchema schema, JSONObject subject);

}
