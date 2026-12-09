package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

@ExtendWith(MockitoExtension.class)
public class PatchBuilderPublisherImplTest {

	@Mock
	private SqsClient mockSqsClient;
	@Mock
	private PatchFileStore mockPatchFileStore;
	@Mock
	private IntendedChangeHandlers mockHandlers;
	@Mock
	private StackConfiguration mockConfig;

	private String queueUrl;
	private String queueName;
	private GridConnectionInfo connection;
	private Path changeSetFile;

	private PatchBuilderPublisherImpl publisher;

	@BeforeEach
	public void before() {
		queueUrl = "https://some.com/queue";
		queueName = "dev-jmhill-GRID_REPLICA_PATCH_BUILDER.fifo";
		when(mockConfig.getQueueName("GRID_REPLICA_PATCH_BUILDER.fifo")).thenReturn(queueName);
		when(mockSqsClient.getQueueUrl(GetQueueUrlRequest.builder().queueName(queueName).build()))
				.thenReturn(GetQueueUrlResponse.builder().queueUrl(queueUrl).build());
		publisher = new PatchBuilderPublisherImpl(mockSqsClient, mockPatchFileStore, mockHandlers, mockConfig);

		connection = new GridConnectionInfo().setConnectionId("con123").setReplicaId(33L).setSessionId("session99");
		changeSetFile = Path.of("changes.jsonl");
	}

	@Test
	public void testSendChangesToPatchBuilder() {
		when(mockPatchFileStore.putChangeSet(changeSetFile)).thenReturn("change-sets/abc.jsonl");

		// call under test
		publisher.sendChangesToPatchBuilder(connection, 43L, changeSetFile);

		ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
		verify(mockSqsClient).sendMessage(captor.capture());
		SendMessageRequest req = captor.getValue();
		assertEquals(queueUrl, req.queueUrl());
		assertEquals(
				"{\"con\":\"con123\",\"ses\":\"session99\",\"rep\":33,\"max\":43,\"key\":\"change-sets/abc.jsonl\"}",
				req.messageBody());
		assertEquals("con123", req.messageGroupId());
		String dedupId = req.messageDeduplicationId();
		assertNotNull(dedupId);
		assertDoesNotThrow(() -> UUID.fromString(dedupId));
	}

	@Test
	public void testSendChangesToPatchBuilderWithPutFailure() {
		IllegalStateException failure = new IllegalStateException("upload failed");
		when(mockPatchFileStore.putChangeSet(changeSetFile)).thenThrow(failure);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			publisher.sendChangesToPatchBuilder(connection, 43L, changeSetFile);
		});
		assertEquals(failure, thrown);
		verify(mockSqsClient, never()).sendMessage(any(SendMessageRequest.class));
	}

	@Test
	public void testGetPatchBytes() {
		IntendedChange change = new UpdateRowChange(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L),
				List.of(new ConValue(ConType.STRING, "a")), new Integer[] { 0 });
		when(mockHandlers.getPatchBytes(change)).thenReturn(321L);
		// call under test
		assertEquals(321L, publisher.getPatchBytes(change));
	}

	@Test
	public void testGetPatchBytesWithNullChange() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			publisher.getPatchBytes(null);
		}).getMessage();
		assertEquals("change is required.", message);
		verifyNoInteractions(mockHandlers);
	}

}
