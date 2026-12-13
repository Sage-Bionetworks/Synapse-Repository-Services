package org.sagebionetworks.repo.manager.curation;

import static java.util.stream.Collectors.joining;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipException;

import org.apache.commons.io.input.BoundedInputStream;
import org.apache.commons.io.output.ThresholdingOutputStream;
import org.json.JSONObject;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.JsonObjectSubject;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManager;
import org.sagebionetworks.repo.manager.schema.JsonSubject;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.JsonSchemaProperties;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;

/**
 * Validates a submission's sidecar against its task's sidecar schema in one pass over the decoded sidecar, holding at
 * most a few MiB of it at once. The decoded sidecar may be at most 1 GiB, and at most 100 times its recorded size. A
 * top-level array is streamed when the schema's properties declare it with items and with no keyword that sees the
 * array as a whole (minItems, maxItems, uniqueItems, contains, a combination, enum or const), and nothing else in the
 * schema names it: each of its entries is validated against items on its own. The rest of the sidecar is validated
 * against the whole schema, with each streamed array empty.
 */
@Service
public class SidecarValidator {

	static final long MAX_SIDECAR_BYTES = 1L << 30;
	// A small compressed upload must not hold a submission slot for minutes
	static final long MAX_DECODED_RATIO = 100;
	// The most of the sidecar held at once: what is outside its streamed arrays, one entry, or one batch of entries
	static final int MAX_BUFFERED_BYTES = 1 << 20;
	static final int BATCH_SIZE = 1_000;
	// RDDC's batchId
	static final String BATCH_ID_PATTERN = "^[A-Za-z0-9._:-]+$";

	private static final Pattern BATCH_ID = Pattern.compile(BATCH_ID_PATTERN);
	private static final String BATCH_ID_KEY = "batchId";
	// An entry is validated as this property of an object, so that an entry of any type is a subject
	private static final String ENTRY = "v";
	private static final String ENTRY_POINTER = "#/" + ENTRY;

	private final FileHandleManager fileHandleManager;
	private final JsonSchemaManager jsonSchemaManager;
	private final JsonSchemaValidationManager jsonSchemaValidationManager;
	private final long maxSidecarBytes;
	private final int maxBufferedBytes;
	private final JsonFactory json;

	@Autowired
	public SidecarValidator(FileHandleManager fileHandleManager, JsonSchemaManager jsonSchemaManager,
			JsonSchemaValidationManager jsonSchemaValidationManager) {
		this(fileHandleManager, jsonSchemaManager, jsonSchemaValidationManager, MAX_SIDECAR_BYTES, MAX_BUFFERED_BYTES);
	}

	SidecarValidator(FileHandleManager fileHandleManager, JsonSchemaManager jsonSchemaManager,
			JsonSchemaValidationManager jsonSchemaValidationManager, long maxSidecarBytes, int maxBufferedBytes) {
		this.fileHandleManager = fileHandleManager;
		this.jsonSchemaManager = jsonSchemaManager;
		this.jsonSchemaValidationManager = jsonSchemaValidationManager;
		this.maxSidecarBytes = maxSidecarBytes;
		this.maxBufferedBytes = maxBufferedBytes;
		// The parser holds a whole string before any buffer sees it, so no string may be longer than a buffer
		this.json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
				.streamReadConstraints(StreamReadConstraints.builder().maxStringLength(maxBufferedBytes).build()).build();
	}

	/**
	 * @param sidecarSchemaId the $id of the task's sidecar schema
	 * @param fileHandleId    the sidecar's S3 file handle, decoded by its Content-Encoding
	 * @param recordedBytes   the size the sidecar's file handle records
	 * @return the sidecar's batchId
	 * @throws IllegalArgumentException if the decoded sidecar is over 1 GiB, or over 100 times recordedBytes; is not
	 *                                  valid gzip although its Content-Encoding is gzip; is not a single JSON object;
	 *                                  has a string, or an entry of a streamed array, over 1 MiB, or is over 1 MiB
	 *                                  outside its streamed arrays; does not match the schema, where the message names
	 *                                  the first invalid entry by its JSON pointer; or has no batchId that matches
	 *                                  ^[A-Za-z0-9._:-]+$
	 */
	public String validate(String sidecarSchemaId, String fileHandleId, long recordedBytes) {
		JsonSchema schema = jsonSchemaManager.getValidationSchema(sidecarSchemaId);
		Map<String, JsonSchema> entrySchemas = getEntrySchemas(schema);
		JSONObject skeleton;
		try (InputStream decoded = fileHandleManager.openDecoded(fileHandleId);
				JsonParser parser = json.createParser(capped(decoded, recordedBytes))) {
			skeleton = readSkeleton(parser, entrySchemas, sidecarSchemaId);
		} catch (JsonProcessingException e) {
			throw new IllegalArgumentException("The sidecar is not valid JSON: " + e.getOriginalMessage());
		} catch (ZipException | EOFException e) {
			throw new IllegalArgumentException("The sidecar is not valid gzip.");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		ValidationResults results = jsonSchemaValidationManager.validate(schema, new JsonObjectSubject(skeleton));
		if (!Boolean.TRUE.equals(results.getIsValid())) {
			throw new IllegalArgumentException("The sidecar does not match " + sidecarSchemaId + ": " + results.getValidationErrorMessage());
		}
		if (!(skeleton.opt(BATCH_ID_KEY) instanceof String batchId) || !BATCH_ID.matcher(batchId).matches()) {
			throw new IllegalArgumentException("The sidecar must have a batchId that matches " + BATCH_ID_PATTERN + ".");
		}
		return batchId;
	}

	/**
	 * The schema each entry is validated against, by the top-level array it belongs to, for each array the sidecar
	 * streams. In place of an array, the root sees an empty one, which must meet the root exactly as the whole array
	 * would but for its entries.
	 */
	private static Map<String, JsonSchema> getEntrySchemas(JsonSchema root) {
		if (root.get$ref() != null || root.get_enum() != null || root.get_const() != null) {
			return Map.of();
		}
		List<JsonSchema> branches = new ArrayList<>();
		Stream.of(root.getAllOf(), root.getAnyOf(), root.getOneOf()).filter(Objects::nonNull).forEach(branches::addAll);
		Stream.of(root.getNot(), root.get_if(), root.getThen(), root.get_else()).filter(Objects::nonNull).forEach(branches::add);
		Set<String> namedByBranches = JsonSchemaProperties
				.collectTopLevelProperties(new JsonSchema().setAllOf(branches).setDefinitions(root.getDefinitions())).keySet();
		Map<String, JsonSchema> entrySchemas = new HashMap<>();
		JsonSchemaProperties.collectTopLevelProperties(new JsonSchema().setProperties(root.getProperties()).setDefinitions(root.getDefinitions()))
				.forEach((name, array) -> {
					if (array != null && isStreamable(array) && !namedByBranches.contains(name)) {
						entrySchemas.put(name, new JsonSchema().set$schema(root.get$schema()).setProperties(Map.of(ENTRY, array.getItems()))
								.setRequired(List.of(ENTRY)).setDefinitions(root.getDefinitions()));
					}
				});
		return entrySchemas;
	}

	private static boolean isStreamable(JsonSchema array) {
		return array.getItems() != null && Stream.of(array.get$ref(), array.getMinItems(), array.getMaxItems(), array.getUniqueItems(),
				array.getContains(), array.getAllOf(), array.getAnyOf(), array.getOneOf(), array.getNot(), array.get_if(), array.getThen(),
				array.get_else(), array.get_enum(), array.get_const()).allMatch(Objects::isNull);
	}

	/**
	 * The decoded sidecar, which refuses a read past the smaller of maxSidecarBytes and MAX_DECODED_RATIO times the
	 * recorded size.
	 */
	private InputStream capped(InputStream decoded, long recordedBytes) throws IOException {
		long maxDecodedBytes = Math.max(recordedBytes, 1) * MAX_DECODED_RATIO;
		long cap = Math.min(maxSidecarBytes, maxDecodedBytes);
		String tooLarge = cap == maxSidecarBytes ? "The sidecar is larger than " + maxSidecarBytes + " bytes."
				: "The sidecar decodes to more than " + MAX_DECODED_RATIO + " times its recorded size of " + recordedBytes + " bytes.";
		// A read after cap + 1 bytes fails, so that a sidecar of exactly cap bytes can reach its end
		return BoundedInputStream.builder().setInputStream(decoded).setMaxCount(cap + 1).setOnMaxCount((max, count) -> {
			throw new IllegalArgumentException(tooLarge);
		}).get();
	}

	/**
	 * A buffer for the generator that writes into it, which refuses to hold more than maxBufferedBytes.
	 */
	private OutputStream limited(ByteArrayOutputStream buffer, String tooLarge) {
		return new ThresholdingOutputStream(maxBufferedBytes, stream -> {
			throw new IllegalArgumentException(tooLarge);
		}, stream -> buffer);
	}

	/**
	 * Reads the sidecar, validating each entry of each streamed array, and returns the rest of it.
	 */
	private JSONObject readSkeleton(JsonParser parser, Map<String, JsonSchema> entrySchemas, String sidecarSchemaId) throws IOException {
		if (parser.nextToken() != JsonToken.START_OBJECT) {
			throw new IllegalArgumentException("The sidecar must be a JSON object.");
		}
		ByteArrayOutputStream buffer = new ByteArrayOutputStream();
		try (JsonGenerator skeleton = json.createGenerator(limited(buffer, "The sidecar is larger than " + maxBufferedBytes
				+ " bytes outside its streamed arrays. The sidecar schema streams a top-level array that its properties declare with"
				+ " items, and that no other keyword constrains as a whole."))) {
			skeleton.writeStartObject();
			while (parser.nextToken() == JsonToken.FIELD_NAME) {
				String name = parser.currentName();
				skeleton.writeFieldName(name);
				JsonSchema entrySchema = entrySchemas.get(name);
				if (parser.nextToken() == JsonToken.START_ARRAY && entrySchema != null) {
					skeleton.writeStartArray();
					skeleton.writeEndArray();
					validateEntries(parser, name, entrySchema, sidecarSchemaId);
				} else {
					skeleton.copyCurrentStructureExact(parser);
				}
			}
			skeleton.writeEndObject();
		}
		if (parser.nextToken() != null) {
			throw new IllegalArgumentException("The sidecar must be a JSON object.");
		}
		return new JSONObject(buffer.toString(StandardCharsets.UTF_8));
	}

	/**
	 * Validates the entries of the array at the parser, in batches that share one validator of the entry schema.
	 */
	private void validateEntries(JsonParser parser, String property, JsonSchema entrySchema, String sidecarSchemaId) throws IOException {
		String arrayPointer = "#" + JsonPointer.empty().appendProperty(property) + "/";
		Function<List<JsonSubject>, List<ValidationResults>> batchValidator = jsonSchemaValidationManager.getBatchValidator(entrySchema);
		List<JsonSubject> batch = new ArrayList<>(BATCH_SIZE);
		long batchBytes = 0;
		long index = 0;
		while (parser.nextToken() != JsonToken.END_ARRAY) {
			ByteArrayOutputStream entry = new ByteArrayOutputStream();
			try (JsonGenerator generator = json.createGenerator(limited(entry,
					"The sidecar's entry " + arrayPointer + index + " is larger than " + maxBufferedBytes + " bytes."))) {
				generator.writeStartObject();
				generator.writeFieldName(ENTRY);
				generator.copyCurrentStructureExact(parser);
				generator.writeEndObject();
			}
			batch.add(new JsonObjectSubject(new JSONObject(entry.toString(StandardCharsets.UTF_8))));
			batchBytes += entry.size();
			index++;
			if (batch.size() == BATCH_SIZE || batchBytes >= maxBufferedBytes) {
				validateBatch(batchValidator, batch, arrayPointer, index - batch.size(), sidecarSchemaId);
				batch = new ArrayList<>(BATCH_SIZE);
				batchBytes = 0;
			}
		}
		if (!batch.isEmpty()) {
			validateBatch(batchValidator, batch, arrayPointer, index - batch.size(), sidecarSchemaId);
		}
	}

	private static void validateBatch(Function<List<JsonSubject>, List<ValidationResults>> batchValidator, List<JsonSubject> batch,
			String arrayPointer, long firstIndex, String sidecarSchemaId) {
		List<ValidationResults> results = batchValidator.apply(batch);
		for (int i = 0; i < results.size(); i++) {
			if (!Boolean.TRUE.equals(results.get(i).getIsValid())) {
				// Each message points into the wrapping object; it is reported at the entry's place in the sidecar
				String entryPointer = arrayPointer + (firstIndex + i);
				throw new IllegalArgumentException("The sidecar does not match " + sidecarSchemaId + ": " + results.get(i).getAllValidationMessages()
						.stream().map(message -> message.startsWith(ENTRY_POINTER) ? entryPointer + message.substring(ENTRY_POINTER.length()) : message)
						.collect(joining("; ")));
			}
		}
	}
}
