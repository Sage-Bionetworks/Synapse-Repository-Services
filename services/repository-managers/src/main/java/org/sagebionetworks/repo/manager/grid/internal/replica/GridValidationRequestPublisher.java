package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.util.UUID;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.sagebionetworks.StackConfiguration;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Queues {@link GridValidationRequest}s for the validation worker on
 * {@code GRID_REPLICA_VALIDATION.fifo}.
 */
@Service
public class GridValidationRequestPublisher {

	private static final Logger log = LogManager.getLogger(GridValidationRequestPublisher.class);

	public static final String QUEUE_NAME = "GRID_REPLICA_VALIDATION.fifo";

	private final SqsClient sqsClient;
	private final String queueUrl;

	public GridValidationRequestPublisher(SqsClient sqsClient, StackConfiguration config) {
		this.sqsClient = sqsClient;
		this.queueUrl = sqsClient.getQueueUrl(GetQueueUrlRequest.builder().queueName(config.getQueueName(QUEUE_NAME)).build())
				.queueUrl();
	}

	public void publish(GridValidationRequest request) {
		log.info("Publishing grid validation request: {}", request);
		/*
		 * Grouping by session lets one worker at a time validate a session, so two never validate the same pending
		 * rows. Every request gets its own deduplication ID: a request sent while a worker is finishing must not be
		 * dropped as a duplicate of an earlier one, or rows it covers would wait for the next change.
		 */
		sqsClient.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageBody(request.toJson())
				.messageGroupId(request.sessionId()).messageDeduplicationId(UUID.randomUUID().toString()).build());
	}
}
