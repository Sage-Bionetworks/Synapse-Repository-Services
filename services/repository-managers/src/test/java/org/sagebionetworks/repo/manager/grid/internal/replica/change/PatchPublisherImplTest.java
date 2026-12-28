package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.manager.grid.response.InternalReplicaToHubEventPublisher;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessage;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;

@ExtendWith(MockitoExtension.class)
public class PatchPublisherImplTest {

	@Mock
	private InternalReplicaToHubEventPublisher mockEventPublisher;
	@Mock
	private PatchFileStore mockPatchFileStore;
	@Captor
	private ArgumentCaptor<JsonRxMessage> messageCaptor;

	@InjectMocks
	private PatchPublisherImpl publisher;

	@TempDir
	private Path tempDir;

	private String sessionId;
	private Long replicaId;
	private String connectionId;
	private GridConnectionInfo con;
	private Path patchFile;
	private String key;

	@BeforeEach
	public void before() throws IOException {
		connectionId = "con123";
		replicaId = 3L;
		sessionId = "session34";
		con = new GridConnectionInfo().setConnectionId(connectionId).setSessionId(sessionId).setReplicaId(replicaId)
				.setSource(EventSource.VALIDATION);
		patchFile = Files.writeString(tempDir.resolve("patch.json"), "[[[3,100]],[0,\"foo\"]]");
		key = "session34/3/0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0.json";
	}

	@Test
	public void testPublishPatch() throws IOException {
		doAnswer(invocation -> {
			// the file still exists, with its content, while it is uploaded
			assertEquals("[[[3,100]],[0,\"foo\"]]", Files.readString(invocation.getArgument(2)));
			return key;
		}).when(mockPatchFileStore).putPatch(sessionId, replicaId, patchFile);

		// call under test
		publisher.publishPatch(con, patchFile, 101L);

		assertFalse(Files.exists(patchFile));
		verify(mockEventPublisher).publishEvent(
				eq(new EventContext(EventType.MESSAGE, EventSource.VALIDATION, connectionId)),
				messageCaptor.capture());
		assertEquals(new JsonRxMessage(JsonRxMessageType.RequestData).setId(1010).setMethod("patch-file")
				.setBody(new JSONObject().put("key", key)).toJson(), messageCaptor.getValue().toJson());
	}

	@Test
	public void testPublishPatchWithPutFailure() throws IOException {
		IllegalStateException failure = new IllegalStateException("upload failed");
		when(mockPatchFileStore.putPatch(sessionId, replicaId, patchFile)).thenThrow(failure);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			publisher.publishPatch(con, patchFile, 101L);
		});
		assertEquals(failure, thrown);
		assertFalse(Files.exists(patchFile));
		verifyNoInteractions(mockEventPublisher);
	}

}
