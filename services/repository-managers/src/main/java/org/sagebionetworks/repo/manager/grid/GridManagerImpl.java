package org.sagebionetworks.repo.manager.grid;

import static org.sagebionetworks.repo.manager.file.FileHandleManagerImpl.PRESIGNED_URL_EXPIRE_TIME_MS;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.aws.SynapseS3Client;
import org.sagebionetworks.repo.manager.agent.handler.grid.SetValueProcessorFactory;
import org.sagebionetworks.repo.manager.config.WebsocketApi;
import org.sagebionetworks.repo.manager.grid.create.CreateGridHandler;
import org.sagebionetworks.repo.manager.grid.create.CreateGridHandlerResult;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaConnectionManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaSnapshotManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.IntendedChangePublisher;
import org.sagebionetworks.repo.manager.grid.PatchFileStore.PatchFileHeader;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.PatchBuilderPublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.UpdateRowChange;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.Column;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.GridHeader;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowView;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.GridReplicaViewManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.QueryElement;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.filter.FilterElement;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.filter.FilterTranslation;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.dao.asynch.AsyncJobProgressCallback;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.dbo.grid.GridSource;
import org.sagebionetworks.repo.model.grid.CreateGridPresignedUrlRequest;
import org.sagebionetworks.repo.model.grid.CreateGridPresignedUrlResponse;
import org.sagebionetworks.repo.model.grid.CreateGridRequest;
import org.sagebionetworks.repo.model.grid.CreateGridResponse;
import org.sagebionetworks.repo.model.grid.CreateReplicaRequest;
import org.sagebionetworks.repo.model.grid.CreateReplicaResponse;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.GridQueryJobRequest;
import org.sagebionetworks.repo.model.grid.GridQueryJobResponse;
import org.sagebionetworks.repo.model.grid.GridReplica;
import org.sagebionetworks.repo.model.grid.GridReplicaInfo;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.GridSnapshot;
import org.sagebionetworks.repo.model.grid.GridUpdateJobRequest;
import org.sagebionetworks.repo.model.grid.GridUpdateJobResponse;
import org.sagebionetworks.repo.model.grid.GridUtils;
import org.sagebionetworks.repo.model.grid.ListGridReplicasRequest;
import org.sagebionetworks.repo.model.grid.ListGridReplicasResponse;
import org.sagebionetworks.repo.model.grid.ListGridSessionsRequest;
import org.sagebionetworks.repo.model.grid.ListGridSessionsResponse;
import org.sagebionetworks.repo.model.grid.PatchInfo;
import org.sagebionetworks.repo.model.grid.RequestOrigin;
import org.sagebionetworks.repo.model.grid.internal.Connection;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.repo.model.grid.query.QueryRequest;
import org.sagebionetworks.repo.model.grid.query.result.QueryResult;
import org.sagebionetworks.repo.model.grid.query.result.Row;
import org.sagebionetworks.repo.model.grid.update.GridUpdateResponse;
import org.sagebionetworks.repo.model.grid.update.SetValue;
import org.sagebionetworks.repo.model.grid.update.Update;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.model.message.ChangeType;
import org.sagebionetworks.repo.model.message.TransactionSynchronizationProxy;
import org.sagebionetworks.repo.model.message.TransactionalMessenger;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.ValidateArgument;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;

import com.amazonaws.HttpMethod;
import com.amazonaws.services.s3.model.GeneratePresignedUrlRequest;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.apigatewaymanagementapi.ApiGatewayManagementApiAsyncClient;
import software.amazon.awssdk.services.apigatewaymanagementapi.model.DeleteConnectionRequest;
import software.amazon.awssdk.services.apigatewaymanagementapi.model.GoneException;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4FamilyHttpSigner.AuthLocation;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.SignRequest;
import software.amazon.awssdk.http.auth.spi.signer.SignedRequest;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Service
public class GridManagerImpl implements GridManager {

	private static final Logger log = LogManager.getLogger(GridManagerImpl.class);

	public static final String GRID_REPLICA_NOT_FOUND = "Grid replica not found.";
	public static final String GRID_SESSION_NOT_FOUND = "Grid session not found.";

	private final AwsCredentialsProvider awsCredentialsProvider;
	private final WebsocketApi websocketApi;
	private final GridDao gridDao;
	private final String gridSnapshotBucket;
	private final String gridPatchBucket;
	private final S3Client s3Client;
	private final SynapseS3Client synapseS3Client;
	private final List<CreateGridHandler> createGridHandlers;
	private final GridAuthorizationManager gridAuthorizationManager;
	private final UserManager userManager;
	private final ApiGatewayManagementApiAsyncClient apiGatewayManagmentClient;
	private final SnapshotStore snapshotStore;
	private final TransactionalMessenger transactionalMessenger;
	private final GridReplicaViewManager gridReplicaViewManager;
	private final PatchBuilderPublisher patchBuilderPublisher;
	private final SetValueProcessorFactory setValueProcessorFactory;
	private final GridReplicaConnectionManager gridReplicaConnectionManager;
	private final TransactionSynchronizationProxy transactionSynchronizationProxy;
	private final GridReplicaSnapshotManager snapshotManager;
	private final Clock clock;
	private final PatchFileStore patchFileStore;

	@Autowired
	public GridManagerImpl(AwsCredentialsProvider awsCredentialsProvider, WebsocketApi websocketApi, GridDao gridDao,
	   StackConfiguration config, S3Client s3Client, SynapseS3Client synapseS3Client,
	   List<CreateGridHandler> createHandlers, GridAuthorizationManager gridAuthorizationManager, UserManager userManager,
	   ApiGatewayManagementApiAsyncClient apiGatewayManagmentClient, SnapshotStore snapshotStore,
	   TransactionalMessenger transactionalMessenger, GridReplicaViewManager gridReplicaViewManager,
	   PatchBuilderPublisher patchBuilderPublisher, SetValueProcessorFactory setValueProcessorFactory,
	   GridReplicaConnectionManager gridReplicaConnectionManager,
	   TransactionSynchronizationProxy transactionSynchronizationProxy, GridReplicaSnapshotManager snapshotManager,
	   Clock clock, PatchFileStore patchFileStore) {
		super();
		this.awsCredentialsProvider = awsCredentialsProvider;
		this.websocketApi = websocketApi;
		this.gridDao = gridDao;
		this.gridSnapshotBucket = String.format("%s.grid.snapshot.sagebase.org", config.getStack());
		this.gridPatchBucket = String.format("%s.grid.patch.sagebase.org", config.getStack());
		this.s3Client = s3Client;
		this.synapseS3Client = synapseS3Client;
		this.createGridHandlers = createHandlers;
		this.gridAuthorizationManager = gridAuthorizationManager;
		this.userManager = userManager;
		this.apiGatewayManagmentClient = apiGatewayManagmentClient;
		this.snapshotStore = snapshotStore;
		this.transactionalMessenger = transactionalMessenger;
		this.gridReplicaViewManager = gridReplicaViewManager;
		this.patchBuilderPublisher = patchBuilderPublisher;
		this.setValueProcessorFactory = setValueProcessorFactory;
		this.gridReplicaConnectionManager = gridReplicaConnectionManager;
		this.transactionSynchronizationProxy = transactionSynchronizationProxy;
		this.snapshotManager = snapshotManager;
		this.clock = clock;
		this.patchFileStore = patchFileStore;
	}

	@WriteTransaction
	@Override
	public CreateGridResponse createGrid(AsyncJobProgressCallback callback, UserInfo user, CreateGridRequest request) {
		ValidateArgument.required(callback, "callback");
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		ValidateArgument.requirement(request.getInitialQuery() == null || request.getRecordSetId() == null,
				"Cannot set both initialQuery and recordSetId.");

		Long ownerId = gridAuthorizationManager.validateGridOwner(user, request.getOwnerPrincipalId());
		request.setOwnerPrincipalId(ownerId.toString());

		CreateGridHandler handler = createGridHandlers.stream()
			.filter(h -> h.canCreate(request))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("Cannot find a handler for: " + request));
		
		CreateGridHandlerResult result = handler.createGrid(callback, user, request, snapshotStore);

		if (result == null || result.getGridSession() == null) {
			throw new IllegalStateException("Handler must provide a grid session");
		}

		GridSession session = result.getGridSession();

		gridDao.updateSessionBenefactorIds(session.getSessionId(), result.getBenefactorIds());

		if (session.getGridJsonSchema$Id() != null) {
			// establish the connection to be used the validation worker.
			gridReplicaConnectionManager.createReplicaAndConnect(user.getId(), session.getSessionId(), false,
					EventSource.VALIDATION);
		}
		
		// establish the connection to be used for jobs triggered by the user
		gridReplicaConnectionManager.createReplicaAndConnect(user.getId(), session.getSessionId(), false,
				EventSource.USER_SUPPORT);
		
		// Creating replicas modify the session ETAG, so we reload it from the database
		session = gridDao.getGridSession(session.getSessionId()).orElseThrow();
		
		return new CreateGridResponse().setGridSession(session);
	}

	/**
	 * If the grid owner is a team, the user must belong to the team, or the user must be the owner user.
	 * 
	 * @param user
	 * @param gridSessionId
	 */
	void validGridSessionAccess(UserInfo user, String gridSessionId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(gridSessionId, "gridSessionId");
		gridAuthorizationManager.hasGridSessionAccess(user, gridSessionId).checkAuthorizationOrElseThrow();
	}

	@Override
	public GridSession getGridSession(UserInfo user, String gridSessionId) {
		validGridSessionAccess(user, gridSessionId);
		return gridDao.getGridSession(gridSessionId).orElseThrow(() -> new NotFoundException(GRID_SESSION_NOT_FOUND));
	}

	@WriteTransaction
	@Override
	public CreateReplicaResponse createReplica(UserInfo user, CreateReplicaRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		boolean isAgent = false;
		EventSource soure = EventSource.WEBSOCKET;
		return createReplica(user, request.getGridSessionId(), isAgent, soure);
	}

	@WriteTransaction
	@Override
	public CreateReplicaResponse createReplica(UserInfo user, String gridSessionId, boolean isAgent,
			EventSource source) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(gridSessionId, "gridSessionId");
		ValidateArgument.required(source, "source");
		// User must have access to the session in order to create a replica
		validGridSessionAccess(user, gridSessionId);
		GridReplica replica = gridReplicaConnectionManager.createReplica(user.getId(), gridSessionId, isAgent, source);
		return new CreateReplicaResponse().setReplica(replica);
	}

	@Override
	public GridReplica getReplica(UserInfo user, String sessionId, Long replicaId) {
		ValidateArgument.required(replicaId, "replicaId");
		// User must have access to the session in order to create a replica
		validGridSessionAccess(user, sessionId);
		return gridDao.getGridReplica(sessionId, replicaId)
				.orElseThrow(() -> new NotFoundException(GRID_REPLICA_NOT_FOUND));
	}

	@Override
	public GridReplicaInfo getReplicaInfo(UserInfo user, String sessionId, Long replicaId) {
		ValidateArgument.required(replicaId, "replicaId");
		validGridSessionAccess(user, sessionId);
		return gridDao.getReplicaInfo(sessionId, replicaId)
				.orElseThrow(() -> new NotFoundException(GRID_REPLICA_NOT_FOUND));
	}

	/**
	 * Validate that the user created the replica.
	 * 
	 * @param user
	 * @param sesisonId
	 * @param replicaId
	 */
	void validateRepicaOwner(UserInfo user, String sesisonId, Long replicaId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(sesisonId, "gridSessionId");
		ValidateArgument.required(replicaId, "replicaId");

		Long replicaCreatedBy = gridDao.getReplicaCreatedBy(sesisonId, replicaId)
				.orElseThrow(() -> new NotFoundException(GRID_REPLICA_NOT_FOUND));
		if (!AuthorizationUtils.isUserCreatorOrAdmin(user, replicaCreatedBy.toString())) {
			throw new UnauthorizedException("You are not authorized to access this resource.");
		}
	}

	@Override
	public CreateGridPresignedUrlResponse createWebsocketPresignedUrl(UserInfo user,
			CreateGridPresignedUrlRequest request) {
		ValidateArgument.required(request, "request");

		validateRepicaOwner(user, request.getGridSessionId(), request.getReplicaId());

		Long longSessionId = GridUtils.gridSessionIdAsLong(request.getGridSessionId());

		AwsV4HttpSigner signer = AwsV4HttpSigner.create();
		String startUrl = String.format(
				"https://%s.execute-api.us-east-1.amazonaws.com/%s/?gridSessionId=%s&replicaId=%d&userId=%d",
				websocketApi.getApiId(), websocketApi.getStageName(), longSessionId, request.getReplicaId(),
				user.getId());
		SdkHttpRequest httpRequest = SdkHttpRequest.builder().uri(startUrl).method(SdkHttpMethod.GET).build();

		SignedRequest signedRequest = signer.sign(SignRequest.builder(awsCredentialsProvider.resolveCredentials())
				.request(httpRequest).putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, "execute-api")
				.putProperty(AwsV4HttpSigner.REGION_NAME, Region.US_EAST_1.toString())
				.putProperty(AwsV4HttpSigner.AUTH_LOCATION, AuthLocation.QUERY_STRING)
				.putProperty(AwsV4HttpSigner.EXPIRATION_DURATION, Duration.ofMinutes(15)).build());

		String url = signedRequest.request().getUri().toString();
		StringBuilder builder = new StringBuilder("wss").append(url.substring(5, url.length()));
		return new CreateGridPresignedUrlResponse().setPresignedUrl(builder.toString());
	}

	@WriteTransaction
	@Override
	public void createReplicaConnection(UserInfo user, EventContext context, Connection connection) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(context, "context");
		ValidateArgument.required(connection, "connection");

		if (!EventType.CONNECT.equals(context.getEventType())) {
			throw new UnauthorizedException("Invalid request");
		}
		String sessionIdAsString = GridUtils.gridSessionIdAsString(connection.getGridSessionId());
		validateRepicaOwner(user, sessionIdAsString, connection.getReplicaId());
		gridDao.createConnection(new GridConnectionInfo().setConnectionId(context.getConnectionId())
				.setCreatedBy(user.getId()).setReplicaId(connection.getReplicaId()).setSessionId(sessionIdAsString)
				.setSource(context.getEventSource()));
	}

	@WriteTransaction
	@Override
	public void removeReplicatConnection(EventType type, String connectionId) {
		ValidateArgument.required(type, "type");
		if (!EventType.DISCONNECT.equals(type)) {
			throw new UnauthorizedException("Invalid request");
		}
		removeReplicaConnection(connectionId);
	}

	@Override
	public void removeReplicaConnection(String connectionId) {
		ValidateArgument.required(connectionId, "connectionId");
		gridDao.removeConnection(connectionId);
	}

	@Override
	public void updateSessionBenefactorIds(String sessionId, Set<Long> benefactorIds) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(benefactorIds, "benefactorIds");
		gridDao.updateSessionBenefactorIds(sessionId, benefactorIds);
		evictUnauthorizedConnections(sessionId);
	}

	@WriteTransaction
	@Override
	public void updateSourceEntityVersion(String sessionId, Long sourceVersion) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(sourceVersion, "sourceVersion");
		gridDao.updateSourceEntityVersion(sessionId, sourceVersion);
	}

	@WriteTransaction
	@Override
	public void updateSessionSchemaId(String sessionId, String schemaId) {
		ValidateArgument.required(sessionId, "sessionId");
		GridSession existingSession = gridDao.getGridSession(sessionId)
				.orElseThrow(() -> new NotFoundException(GRID_SESSION_NOT_FOUND));
		gridDao.updateSessionSchemaId(sessionId, schemaId);
		if (schemaId != null) {
			if (existingSession.getGridJsonSchema$Id() == null) {
				ensureValidationReplica(existingSession);
			}
			// Publish event to invalidate current validation results. Versions of a schema
			// published without a semantic version share an $id even as their contents
			// change, so an unchanged $id is still republished.
			gridReplicaConnectionManager.publishSchemaChangedEvent(sessionId);
		}
	}

	/**
	 * The validation worker publishes its results through the session's VALIDATION
	 * replica, which is created with the session only if a schema was already bound
	 * then. A session that gains a schema later needs the replica created now. A
	 * session whose schema was unbound and is bound again still has the replica.
	 */
	void ensureValidationReplica(GridSession session) {
		// The replica is looked up rather than its connection, which is established
		// asynchronously and may still be pending. A replica saved before GRID_REPLICA
		// recorded its source (PLFM-10015) is found by its connection instead.
		if (gridDao.getSingletonReplica(session.getSessionId(), EventSource.VALIDATION).isPresent()
				|| gridDao.getSingletonConnection(session.getSessionId(), EventSource.VALIDATION).isPresent()) {
			return;
		}
		gridReplicaConnectionManager.createReplicaAndConnect(Long.parseLong(session.getStartedBy()),
				session.getSessionId(), false, EventSource.VALIDATION);
	}

	@Override
	public void evictUnauthorizedConnections(String sessionId) {
		ValidateArgument.required(sessionId, "sessionId");
		gridDao.listConnections(sessionId).stream()
				.filter(c -> EventSource.WEBSOCKET.equals(c.getSource()))
				.forEach(c -> {
					try {
						UserInfo user = userManager.getUserInfo(c.getCreatedBy());
						if (!gridAuthorizationManager.hasGridSessionAccess(user, sessionId).isAuthorized()) {
							deleteConnection(c.getConnectionId());
						}
					} catch (NotFoundException e) {
						// User no longer exists — force-close the stale connection
						deleteConnection(c.getConnectionId());
					}
				});
	}

	/**
	 * Force-closes a WebSocket connection via the AWS API Gateway management API.
	 * AWS fires the $disconnect route which triggers GridEventListener.onDisconnected()
	 * for cleanup. If the connection is already gone, removes it from the DB directly.
	 */
	private void deleteConnection(String connectionId) {
		try {
			apiGatewayManagmentClient.deleteConnection(
					DeleteConnectionRequest.builder().connectionId(connectionId).build())
					.join();
		} catch (Exception e) {
			Throwable cause = e.getCause() != null ? e.getCause() : e;
			if (cause instanceof GoneException) {
				// Connection already gone — clean up DB directly since $disconnect won't fire
				gridDao.removeConnection(connectionId);
			} else {
				// Unexpected error — log and continue since eviction is best-effort
				log.warn("Failed to delete WebSocket connection '{}' during eviction: {}", connectionId,
						cause.getMessage(), cause);
			}
		}
	}

	@Override
	public Optional<GridConnectionInfo> getSingletonConnection(String sessionId, EventSource source) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(source, "source");
		return gridDao.getSingletonConnection(sessionId, source);
	}
	
	@WriteTransaction
	@Override
	public boolean savePatch(EventContext context, LogicalTimestamp patchId, String body) {
		ValidateArgument.required(context, "context");
		ValidateArgument.required(patchId, "patchId");
		GridConnectionInfo thisCon = getConnectionInfo(context.getConnectionId());
		validatePatchReplica(patchId, thisCon);
		boolean isNew = savePatch(thisCon.getSessionId(), patchId, body);
		logDuplicateFromServerSideWriter(thisCon, patchId, isNew);
		return isNew;
	}

	@WriteTransaction
	@Override
	public boolean savePatchFile(EventContext context, String s3Key) {
		ValidateArgument.required(context, "context");
		ValidateArgument.required(s3Key, "s3Key");
		GridConnectionInfo thisCon = getConnectionInfo(context.getConnectionId());
		// A websocket client has no way to upload a patch file to the bucket until PLFM-10038.
		if (EventSource.WEBSOCKET.equals(thisCon.getSource())) {
			throw new UnauthorizedException("Only a server-side replica can register a patch file.");
		}
		if (!patchFileStore.isPatchKeyOf(s3Key, thisCon.getSessionId(), thisCon.getReplicaId())) {
			throw new UnauthorizedException("The patch file was not uploaded for this connection's replica.");
		}
		PatchFileHeader header = patchFileStore.readPatchHeader(s3Key);
		validatePatchSize(header.sizeBytes(), s3Key);
		LogicalTimestamp patchId = header.patchId();
		validatePatchReplica(patchId, thisCon);
		boolean isNew = registerPatch(thisCon.getSessionId(), patchId, s3Key, header.sizeBytes());
		logDuplicateFromServerSideWriter(thisCon, patchId, isNew);
		return isNew;
	}

	private static void logDuplicateFromServerSideWriter(GridConnectionInfo thisCon, LogicalTimestamp patchId,
			boolean isNew) {
		if (!isNew && !EventSource.WEBSOCKET.equals(thisCon.getSource())) {
			// Websocket clients resend patches after a reconnect, but a server-side writer issues each ID once
			// (PLFM-10043). A duplicate here means its patch was dropped, unless SQS delivered the message twice.
			log.warn("Dropped a duplicate patch: {}.{} from {} replica in session: {}", patchId.getReplicaId(),
					patchId.getSequenceNumber(), thisCon.getSource(), thisCon.getSessionId());
		}
	}

	@WriteTransaction
	@Override
	public boolean savePatch(String sessionId, LogicalTimestamp patchId, String body) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(patchId, "patchId");
		ValidateArgument.required(body, "body");
		String s3Key = String.format("%s.json", UUID.randomUUID().toString());
		byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
		s3Client.putObject(PutObjectRequest.builder().bucket(gridPatchBucket).key(s3Key).build(),
				RequestBody.fromBytes(bodyBytes));
		return registerPatch(sessionId, patchId, s3Key, bodyBytes.length);
	}

	private static void validatePatchReplica(LogicalTimestamp patchId, GridConnectionInfo connection) {
		if (!Objects.equals(patchId.getReplicaId(), connection.getReplicaId())) {
			throw new UnauthorizedException("Patch replicaId does not match the connection replicaId.");
		}
	}

	private static void validatePatchSize(long sizeBytes, String patchName) {
		ValidateArgument.requirement(sizeBytes <= PatchUtils.MAX_PATCH_BYTES,
				String.format("A patch must be at most %d bytes, but patch %s is %d bytes.", PatchUtils.MAX_PATCH_BYTES,
						patchName, sizeBytes));
	}

	private boolean registerPatch(String sessionId, LogicalTimestamp patchId, String s3Key, long sizeBytes) {
		boolean isNew = gridDao.savePatch(sessionId, patchId, s3Key, sizeBytes);
		if (isNew) {
			transactionalMessenger.sendMessageAfterCommit(
					GridUtils.gridSessionIdAsLong(sessionId).toString(), ObjectType.GRID_SESSION,
					ChangeType.UPDATE);
			requestSnapshotAfterCommit(sessionId);
		}
		return isNew;
	}

	/**
	 * Only a live patch save requests a snapshot (PLFM-10040). Migration copies patch rows and a new stack rebuilds
	 * its replicas by replaying change messages, so neither requests a snapshot that a later migration would orphan in
	 * the shared snapshot bucket. After commit, so the export sees the patch, and best effort, so a failed request
	 * never fails the save; the session's next patch requests again.
	 */
	private void requestSnapshotAfterCommit(String sessionId) {
		transactionSynchronizationProxy.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				try {
					snapshotManager.requestSnapshotIfNeeded(sessionId);
				} catch (RuntimeException e) {
					log.warn("Failed to request a snapshot of grid session " + sessionId, e);
				}
			}
		});
	}

	@Override
	public List<GridConnectionInfo> listActiveConnections(String connectionId) {
		ValidateArgument.required(connectionId, "connectionId");
		// Lookup the grid session for the provide connection Id.
		GridConnectionInfo thisCon = getConnectionInfo(connectionId);
		return gridDao.listConnections(thisCon.getSessionId());
	}

	/**
	 * The most bytes a sync reply may have, as the whole serialized websocket
	 * message: the API Gateway websocket message limit, less a margin.
	 */
	static final long PATCH_BATCH_BUDGET_BYTES = 127_000L;
	/**
	 * Bytes reserved for the '[4,&lt;requestId&gt;,' envelope and closing bracket
	 * around a reply's payload. The request ID is not known here.
	 */
	static final long RESPONSE_ENVELOPE_RESERVE_BYTES = 32L;
	/**
	 * The size counted for a patch saved without a recorded size, when budgeting
	 * the patch data a 'patch-urls' reply references.
	 */
	static final long UNKNOWN_PATCH_SIZE_ESTIMATE_BYTES = 128_000L;
	static final long PATCH_BATCH_CANDIDATE_LIMIT = PATCH_BATCH_BUDGET_BYTES / 10; // Assume minimum patch size of ~10B

	static final String RESPONSE_TYPE_PATCHES = "patches";
	static final String RESPONSE_TYPE_PATCH_URLS = "patch-urls";

	@Override
	public Optional<String> getNextSynchronizeResponse(EventContext context, List<LogicalTimestamp> clock) {
		// Always start a new replica with a snapshot
		boolean getSnapshot = clock == null || clock.isEmpty();

		if (getSnapshot) {
			Optional<URL> snapshotPresignedUrl = this.getLatestSnapshotPresignedUrl(context);
			if (snapshotPresignedUrl.isPresent()) {
				// Send the snapshot URL to the caller
				JSONObject messageBody = new JSONObject();
				messageBody.put("type", "snapshot");
				messageBody.put("body", snapshotPresignedUrl.get().toString());
				return Optional.of(messageBody.toString());
			}
		}

		// The replica already has data, or there is no snapshot. Send patches
		ValidateArgument.required(context, "context");
		GridConnectionInfo thisCon = getConnectionInfo(context.getConnectionId());
		String sessionId = thisCon.getSessionId();
		List<LogicalTimestamp> effectiveClock = clock != null ? clock : List.of();

		List<PatchInfo> missingPatches = gridDao.listMissingPatchInfoForClock(sessionId, effectiveClock, PATCH_BATCH_CANDIDATE_LIMIT);
		if (missingPatches.isEmpty()) {
			return Optional.empty();
		}
		// A reply holds one kind of patch. It ends at the first patch of the other kind, and the
		// replica's next sync continues from there, so the replica still applies patches in order.
		JSONObject response = new JSONObject();
		if (isInlinePatch(missingPatches.get(0))) {
			response.put("type", RESPONSE_TYPE_PATCHES);
			response.put("body", createMaxSizedPatchArray(sessionId, missingPatches));
		} else {
			response.put("type", RESPONSE_TYPE_PATCH_URLS);
			response.put("body", createPatchUrlArray(missingPatches));
		}
		return Optional.of(response.toString());
	}

	/**
	 * A patch travels inline when its recorded size is at most
	 * {@link PatchUtils#INLINE_PATCH_MAX_BYTES}. A patch without a recorded size
	 * travels by URL.
	 */
	static boolean isInlinePatch(PatchInfo patch) {
		return patch.getSizeBytes() != null && patch.getSizeBytes() <= PatchUtils.INLINE_PATCH_MAX_BYTES;
	}

	/**
	 * The bytes of a whole reply message with the given type and an empty body.
	 */
	static long emptyResponseBytes(String type) {
		return RESPONSE_ENVELOPE_RESERVE_BYTES
				+ utf8Length(new JSONObject().put("type", type).put("body", new JSONArray()).toString());
	}

	private static long utf8Length(String value) {
		return value.getBytes(StandardCharsets.UTF_8).length;
	}

	/**
	 * Build the body of a 'patches' reply from the leading run of inline
	 * candidates, stopping before the whole reply would exceed
	 * {@link #PATCH_BATCH_BUDGET_BYTES}. Always holds at least one patch.
	 */
	JSONArray createMaxSizedPatchArray(String sessionId, List<PatchInfo> candidatePatches) {
		long replyBytes = emptyResponseBytes(RESPONSE_TYPE_PATCHES);
		JSONArray arrayOfPatches = new JSONArray();

		for (PatchInfo candidate : candidatePatches) {
			if (!isInlinePatch(candidate)) {
				break;
			}
			// The stored size is checked first so a patch that cannot fit is not read from S3.
			if (arrayOfPatches.length() > 0 && replyBytes + candidate.getSizeBytes() + 1 > PATCH_BATCH_BUDGET_BYTES) {
				break;
			}
			Optional<JSONArray> body = getPatchBody(sessionId, candidate);
			if (body.isEmpty()) {
				break;
			}
			// The body is measured as it will be serialized in the reply, which can differ from its stored size.
			long addedBytes = utf8Length(body.get().toString()) + ((arrayOfPatches.length() == 0) ? 0 : 1);
			if (arrayOfPatches.length() > 0 && replyBytes + addedBytes > PATCH_BATCH_BUDGET_BYTES) {
				break;
			}
			arrayOfPatches.put(body.get());
			replyBytes += addedBytes;
		}

		return arrayOfPatches;
	}

	/**
	 * Build the body of a 'patch-urls' reply from the leading run of URL
	 * candidates: one {"id":[rep,seq],"url":...} entry per patch, with a presigned
	 * GET URL to the stored patch. The reply ends before it would exceed
	 * {@link #PATCH_BATCH_BUDGET_BYTES} or reference more than
	 * {@link PatchUtils#MAX_PATCH_BYTES} of patch data. Always holds at least one
	 * entry.
	 */
	JSONArray createPatchUrlArray(List<PatchInfo> candidatePatches) {
		long replyBytes = emptyResponseBytes(RESPONSE_TYPE_PATCH_URLS);
		long referencedBytes = 0;
		Date expiration = new Date(clock.currentTimeMillis() + PRESIGNED_URL_EXPIRE_TIME_MS);
		JSONArray entries = new JSONArray();

		for (PatchInfo candidate : candidatePatches) {
			if (isInlinePatch(candidate)) {
				break;
			}
			long patchBytes = candidate.getSizeBytes() != null ? candidate.getSizeBytes() : UNKNOWN_PATCH_SIZE_ESTIMATE_BYTES;
			if (entries.length() > 0 && referencedBytes + patchBytes > PatchUtils.MAX_PATCH_BYTES) {
				break;
			}
			throwIfExpired(candidate);
			String url = presignPatchGet(candidate, expiration).toString();
			JSONObject entry = new JSONObject()
					.put("id", LogicalTimestampCompactSerializable.serialize(candidate.getPatchId()))
					.put("url", url);
			long addedBytes = utf8Length(entry.toString()) + ((entries.length() == 0) ? 0 : 1);
			if (entries.length() > 0 && replyBytes + addedBytes > PATCH_BATCH_BUDGET_BYTES) {
				break;
			}
			entries.put(entry);
			replyBytes += addedBytes;
			referencedBytes += patchBytes;
		}
		log.info("Built a patch-urls reply with {} URLs referencing {} bytes, {} reply bytes; first signed URL length: {}",
				entries.length(), referencedBytes, replyBytes, entries.getJSONObject(0).getString("url").length());
		return entries;
	}

	private URL presignPatchGet(PatchInfo patch, Date expiration) {
		GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(gridPatchBucket, patch.getS3Key(), HttpMethod.GET);
		request.setExpiration(expiration);
		return synapseS3Client.generatePresignedUrl(request);
	}

	private void throwIfExpired(PatchInfo patch) {
		if (patch.getExpiresOn() != null && clock.currentTimeMillis() > patch.getExpiresOn().getTime()) {
			throw new NotFoundException("The requested patch has expired: " + patch.getPatchId());
		}
	}

	GridConnectionInfo getConnectionInfo(String connectionId) {
		return gridDao.getConnection(connectionId)
				.orElseThrow(() -> new NotFoundException("No Connection Found: " + connectionId));
	}

	@Override
	public Optional<JSONArray> getNextMissingPatch(EventContext context, List<LogicalTimestamp> clock) {
		ValidateArgument.required(context, "context");
		ValidateArgument.required(clock, "clock");
		GridConnectionInfo thisCon = getConnectionInfo(context.getConnectionId());
		// Get the first patch ID that this clock is missing.
		List<PatchInfo> missing = gridDao.listMissingPatchInfoForClock(thisCon.getSessionId(), clock, 1);
		if (missing.isEmpty()) {
			return Optional.empty();
		}
		PatchInfo nextPatch = missing.get(0);

		return getPatchBody(thisCon.getSessionId(), nextPatch);
	}

	/**
	 * Get the body of a patch for the given patch ID.
	 * 
	 * @param sessionId
	 * @param patch
	 * @return
	 */
	Optional<JSONArray> getPatchBody(String sessionId, PatchInfo patch) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(patch, "patch");
		throwIfExpired(patch);

		return Optional.of(s3Client
				.getObjectAsBytes(GetObjectRequest.builder().bucket(gridPatchBucket).key(patch.getS3Key()).build())
				.asString(StandardCharsets.UTF_8)).map(JSONArray::new);
	}

	@Override
	public Optional<URL> getLatestSnapshotPresignedUrl(EventContext context) {
		ValidateArgument.required(context, "context");
		GridConnectionInfo thisCon = getConnectionInfo(context.getConnectionId());

		Optional<GridSnapshot> snapshot = gridDao.getLatestSnapshot(thisCon.getSessionId());

		if (snapshot.isEmpty()) {
			return Optional.empty();
		}

		GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(gridSnapshotBucket, snapshot.get().getS3Key(), HttpMethod.GET);
		request.setExpiration(new Date(clock.currentTimeMillis() + PRESIGNED_URL_EXPIRE_TIME_MS));

		return Optional.of(synapseS3Client.generatePresignedUrl(request));
	}

	@Override
	public ListGridSessionsResponse listActiveGridSessions(UserInfo user, ListGridSessionsRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		AuthorizationUtils.disallowAnonymous(user);
		NextPageToken nextPageToken = new NextPageToken(request.getNextPageToken());
		List<GridSession> page = request.getSourceId() != null
				? gridDao.listActiveGridSession(user.getId(), request.getSourceId(), nextPageToken.getLimitForQuery(),
						nextPageToken.getOffset())
				: gridDao.listActiveGridSession(user.getId(), nextPageToken.getLimitForQuery(),
						nextPageToken.getOffset());
		return new ListGridSessionsResponse().setPage(page)
				.setNextPageToken(nextPageToken.getNextPageTokenForCurrentResults(page));
	}

	@Override
	public ListGridReplicasResponse listReplicas(UserInfo user, ListGridReplicasRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getGridSessionId(), "request.gridSessionId");
		validGridSessionAccess(user, request.getGridSessionId());
		NextPageToken nextPageToken = new NextPageToken(request.getNextPageToken());
		List<GridReplicaInfo> page = gridDao.listReplicas(request.getGridSessionId(), nextPageToken.getLimitForQuery(),
				nextPageToken.getOffset());
		return new ListGridReplicasResponse().setPage(page)
				.setNextPageToken(nextPageToken.getNextPageTokenForCurrentResults(page));
	}

	@Override
	public void deleteGridSession(UserInfo user, String sessionId) {
		// User must have access to the session in order to delete it.
		validGridSessionAccess(user, sessionId);
		gridDao.deleteGridSession(sessionId);
	}

	@Override
	public Optional<GridConnectionInfo> getConnectionInfoOptional(String connectionId) {
		return gridDao.getConnection(connectionId);
	}

	@Override
	public GridReplica createAgentReplica(UserInfo user, GridSession session) {
		return gridReplicaConnectionManager.createReplicaAndConnect(user.getId(), session.getSessionId(), true, EventSource.AGENT);
	}

	@Override
	public Optional<GridConnectionInfo> getConnection(String gridSessionId, Long agentsReplicaId) {
		return gridDao.getConnection(gridSessionId, agentsReplicaId);
	}

	@Override
	public Optional<GridSource> getSessionSource(String sessionId) {
		return gridDao.getSessionSource(sessionId);
	}

	@WriteTransaction
	@Override
	public long backfillGridSessionChanges() {
		long count = 0;
		long offset = 0;
		long limit = 100;
		List<String> sessionIds;
		while (!(sessionIds = gridDao.listAllSessionIds(limit, offset)).isEmpty()) {
			for (String sessionId : sessionIds) {
				transactionalMessenger.sendMessageAfterCommit(
						GridUtils.gridSessionIdAsLong(sessionId).toString(), ObjectType.GRID_SESSION,
						ChangeType.UPDATE);
				count++;
			}
			offset += limit;
		}
		return count;
	}

	static final long DEFAULT_QUERY_LIMIT = 100L;

	@Override
	public GridQueryJobResponse queryGrid(UserInfo user, GridQueryJobRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getSessionId(), "request.sessionId");
		ValidateArgument.required(request.getReplicaId(), "request.replicaId");
		ValidateArgument.required(request.getQueryRequest(), "request.queryRequest");
		ValidateArgument.required(request.getQueryRequest().getQuery(), "request.queryRequest.query");
		String sessionId = request.getSessionId();
		Long replicaId = request.getReplicaId();
		QueryRequest queryRequest = request.getQueryRequest();
		if (queryRequest.getQuery().getLimit() == null) {
			queryRequest.getQuery().setLimit(DEFAULT_QUERY_LIMIT);
		}
		validGridSessionAccess(user, sessionId);
		validateRepicaOwner(user, sessionId, replicaId);
		GridConnectionInfo internalConnection = gridDao.getSingletonConnection(sessionId, EventSource.INTERNAL)
				.orElseThrow(() -> new RecoverableMessageException("No internal connection exists for this grid session."));
		GridHeader header = gridReplicaViewManager
				.readHeader(sessionId, internalConnection.getReplicaId(), replicaId)
				.orElseThrow(() -> new RecoverableMessageException("Grid session does not exist."));
		QueryResult queryResult = gridReplicaViewManager.querySinglePageAsQueryResult(header,
				new QueryElement(queryRequest.getQuery()));
		return new GridQueryJobResponse().setQueryResult(queryResult);
	}

	@Override
	public long executeGridUpdate(GridHeader header, GridConnectionInfo publishingConnection,
			JSONObject rawUpdate) throws Exception {
		return executeGridUpdateInternal(header, publishingConnection, rawUpdate, false).count();
	}

	private record UpdateResult(Long count, List<Row> preview) {}

	private UpdateResult executeGridUpdateInternal(GridHeader header, GridConnectionInfo publishingConnection,
			JSONObject rawUpdate, boolean isPreview) throws Exception {
		Update update = JDOSecondaryPropertyUtils.createEntityFromJSONObject(rawUpdate, Update.class);
		if (isPreview) {
			// A preview is always bounded: cap at 10 rows, honoring a smaller caller-supplied limit.
			Long limit = update.getLimit();
			update.setLimit(limit == null ? 10L : Math.min(10L, limit));
		}
		JSONArray rawSetValueArray = rawUpdate.getJSONArray("set");
		List<SetValue> set = update.getSet();
		List<FilterElement> filters = update.getFilters() == null ? Collections.emptyList()
				: update.getFilters().stream().map(FilterTranslation::translate).collect(Collectors.toList());
		Map<String, Integer> indexByName = header.getOrderedColumns().stream()
				.collect(Collectors.toMap(Column::getName, Column::getVectorIndex));
		Integer[] indexArray = set.stream().map(s -> {
			Integer idx = indexByName.get(s.getColumnName());
			if (idx == null) {
				throw new IllegalArgumentException("Column name: " + s.getColumnName() + " not found.");
			}
			return idx;
		}).toArray(Integer[]::new);

		long updateCount = 0;
		List<Row> preview = new ArrayList<>();
		Iterator<RowView> rows = gridReplicaViewManager.getQueryIterator(header,
				new QueryElement().setWhere(filters).setLimit(update.getLimit()));
		try (IntendedChangePublisher icp = new IntendedChangePublisher(publishingConnection,
				header.getClockSequenceMaximum(), patchBuilderPublisher)) {
			while (rows.hasNext()) {
				List<ConValue> updates = new ArrayList<>();
				List<Integer> finalIndex = new ArrayList<>();
				RowView row = rows.next();
				JSONObject rowPreviewObject = isPreview
						? new JSONObject(row.getRowObject().getData().getRowJsonDocument().toString())
						: null;
				for (int i = 0; i < set.size(); i++) {
					JSONObject rawSetValue = rawSetValueArray.optJSONObject(i);
					Optional<ConValue> op = setValueProcessorFactory.createConValue(row, set.get(i), rawSetValue);
					if (op.isPresent()) {
						ConValue con = op.get();
						finalIndex.add(indexArray[i]);
						updates.add(con);
						if (isPreview) {
							String key = set.get(i).getColumnName();
							if (ConType.NULL.equals(con.getType())) {
								rowPreviewObject.put(key, JSONObject.NULL);
							} else if (ConType.UNDEFINED.equals(con.getType())) {
								rowPreviewObject.remove(key);
							} else {
								rowPreviewObject.put(key, con.getValue());
							}
						}
					}
				}
				if (!updates.isEmpty()) {
					if (isPreview) {
						preview.add(new Row().setRowId(row.getRowId()).setData(rowPreviewObject));
					} else {
						icp.publish(new UpdateRowChange(row.getRowObject().getData().getVectorId(), updates,
								finalIndex.toArray(new Integer[finalIndex.size()])));
					}
					updateCount++;
				}
			}
		}
		return new UpdateResult(updateCount, preview);
	}
	
	@Override
	public List<Row> executeGridUpdatePreview(GridHeader header, GridConnectionInfo publishingConnection,
			JSONObject rawUpdate) throws Exception {
		return executeGridUpdateInternal(header, publishingConnection, rawUpdate, true).preview();
	}

	@WriteTransaction
	@Override
	public GridConnectionInfo getOrCreateApiConnection(UserInfo user, String sessionId, Long replicaId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		validGridSessionAccess(user, sessionId);
		validateRepicaOwner(user, sessionId, replicaId);
		return getOrCreateConnection(sessionId, replicaId, user.getId(), EventSource.API);
	}

	@WriteTransaction
	@Override
	public GridUpdateJobResponse updateGrid(UserInfo user, GridUpdateJobRequest request,
			GridConnectionInfo publishingConnection) throws Exception {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getSessionId(), "request.sessionId");
		ValidateArgument.required(request.getReplicaId(), "request.replicaId");
		ValidateArgument.required(request.getUpdateRequest(), "request.updateRequest");
		ValidateArgument.required(request.getUpdateRequest().getUpdate(), "request.updateRequest.update");
		ValidateArgument.required(request.getUpdateRequest().getUpdate().getBatch(),
				"request.updateRequest.update.batch");
		ValidateArgument.required(publishingConnection, "publishingConnection");
		String sessionId = request.getSessionId();
		Long replicaId = request.getReplicaId();
		validGridSessionAccess(user, sessionId);
		validateRepicaOwner(user, sessionId, replicaId);
		GridConnectionInfo internalConnection = gridDao.getSingletonConnection(sessionId, EventSource.INTERNAL)
				.orElseThrow(() -> new RecoverableMessageException("No internal connection exists for this grid session."));
		GridHeader header = gridReplicaViewManager
				.readHeader(sessionId, internalConnection.getReplicaId(), replicaId)
				.orElseThrow(() -> new RecoverableMessageException("Grid session does not exist."));
		// Re-serialize to JSON so that the existing raw-JSON processing logic in
		// executeGridUpdate can distinguish absent vs. null in LiteralSetValue.value.
		String updateRequestJson = JDOSecondaryPropertyUtils.createJSONFromObject(request.getUpdateRequest());
		JSONArray updateBatch = new JSONObject(updateRequestJson).getJSONObject("update").getJSONArray("batch");
		List<Long> updateCounts = new ArrayList<>();
		for (int i = 0; i < updateBatch.length(); i++) {
			updateCounts.add(executeGridUpdate(header, publishingConnection, updateBatch.getJSONObject(i)));
		}
		GridUpdateResponse updateResponse = new GridUpdateResponse()
				.setUpdateResults(updateCounts)
				.setTotalRowsUpdated(updateCounts.stream().mapToLong(Long::longValue).sum());
		return new GridUpdateJobResponse().setUpdateResponse(updateResponse);
	}

	@WriteTransaction
	@Override
	public GridConnectionInfo getOrCreateUserConnection(String sessionId, UserInfo user, EventSource source) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(user, "user");
		ValidateArgument.required(source, "source");
		ValidateArgument.requirement(!source.isSingleton()
				&& RequestOrigin.USER.equals(source.getRequestOrigin()),
				"The source must be a non-singleton, user-origin EventSource.");
		return gridDao.getUserConnection(sessionId, user.getId(), source).orElseGet(() -> {
			GridReplica replica = gridReplicaConnectionManager.createReplica(user.getId(), sessionId, false, source);
			return getOrCreateConnection(sessionId, replica.getReplicaId(), user.getId(), source);
		});
	}

	GridConnectionInfo getOrCreateConnection(String sessionId, Long replicaId, Long userId,
			EventSource source) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		ValidateArgument.required(userId, "userId");
		ValidateArgument.required(source, "source");
		return gridDao.getConnection(sessionId, replicaId).orElseGet(() -> {
			gridDao.createConnection(new GridConnectionInfo()
					.setConnectionId(UUID.randomUUID().toString())
					.setSessionId(sessionId)
					.setReplicaId(replicaId)
					.setCreatedBy(userId)
					.setSource(source));
			return gridDao.getConnection(sessionId, replicaId)
					.orElseThrow(() -> new IllegalStateException("Failed to create connection."));
		});
	}
}
