package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.nio.file.Path;
import java.util.UUID;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

@Service
public class PatchBuilderPublisherImpl implements PatchBuilderPublisher {

	private final SqsClient sqsClient;
	private final PatchFileStore patchFileStore;
	private final IntendedChangeHandlers handlers;
	private final String queueUrl;

	public PatchBuilderPublisherImpl(SqsClient sqsClient, PatchFileStore patchFileStore,
			IntendedChangeHandlers handlers, StackConfiguration config) {
		super();
		this.sqsClient = sqsClient;
		this.patchFileStore = patchFileStore;
		this.handlers = handlers;
		this.queueUrl = sqsClient.getQueueUrl(
				GetQueueUrlRequest.builder().queueName(config.getQueueName("GRID_REPLICA_PATCH_BUILDER.fifo")).build())
				.queueUrl();
	}

	@Override
	public void sendChangesToPatchBuilder(GridConnectionInfo connection, Long clockSequenceMaximum, Path changeSetFile) {
		ValidateArgument.required(connection, "connection");
		ValidateArgument.required(clockSequenceMaximum, "clockSequenceMaximum");
		ValidateArgument.required(changeSetFile, "changeSetFile");
		// A change set can be far larger than an SQS message, so the message only names its file.
		IntendedChangeSet changeSet = new IntendedChangeSet().setSessionId(connection.getSessionId())
				.setConnectionId(connection.getConnectionId()).setReplicaId(connection.getReplicaId())
				.setClockSequenceMaximum(clockSequenceMaximum)
				.setChangesKey(patchFileStore.putChangeSet(changeSetFile));
		String body = IntendedChangeSerializable.serialize(changeSet).toString();
		/*
		 * Patches for a replica must be created in series to prevent data loss from
		 * conflicting patches. Messages are grouped by 'connectionId' to ensure
		 * the FIFO queue triggers the creation of all patches for the same replica
		 * sequentially.
		 */
		sqsClient.sendMessage(SendMessageRequest.builder().queueUrl(queueUrl).messageGroupId(changeSet.getConnectionId())
				.messageDeduplicationId(UUID.randomUUID().toString()).messageBody(body).build());
	}

	@Override
	public long getPatchBytes(IntendedChange change) {
		ValidateArgument.required(change, "change");
		return handlers.getPatchBytes(change);
	}

}
