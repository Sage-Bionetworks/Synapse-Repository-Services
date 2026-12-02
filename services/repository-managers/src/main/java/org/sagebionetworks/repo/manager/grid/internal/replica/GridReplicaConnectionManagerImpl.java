package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.util.UUID;

import org.sagebionetworks.repo.manager.grid.response.InternalReplicaToHubEventPublisher;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridReplica;
import org.sagebionetworks.repo.model.grid.GridUtils;
import org.sagebionetworks.repo.model.grid.internal.Connection;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.repo.model.message.TransactionSynchronizationProxy;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;

@Component
public class GridReplicaConnectionManagerImpl implements GridReplicaConnectionManager {

	private final GridDao gridDao;
	private final InternalReplicaToHubEventPublisher publisher;
	private final GridValidationRequestPublisher validationRequestPublisher;
	private final TransactionSynchronizationProxy transactionSynchronizationProxy;

	public GridReplicaConnectionManagerImpl(GridDao gridDao, InternalReplicaToHubEventPublisher publisher,
			GridValidationRequestPublisher validationRequestPublisher,
			TransactionSynchronizationProxy transactionSynchronizationProxy) {
		this.gridDao = gridDao;
		this.publisher = publisher;
		this.validationRequestPublisher = validationRequestPublisher;
		this.transactionSynchronizationProxy = transactionSynchronizationProxy;
	}

	@WriteTransaction
	@Override
	public GridReplica createReplica(Long userId, String sessionId, boolean isAgent, EventSource source) {
		ValidateArgument.required(userId, "userId");
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(source, "source");
		return gridDao.createReplica(userId, sessionId, isAgent, source);
	}

	@WriteTransaction
	@Override
	public GridReplica createReplicaAndConnect(Long userId, String sessionId, boolean isAgent, EventSource source) {
		GridReplica replica = createReplica(userId, sessionId, isAgent, source);
		publishConnectEvent(userId, sessionId, replica.getReplicaId(), source);
		return replica;
	}

	void publishConnectEvent(Long userId, String sessionId, Long replicaId, EventSource source) {
		ValidateArgument.required(userId, "userId");
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		ValidateArgument.required(source, "source");
		publisher.publishEventAfterCommit(
				new EventContext(EventType.CONNECT, source, UUID.randomUUID().toString()),
				JsonRxMessageType.Notification, "connection",
				new Connection().setGridSessionId(GridUtils.gridSessionIdAsLong(sessionId))
						.setReplicaId(replicaId).setUserId(userId));
	}

	@Override
	public void publishSchemaChangedEvent(String sessionId) {
		ValidateArgument.required(sessionId, "sessionId");
		if (transactionSynchronizationProxy.isSynchronizationActive()) {
			transactionSynchronizationProxy.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					validationRequestPublisher.publish(GridValidationRequest.schemaChanged(sessionId));
				}
			});
		} else {
			validationRequestPublisher.publish(GridValidationRequest.schemaChanged(sessionId));
		}
	}
}
