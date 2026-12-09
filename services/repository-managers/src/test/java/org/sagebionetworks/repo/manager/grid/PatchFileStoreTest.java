package org.sagebionetworks.repo.manager.grid;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.grid.PatchFileStore.PatchFileHeader;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.web.NotFoundException;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@ExtendWith(MockitoExtension.class)
public class PatchFileStoreTest {

	private static final String BUCKET = "dev.grid.patch.sagebase.org";

	@Mock
	private S3Client mockS3Client;
	@Mock
	private StackConfiguration mockConfig;
	@Captor
	private ArgumentCaptor<PutObjectRequest> putCaptor;
	@Captor
	private ArgumentCaptor<RequestBody> bodyCaptor;

	@TempDir
	private Path tempDir;

	private PatchFileStore store;
	private String sessionId;
	private Long replicaId;
	private String uuid;

	@BeforeEach
	public void before() {
		when(mockConfig.getStack()).thenReturn("dev");
		store = new PatchFileStore(mockS3Client, mockConfig);
		sessionId = "123";
		replicaId = 45L;
		uuid = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0";
	}

	@Test
	public void testPutChangeSet() throws IOException {
		Path file = Files.writeString(tempDir.resolve("changes.jsonl"), "[0,{}]\n");

		// call under test
		String key = store.putChangeSet(file);

		verify(mockS3Client).putObject(putCaptor.capture(), bodyCaptor.capture());
		assertEquals(PutObjectRequest.builder().bucket(BUCKET).key(key).build(), putCaptor.getValue());
		assertEquals(7L, bodyCaptor.getValue().optionalContentLength().get());
		assertTrue(key.startsWith("change-sets/"));
		assertTrue(key.endsWith(".jsonl"));
		String id = key.substring("change-sets/".length(), key.length() - ".jsonl".length());
		assertDoesNotThrow(() -> UUID.fromString(id));
	}

	@Test
	public void testOpenChangeSet() throws IOException {
		String key = "change-sets/" + uuid + ".jsonl";
		when(mockS3Client.getObject(GetObjectRequest.builder().bucket(BUCKET).key(key).build()))
				.thenReturn(responseOf("line1\nline2\n", null));

		// call under test
		try (BufferedReader reader = store.openChangeSet(key)) {
			assertEquals("line1", reader.readLine());
			assertEquals("line2", reader.readLine());
			assertEquals(null, reader.readLine());
		}
	}

	@Test
	public void testOpenChangeSetWithNoSuchKey() {
		String key = "change-sets/" + uuid + ".jsonl";
		when(mockS3Client.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());
		assertThrows(NotFoundException.class, () -> {
			// call under test
			store.openChangeSet(key);
		});
	}

	@Test
	public void testDeleteChangeSet() {
		String key = "change-sets/" + uuid + ".jsonl";
		// call under test
		store.deleteChangeSet(key);
		verify(mockS3Client).deleteObject(DeleteObjectRequest.builder().bucket(BUCKET).key(key).build());
	}

	@Test
	public void testPutPatch() throws IOException {
		Path file = Files.writeString(tempDir.resolve("patch.json"), "[[[45,1]]]");

		// call under test
		String key = store.putPatch(sessionId, replicaId, file);

		verify(mockS3Client).putObject(putCaptor.capture(), bodyCaptor.capture());
		assertEquals(PutObjectRequest.builder().bucket(BUCKET).key(key).build(), putCaptor.getValue());
		assertEquals(10L, bodyCaptor.getValue().optionalContentLength().get());
		String prefix = "123/45/";
		assertTrue(key.startsWith(prefix));
		assertTrue(key.endsWith(".json"));
		String id = key.substring(prefix.length(), key.length() - ".json".length());
		assertDoesNotThrow(() -> UUID.fromString(id));
		// the key is one the same session and replica will accept
		assertTrue(store.isPatchKeyOf(key, sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOf() {
		// call under test
		assertTrue(store.isPatchKeyOf("123/45/" + uuid + ".json", sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOfWithOtherSession() {
		// call under test
		assertFalse(store.isPatchKeyOf("124/45/" + uuid + ".json", sessionId, replicaId));
		// a session ID that only starts with this one
		assertFalse(store.isPatchKeyOf("1234/45/" + uuid + ".json", sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOfWithOtherReplica() {
		// call under test
		assertFalse(store.isPatchKeyOf("123/46/" + uuid + ".json", sessionId, replicaId));
		assertFalse(store.isPatchKeyOf("123/450/" + uuid + ".json", sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOfWithPrefixOnlyMatch() {
		// call under test
		assertFalse(store.isPatchKeyOf("123/45/x/../" + uuid + ".json", sessionId, replicaId));
		assertFalse(store.isPatchKeyOf("123/45/../46/" + uuid + ".json", sessionId, replicaId));
		assertFalse(store.isPatchKeyOf("123/45/", sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOfWithWrongSuffix() {
		// call under test
		assertFalse(store.isPatchKeyOf("123/45/" + uuid + ".jsonl", sessionId, replicaId));
		assertFalse(store.isPatchKeyOf("123/45/" + uuid, sessionId, replicaId));
		assertFalse(store.isPatchKeyOf("123/45/" + uuid + ".json.gz", sessionId, replicaId));
	}

	@Test
	public void testIsPatchKeyOfWithChangeSetKey() {
		// call under test
		assertFalse(store.isPatchKeyOf("change-sets/" + uuid + ".jsonl", sessionId, replicaId));
	}

	@Test
	public void testReadPatchHeader() {
		String key = "123/45/" + uuid + ".json";
		// only the first bytes of a large patch are returned
		String start = "[[[45,101]],[0,\"" + "a".repeat(PatchFileStore.HEADER_READ_BYTES) + "\"]]";
		when(mockS3Client.getObject(headerRequest(key)))
				.thenReturn(responseOf(start.substring(0, PatchFileStore.HEADER_READ_BYTES), "bytes 0-1023/5000000"));
		// call under test
		PatchFileHeader header = store.readPatchHeader(key);
		assertEquals(new PatchFileHeader(new LogicalTimestamp().setReplicaId(45L).setSequenceNumber(101L), 5000000L),
				header);
	}

	@Test
	public void testReadPatchHeaderWithFileShorterThanRange() {
		String key = "123/45/" + uuid + ".json";
		when(mockS3Client.getObject(headerRequest(key))).thenReturn(responseOf("[[[45,101]]]", "bytes 0-11/12"));
		// call under test
		PatchFileHeader header = store.readPatchHeader(key);
		assertEquals(new PatchFileHeader(new LogicalTimestamp().setReplicaId(45L).setSequenceNumber(101L), 12L),
				header);
	}

	@Test
	public void testReadPatchHeaderWithBadHeader() {
		String key = "123/45/" + uuid + ".json";
		when(mockS3Client.getObject(headerRequest(key))).thenReturn(responseOf("{\"not\":\"a patch\"}", "bytes 0-16/17"));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			store.readPatchHeader(key);
		}).getMessage();
		assertEquals("The patch file does not start with a patch header: " + key, message);
	}

	@Test
	public void testReadPatchHeaderWithNoContentRange() {
		String key = "123/45/" + uuid + ".json";
		when(mockS3Client.getObject(headerRequest(key))).thenReturn(responseOf("[[[45,101]]]", null));
		String message = assertThrows(IllegalStateException.class, () -> {
			// call under test
			store.readPatchHeader(key);
		}).getMessage();
		assertEquals("No size in the Content-Range of patch file " + key + ": null", message);
	}

	@Test
	public void testReadPatchHeaderWithContentRangeWithoutSize() {
		String key = "123/45/" + uuid + ".json";
		when(mockS3Client.getObject(headerRequest(key))).thenReturn(responseOf("[[[45,101]]]", "bytes 0-11"));
		String message = assertThrows(IllegalStateException.class, () -> {
			// call under test
			store.readPatchHeader(key);
		}).getMessage();
		assertEquals("No size in the Content-Range of patch file " + key + ": bytes 0-11", message);
	}

	@Test
	public void testReadPatchHeaderWithNoSuchKey() {
		String key = "123/45/" + uuid + ".json";
		when(mockS3Client.getObject(headerRequest(key))).thenThrow(NoSuchKeyException.builder().build());
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			store.readPatchHeader(key);
		}).getMessage();
		assertEquals("No object: " + key, message);
	}

	static GetObjectRequest headerRequest(String key) {
		return GetObjectRequest.builder().bucket(BUCKET).key(key).range("bytes=0-1023").build();
	}

	@Test
	public void testIsPatchKeyOfWithNullKey() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			store.isPatchKeyOf(null, sessionId, replicaId);
		}).getMessage();
		assertEquals("key is required.", message);
		verifyNoInteractions(mockS3Client);
	}

	static ResponseInputStream<GetObjectResponse> responseOf(String content, String contentRange) {
		InputStream in = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
		return new ResponseInputStream<>(GetObjectResponse.builder().contentRange(contentRange).build(),
				AbortableInputStream.create(in));
	}
}
