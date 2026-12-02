package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

@ExtendWith(MockitoExtension.class)
public class GridValidationRequestPublisherTest {

	@Mock
	private SqsClient mockSqsClient;
	@Mock
	private StackConfiguration mockConfig;
	@Captor
	private ArgumentCaptor<SendMessageRequest> messageCaptor;

	private GridValidationRequestPublisher publisher;
	private String queueUrl;

	@BeforeEach
	public void before() {
		String queueName = "DEV_GRID_REPLICA_VALIDATION.fifo";
		when(mockConfig.getQueueName("GRID_REPLICA_VALIDATION.fifo")).thenReturn(queueName);
		queueUrl = "https://aws.com/sqs/grid_replica_validation";
		when(mockSqsClient.getQueueUrl(GetQueueUrlRequest.builder().queueName(queueName).build()))
				.thenReturn(GetQueueUrlResponse.builder().queueUrl(queueUrl).build());
		publisher = new GridValidationRequestPublisher(mockSqsClient, mockConfig);
	}

	@Test
	public void testPublishWithTwoSessions() {
		GridValidationRequest first = GridValidationRequest
				.rowsChanged(new GridConnectionInfo().setSessionId("123").setReplicaId(7L));
		GridValidationRequest second = GridValidationRequest.schemaChanged("456");

		// call under test
		publisher.publish(first);
		// call under test
		publisher.publish(second);

		verify(mockSqsClient, times(2)).sendMessage(messageCaptor.capture());
		List<SendMessageRequest> requests = messageCaptor.getAllValues();
		assertEquals(queueUrl, requests.get(0).queueUrl());
		assertEquals(first.toJson(), requests.get(0).messageBody());
		assertEquals(second.toJson(), requests.get(1).messageBody());
		// one group per session
		assertEquals("123", requests.get(0).messageGroupId());
		assertEquals("456", requests.get(1).messageGroupId());
	}

	@Test
	public void testPublishWithIdenticalRequests() {
		GridValidationRequest request = GridValidationRequest
				.rowsChanged(new GridConnectionInfo().setSessionId("123").setReplicaId(7L));

		// call under test
		publisher.publish(request);
		// call under test
		publisher.publish(request);

		verify(mockSqsClient, times(2)).sendMessage(messageCaptor.capture());
		List<SendMessageRequest> requests = messageCaptor.getAllValues();
		// an identical request is still delivered, rather than deduplicated against the first
		assertNotEquals(requests.get(0).messageDeduplicationId(), requests.get(1).messageDeduplicationId());
	}
}
