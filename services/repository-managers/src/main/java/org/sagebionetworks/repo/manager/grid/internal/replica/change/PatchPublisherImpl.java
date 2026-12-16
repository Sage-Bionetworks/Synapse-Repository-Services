package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.json.JSONObject;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.manager.grid.response.InternalReplicaToHubEventPublisher;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessage;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

@Service
public class PatchPublisherImpl implements PatchPublisher {

	private final InternalReplicaToHubEventPublisher eventPublisher;
	private final PatchFileStore patchFileStore;

	public PatchPublisherImpl(InternalReplicaToHubEventPublisher eventPublisher, PatchFileStore patchFileStore) {
		super();
		this.eventPublisher = eventPublisher;
		this.patchFileStore = patchFileStore;
	}

	@Override
	public void publishPatch(GridConnectionInfo connection, Path patchFile, long patchSpan) throws IOException {
		ValidateArgument.required(connection, "connection");
		ValidateArgument.required(patchFile, "patchFile");
		// A patch can be far larger than an SQS message, so the hub is sent the key of the uploaded file.
		String key;
		try {
			key = patchFileStore.putPatch(connection.getSessionId(), connection.getReplicaId(), patchFile);
		} finally {
			Files.deleteIfExists(patchFile);
		}
		// we use a constant id since we are not currently listening to the response.
		JsonRxMessage message = new JsonRxMessage(JsonRxMessageType.RequestData).setId(1010).setMethod("patch-file")
				.setBody(new JSONObject().put("key", key));

		EventContext context = new EventContext(EventType.MESSAGE, connection.getSource(),
				connection.getConnectionId());
		eventPublisher.publishEvent(context, message);
	}

}
