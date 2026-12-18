package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidationManagerImpl;
import org.sagebionetworks.repo.manager.schema.JsonSchemaValidatorFactory;
import org.sagebionetworks.repo.manager.schema.JsonSubject;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.sagebionetworks.schema.adapter.org.json.EntityFactory;

@ExtendWith(MockitoExtension.class)
public class SidecarValidatorTest {

	private static final String SCHEMA_ID = "org.sage-sidecar-1.0.0";
	// Large enough that no sidecar of these tests decodes to more than 100 times it
	private static final long RECORDED_BYTES = 1L << 20;
	// An RDDC-like sidecar schema: distribution and subjects are streamed; tags, which has contains, is not
	private static final String SCHEMA = """
			{
				"$schema": "http://json-schema.org/draft-07/schema#",
				"$id": "org.sage-sidecar-1.0.0",
				"type": "object",
				"properties": {
					"batchId": {"type": "string"},
					"distribution": {"type": "array", "items": {"$ref": "#/definitions/File"}},
					"subjects": {"type": "array", "items": {"type": "string"}},
					"tags": {"type": "array", "items": {"type": "string"}, "contains": {"const": "rddc"}}
				},
				"required": ["batchId", "distribution"],
				"definitions": {
					"File": {
						"type": "object",
						"properties": {"fileName": {"type": "string"}, "size": {"type": "integer"}},
						"required": ["fileName"]
					}
				}
			}
			""";

	@Mock
	private FileHandleManager mockFileHandleManager;
	@Mock
	private JsonSchemaManager mockJsonSchemaManager;
	@Spy
	private JsonSchemaValidatorFactory validatorFactory = new JsonSchemaValidatorFactory();

	private JsonSchemaValidationManager validationManager;
	private List<Integer> batchSizes;

	@BeforeEach
	public void before() {
		validationManager = Mockito.spy(new JsonSchemaValidationManagerImpl(null, validatorFactory));
		batchSizes = new ArrayList<>();
	}

	/**
	 * Records the size of each batch the entries are validated in.
	 */
	@SuppressWarnings("unchecked")
	private void recordBatches() {
		doAnswer(invocation -> {
			Function<List<JsonSubject>, List<ValidationResults>> batchValidator = (Function<List<JsonSubject>, List<ValidationResults>>) invocation
					.callRealMethod();
			return (Function<List<JsonSubject>, List<ValidationResults>>) batch -> {
				batchSizes.add(batch.size());
				return batchValidator.apply(batch);
			};
		}).when(validationManager).getBatchValidator(any(JsonSchema.class));
	}

	private void verifyNoSkeletonValidation() {
		verify(validationManager, never()).validate(any(JsonSchema.class), any(JsonSubject.class));
	}

	private SidecarValidator validator(long maxSidecarBytes, int maxBufferedBytes) {
		return new SidecarValidator(mockFileHandleManager, mockJsonSchemaManager, validationManager, maxSidecarBytes, maxBufferedBytes);
	}

	private SidecarValidator validator() {
		return validator(SidecarValidator.MAX_SIDECAR_BYTES, SidecarValidator.MAX_BUFFERED_BYTES);
	}

	private void stubSidecar(String schema, InputStream sidecar) throws Exception {
		when(mockJsonSchemaManager.getValidationSchema(SCHEMA_ID)).thenReturn(EntityFactory.createEntityFromJSONString(schema, JsonSchema.class));
		when(mockFileHandleManager.openDecoded("fh-1")).thenReturn(sidecar);
	}

	private void stubSidecar(String schema, String sidecar) throws Exception {
		stubSidecar(schema, new ByteArrayInputStream(sidecar.getBytes(StandardCharsets.UTF_8)));
	}

	private static byte[] gzip(String content) throws IOException {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
			gzip.write(content.getBytes(StandardCharsets.UTF_8));
		}
		return compressed.toByteArray();
	}

	private static JSONObject file(int i) {
		return new JSONObject().put("fileName", "file-" + i + ".fastq").put("size", i);
	}

	@Test
	public void testValidateWithValidSidecar() throws Exception {
		recordBatches();
		stubSidecar(SCHEMA, """
				{"batchId": "batch-1", "distribution": [{"fileName": "a.fastq", "size": 1}, {"fileName": "b.fastq"}],
				"subjects": ["s1", "s2"], "tags": ["x", "rddc"], "notes": {"a": [1, 2.50]}}
				""");

		// call under test
		String batchId = validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES);

		assertEquals("batch-1", batchId);
		// one batch for each streamed array, and the rest at once
		verify(validationManager, times(2)).getBatchValidator(any(JsonSchema.class));
		assertEquals(List.of(2, 2), batchSizes);
		verify(validationManager).validate(any(JsonSchema.class), argThat(skeleton -> new JSONObject("""
				{"batchId": "batch-1", "distribution": [], "subjects": [], "tags": ["x", "rddc"], "notes": {"a": [1, 2.50]}}
				""").similar(skeleton.toJson())));
	}

	@Test
	public void testValidateWithEntriesInBatches() throws Exception {
		recordBatches();
		JSONArray distribution = new JSONArray(IntStream.range(0, 2_500).mapToObj(SidecarValidatorTest::file).toList());
		stubSidecar(SCHEMA, new JSONObject().put("batchId", "batch-1").put("distribution", distribution).toString());

		// call under test
		assertEquals("batch-1", validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));

		assertEquals(List.of(1_000, 1_000, 500), batchSizes);
		// once for the entries of distribution, and once for the rest
		verify(validatorFactory, times(2)).buildValidator(any(JsonSchema.class), eq(false));
	}

	@Test
	public void testValidateWithEntriesInBatchesByBytes() throws Exception {
		recordBatches();
		// Each entry is about 60 bytes, so a batch reaches 200 bytes after four of them
		JSONArray distribution = new JSONArray(IntStream.range(0, 10)
				.mapToObj(i -> new JSONObject().put("fileName", "file-" + i + "-" + "x".repeat(20) + ".fastq").put("size", i)).toList());
		stubSidecar(SCHEMA, new JSONObject().put("batchId", "batch-1").put("distribution", distribution).toString());

		// call under test
		assertEquals("batch-1", validator(10_000, 200).validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));

		assertEquals(List.of(4, 4, 2), batchSizes);
	}

	@Test
	public void testValidateWithInvalidRootField() throws Exception {
		stubSidecar(SCHEMA, "{\"batchId\": 7, \"distribution\": []}");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: expected type: String, found: Integer", message);
	}

	@Test
	public void testValidateWithInvalidEntry() throws Exception {
		JSONArray distribution = new JSONArray(IntStream.range(0, 1_500).mapToObj(SidecarValidatorTest::file).toList());
		distribution.getJSONObject(1_200).put("size", "large");
		// a later invalid entry is not reported
		distribution.getJSONObject(1_300).remove("fileName");
		stubSidecar(SCHEMA, new JSONObject().put("batchId", "batch-1").put("distribution", distribution).toString());

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1200/size: expected type: Integer, found: String", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithNonObjectEntry() throws Exception {
		stubSidecar(SCHEMA, "{\"batchId\": \"batch-1\", \"distribution\": [], \"subjects\": [\"s1\", 2]}");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/subjects/1: expected type: String, found: Integer", message);
	}

	@Test
	public void testValidateWithContainsArray() throws Exception {
		recordBatches();
		// An empty array in place of tags would fail contains, so tags is validated whole
		stubSidecar(SCHEMA, "{\"batchId\": \"batch-1\", \"distribution\": [{\"fileName\": \"a.fastq\"}], \"tags\": [\"x\", \"rddc\"]}");

		// call under test
		assertEquals("batch-1", validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));

		// only distribution's entry is validated on its own
		verify(validationManager).getBatchValidator(any(JsonSchema.class));
		assertEquals(List.of(1), batchSizes);
	}

	@Test
	public void testValidateWithArrayNamedByBranch() throws Exception {
		// An empty array in place of subjects would fail the branch's minItems, so subjects is validated whole
		JSONObject schema = new JSONObject(SCHEMA).put("allOf", new JSONArray().put(new JSONObject("{\"properties\": {\"subjects\": {\"minItems\": 1}}}")));
		stubSidecar(schema.toString(), "{\"batchId\": \"batch-1\", \"distribution\": [], \"subjects\": [\"s1\"]}");

		// call under test
		assertEquals("batch-1", validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));
	}

	@Test
	public void testValidateWithGzip() throws Exception {
		stubSidecar(SCHEMA, new GZIPInputStream(new ByteArrayInputStream(gzip("{\"batchId\": \"batch-1\", \"distribution\": []}"))));

		// call under test
		assertEquals("batch-1", validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));
	}

	@Test
	public void testValidateWithInvalidGzipHeader() throws Exception {
		when(mockJsonSchemaManager.getValidationSchema(SCHEMA_ID)).thenReturn(EntityFactory.createEntityFromJSONString(SCHEMA, JsonSchema.class));
		when(mockFileHandleManager.openDecoded("fh-1")).thenThrow(new ZipException("Not in GZIP format"));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar is not valid gzip.", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithTruncatedGzip() throws Exception {
		JSONArray distribution = new JSONArray(IntStream.range(0, 100).mapToObj(SidecarValidatorTest::file).toList());
		byte[] compressed = gzip(new JSONObject().put("batchId", "batch-1").put("distribution", distribution).toString());
		stubSidecar(SCHEMA, new GZIPInputStream(new ByteArrayInputStream(Arrays.copyOf(compressed, compressed.length / 2))));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar is not valid gzip.", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithSidecarOfMaxBytes() throws Exception {
		String json = "{\"batchId\": \"batch-1\", \"distribution\": []}";
		stubSidecar(SCHEMA, json + " ".repeat(1_000 - json.length()));

		// call under test
		assertEquals("batch-1", validator(1_000, 1_000).validate(SCHEMA_ID, "fh-1", 1_000));
	}

	@Test
	public void testValidateWithDecodedSidecarOverMaxBytes() throws Exception {
		String json = "{\"batchId\": \"batch-1\", \"distribution\": []}";
		byte[] compressed = gzip(json + " ".repeat(1_001 - json.length()));
		// Only the decoded sidecar is over the cap
		assertTrue(compressed.length < 1_000);
		stubSidecar(SCHEMA, new GZIPInputStream(new ByteArrayInputStream(compressed)));

		// call under test
		String message = assertThrows(IllegalArgumentException.class,
				() -> validator(1_000, 1_000).validate(SCHEMA_ID, "fh-1", compressed.length)).getMessage();

		assertEquals("The sidecar is larger than 1000 bytes.", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithSidecarOfMaxDecodedRatio() throws Exception {
		String json = "{\"batchId\": \"batch-1\", \"distribution\": []}";
		stubSidecar(SCHEMA, json + " ".repeat(1_000 - json.length()));

		// call under test - 1,000 bytes is 100 times the recorded 10
		assertEquals("batch-1", validator().validate(SCHEMA_ID, "fh-1", 10));
	}

	@Test
	public void testValidateWithSidecarOverMaxDecodedRatio() throws Exception {
		String json = "{\"batchId\": \"batch-1\", \"distribution\": []}";
		stubSidecar(SCHEMA, json + " ".repeat(1_001 - json.length()));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", 10)).getMessage();

		assertEquals("The sidecar decodes to more than 100 times its recorded size of 10 bytes.", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithInvalidEntryOfEscapedProperty() throws Exception {
		// JSON pointer escapes / as ~1 and ~ as ~0
		String schema = """
				{
					"$schema": "http://json-schema.org/draft-07/schema#",
					"$id": "org.sage-sidecar-1.0.0",
					"type": "object",
					"properties": {
						"batchId": {"type": "string"},
						"a/b~c": {"type": "array", "items": {"type": "string"}}
					}
				}
				""";
		stubSidecar(schema, "{\"batchId\": \"batch-1\", \"a/b~c\": [7]}");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/a~1b~0c/0: expected type: String, found: Integer", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithArrayByRef() throws Exception {
		recordBatches();
		// A registered schema declares its arrays through definitions
		String schema = """
				{
					"$schema": "http://json-schema.org/draft-07/schema#",
					"$id": "org.sage-sidecar-1.0.0",
					"type": "object",
					"properties": {
						"batchId": {"type": "string"},
						"distribution": {"$ref": "#/definitions/Distribution"}
					},
					"definitions": {
						"Distribution": {"type": "array", "items": {"$ref": "#/definitions/File"}},
						"File": {"type": "object", "properties": {"fileName": {"type": "string"}}, "required": ["fileName"]}
					}
				}
				""";
		stubSidecar(schema, "{\"batchId\": \"batch-1\", \"distribution\": [{\"fileName\": \"a.fastq\"}, {}]}");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar does not match org.sage-sidecar-1.0.0: #/distribution/1: required key [fileName] not found", message);
		assertEquals(List.of(2), batchSizes);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithEntryOverMaxBufferedBytes() throws Exception {
		stubSidecar(SCHEMA, new JSONObject().put("batchId", "batch-1")
				.put("distribution", new JSONArray().put(file(0)).put(new JSONObject().put("fileName", "f".repeat(200)))).toString());

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator(10_000, 200).validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar's entry #/distribution/1 is larger than 200 bytes.", message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithSkeletonOverMaxBufferedBytes() throws Exception {
		// files is not in the schema's properties, so it is not streamed however short its entries
		String files = IntStream.range(0, 20).mapToObj(i -> "\"file-" + i + ".fastq\"").collect(Collectors.joining(","));
		stubSidecar(SCHEMA, "{\"batchId\": \"batch-1\", \"distribution\": [], \"files\": [" + files + "]}");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator(10_000, 200).validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar is larger than 200 bytes outside its streamed arrays. The sidecar schema streams a top-level array that"
				+ " its properties declare with items, and that no other keyword constrains as a whole.", message);
		verifyNoSkeletonValidation();
	}

	@ParameterizedTest
	@ValueSource(strings = { "[{\"batchId\": \"batch-1\"}]", "{\"batchId\": \"batch-1\"} {}" })
	public void testValidateWithSidecarNotOneJsonObject(String json) throws Exception {
		stubSidecar("{}", json);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar must be a JSON object.", message);
		verifyNoSkeletonValidation();
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"batchId\": \"batch-1\"", "{\"batchId\": \"batch-1\", \"batchId\": \"batch-2\"}" })
	public void testValidateWithInvalidJson(String json) throws Exception {
		stubSidecar("{}", json);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertTrue(message.startsWith("The sidecar is not valid JSON: "), message);
		verifyNoSkeletonValidation();
	}

	@Test
	public void testValidateWithStringOverMaxBufferedBytes() throws Exception {
		// notes is validated with the rest, but the parser refuses the string as it grows past the cap, before any buffer
		// holds it
		stubSidecar(SCHEMA, new JSONObject().put("batchId", "batch-1").put("distribution", new JSONArray()).put("notes", "n".repeat(10_000))
				.toString());

		// call under test
		String message = assertThrows(IllegalArgumentException.class,
				() -> validator(100_000, 200).validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertTrue(message.startsWith("The sidecar is not valid JSON: String value length ("), message);
		assertTrue(message.contains("exceeds the maximum allowed (200"), message);
		verifyNoSkeletonValidation();
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"batchId\": 7}", "{\"batchId\": \"\"}", "{\"batchId\": \"batch 1\"}", "{\"batchId\": \"batch/1\"}" })
	public void testValidateWithBatchIdNotMatchingPattern(String json) throws Exception {
		stubSidecar("{}", json);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES)).getMessage();

		assertEquals("The sidecar must have a batchId that matches ^[A-Za-z0-9._:-]+$.", message);
	}

	@Test
	public void testValidateWithBatchIdOfEveryAllowedCharacter() throws Exception {
		stubSidecar("{}", "{\"batchId\": \"AZaz09._:-\"}");

		// call under test
		assertEquals("AZaz09._:-", validator().validate(SCHEMA_ID, "fh-1", RECORDED_BYTES));
	}
}
