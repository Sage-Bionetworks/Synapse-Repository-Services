package org.sagebionetworks.repo.manager.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.sagebionetworks.repo.manager.file.FileHandleManagerImpl.PRESIGNED_URL_EXPIRE_TIME_MS;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.aws.SynapseS3Client;
import org.sagebionetworks.repo.manager.agent.handler.grid.SetValueProcessorFactory;
import org.sagebionetworks.repo.manager.config.WebsocketApi;
import org.sagebionetworks.repo.manager.grid.create.CreateGridHandler;
import org.sagebionetworks.repo.manager.grid.create.CreateGridHandlerResult;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaConnectionManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaSnapshotManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.ChangeSetCapture;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.ChangeSetCapture.ChangeSet;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.UpdateRowChange;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.PatchBuilderPublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.Column;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.GridHeader;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowData;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowObject;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowView;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.GridReplicaViewManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.QueryElement;
import org.sagebionetworks.repo.manager.table.RowHandlerProvider;
import org.sagebionetworks.repo.manager.table.TableQueryManager;
import org.sagebionetworks.repo.model.RecordSet;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.dao.asynch.AsyncJobProgressCallback;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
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
import org.sagebionetworks.repo.model.grid.GridReplicaType;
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
import org.sagebionetworks.repo.model.grid.internal.Connection;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.query.QueryRequest;
import org.sagebionetworks.repo.model.grid.query.result.QueryResult;
import org.sagebionetworks.repo.model.grid.query.result.Row;
import org.sagebionetworks.repo.model.grid.update.GridUpdateRequest;
import org.sagebionetworks.repo.model.grid.update.LiteralSetValue;
import org.sagebionetworks.repo.model.grid.update.Update;
import org.sagebionetworks.repo.model.grid.update.UpdateBatch;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.model.message.TransactionSynchronizationProxy;
import org.sagebionetworks.repo.model.table.Query;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.springframework.transaction.support.TransactionSynchronization;

import com.amazonaws.HttpMethod;
import com.amazonaws.services.s3.model.GeneratePresignedUrlRequest;
import au.com.bytecode.opencsv.CSVReader;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.apigatewaymanagementapi.model.DeleteConnectionRequest;
import software.amazon.awssdk.services.apigatewaymanagementapi.model.DeleteConnectionResponse;
import software.amazon.awssdk.services.apigatewaymanagementapi.model.GoneException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@ExtendWith(MockitoExtension.class)
public class GridManagerUnitTest {

	private static final long NOW = 1_700_000_000_000L;

	@Mock
	private GridDao mockGridDao;

	@Mock
	private AwsCredentialsProvider mockCredentialsProvider;

	@Mock
	private WebsocketApi mockWebsocketApi;

	@Mock
	private StackConfiguration mockConfig;

	@Mock
	private S3Client mockS3Client;

	@Mock
	private SynapseS3Client mockSynapseS3Client;

	@Mock
	private UserInfo mockUser;

	@Mock
	private TableQueryManager mockQueryManager;

	@Mock
	private AsyncJobProgressCallback mockCallback;

	@Mock
	private GridAuthorizationManager mockGridAuthManager;

	@Mock
	private org.sagebionetworks.repo.manager.UserManager mockUserManager;

	@Mock
	private software.amazon.awssdk.services.apigatewaymanagementapi.ApiGatewayManagementApiAsyncClient mockApiGatewayClient;

	@Mock
	private SnapshotStore mockSnapshotStore;

	@Mock
	private org.sagebionetworks.repo.model.message.TransactionalMessenger mockTransactionalMessenger;

	@Captor
	private ArgumentCaptor<PutObjectRequest> putCaptor;

	@Captor
	private ArgumentCaptor<RequestBody> bodyCaptor;

	@Captor
	private ArgumentCaptor<GetObjectRequest> getObjectRequestCaptor;

	@Captor
	private ArgumentCaptor<RowHandlerProvider> rowHandlerProviderCaptor;
	@Captor
	private ArgumentCaptor<String> patchCaptor;
	
	@Captor
	private ArgumentCaptor<EventContext> eventContextCaptor;

	private GridManagerImpl gridManager;

	private Long userId;
	private String gridSessionId;
	private Long gridSessionIdLong;
	private EventSource eventSource;
	private boolean isAgent;
	private CreateReplicaRequest createReplicaRequest;
	private Long replicaId;
	private GridReplica replica;
	private CreateGridPresignedUrlRequest createGridPresignedUrlRequest;
	private EventContext eventContext;
	private String connectionId;
	private LogicalTimestamp patchId;
	private PatchInfo patchInfo;

	private JSONArray patchBody;
	private List<LogicalTimestamp> clock;
	private Query query;
	private String tableId;
	private ListGridSessionsRequest listGridSessionRequest;
	private GridSession gridSession;
	private List<GridSession> gridSessions;

	private RecordSet recordSet;

	@Mock
	private CSVReader mockCsvReader;
	
	@Mock
	private PatchRowHandler mockRowHandler;
	@Mock
	private CreateGridHandler mockCreateGridHandler;

	@Mock
	private GridReplicaViewManager mockGridReplicaViewManager;

	@Mock
	private PatchBuilderPublisher mockPatchBuilderPublisher;

	@Mock
	private PatchFileStore mockPatchFileStore;

	@Mock
	private SetValueProcessorFactory mockSetValueProcessorFactory;

	@Mock
	private GridReplicaConnectionManager mockGridReplicaConnectionManager;

	@Mock
	private TransactionSynchronizationProxy mockTransactionSynchronizationProxy;

	@Mock
	private GridReplicaSnapshotManager mockSnapshotManager;

	@Mock
	private Clock mockClock;

	@Captor
	private ArgumentCaptor<TransactionSynchronization> synchronizationCaptor;

	@BeforeEach
	public void before() {
		userId = 123L;
		gridSessionIdLong = 456L;
		gridSessionId = GridUtils.gridSessionIdAsString(gridSessionIdLong);
		eventSource = EventSource.WEBSOCKET;
		isAgent = false;
		createReplicaRequest = new CreateReplicaRequest().setGridSessionId(gridSessionId);
		replicaId = 88L;
		replica = new GridReplica().setReplicaId(replicaId);
		createGridPresignedUrlRequest = new CreateGridPresignedUrlRequest().setGridSessionId(gridSessionId)
				.setReplicaId(replicaId);
		connectionId = "con444=";
		eventContext = new EventContext(EventType.CONNECT, eventSource, connectionId);
		patchId = new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(777L);
		patchBody = new JSONArray("[[[66537,1]],[0]]");

		when(mockConfig.getStack()).thenReturn("dev");
		gridManager = new GridManagerImpl(mockCredentialsProvider, mockWebsocketApi, mockGridDao, mockConfig,
			mockS3Client, mockSynapseS3Client, List.of(mockCreateGridHandler),
			mockGridAuthManager, mockUserManager, mockApiGatewayClient, mockSnapshotStore,
			mockTransactionalMessenger, mockGridReplicaViewManager, mockPatchBuilderPublisher, mockSetValueProcessorFactory,
			mockGridReplicaConnectionManager, mockTransactionSynchronizationProxy, mockSnapshotManager, mockClock,
			mockPatchFileStore
		);
		
		gridManager = Mockito.spy(gridManager);
		clock = List.of(patchId);
		query = new Query().setSql("select * from syn123").setIncludeEntityEtag(false);
		tableId = "syn999";

		listGridSessionRequest = new ListGridSessionsRequest().setSourceId(tableId);
		gridSession = new GridSession();
		gridSessions = List.of(gridSession);
		recordSet = new RecordSet().setId("987");

		Timestamp expires = new Timestamp(NOW + 1001L);
		patchInfo = new PatchInfo().setPatchId(patchId).setS3Key("akey").setExpiresOn(expires);
	}

	@Test
	public void testCreateGrid() {
		when(mockUser.getId()).thenReturn(userId);
		CreateGridRequest request = new CreateGridRequest().setOwnerPrincipalId(null);
		when(mockGridAuthManager.validateGridOwner(mockUser, null)).thenReturn(userId);
		when(mockCreateGridHandler.canCreate(request)).thenReturn(true);

		GridSession expected = new GridSession().setSessionId(gridSessionId);

		when(mockCreateGridHandler.createGrid(mockCallback, mockUser, request, mockSnapshotStore))
				.thenReturn(new CreateGridHandlerResult().setGridSession(expected));

		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		CreateGridResponse result = gridManager.createGrid(mockCallback, mockUser, request);
		assertNotNull(result);
		assertEquals(expected, result.getGridSession());

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, Collections.emptySet());
		verifyConnectionEvent(EventSource.USER_SUPPORT);

		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testCreateGridWithTeamOwner() {
		when(mockUser.getId()).thenReturn(userId);
		CreateGridRequest request = new CreateGridRequest().setOwnerPrincipalId("456");
		when(mockGridAuthManager.validateGridOwner(mockUser, "456")).thenReturn(456L);
		when(mockCreateGridHandler.canCreate(request)).thenReturn(true);

		GridSession expected = new GridSession().setSessionId(gridSessionId);

		when(mockCreateGridHandler.createGrid(mockCallback, mockUser, request, mockSnapshotStore))
				.thenReturn(new CreateGridHandlerResult().setGridSession(expected));

		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		CreateGridResponse result = gridManager.createGrid(mockCallback, mockUser, request);
		assertNotNull(result);
		assertEquals(expected, result.getGridSession());

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, Collections.emptySet());
		verifyConnectionEvent(EventSource.USER_SUPPORT);

		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testCreateGridStoresBenefactorIds() {
		Set<Long> benefactorIds = Set.of(111L, 222L);
		when(mockUser.getId()).thenReturn(userId);
		CreateGridRequest request = new CreateGridRequest().setOwnerPrincipalId(null);
		when(mockGridAuthManager.validateGridOwner(mockUser, null)).thenReturn(userId);
		when(mockCreateGridHandler.canCreate(request)).thenReturn(true);

		GridSession expected = new GridSession().setSessionId(gridSessionId);
		when(mockCreateGridHandler.createGrid(mockCallback, mockUser, request, mockSnapshotStore))
				.thenReturn(new CreateGridHandlerResult().setGridSession(expected)
						.setBenefactorIds(benefactorIds));
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		gridManager.createGrid(mockCallback, mockUser, request);

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, benefactorIds);
	}
	
	
	@Test
	public void testCreateGridWithSchema() {
		when(mockUser.getId()).thenReturn(userId);
		CreateGridRequest request = new CreateGridRequest();
		when(mockCreateGridHandler.canCreate(request)).thenReturn(true);
		when(mockGridAuthManager.validateGridOwner(mockUser, null)).thenReturn(userId);

		GridSession expected = new GridSession().setSessionId(gridSessionId).setGridJsonSchema$Id("someSchemaId");
		when(mockCreateGridHandler.createGrid(mockCallback, mockUser, request, mockSnapshotStore))
				.thenReturn(new CreateGridHandlerResult().setGridSession(expected));
		
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		CreateGridResponse result = gridManager.createGrid(mockCallback, mockUser, request);

		assertEquals(expected, result.getGridSession());

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, Collections.emptySet());
		verifyConnectionEvent(EventSource.VALIDATION);
		verifyConnectionEvent(EventSource.USER_SUPPORT);

		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testCreateGridWithNoReplica() {
		when(mockUser.getId()).thenReturn(userId);
		CreateGridRequest request = new CreateGridRequest();
		when(mockCreateGridHandler.canCreate(request)).thenReturn(true);

		GridSession expected = new GridSession().setSessionId(gridSessionId);
		when(mockCreateGridHandler.createGrid(mockCallback, mockUser, request, mockSnapshotStore))
				.thenReturn(new CreateGridHandlerResult().setGridSession(expected));

		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		CreateGridResponse result = gridManager.createGrid(mockCallback, mockUser, request);

		assertEquals(expected, result.getGridSession());

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, Collections.emptySet());
		verifyConnectionEvent(EventSource.USER_SUPPORT);

		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}
	
	
	@Test
	public void testCreateGridWithNoHandler() {
		CreateGridRequest request = new CreateGridRequest();
		when(mockCreateGridHandler.canCreate(request)).thenReturn(false);

		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			gridManager.createGrid(mockCallback, mockUser, request);
		}).getMessage();
		assertTrue(message.startsWith("Cannot find a handler for:"));
	}

	
	@Test
	public void testCreateGridWithInitialQueryAndRecordSetId() {
		CreateGridRequest request = new CreateGridRequest().setInitialQuery(query).setRecordSetId(recordSet.getId());
		
		String errorMessage = assertThrows(IllegalArgumentException.class, () -> {			
			// call under test
			gridManager.createGrid(mockCallback, mockUser, request);
		}).getMessage();
		
		assertEquals("Cannot set both initialQuery and recordSetId.", errorMessage);
	}


	@Test
	public void testCreateGridWithNullUser() {
		CreateGridRequest request = new CreateGridRequest();

		String message = assertThrows(IllegalArgumentException.class, () -> {

			// call under test
			gridManager.createGrid(mockCallback, null, request);

		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testCreateGridWithNullRequest() {
		CreateGridRequest request = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {

			// call under test
			gridManager.createGrid(mockCallback, mockUser, request);

		}).getMessage();
		assertEquals("request is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testValidGridSessionAccess() {
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId)).thenReturn(AuthorizationStatus.authorized());
		// call under test
		gridManager.validGridSessionAccess(mockUser, gridSessionId);
	}

	@Test
	public void testValidGridSessionAccessWithNullUser() {
		mockUser = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.validGridSessionAccess(mockUser, gridSessionId);
		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testValidGridSessionAccessWithNulSessionId() {
		String gridSessionId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.validGridSessionAccess(mockUser, gridSessionId);
		}).getMessage();
		assertEquals("gridSessionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testGetGridSession() {

		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);

		GridSession expected = new GridSession().setSessionId("gs123").setStartedBy(userId.toString());
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(expected));

		// call under test
		GridSession session = gridManager.getGridSession(mockUser, gridSessionId);
		assertEquals(expected, session);
	}

	@Test
	public void testGetGridSessionNotFound() {

		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);

		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.empty());

		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			gridManager.getGridSession(mockUser, gridSessionId);
		}).getMessage();
		assertEquals("Grid session not found.", message);
	}

	@Test
	public void testCreateReplica() {
		when(mockUser.getId()).thenReturn(userId);
		// must have access to create a replica.
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		GridReplica replica = new GridReplica().setReplicaId(333L);
		when(mockGridReplicaConnectionManager.createReplica(userId, gridSessionId, isAgent, eventSource)).thenReturn(replica);

		// call under test
		CreateReplicaResponse response = gridManager.createReplica(mockUser, gridSessionId, isAgent, eventSource);
		assertNotNull(response);
		assertEquals(replica, response.getReplica());
	}

	@Test
	public void testCreateReplicaWithNullUser() {
		mockUser = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplica(mockUser, gridSessionId, isAgent, eventSource);
		}).getMessage();
		assertEquals("user is required.", message);

		verify(gridManager, never()).validGridSessionAccess(any(), any());
	}

	@Test
	public void testCreateReplicaWithNullSessionId() {
		gridSessionId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplica(mockUser, gridSessionId, isAgent, eventSource);
		}).getMessage();
		assertEquals("gridSessionId is required.", message);

		verify(gridManager, never()).validGridSessionAccess(any(), any());
	}

	@Test
	public void testCreateReplicaWithNullEventSource() {
		eventSource = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplica(mockUser, gridSessionId, isAgent, eventSource);
		}).getMessage();
		assertEquals("source is required.", message);

		verify(gridManager, never()).validGridSessionAccess(any(), any());
	}

	@Test
	public void testCreateReplicaWithRequest() {

		doReturn(new CreateReplicaResponse().setReplica(replica)).when(gridManager).createReplica(mockUser,
				gridSessionId, false, EventSource.WEBSOCKET);

		// call under test
		CreateReplicaResponse response = gridManager.createReplica(mockUser, createReplicaRequest);
		assertNotNull(response);
		assertEquals(replica, response.getReplica());
	}

	@Test
	public void testCreateReplicaWithRequestNullRequest() {
		createReplicaRequest = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplica(mockUser, createReplicaRequest);
		}).getMessage();
		assertEquals("request is required.", message);

		verify(gridManager, never()).createReplica(any(), any(), any(Boolean.class), any());
	}

	@Test
	public void testGetReplica() {
		// must have access to create a replica.
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		when(mockGridDao.getGridReplica(gridSessionId, replicaId)).thenReturn(Optional.of(replica));

		// call under test
		GridReplica result = gridManager.getReplica(mockUser, gridSessionId, replicaId);
		assertEquals(replica, result);
	}

	@Test
	public void testGetReplicaWithNotFound() {
		// must have access to create a replica.
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		when(mockGridDao.getGridReplica(gridSessionId, replicaId)).thenReturn(Optional.empty());

		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			gridManager.getReplica(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("Grid replica not found.", message);
	}

	@Test
	public void testGetReplicaWithNullReplicaId() {
		replicaId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.getReplica(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("replicaId is required.", message);
	}

	@Test
	public void testGetReplicaInfo() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		GridReplicaInfo expected = new GridReplicaInfo().setReplicaId(replicaId).setCreatedBy(userId.toString())
				.setIsConnected(true).setReplicaType(GridReplicaType.USER);
		when(mockGridDao.getReplicaInfo(gridSessionId, replicaId)).thenReturn(Optional.of(expected));

		// call under test
		GridReplicaInfo result = gridManager.getReplicaInfo(mockUser, gridSessionId, replicaId);
		assertEquals(expected, result);
	}

	@Test
	public void testGetReplicaInfoWithNotFound() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		when(mockGridDao.getReplicaInfo(gridSessionId, replicaId)).thenReturn(Optional.empty());

		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			gridManager.getReplicaInfo(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("Grid replica not found.", message);
	}

	@Test
	public void testGetReplicaInfoWithNullReplicaId() {
		replicaId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.getReplicaInfo(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("replicaId is required.", message);

		verify(gridManager, never()).validGridSessionAccess(any(), any());
	}

	@Test
	public void testValidateReplicaOwnerWithOwner() {
		when(mockUser.getId()).thenReturn(userId);
		when(mockUser.isAdmin()).thenReturn(false);
		when(mockGridDao.getReplicaCreatedBy(gridSessionId, replicaId)).thenReturn(Optional.of(userId));
		// call under test
		gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
	}

	@Test
	public void testValidateReplicaOwnerWithOther() {
		when(mockUser.getId()).thenReturn(userId);
		when(mockUser.isAdmin()).thenReturn(false);
		when(mockGridDao.getReplicaCreatedBy(gridSessionId, replicaId)).thenReturn(Optional.of(77777L));

		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("You are not authorized to access this resource.", message);
	}

	@Test
	public void testValidateReplicaOwnerWithOtherAdmin() {
		when(mockUser.isAdmin()).thenReturn(true);
		when(mockGridDao.getReplicaCreatedBy(gridSessionId, replicaId)).thenReturn(Optional.of(555L));
		// call under test
		gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
	}

	@Test
	public void testValidateReplicaOwnerWithNotFound() {
		when(mockGridDao.getReplicaCreatedBy(gridSessionId, replicaId)).thenReturn(Optional.empty());
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("Grid replica not found.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testValidateReplicaOwnerWithNullUser() {
		mockUser = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testValidateReplicaOwnerWithNullSessionId() {
		gridSessionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("gridSessionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testValidateReplicaOwnerWithNullReplicaId() {
		replicaId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.validateRepicaOwner(mockUser, gridSessionId, replicaId);
		}).getMessage();
		assertEquals("replicaId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testCreateWebsocketPresignedUrl() {
		when(mockUser.getId()).thenReturn(userId);
		when(mockWebsocketApi.getApiId()).thenReturn("abcde");
		when(mockWebsocketApi.getStageName()).thenReturn("stage");
		AwsBasicCredentials creds = AwsBasicCredentials.builder().accessKeyId("accessKey").secretAccessKey("secret")
				.build();
		when(mockCredentialsProvider.resolveCredentials()).thenReturn(creds);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);

		// call under test
		CreateGridPresignedUrlResponse response = gridManager.createWebsocketPresignedUrl(mockUser,
				createGridPresignedUrlRequest);
		String presigned = response.getPresignedUrl();
		assertTrue(presigned.startsWith(
				"wss://abcde.execute-api.us-east-1.amazonaws.com/stage/?gridSessionId=456&replicaId=88&userId=123"));
		// note the date and signature change with each run.
		assertTrue(presigned.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"));
		assertTrue(presigned.contains("X-Amz-Date"));
		assertTrue(presigned.contains("X-Amz-SignedHeaders=host"));
		assertTrue(presigned.contains("X-Amz-Credential=accessKey"));
		assertTrue(presigned.contains("X-Amz-Expires"));
		assertTrue(presigned.contains("X-Amz-Signature"));

	}

	@Test
	public void testCreateWebsocketPresignedUrlWithNullRequest() {
		createGridPresignedUrlRequest = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createWebsocketPresignedUrl(mockUser, createGridPresignedUrlRequest);
		}).getMessage();
		assertEquals("request is required.", message);
		verify(gridManager, never()).validateRepicaOwner(any(), any(), any());

	}

	@Test
	public void testCreateReplicaConnection() {
		when(mockUser.getId()).thenReturn(userId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);

		// call under test
		gridManager.createReplicaConnection(mockUser, eventContext,
				new Connection().setGridSessionId(gridSessionIdLong).setReplicaId(replicaId).setUserId(userId));

		verify(mockGridDao)
				.createConnection(new GridConnectionInfo().setConnectionId(connectionId).setSessionId(gridSessionId)
						.setReplicaId(replicaId).setCreatedBy(userId).setSource(EventSource.WEBSOCKET));
	}

	@Test
	public void testCreateReplicaConnectionWithNonConnectionType() {
		// Only connection type is allowed.
		eventContext = new EventContext(EventType.MESSAGE, EventSource.WEBSOCKET, connectionId);
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.createReplicaConnection(mockUser, eventContext,
					new Connection().setGridSessionId(gridSessionIdLong).setReplicaId(replicaId).setUserId(userId));
		}).getMessage();
		assertEquals("Invalid request", message);

		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testCreateReplicaConnectionWithNullUser() {
		mockUser = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplicaConnection(mockUser, eventContext,
					new Connection().setGridSessionId(gridSessionIdLong).setReplicaId(replicaId).setUserId(userId));
		}).getMessage();
		assertEquals("user is required.", message);

		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testCreateReplicaConnectionWithNullContext() {
		eventContext = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplicaConnection(mockUser, eventContext,
					new Connection().setGridSessionId(gridSessionIdLong).setReplicaId(replicaId).setUserId(userId));
		}).getMessage();
		assertEquals("context is required.", message);

		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testCreateReplicaConnectionWithNullConnection() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.createReplicaConnection(mockUser, eventContext, null);
		}).getMessage();
		assertEquals("connection is required.", message);

		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testRemoveReplicaConnection() {
		// call under test
		gridManager.removeReplicatConnection(EventType.DISCONNECT, connectionId);
		verify(mockGridDao).removeConnection(connectionId);
	}

	@Test
	public void testRemoveReplicaConnectionWithNonDisconnect() {
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.removeReplicatConnection(EventType.MESSAGE, connectionId);
		}).getMessage();
		assertEquals("Invalid request", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testRemoveReplicaConnectionWithNullType() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.removeReplicatConnection(null, connectionId);
		}).getMessage();
		assertEquals("type is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testRemoveReplicaConnectionWithNullConnectionId() {
		connectionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.removeReplicatConnection(EventType.DISCONNECT, connectionId);
		}).getMessage();
		assertEquals("connectionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testRemoveReplicaConnectionInternal() {
		// call under test
		gridManager.removeReplicaConnection(connectionId);
		verify(mockGridDao).removeConnection(connectionId);
	}

	@Test
	public void testRemoveReplicaConnectionInternalWithNullId() {
		connectionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.removeReplicaConnection(connectionId);
		}).getMessage();
		assertEquals("connectionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListActiveConnections() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		List<GridConnectionInfo> otherCons = List
				.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId("con22"));
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(otherCons);

		// call under test
		List<GridConnectionInfo> cons = gridManager.listActiveConnections(connectionId);
		assertEquals(otherCons, cons);
	}

	@Test
	public void testListActiveConnectionsWithNotFound() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(Optional.empty());
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			gridManager.listActiveConnections(connectionId);
		}).getMessage();
		assertEquals("No Connection Found: con444=", message);
	}

	@Test
	public void testListActiveConnectionsWithNullId() {
		connectionId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listActiveConnections(connectionId);
		}).getMessage();
		assertEquals("connectionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testSavePatch() {
		doReturn(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId).setReplicaId(replicaId)).when(gridManager)
				.getConnectionInfo(connectionId);
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(true);
		// call under test
		boolean isNew = gridManager.savePatch(eventContext, patchId, patchBody.toString());
		assertTrue(isNew);

		assertEquals("dev.grid.patch.sagebase.org", putCaptor.getValue().bucket());
		String key = putCaptor.getValue().key();
		assertTrue(key.endsWith(".json"));
		assertEquals(RequestBody.fromString(patchBody.toString(), StandardCharsets.UTF_8).optionalContentLength(),
				bodyCaptor.getValue().optionalContentLength());

		verify(mockGridDao).savePatch(eq(gridSessionId), eq(patchId), eq(key), anyLong());
		verify(mockTransactionalMessenger).sendMessageAfterCommit(
				gridSessionIdLong.toString(), org.sagebionetworks.repo.model.ObjectType.GRID_SESSION,
				org.sagebionetworks.repo.model.message.ChangeType.UPDATE);
		verify(mockTransactionSynchronizationProxy).registerSynchronization(any());
	}

	@Test
	public void testSavePatchWithAgentSource() {
		doReturn(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)
				.setReplicaId(replicaId).setSource(EventSource.AGENT)).when(gridManager).getConnectionInfo(connectionId);
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(true);

		// call under test
		assertTrue(gridManager.savePatch(eventContext, patchId, patchBody.toString()));

		verify(mockTransactionSynchronizationProxy).registerSynchronization(synchronizationCaptor.capture());
		synchronizationCaptor.getValue().afterCommit();

		verify(mockSnapshotManager).requestSnapshotIfNeeded(gridSessionId);
	}

	@Test
	public void testSavePatchWithGridId() {
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(true);
		// call under test
		boolean isNew = gridManager.savePatch(gridSessionId, patchId, patchBody.toString());
		assertTrue(isNew);

		assertEquals("dev.grid.patch.sagebase.org", putCaptor.getValue().bucket());
		String key = putCaptor.getValue().key();
		assertTrue(key.endsWith(".json"));
		assertEquals(RequestBody.fromString(patchBody.toString(), StandardCharsets.UTF_8).optionalContentLength(),
				bodyCaptor.getValue().optionalContentLength());

		verify(mockGridDao).savePatch(eq(gridSessionId), eq(patchId), eq(key), anyLong());
		verify(mockTransactionalMessenger).sendMessageAfterCommit(
				gridSessionIdLong.toString(), org.sagebionetworks.repo.model.ObjectType.GRID_SESSION,
				org.sagebionetworks.repo.model.message.ChangeType.UPDATE);
	}

	@Test
	public void testSavePatchWithGridIdRequestsSnapshotAfterCommit() {
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(true);

		// call under test
		assertTrue(gridManager.savePatch(gridSessionId, patchId, patchBody.toString()));

		verify(mockTransactionSynchronizationProxy).registerSynchronization(synchronizationCaptor.capture());
		// Nothing is requested before the patch commits
		verifyNoInteractions(mockSnapshotManager);

		synchronizationCaptor.getValue().afterCommit();

		verify(mockSnapshotManager).requestSnapshotIfNeeded(gridSessionId);
	}

	@Test
	public void testSavePatchWithGridIdAndSnapshotRequestFailure() {
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(true);
		doThrow(new RuntimeException("SQS unavailable")).when(mockSnapshotManager)
				.requestSnapshotIfNeeded(gridSessionId);

		// call under test
		assertTrue(gridManager.savePatch(gridSessionId, patchId, patchBody.toString()));

		verify(mockTransactionSynchronizationProxy).registerSynchronization(synchronizationCaptor.capture());
		// The failure is logged and swallowed, so it never reaches the committing caller
		synchronizationCaptor.getValue().afterCommit();

		verify(mockSnapshotManager).requestSnapshotIfNeeded(gridSessionId);
	}

	@Test
	public void testSavePatchWithNotNew() {
		doReturn(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId).setReplicaId(replicaId)).when(gridManager)
				.getConnectionInfo(connectionId);
		when(mockS3Client.putObject(putCaptor.capture(), bodyCaptor.capture())).thenReturn(null);
		when(mockGridDao.savePatch(any(), any(), any(), anyLong())).thenReturn(false);
		// call under test
		boolean isNew = gridManager.savePatch(eventContext, patchId, patchBody.toString());
		assertFalse(isNew);

		assertEquals("dev.grid.patch.sagebase.org", putCaptor.getValue().bucket());
		String key = putCaptor.getValue().key();
		assertTrue(key.endsWith(".json"));
		assertEquals(RequestBody.fromString(patchBody.toString(), StandardCharsets.UTF_8).optionalContentLength(),
				bodyCaptor.getValue().optionalContentLength());

		verify(mockGridDao).savePatch(eq(gridSessionId), eq(patchId), eq(key), anyLong());
		verify(mockTransactionalMessenger, never()).sendMessageAfterCommit(any(), any(), any());
		verifyNoInteractions(mockTransactionSynchronizationProxy, mockSnapshotManager);
	}

	@Test
	public void testSavePatchWithNullContext() {
		eventContext = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.savePatch(eventContext, patchId, patchBody.toString());
		}).getMessage();
		assertEquals("context is required.", message);
	}

	@Test
	public void testSavePatchWithMismatchedReplicaId() {
		doReturn(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)
				.setReplicaId(replicaId + 1)).when(gridManager).getConnectionInfo(connectionId);
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.savePatch(eventContext, patchId, patchBody.toString());
		}).getMessage();
		assertEquals("Patch replicaId does not match the connection replicaId.", message);
		verifyNoMoreInteractions(mockS3Client);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testSavePatchWithNullPatchId() {
		patchId = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.savePatch(gridSessionId, patchId, patchBody.toString());
		}).getMessage();
		assertEquals("patchId is required.", message);
	}

	@Test
	public void testSavePatchWithNullPatchBody() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.savePatch(gridSessionId, patchId, null);
		}).getMessage();
		assertEquals("body is required.", message);
	}

	private GridConnectionInfo setupPatchFileConnection(EventSource source) {
		GridConnectionInfo con = new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)
				.setReplicaId(replicaId).setSource(source);
		doReturn(con).when(gridManager).getConnectionInfo(connectionId);
		return con;
	}

	@Test
	public void testSavePatchFile() {
		setupPatchFileConnection(EventSource.VALIDATION);
		String key = gridSessionId + "/" + replicaId + "/0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0.json";
		when(mockPatchFileStore.isPatchKeyOf(key, gridSessionId, replicaId)).thenReturn(true);
		when(mockPatchFileStore.getPatchSizeBytes(key)).thenReturn(1234L);
		when(mockPatchFileStore.readPatchId(key)).thenReturn(patchId);
		when(mockGridDao.savePatch(gridSessionId, patchId, key, 1234L)).thenReturn(true);

		// call under test
		assertTrue(gridManager.savePatchFile(eventContext, key));

		verify(mockGridDao).savePatch(gridSessionId, patchId, key, 1234L);
		verify(mockTransactionalMessenger).sendMessageAfterCommit(gridSessionIdLong.toString(),
				org.sagebionetworks.repo.model.ObjectType.GRID_SESSION,
				org.sagebionetworks.repo.model.message.ChangeType.UPDATE);
		verify(mockTransactionSynchronizationProxy).registerSynchronization(synchronizationCaptor.capture());
		synchronizationCaptor.getValue().afterCommit();
		verify(mockSnapshotManager).requestSnapshotIfNeeded(gridSessionId);
		// the patch is already in S3, so it is not uploaded again
		verifyNoInteractions(mockS3Client);
	}

	@Test
	public void testSavePatchFileWithDuplicate() {
		setupPatchFileConnection(EventSource.VALIDATION);
		String key = "some-key";
		when(mockPatchFileStore.isPatchKeyOf(key, gridSessionId, replicaId)).thenReturn(true);
		when(mockPatchFileStore.getPatchSizeBytes(key)).thenReturn(1234L);
		when(mockPatchFileStore.readPatchId(key)).thenReturn(patchId);
		when(mockGridDao.savePatch(gridSessionId, patchId, key, 1234L)).thenReturn(false);

		// call under test
		assertFalse(gridManager.savePatchFile(eventContext, key));

		verify(mockTransactionalMessenger, never()).sendMessageAfterCommit(any(), any(), any());
		verifyNoInteractions(mockTransactionSynchronizationProxy, mockSnapshotManager);
	}

	@Test
	public void testSavePatchFileWithWebsocketSource() {
		setupPatchFileConnection(EventSource.WEBSOCKET);
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.savePatchFile(eventContext, "some-key");
		}).getMessage();
		assertEquals("Only a server-side replica can register a patch file.", message);
		verifyNoInteractions(mockPatchFileStore);
		verify(mockGridDao, never()).savePatch(any(), any(), any(), anyLong());
	}

	@Test
	public void testSavePatchFileWithKeyOfOtherReplica() {
		setupPatchFileConnection(EventSource.VALIDATION);
		String key = gridSessionId + "/" + (replicaId + 1) + "/0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0.json";
		when(mockPatchFileStore.isPatchKeyOf(key, gridSessionId, replicaId)).thenReturn(false);
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.savePatchFile(eventContext, key);
		}).getMessage();
		assertEquals("The patch file was not uploaded for this connection's replica.", message);
		verify(mockPatchFileStore, never()).getPatchSizeBytes(any());
		verify(mockPatchFileStore, never()).readPatchId(any());
		verify(mockGridDao, never()).savePatch(any(), any(), any(), anyLong());
	}

	@Test
	public void testSavePatchFileWithTooLarge() {
		setupPatchFileConnection(EventSource.VALIDATION);
		String key = "some-key";
		when(mockPatchFileStore.isPatchKeyOf(key, gridSessionId, replicaId)).thenReturn(true);
		when(mockPatchFileStore.getPatchSizeBytes(key)).thenReturn(PatchUtils.MAX_PATCH_BYTES + 1L);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.savePatchFile(eventContext, key);
		}).getMessage();
		assertEquals(String.format("A patch must be at most %d bytes, but patch some-key is %d bytes.",
				PatchUtils.MAX_PATCH_BYTES, PatchUtils.MAX_PATCH_BYTES + 1L), message);
		verify(mockPatchFileStore, never()).readPatchId(any());
		verify(mockGridDao, never()).savePatch(any(), any(), any(), anyLong());
	}

	@Test
	public void testSavePatchFileWithMismatchedPatchReplicaId() {
		setupPatchFileConnection(EventSource.VALIDATION);
		String key = "some-key";
		when(mockPatchFileStore.isPatchKeyOf(key, gridSessionId, replicaId)).thenReturn(true);
		when(mockPatchFileStore.getPatchSizeBytes(key)).thenReturn(1234L);
		when(mockPatchFileStore.readPatchId(key))
				.thenReturn(new LogicalTimestamp().setReplicaId(replicaId + 1).setSequenceNumber(777L));
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.savePatchFile(eventContext, key);
		}).getMessage();
		assertEquals("Patch replicaId does not match the connection replicaId.", message);
		verify(mockGridDao, never()).savePatch(any(), any(), any(), anyLong());
		verifyNoInteractions(mockTransactionalMessenger);
	}

	@Test
	public void testSavePatchFileWithNullKey() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.savePatchFile(eventContext, null);
		}).getMessage();
		assertEquals("s3Key is required.", message);
		verifyNoInteractions(mockPatchFileStore, mockGridDao);
	}

	@Test
	public void testGetPatchBody() {
		when(mockS3Client.getObjectAsBytes(getObjectRequestCaptor.capture())).thenReturn(ResponseBytes
				.fromByteArray(GetObjectResponse.builder().build(), patchBody.toString().getBytes(StandardCharsets.UTF_8)));
		// call under test
		Optional<JSONArray> op = gridManager.getPatchBody(gridSessionId, patchInfo);
		assertEquals(patchBody.toString(), op.get().toString());

		assertEquals("dev.grid.patch.sagebase.org", getObjectRequestCaptor.getValue().bucket());
		assertEquals("akey", getObjectRequestCaptor.getValue().key());
	}

	@Test
	public void testGetPatchBodyWithExpired() {
		when(mockClock.currentTimeMillis()).thenReturn(NOW);
		Timestamp expires = new Timestamp(NOW - 1L);
		PatchInfo expiredPatchInfo = new PatchInfo().setPatchId(patchId).setS3Key("akey").setExpiresOn(expires);

		String message = assertThrows(NotFoundException.class, () -> {
			// Call under test
			gridManager.getPatchBody(gridSessionId, expiredPatchInfo);
		}).getMessage();
		assertEquals("The requested patch has expired: LogicalTimestamp [replicaId=88, sequenceNumber=777]", message);

		verifyNoMoreInteractions(mockS3Client);
	}

	@Test
	public void testGetPatchBodyWithNullSessionId() {
		gridSessionId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.getPatchBody(gridSessionId, patchInfo);
		}).getMessage();
		assertEquals("sessionId is required.", message);

		verifyNoMoreInteractions(mockS3Client);
	}

	@Test
	public void testGetPatchBodyWithNullPatchInfo() {
		PatchInfo patchInfo = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.getPatchBody(gridSessionId, patchInfo);
		}).getMessage();
		assertEquals("patch is required.", message);

		verifyNoMoreInteractions(mockS3Client);
	}

	@Test
	public void testGetNextMissingPatch() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		List<PatchInfo> missing = List.of(new PatchInfo().setPatchId(new LogicalTimestamp().setReplicaId(44L).setSequenceNumber(90L)));

		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, 1)).thenReturn(missing);
		doReturn(Optional.of(patchBody)).when(gridManager).getPatchBody(gridSessionId, missing.get(0));

		// call under test
		Optional<JSONArray> op = gridManager.getNextMissingPatch(eventContext, clock);
		assertEquals(Optional.of(patchBody), op);
	}

	@Test
	public void testGetNextMissingPatchUpToDate() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, 1)).thenReturn(Collections.emptyList());

		// call under test
		Optional<JSONArray> op = gridManager.getNextMissingPatch(eventContext, clock);
		assertEquals(Optional.empty(), op);
	}

	@Test
	public void testGetNextMissingPatchWithNullContext() {
		eventContext = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.getNextMissingPatch(eventContext, clock);
		}).getMessage();
		assertEquals("context is required.", message);
	}

	@Test
	public void testGetNextMissingPatchWithNullClock() {
		clock = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			gridManager.getNextMissingPatch(eventContext, clock);
		}).getMessage();
		assertEquals("clock is required.", message);
	}

	@Test
	public void testListGridSessionsWithSource() {
		when(mockUser.getId()).thenReturn(userId);
		when(mockGridDao.listActiveGridSession(userId, tableId, 51L, 0L)).thenReturn(gridSessions);

		// call under test
		ListGridSessionsResponse response = gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		ListGridSessionsResponse expected = new ListGridSessionsResponse().setPage(gridSessions).setNextPageToken(null);
		assertEquals(expected, response);
	}

	@Test
	public void testListGridSessionsWithAnonymous() {
		when(mockUser.isUserAnonymous()).thenReturn(true);
		
		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		}).getMessage();
		assertEquals("Must login to perform this action", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListGridSessionsWithNullUser() {
		mockUser = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListGridSessionsWithNullRequest() {
		listGridSessionRequest = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		}).getMessage();
		assertEquals("request is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListGridSessionsWithoutSource() {
		listGridSessionRequest.setSourceId(null);
		when(mockUser.getId()).thenReturn(userId);
		when(mockGridDao.listActiveGridSession(userId, 51L, 0L)).thenReturn(gridSessions);

		// call under test
		ListGridSessionsResponse response = gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		ListGridSessionsResponse expected = new ListGridSessionsResponse().setPage(gridSessions).setNextPageToken(null);
		assertEquals(expected, response);
	}

	@Test
	public void testListGridSessionsWithNextPageToken() {
		when(mockUser.getId()).thenReturn(userId);
		List<GridSession> page = IntStream.range(0, 51).mapToObj(i -> new GridSession().setSessionId("s" + i))
				.collect(Collectors.toList());
		when(mockGridDao.listActiveGridSession(userId, tableId, 51L, 0L)).thenReturn(page);

		// call under test
		ListGridSessionsResponse response = gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		ListGridSessionsResponse expected = new ListGridSessionsResponse().setPage(page.subList(0, 50))
				.setNextPageToken("50a50");
		assertEquals(expected, response);

		when(mockGridDao.listActiveGridSession(userId, tableId, 51L, 50L)).thenReturn(gridSessions);
		// call under test
		response = gridManager.listActiveGridSessions(mockUser,
				listGridSessionRequest.setNextPageToken(response.getNextPageToken()));
		expected = new ListGridSessionsResponse().setPage(gridSessions).setNextPageToken(null);
		assertEquals(expected, response);
	}

	@Test
	public void testListGridSessionsWithoutSourceNextPageToken() {
		listGridSessionRequest.setSourceId(null);
		when(mockUser.getId()).thenReturn(userId);
		List<GridSession> page = IntStream.range(0, 51).mapToObj(i -> new GridSession().setSessionId("s" + i))
				.collect(Collectors.toList());
		when(mockGridDao.listActiveGridSession(userId, 51L, 0L)).thenReturn(page);

		// call under test
		ListGridSessionsResponse response = gridManager.listActiveGridSessions(mockUser, listGridSessionRequest);
		ListGridSessionsResponse expected = new ListGridSessionsResponse().setPage(page.subList(0, 50))
				.setNextPageToken("50a50");
		assertEquals(expected, response);

		when(mockGridDao.listActiveGridSession(userId, 51L, 50L)).thenReturn(gridSessions);
		// call under test
		response = gridManager.listActiveGridSessions(mockUser,
				listGridSessionRequest.setNextPageToken(response.getNextPageToken()));
		expected = new ListGridSessionsResponse().setPage(gridSessions).setNextPageToken(null);
		assertEquals(expected, response);
	}

	@Test
	public void testDeleteSession() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		// call udner test
		gridManager.deleteGridSession(mockUser, gridSessionId);
		verify(mockGridDao).deleteGridSession(gridSessionId);
	}

	/**
	 * Changing the schema on a session that already had one bound must not create
	 * a second VALIDATION replica — the replica already exists — but it must still
	 * invalidate existing validation results.
	 */
	@Test
	public void testUpdateSessionSchemaId() {
		String schemaId = "https://repo-prod.prod.sagebase.org/repo/v1/schema/type/registered/some.schema";
		GridSession existing = new GridSession().setSessionId(gridSessionId).setStartedBy(userId.toString())
				.setGridJsonSchema$Id("previousSchemaId");
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(existing));

		// call under test
		gridManager.updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridDao).updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridReplicaConnectionManager).publishSchemaChangedEvent(gridSessionId);
		verify(mockGridReplicaConnectionManager, never()).createReplicaAndConnect(any(), any(), anyBoolean(), any());
	}

	/**
	 * Binding a schema to a session that previously had none must provision the
	 * VALIDATION replica (it was not created at session-creation time) in addition
	 * to invalidating validation results.
	 */
	@Test
	public void testUpdateSessionSchemaIdWithFirstSchemaBound() {
		String schemaId = "https://repo-prod.prod.sagebase.org/repo/v1/schema/type/registered/some.schema";
		GridSession existing = new GridSession().setSessionId(gridSessionId).setStartedBy(userId.toString())
				.setGridJsonSchema$Id(null);
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(existing));
		when(mockGridDao.getSingletonReplica(gridSessionId, EventSource.VALIDATION)).thenReturn(Optional.empty());
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.VALIDATION)).thenReturn(Optional.empty());

		// call under test
		gridManager.updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridDao).updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridReplicaConnectionManager).createReplicaAndConnect(userId, gridSessionId, false, EventSource.VALIDATION);
		verify(mockGridReplicaConnectionManager).publishSchemaChangedEvent(gridSessionId);
	}

	/**
	 * A session that had a schema, lost it, and is now re-bound still has the
	 * VALIDATION replica created the first time round, so a second one must not be
	 * created even though the session's recorded $id is currently null. The
	 * replica's connection is established asynchronously, so the replica counts
	 * even while its connection is still pending.
	 */
	@Test
	public void testUpdateSessionSchemaIdWithExistingValidationReplica() {
		String schemaId = "https://repo-prod.prod.sagebase.org/repo/v1/schema/type/registered/some.schema";
		GridSession existing = new GridSession().setSessionId(gridSessionId).setStartedBy(userId.toString())
				.setGridJsonSchema$Id(null);
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(existing));
		when(mockGridDao.getSingletonReplica(gridSessionId, EventSource.VALIDATION))
				.thenReturn(Optional.of(new GridReplica().setGridSessionId(gridSessionId).setReplicaId(-3L)));

		// call under test
		gridManager.updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridDao).updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridReplicaConnectionManager, never()).createReplicaAndConnect(any(), any(), anyBoolean(), any());
		verify(mockGridReplicaConnectionManager).publishSchemaChangedEvent(gridSessionId);
	}

	/**
	 * A VALIDATION replica saved before replicas recorded their source is found by
	 * its connection.
	 */
	@Test
	public void testUpdateSessionSchemaIdWithConnectedValidationReplicaWithoutSource() {
		String schemaId = "https://repo-prod.prod.sagebase.org/repo/v1/schema/type/registered/some.schema";
		GridSession existing = new GridSession().setSessionId(gridSessionId).setStartedBy(userId.toString())
				.setGridJsonSchema$Id(null);
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(existing));
		when(mockGridDao.getSingletonReplica(gridSessionId, EventSource.VALIDATION)).thenReturn(Optional.empty());
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.VALIDATION))
				.thenReturn(Optional.of(new GridConnectionInfo().setSessionId(gridSessionId)));

		// call under test
		gridManager.updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridDao).updateSessionSchemaId(gridSessionId, schemaId);
		verify(mockGridReplicaConnectionManager, never()).createReplicaAndConnect(any(), any(), anyBoolean(), any());
		verify(mockGridReplicaConnectionManager).publishSchemaChangedEvent(gridSessionId);
	}

	/**
	 * Clearing the bound schema (schemaId == null) has nothing to re-validate
	 * against, so no invalidation event is published.
	 */
	@Test
	public void testUpdateSessionSchemaIdWithNullSchemaId() {
		GridSession existing = new GridSession().setSessionId(gridSessionId).setStartedBy(userId.toString())
				.setGridJsonSchema$Id("previousSchemaId");
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.of(existing));

		// call under test
		gridManager.updateSessionSchemaId(gridSessionId, null);
		verify(mockGridDao).updateSessionSchemaId(gridSessionId, null);
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testUpdateSessionSchemaIdWithNotFound() {
		String schemaId = "some-schema";
		when(mockGridDao.getGridSession(gridSessionId)).thenReturn(Optional.empty());

		// call under test
		assertThrows(NotFoundException.class, () -> gridManager.updateSessionSchemaId(gridSessionId, schemaId));
		verify(mockGridDao, never()).updateSessionSchemaId(any(), any());
		verifyNoMoreInteractions(mockGridReplicaConnectionManager);
	}

	@Test
	public void testUpdateSessionSchemaIdWithNullSessionId() {
		String schemaId = "some-schema";
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateSessionSchemaId(null, schemaId);
		}).getMessage();
		assertEquals("sessionId is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaConnectionManager);
	}

	@ParameterizedTest
	@EnumSource(value = EventSource.class)
    public void testGetDefaultInternalConnection(EventSource source) {
        when(mockGridDao.getSingletonConnection(gridSessionId, source)).thenReturn(
                Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

        // call under test
        Optional<GridConnectionInfo> actual = gridManager.getSingletonConnection(gridSessionId,source);
        assertEquals(Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)), actual);
        verifyNoMoreInteractions(mockGridDao);
    }
	
	void verifyConnectionEvent(EventSource expectedSource) {
		verify(mockGridReplicaConnectionManager).createReplicaAndConnect(userId, gridSessionId,
				EventSource.AGENT.equals(expectedSource), expectedSource);
	}

	@Test
	public void testGetLatestSnapshotPresignedUrl() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		GridSnapshot snapshot = new GridSnapshot().setS3Key("snapshot-key-123");
		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.of(snapshot));

		URL presignedUrl = new URL("https://example.com/snapshot");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(presignedUrl);

		// call under test
		Optional<URL> result = gridManager.getLatestSnapshotPresignedUrl(eventContext);

		assertTrue(result.isPresent());
		assertEquals(presignedUrl, result.get());
	}

	@Test
	public void testGetLatestSnapshotPresignedUrlWithNoSnapshot() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.empty());

		// call under test
		Optional<URL> result = gridManager.getLatestSnapshotPresignedUrl(eventContext);

		assertTrue(result.isEmpty());
		verifyNoMoreInteractions(mockSynapseS3Client);
	}

	@Test
	public void testGetLatestSnapshotPresignedUrlWithNullContext() {
		eventContext = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.getLatestSnapshotPresignedUrl(eventContext);
		}).getMessage();
		assertEquals("context is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockSynapseS3Client);
	}

	@Test
	public void testGetNextSynchronizeResponseWithNullClockAndSnapshot() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		GridSnapshot snapshot = new GridSnapshot().setS3Key("snapshot-key-123");
		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.of(snapshot));

		URL presignedUrl = new URL("https://example.com/snapshot");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(presignedUrl);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, null);

		assertTrue(result.isPresent());
		String response = result.get();
		JSONObject json = new JSONObject(response);
		assertEquals("snapshot", json.getString("type"));
		assertEquals("https://example.com/snapshot", json.getString("body"));
	}

	@Test
	public void testGetNextSynchronizeResponseWithEmptyClockAndSnapshot() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		GridSnapshot snapshot = new GridSnapshot().setS3Key("snapshot-key-123");
		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.of(snapshot));

		URL presignedUrl = new URL("https://example.com/snapshot");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(presignedUrl);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, Collections.emptyList());

		assertTrue(result.isPresent());
		String response = result.get();
		JSONObject json = new JSONObject(response);
		assertEquals("snapshot", json.getString("type"));
		assertEquals("https://example.com/snapshot", json.getString("body"));
	}

	@Test
	public void testGetNextSynchronizeResponseWithEmptyClockAndNoSnapshotButHasPatch() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.empty());

		// A single patch is available with known size
		LogicalTimestamp patchTs = new LogicalTimestamp().setReplicaId(44L).setSequenceNumber(90L);
		PatchInfo patchInfo = new PatchInfo().setSessionId(gridSessionId).setPatchId(patchTs)
				.setS3Key("key1").setSizeBytes(500L).setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, Collections.emptyList(), GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		doReturn(Optional.of(patchBody)).when(gridManager).getPatchBody(gridSessionId, patchInfo);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, Collections.emptyList());

		assertTrue(result.isPresent());
		String response = result.get();
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		assertEquals(1, json.getJSONArray("body").length());
		assertEquals(patchBody.toString(), json.getJSONArray("body").getJSONArray(0).toString());

		verifyNoMoreInteractions(mockSynapseS3Client);
	}

	@Test
	public void testGetNextSynchronizeResponseWithEmptyClockNoSnapshotNoPatch() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockGridDao.getLatestSnapshot(gridSessionId)).thenReturn(Optional.empty());

		// No patches available
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, Collections.emptyList(), GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(Collections.emptyList());

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, Collections.emptyList());

		assertTrue(result.isEmpty());
		verifyNoMoreInteractions(mockSynapseS3Client);
	}

	@Test
	public void testGetNextSynchronizeResponseWithNonEmptyClockAndPatch() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp patchTs = new LogicalTimestamp().setReplicaId(44L).setSequenceNumber(90L);
		PatchInfo patchInfo = new PatchInfo().setSessionId(gridSessionId).setPatchId(patchTs)
				.setS3Key("key1").setSizeBytes(500L).setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		doReturn(Optional.of(patchBody)).when(gridManager).getPatchBody(gridSessionId, patchInfo);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		String response = result.get();
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		assertEquals(1, json.getJSONArray("body").length());
		assertEquals(patchBody.toString(), json.getJSONArray("body").getJSONArray(0).toString());


		// Should not check for snapshot when clock is non-empty
		verify(mockGridDao, never()).getLatestSnapshot(any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithNonEmptyClockAndNoPatch() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(Collections.emptyList());

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isEmpty());

		// Should not check for snapshot when clock is non-empty
		verify(mockGridDao, never()).getLatestSnapshot(any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithMultipleSmallPatches() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		String patchBody1 = "[[[1,1]],[0]]";
		String patchBody2 = "[[[2,2]],[0]]";
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1").setSizeBytes(100L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo patchInfo2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("k2").setSizeBytes(100L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1, patchInfo2);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		JSONArray patchBodyArray1 = new JSONArray(patchBody1);
		JSONArray patchBodyArray2 = new JSONArray(patchBody2);
		doReturn(Optional.of(patchBodyArray1)).when(gridManager).getPatchBody(gridSessionId, patchInfo1);
		doReturn(Optional.of(patchBodyArray2)).when(gridManager).getPatchBody(gridSessionId, patchInfo2);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		assertEquals(2, json.getJSONArray("body").length());
		assertEquals(patchBodyArray1.toString(), json.getJSONArray("body").getJSONArray(0).toString());
		assertEquals(patchBodyArray2.toString(), json.getJSONArray("body").getJSONArray(1).toString());
	}

	@Test
	public void testGetNextSynchronizeResponseWithNullSizeSentAsPatchUrl() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		// First candidate has null sizeBytes (pre-existing record) → goes to patch-urls
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1").setSizeBytes(null)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL presignedUrl = new URL("https://example.com/patch1");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(presignedUrl);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(1, body.length());
		JSONObject entry = body.getJSONObject(0);
		assertEquals(new JSONArray("[1,1]").toString(), entry.getJSONArray("id").toString());
		assertEquals(presignedUrl.toString(), entry.getString("url"));

		verify(gridManager, never()).getPatchBody(any(), any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithNullSizeMidBatchStops() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		String patchBody1 = "[[[1,1]],[0]]";
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1").setSizeBytes(100L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		// Second patch has null size → will trigger patch-urls mode, so batch stops at first
		PatchInfo patchInfo2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("k2").setSizeBytes(null)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1, patchInfo2);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		JSONArray patchBodyArray1 = new JSONArray(patchBody1);
		doReturn(Optional.of(patchBodyArray1)).when(gridManager).getPatchBody(gridSessionId, patchInfo1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		assertEquals(1, json.getJSONArray("body").length());
		assertEquals(patchBodyArray1.toString(), json.getJSONArray("body").getJSONArray(0).toString());

		// Second patch should not be fetched
		verify(gridManager, never()).getPatchBody(gridSessionId, patchInfo2);
	}

	/**
	 * The first patch leaves 100 bytes of the budget; the second is stored as the given size but is 1,014 bytes as
	 * serialized.
	 */
	private PatchInfo stubPatchesLeavingRoomFor(long secondStoredSize) {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		long roomForSecondPatch = 100;
		int firstPatchBytes = (int) (GridManagerImpl.PATCH_BATCH_BUDGET_BYTES
				- GridManagerImpl.emptyResponseBytes(GridManagerImpl.RESPONSE_TYPE_PATCHES) - roomForSecondPatch);
		PatchInfo first = patchInfo(1, 1, 500L);
		PatchInfo second = patchInfo(2, 2, secondStoredSize);
		doReturn(Optional.of(patchBodyOfBytes(1, 1, firstPatchBytes))).when(gridManager).getPatchBody(gridSessionId, first);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(List.of(first, second));
		return second;
	}

	@Test
	public void testGetNextSynchronizeResponseWithBodyLargerThanStoredSize() {
		PatchInfo second = stubPatchesLeavingRoomFor(50L);
		doReturn(Optional.of(patchBodyOfBytes(2, 2, 1014))).when(gridManager).getPatchBody(gridSessionId, second);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		// the stored size would fit, but the serialized body does not
		JSONObject json = new JSONObject(payload);
		assertEquals("patches", json.getString("type"));
		assertEquals(1, json.getJSONArray("body").length());
	}

	@Test
	public void testGetNextSynchronizeResponseWithStoredSizeOverBudget() {
		PatchInfo second = stubPatchesLeavingRoomFor(500L);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		assertEquals(1, new JSONObject(payload).getJSONArray("body").length());
		// a patch whose stored size cannot fit is not read
		verify(gridManager, never()).getPatchBody(gridSessionId, second);
	}

	@Test
	public void testGetNextSynchronizeResponseWithFirstInlineBodyOverBudget() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		PatchInfo only = patchInfo(1, 1, 500L);
		doReturn(Optional.of(patchBodyOfBytes(1, 1, (int) GridManagerImpl.PATCH_BATCH_BUDGET_BYTES))).when(gridManager)
				.getPatchBody(gridSessionId, only);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(List.of(only));

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		// a reply always holds at least one patch
		assertEquals(1, new JSONObject(payload).getJSONArray("body").length());
	}

	@Test
	public void testGetNextSynchronizeResponseWithAllInlineCandidates() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		String body1 = "[[[1,1]],[0,\"data1\"]]";
		String body2 = "[[[2,2]],[0,\"data2\"]]";
		String body3 = "[[[3,3]],[0,\"data3\"]]";
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		LogicalTimestamp ts3 = new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(3L);
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1").setSizeBytes(100L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo patchInfo2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("k2").setSizeBytes(200L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo patchInfo3 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts3).setS3Key("k3").setSizeBytes(300L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1, patchInfo2, patchInfo3);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		JSONArray array1 = new JSONArray(body1);
		JSONArray array2 = new JSONArray(body2);
		JSONArray array3 = new JSONArray(body3);
		doReturn(Optional.of(array1)).when(gridManager).getPatchBody(gridSessionId, patchInfo1);
		doReturn(Optional.of(array2)).when(gridManager).getPatchBody(gridSessionId, patchInfo2);
		doReturn(Optional.of(array3)).when(gridManager).getPatchBody(gridSessionId, patchInfo3);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(3, body.length());
		assertEquals(array1.toString(), body.getJSONArray(0).toString());
		assertEquals(array2.toString(), body.getJSONArray(1).toString());
		assertEquals(array3.toString(), body.getJSONArray(2).toString());
	}

	@Test
	public void testGetNextSynchronizeResponseWithAllLargeCandidates() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		// Large patches (> INLINE_PATCH_MAX_BYTES = 30,720)
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("large1").setSizeBytes(40000L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo patchInfo2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("large2").setSizeBytes(50000L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1, patchInfo2);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/large1?signed=token1");
		URL url2 = new URL("https://s3.amazonaws.com/bucket/large2?signed=token2");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
				.thenReturn(url1, url2);

		ArgumentCaptor<GeneratePresignedUrlRequest> requestCaptor = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
		when(mockClock.currentTimeMillis()).thenReturn(NOW);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(2, body.length());

		JSONObject entry1 = body.getJSONObject(0);
		assertEquals(new JSONArray("[1,1]").toString(), entry1.getJSONArray("id").toString());
		assertEquals(url1.toString(), entry1.getString("url"));

		JSONObject entry2 = body.getJSONObject(1);
		assertEquals(new JSONArray("[2,2]").toString(), entry2.getJSONArray("id").toString());
		assertEquals(url2.toString(), entry2.getString("url"));

		verify(mockSynapseS3Client, Mockito.times(2)).generatePresignedUrl(requestCaptor.capture());
		List<GeneratePresignedUrlRequest> requests = requestCaptor.getAllValues();
		assertEquals("dev.grid.patch.sagebase.org", requests.get(0).getBucketName());
		assertEquals("large1", requests.get(0).getKey());
		assertEquals(HttpMethod.GET, requests.get(0).getMethod());
		assertEquals("dev.grid.patch.sagebase.org", requests.get(1).getBucketName());
		assertEquals("large2", requests.get(1).getKey());
		assertEquals(HttpMethod.GET, requests.get(1).getMethod());
		// the URLs last 15 minutes, all from the same moment
		Date expectedExpiration = new Date(NOW + PRESIGNED_URL_EXPIRE_TIME_MS);
		assertEquals(expectedExpiration, requests.get(0).getExpiration());
		assertEquals(expectedExpiration, requests.get(1).getExpiration());

		verify(gridManager, never()).getPatchBody(any(), any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithExactlyInlineSize() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		// Exactly 30,720 bytes is inline
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1")
				.setSizeBytes((long)PatchUtils.INLINE_PATCH_MAX_BYTES)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		JSONArray array = new JSONArray("[[[1,1]],[0]]");
		doReturn(Optional.of(array)).when(gridManager).getPatchBody(gridSessionId, patchInfo1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		assertEquals(1, json.getJSONArray("body").length());
	}

	@Test
	public void testGetNextSynchronizeResponseWithOneByteOverInlineSize() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		// 30,721 bytes is patch-urls
		PatchInfo patchInfo1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1")
				.setSizeBytes((long)PatchUtils.INLINE_PATCH_MAX_BYTES + 1)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(patchInfo1);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/k1?signed=token");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(url1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		verify(gridManager, never()).getPatchBody(any(), any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithMixedSequence() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		String body1 = "[[[1,1]],[0,\"data1\"]]";
		String body2 = "[[[2,2]],[0,\"data2\"]]";
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		LogicalTimestamp ts3 = new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(3L);
		LogicalTimestamp ts4 = new LogicalTimestamp().setReplicaId(4L).setSequenceNumber(4L);
		PatchInfo small1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("s1").setSizeBytes(100L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo small2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("s2").setSizeBytes(200L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo large = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts3).setS3Key("large").setSizeBytes(40000L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo small3 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts4).setS3Key("s3").setSizeBytes(300L)
				.setExpiresOn(new Timestamp(NOW + 10000));

		// First call: all four candidates, should return first two inline patches
		List<PatchInfo> allCandidates = List.of(small1, small2, large, small3);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(allCandidates);
		JSONArray array1 = new JSONArray(body1);
		JSONArray array2 = new JSONArray(body2);
		doReturn(Optional.of(array1)).when(gridManager).getPatchBody(gridSessionId, small1);
		doReturn(Optional.of(array2)).when(gridManager).getPatchBody(gridSessionId, small2);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patches", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(2, body.length());
		assertEquals(array1.toString(), body.getJSONArray(0).toString());
		assertEquals(array2.toString(), body.getJSONArray(1).toString());

		// Should not fetch large or small3
		verify(gridManager, never()).getPatchBody(gridSessionId, large);
		verify(gridManager, never()).getPatchBody(gridSessionId, small3);
		verify(mockSynapseS3Client, never()).generatePresignedUrl(any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithUrlCandidateBeforeInlineCandidate() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts3 = new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(3L);
		LogicalTimestamp ts4 = new LogicalTimestamp().setReplicaId(4L).setSequenceNumber(4L);
		PatchInfo large = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts3).setS3Key("large").setSizeBytes(40000L)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo small = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts4).setS3Key("small").setSizeBytes(300L)
				.setExpiresOn(new Timestamp(NOW + 10000));

		// Second call: large and small, should return only large as patch-url
		List<PatchInfo> secondCandidates = List.of(large, small);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(secondCandidates);

		URL url = new URL("https://s3.amazonaws.com/bucket/large?signed=token");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(url);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(1, body.length());
		assertEquals(url.toString(), body.getJSONObject(0).getString("url"));

		// Should not presign small
		verify(mockSynapseS3Client, Mockito.times(1)).generatePresignedUrl(any());
		verify(gridManager, never()).getPatchBody(any(), any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithNullSizeCountsToward64MiBCap() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		// First patch has null size, counts as 128,000 bytes
		// Second patch fits within 64 MiB - 128,000
		long firstSize = GridManagerImpl.UNKNOWN_PATCH_SIZE_ESTIMATE_BYTES;
		long secondSize = PatchUtils.MAX_PATCH_BYTES - firstSize;
		PatchInfo nullSizePatch = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("null").setSizeBytes(null)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo knownSizePatch = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("known").setSizeBytes(secondSize)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(nullSizePatch, knownSizePatch);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/null?signed=token1");
		URL url2 = new URL("https://s3.amazonaws.com/bucket/known?signed=token2");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
				.thenReturn(url1, url2);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(2, body.length());
		verify(mockSynapseS3Client, Mockito.times(2)).generatePresignedUrl(any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithNullSizeExceeds64MiBCap() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		// First patch has null size, counts as 128,000 bytes
		// Second patch would exceed 64 MiB cap
		long secondSize = PatchUtils.MAX_PATCH_BYTES - GridManagerImpl.UNKNOWN_PATCH_SIZE_ESTIMATE_BYTES + 1;
		PatchInfo nullSizePatch = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("null").setSizeBytes(null)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo tooBigPatch = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("big").setSizeBytes(secondSize)
				.setExpiresOn(new Timestamp(NOW + 10000));
		List<PatchInfo> candidates = List.of(nullSizePatch, tooBigPatch);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/null?signed=token1");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(url1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		// Only the first patch
		assertEquals(1, body.length());
		verify(mockSynapseS3Client, Mockito.times(1)).generatePresignedUrl(any());
	}

	/**
	 * A compact patch whose JSON is exactly the given number of UTF-8 bytes,
	 * padded with two-byte characters so bytes and characters differ.
	 */
	private static JSONArray patchBodyOfBytes(long rep, long seq, int utf8Bytes) {
		String prefix = String.format("[[[%d,%d]],[0,\"", rep, seq);
		String suffix = "\"]]";
		int padBytes = utf8Bytes - prefix.length() - suffix.length();
		String pad = "\u00e9".repeat(padBytes / 2) + "x".repeat(padBytes % 2);
		JSONArray body = new JSONArray(prefix + pad + suffix);
		assertEquals(utf8Bytes, body.toString().getBytes(StandardCharsets.UTF_8).length);
		return body;
	}

	private PatchInfo patchInfo(long rep, long seq, Long sizeBytes) {
		return new PatchInfo().setSessionId(gridSessionId)
				.setPatchId(new LogicalTimestamp().setReplicaId(rep).setSequenceNumber(seq)).setS3Key("key-" + rep + "-" + seq)
				.setSizeBytes(sizeBytes).setExpiresOn(new Timestamp(NOW + 10000));
	}

	/**
	 * Five inline patches whose reply is exactly the budget plus the given extra
	 * bytes, with the last patch's body absorbing the difference.
	 */
	private List<PatchInfo> stubInlinePatchesFillingBudget(int extraBytes) {
		int patchCount = 5;
		long fixedBytes = GridManagerImpl.emptyResponseBytes(GridManagerImpl.RESPONSE_TYPE_PATCHES) + (patchCount - 1);
		int bodyBytes = 25_000;
		int lastBodyBytes = (int) (GridManagerImpl.PATCH_BATCH_BUDGET_BYTES - fixedBytes - bodyBytes * (patchCount - 1)) + extraBytes;
		List<PatchInfo> candidates = new ArrayList<>();
		for (int i = 1; i <= patchCount; i++) {
			int bytes = i < patchCount ? bodyBytes : lastBodyBytes;
			// the last patch's stored size passes the pre-fetch check, so the serialized size decides
			PatchInfo info = patchInfo(i, i, (long) (i < patchCount ? bytes : bytes - extraBytes));
			doReturn(Optional.of(patchBodyOfBytes(i, i, bytes))).when(gridManager).getPatchBody(gridSessionId, info);
			candidates.add(info);
		}
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		return candidates;
	}

	private static long replyBytes(String payload) {
		return GridManagerImpl.RESPONSE_ENVELOPE_RESERVE_BYTES + payload.getBytes(StandardCharsets.UTF_8).length;
	}

	@Test
	public void testGetNextSynchronizeResponseWithPatchesAtExactBudget() {
		stubInlinePatchesFillingBudget(0);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		assertEquals(GridManagerImpl.PATCH_BATCH_BUDGET_BYTES, replyBytes(payload));
		JSONObject json = new JSONObject(payload);
		assertEquals("patches", json.getString("type"));
		assertEquals(5, json.getJSONArray("body").length());
	}

	@Test
	public void testGetNextSynchronizeResponseWithPatchesOneByteOverBudget() {
		stubInlinePatchesFillingBudget(1);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		// the last patch would exceed the budget by one byte, so the reply ends before it
		assertTrue(replyBytes(payload) < GridManagerImpl.PATCH_BATCH_BUDGET_BYTES);
		JSONObject json = new JSONObject(payload);
		assertEquals("patches", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(4, body.length());
		assertEquals(new JSONArray("[4,4]").toString(), body.getJSONArray(3).getJSONArray(0).getJSONArray(0).toString());
	}

	/**
	 * Five URL patches whose reply is exactly the budget plus the given extra
	 * bytes, with the last URL absorbing the difference.
	 */
	private void stubPatchUrlsFillingBudget(int extraBytes) throws MalformedURLException {
		int patchCount = 5;
		String urlPrefix = "https://dev.grid.patch.sagebase.org/key.json?X-Amz-Signature=";
		// every entry has the same id length, so one measurement fits all
		int entryBytesWithoutPadding = new JSONObject().put("id", new JSONArray("[1,1]")).put("url", urlPrefix).toString().length();
		long fixedBytes = GridManagerImpl.emptyResponseBytes(GridManagerImpl.RESPONSE_TYPE_PATCH_URLS) + (patchCount - 1);
		int padding = 20_000;
		int lastPadding = (int) (GridManagerImpl.PATCH_BATCH_BUDGET_BYTES - fixedBytes
				- (long) (entryBytesWithoutPadding + padding) * (patchCount - 1) - entryBytesWithoutPadding) + extraBytes;
		List<PatchInfo> candidates = new ArrayList<>();
		List<URL> urls = new ArrayList<>();
		for (int i = 1; i <= patchCount; i++) {
			candidates.add(patchInfo(i, i, 200_000L));
			urls.add(new URL(urlPrefix + "a".repeat(i < patchCount ? padding : lastPadding)));
		}
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
				.thenReturn(urls.get(0), urls.subList(1, urls.size()).toArray(new URL[0]));
	}

	@Test
	public void testGetNextSynchronizeResponseWithPatchUrlsAtExactBudget() throws MalformedURLException {
		stubPatchUrlsFillingBudget(0);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		assertEquals(GridManagerImpl.PATCH_BATCH_BUDGET_BYTES, replyBytes(payload));
		JSONObject json = new JSONObject(payload);
		assertEquals("patch-urls", json.getString("type"));
		assertEquals(5, json.getJSONArray("body").length());
	}

	@Test
	public void testGetNextSynchronizeResponseWithPatchUrlsOneByteOverBudget() throws MalformedURLException {
		stubPatchUrlsFillingBudget(1);

		// call under test
		String payload = gridManager.getNextSynchronizeResponse(eventContext, clock).get();

		assertTrue(replyBytes(payload) < GridManagerImpl.PATCH_BATCH_BUDGET_BYTES);
		JSONObject json = new JSONObject(payload);
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(4, body.length());
		assertEquals(new JSONArray("[4,4]").toString(), body.getJSONObject(3).getJSONArray("id").toString());
	}

	@Test
	public void testGetNextSynchronizeResponseWith64MiBCapStopsPatchUrls() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		LogicalTimestamp ts2 = new LogicalTimestamp().setReplicaId(2L).setSequenceNumber(2L);
		// Two patches of 40 MiB each - only first should fit
		PatchInfo patch1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1")
				.setSizeBytes(40L * 1024 * 1024)
				.setExpiresOn(new Timestamp(NOW + 10000));
		PatchInfo patch2 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts2).setS3Key("k2")
				.setSizeBytes(40L * 1024 * 1024)
				.setExpiresOn(new Timestamp(NOW + 10000));

		List<PatchInfo> candidates = List.of(patch1, patch2);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/k1?signed=token1");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(url1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		// Only first patch should be included
		assertEquals(1, body.length());
		verify(mockSynapseS3Client, Mockito.times(1)).generatePresignedUrl(any());
	}

	@Test
	public void testGetNextSynchronizeResponseWithSinglePatchOver64MiB() throws MalformedURLException {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		// Single patch over 64 MiB - should still be sent alone
		PatchInfo patch1 = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("k1")
				.setSizeBytes(70L * 1024 * 1024)
				.setExpiresOn(new Timestamp(NOW + 10000));

		List<PatchInfo> candidates = List.of(patch1);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		URL url1 = new URL("https://s3.amazonaws.com/bucket/k1?signed=token1");
		when(mockSynapseS3Client.generatePresignedUrl(any(GeneratePresignedUrlRequest.class))).thenReturn(url1);

		// call under test
		Optional<String> result = gridManager.getNextSynchronizeResponse(eventContext, clock);

		assertTrue(result.isPresent());
		JSONObject json = new JSONObject(result.get());
		assertEquals("patch-urls", json.getString("type"));
		JSONArray body = json.getJSONArray("body");
		assertEquals(1, body.length());
		assertEquals(url1.toString(), body.getJSONObject(0).getString("url"));
	}

	@Test
	public void testGetNextSynchronizeResponseWithExpiredPatchUrl() {
		when(mockGridDao.getConnection(connectionId)).thenReturn(
				Optional.of(new GridConnectionInfo().setSessionId(gridSessionId).setConnectionId(connectionId)));

		when(mockClock.currentTimeMillis()).thenReturn(NOW);
		LogicalTimestamp ts1 = new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L);
		// Expired patch
		PatchInfo expiredPatch = new PatchInfo().setSessionId(gridSessionId).setPatchId(ts1).setS3Key("expired")
				.setSizeBytes(50000L)
				.setExpiresOn(new Timestamp(NOW - 1L)); // Already expired

		List<PatchInfo> candidates = List.of(expiredPatch);
		when(mockGridDao.listMissingPatchInfoForClock(gridSessionId, clock, GridManagerImpl.PATCH_BATCH_CANDIDATE_LIMIT))
				.thenReturn(candidates);

		// call under test
		String message = assertThrows(NotFoundException.class, () -> {
			gridManager.getNextSynchronizeResponse(eventContext, clock);
		}).getMessage();

		assertEquals("The requested patch has expired: LogicalTimestamp [replicaId=1, sequenceNumber=1]", message);
		verify(mockSynapseS3Client, never()).generatePresignedUrl(any());
	}

	@Test
	public void testSavePatchWithNullSessionId() {
		gridSessionId = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.savePatch(gridSessionId, patchId, patchBody.toString());
		}).getMessage();

		assertEquals("sessionId is required.", message);
		verify(mockS3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
		verify(mockGridDao, never()).savePatch(any(), any(), any(), anyLong());
	}

	@Test
	public void testBackfillGridSessionChanges() {
		List<String> firstBatch = List.of(
				GridUtils.gridSessionIdAsString(100L),
				GridUtils.gridSessionIdAsString(200L));
		List<String> emptyBatch = Collections.emptyList();
		when(mockGridDao.listAllSessionIds(100, 0)).thenReturn(firstBatch);
		when(mockGridDao.listAllSessionIds(100, 100)).thenReturn(emptyBatch);

		// call under test
		long count = gridManager.backfillGridSessionChanges();

		assertEquals(2L, count);
		verify(mockTransactionalMessenger).sendMessageAfterCommit(
				"100", org.sagebionetworks.repo.model.ObjectType.GRID_SESSION,
				org.sagebionetworks.repo.model.message.ChangeType.UPDATE);
		verify(mockTransactionalMessenger).sendMessageAfterCommit(
				"200", org.sagebionetworks.repo.model.ObjectType.GRID_SESSION,
				org.sagebionetworks.repo.model.message.ChangeType.UPDATE);
	}

	@Test
	public void testBackfillGridSessionChangesWithNoSessions() {
		when(mockGridDao.listAllSessionIds(100, 0)).thenReturn(Collections.emptyList());

		// call under test
		long count = gridManager.backfillGridSessionChanges();

		assertEquals(0L, count);
		verify(mockTransactionalMessenger, never()).sendMessageAfterCommit(any(), any(), any());
	}

	@Test
	public void testListReplicas() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		List<GridReplicaInfo> replicas = List.of(
				new GridReplicaInfo().setReplicaId(1L).setCreatedBy("123").setIsConnected(true)
						.setReplicaType(GridReplicaType.USER),
				new GridReplicaInfo().setReplicaId(2L).setCreatedBy("456").setIsConnected(false)
						.setReplicaType(GridReplicaType.AGENT));
		when(mockGridDao.listReplicas(gridSessionId, 51L, 0L)).thenReturn(replicas);

		ListGridReplicasRequest request = new ListGridReplicasRequest().setGridSessionId(gridSessionId);

		// call under test
		ListGridReplicasResponse response = gridManager.listReplicas(mockUser, request);

		ListGridReplicasResponse expected = new ListGridReplicasResponse().setPage(replicas).setNextPageToken(null);
		assertEquals(expected, response);
	}

	@Test
	public void testListReplicasWithNextPageToken() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		List<GridReplicaInfo> page = IntStream.range(0, 51)
				.mapToObj(i -> new GridReplicaInfo().setReplicaId((long) i).setCreatedBy("123").setIsConnected(false)
						.setReplicaType(GridReplicaType.USER))
				.collect(Collectors.toList());
		when(mockGridDao.listReplicas(gridSessionId, 51L, 0L)).thenReturn(page);

		ListGridReplicasRequest request = new ListGridReplicasRequest().setGridSessionId(gridSessionId);

		// call under test
		ListGridReplicasResponse response = gridManager.listReplicas(mockUser, request);

		assertEquals(50, response.getPage().size());
		assertNotNull(response.getNextPageToken());
		assertEquals("50a50", response.getNextPageToken());
	}

	@Test
	public void testListReplicasWithNullUser() {
		mockUser = null;
		ListGridReplicasRequest request = new ListGridReplicasRequest().setGridSessionId(gridSessionId);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listReplicas(mockUser, request);
		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListReplicasWithNullRequest() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listReplicas(mockUser, null);
		}).getMessage();
		assertEquals("request is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	@Test
	public void testListReplicasWithNullGridSessionId() {
		ListGridReplicasRequest request = new ListGridReplicasRequest().setGridSessionId(null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.listReplicas(mockUser, request);
		}).getMessage();
		assertEquals("request.gridSessionId is required.", message);
		verifyNoMoreInteractions(mockGridDao);
	}

	private GridQueryJobRequest buildQueryRequest(Long replicaId) {
		return new GridQueryJobRequest()
				.setSessionId(gridSessionId)
				.setReplicaId(replicaId)
				.setQueryRequest(new QueryRequest().setQuery(new org.sagebionetworks.repo.model.grid.query.Query()));
	}

	@Test
	public void testQueryGridWithValidRequest() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		GridHeader header = new GridHeader().setReplicaId(replicaId);
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId)).thenReturn(Optional.of(header));
		QueryResult expectedQueryResult = new QueryResult();
		when(mockGridReplicaViewManager.querySinglePageAsQueryResult(eq(header), any(QueryElement.class)))
				.thenReturn(expectedQueryResult);

		// call under test
		GridQueryJobResponse result = gridManager.queryGrid(mockUser, buildQueryRequest(replicaId));

		assertEquals(expectedQueryResult, result.getQueryResult());
		verify(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		verify(mockGridDao).getSingletonConnection(gridSessionId, EventSource.INTERNAL);
		verify(mockGridReplicaViewManager).readHeader(gridSessionId, replicaId, replicaId);
		verify(mockGridReplicaViewManager).querySinglePageAsQueryResult(eq(header), any(QueryElement.class));
	}

	@Test
	public void testQueryGridWithNullUser() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(null, buildQueryRequest(replicaId));
		}).getMessage();
		assertEquals("user is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNullRequest() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, null);
		}).getMessage();
		assertEquals("request is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNullSessionId() {
		GridQueryJobRequest request = buildQueryRequest(replicaId).setSessionId(null);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, request);
		}).getMessage();
		assertEquals("request.sessionId is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNullReplicaId() {
		GridQueryJobRequest request = buildQueryRequest(null);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, request);
		}).getMessage();
		assertEquals("request.replicaId is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNullQueryRequest() {
		GridQueryJobRequest request = buildQueryRequest(replicaId).setQueryRequest(null);
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, request);
		}).getMessage();
		assertEquals("request.queryRequest is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNullQuery() {
		GridQueryJobRequest request = buildQueryRequest(replicaId)
				.setQueryRequest(new QueryRequest());
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, request);
		}).getMessage();
		assertEquals("request.queryRequest.query is required.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithNoLimitDefaultsTo100() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		GridHeader header = new GridHeader().setReplicaId(replicaId);
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId)).thenReturn(Optional.of(header));
		when(mockGridReplicaViewManager.querySinglePageAsQueryResult(eq(header), any(QueryElement.class)))
				.thenReturn(new QueryResult());

		GridQueryJobRequest request = buildQueryRequest(replicaId);

		// call under test
		gridManager.queryGrid(mockUser, request);

		assertEquals(GridManagerImpl.DEFAULT_QUERY_LIMIT, request.getQueryRequest().getQuery().getLimit());
	}

	@Test
	public void testQueryGridWithUnauthorizedUser() {
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.accessDenied("not allowed"));

		assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, buildQueryRequest(replicaId));
		});
		verifyNoMoreInteractions(mockGridReplicaViewManager);
		verify(mockGridDao, never()).getSingletonConnection(any(), any());
	}

	@Test
	public void testQueryGridWithNoInternalConnection() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL)).thenReturn(Optional.empty());

		assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, buildQueryRequest(replicaId));
		});
		verifyNoMoreInteractions(mockGridReplicaViewManager);
	}

	@Test
	public void testQueryGridWithLimitAlreadySet() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId))
				.thenReturn(Optional.of(new GridHeader().setReplicaId(replicaId)));
		when(mockGridReplicaViewManager.querySinglePageAsQueryResult(any(), any(QueryElement.class)))
				.thenReturn(new QueryResult());

		Long existingLimit = 50L;
		GridQueryJobRequest request = new GridQueryJobRequest()
				.setSessionId(gridSessionId)
				.setReplicaId(replicaId)
				.setQueryRequest(new QueryRequest().setQuery(
						new org.sagebionetworks.repo.model.grid.query.Query().setLimit(existingLimit)));

		// call under test
		gridManager.queryGrid(mockUser, request);

		assertEquals(existingLimit, request.getQueryRequest().getQuery().getLimit());
	}

	@Test
	public void testQueryGridWithNoHeader() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId))
				.thenReturn(Optional.empty());

		assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			gridManager.queryGrid(mockUser, buildQueryRequest(replicaId));
		});
		verify(mockGridReplicaViewManager, never()).querySinglePageAsQueryResult(any(), any());
	}

	// ─── executeGridUpdate ───────────────────────────────────────────────────────

	private GridHeader buildUpdateHeader() {
		return new GridHeader()
				.setOrderedColumns(List.of(new Column().setName("colA").setVectorIndex(0),
						new Column().setName("colB").setVectorIndex(1)))
				.setClockSequenceMaximum(500L);
	}

	private RowView buildRowView(long rep, long seq) {
		return buildRowView(rep, seq, new JSONObject());
	}

	private RowView buildRowView(long rep, long seq, JSONObject rowJsonDocument) {
		LogicalTimestamp vectorId = new LogicalTimestamp().setReplicaId(rep).setSequenceNumber(seq);
		return new RowView().setRowObject(
				new RowObject().setData(new RowData().setVectorId(vectorId).setRowJsonDocument(rowJsonDocument)));
	}

	private JSONObject buildRawUpdate(String columnName, Object value) {
		return JDOSecondaryPropertyUtils.createJSONObjectForEntity(
				new Update().setSet(List.of(new LiteralSetValue().setColumnName(columnName).setValue(value))));
	}

	@Test
	public void testExecuteGridUpdateWithValidUpdate() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		List<RowView> rows = List.of(buildRowView(1L, 1L), buildRowView(1L, 2L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(rows.iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")));
		ChangeSetCapture capture = ChangeSetCapture.capture(mockPatchBuilderPublisher);

		// call under test
		long count = gridManager.executeGridUpdate(header, connection, rawUpdate);

		assertEquals(2L, count);
		assertEquals(List.of(new ChangeSet(connection, 500L, List.of(
				new UpdateRowChange(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(1L),
						List.of(new ConValue(ConType.STRING, "newValue")), new Integer[] { 0 }),
				new UpdateRowChange(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L),
						List.of(new ConValue(ConType.STRING, "newValue")), new Integer[] { 0 })))),
				capture.getChangeSets());
	}

	@Test
	public void testExecuteGridUpdateWithSomeRowsSkipped() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		List<RowView> rows = List.of(buildRowView(1L, 1L), buildRowView(1L, 2L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(rows.iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")))
				.thenReturn(Optional.empty());

		// call under test
		long count = gridManager.executeGridUpdate(header, connection, rawUpdate);

		assertEquals(1L, count);
	}

	@Test
	public void testExecuteGridUpdateWithAllRowsSkipped() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		List<RowView> rows = List.of(buildRowView(1L, 1L), buildRowView(1L, 2L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(rows.iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.empty());

		// call under test
		long count = gridManager.executeGridUpdate(header, connection, rawUpdate);

		assertEquals(0L, count);
		verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
	}

	@Test
	public void testExecuteGridUpdateWithFilters() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		// Build a raw update that includes a filter
		JSONObject rawUpdate = JDOSecondaryPropertyUtils.createJSONObjectForEntity(
				new Update()
						.setSet(List.of(new LiteralSetValue().setColumnName("colA").setValue("newValue")))
						.setFilters(List.of(
								new org.sagebionetworks.repo.model.grid.query.RowSelectionFilter().setIsSelected(true))));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(List.of(buildRowView(1L, 1L)).iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")));

		// call under test
		long count = gridManager.executeGridUpdate(header, connection, rawUpdate);

		assertEquals(1L, count);
		// verify the query iterator was called with a QueryElement that has the filter
		ArgumentCaptor<QueryElement> queryCaptor = ArgumentCaptor.forClass(QueryElement.class);
		verify(mockGridReplicaViewManager).getQueryIterator(eq(header), queryCaptor.capture());
		assertNotNull(queryCaptor.getValue().getWhere());
		assertFalse(queryCaptor.getValue().getWhere().isEmpty());
	}

	@Test
	public void testExecuteGridUpdateWithUnknownColumnName() throws Exception {
		GridHeader header = buildUpdateHeader(); // has colA and colB
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		// Set value targets a column that does not exist in the header
		JSONObject rawUpdate = buildRawUpdate("unknownCol", "value");

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.executeGridUpdate(header, connection, rawUpdate);
		}).getMessage();

		assertEquals("Column name: unknownCol not found.", message);
	}

	@Test
	public void testExecuteGridUpdateWithNoRows() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(Collections.emptyIterator());

		// call under test
		long count = gridManager.executeGridUpdate(header, connection, rawUpdate);

		assertEquals(0L, count);
		verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
	}

	// ─── executeGridUpdatePreview ─────────────────────────────────────────────────

	@Test
	public void testExecuteGridUpdatePreviewWithValidUpdate() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		List<RowView> rows = List.of(buildRowView(1L, 1L), buildRowView(1L, 2L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(rows.iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")));

		// call under test
		List<Row> preview = gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		assertEquals(2, preview.size());
		assertEquals("1.1", preview.get(0).getRowId());
		assertEquals("newValue", ((JSONObject) preview.get(0).getData()).get("colA"));
		assertEquals("1.2", preview.get(1).getRowId());
		assertEquals("newValue", ((JSONObject) preview.get(1).getData()).get("colA"));
		// A preview must never publish a change.
		verify(mockPatchBuilderPublisher, never()).sendChangesToPatchBuilder(any(), any(), any());
	}

	@Test
	public void testExecuteGridUpdatePreviewPrePopulatesUnchangedCells() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		// The row already has a value in the untouched column colB.
		JSONObject currentRow = new JSONObject().put("colA", "oldValue").put("colB", "keepMe");
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(List.of(buildRowView(1L, 1L, currentRow)).iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")));

		// call under test
		List<Row> preview = gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		assertEquals(1, preview.size());
		JSONObject data = (JSONObject) preview.get(0).getData();
		assertEquals("newValue", data.get("colA"));
		// The untouched column is carried through so the preview shows the whole resulting row.
		assertEquals("keepMe", data.get("colB"));
	}

	@Test
	public void testExecuteGridUpdatePreviewWithNullValue() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "ignored");
		JSONObject currentRow = new JSONObject().put("colA", "oldValue");
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(List.of(buildRowView(1L, 1L, currentRow)).iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.NULL, JSONObject.NULL)));

		// call under test
		List<Row> preview = gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		assertEquals(1, preview.size());
		JSONObject data = (JSONObject) preview.get(0).getData();
		// A NULL set value renders as an explicit JSON null, overwriting the current value.
		assertTrue(data.has("colA"));
		assertTrue(data.isNull("colA"));
	}

	@Test
	public void testExecuteGridUpdatePreviewWithUndefinedValue() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "ignored");
		JSONObject currentRow = new JSONObject().put("colA", "oldValue").put("colB", "keepMe");
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(List.of(buildRowView(1L, 1L, currentRow)).iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.UNDEFINED, null)));

		// call under test
		List<Row> preview = gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		assertEquals(1, preview.size());
		JSONObject data = (JSONObject) preview.get(0).getData();
		// An UNDEFINED set value removes the cell entirely (undefined == key absent).
		assertFalse(data.has("colA"));
		// Other columns are untouched.
		assertEquals("keepMe", data.get("colB"));
	}

	@Test
	public void testExecuteGridUpdatePreviewWithSkippedRow() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue");
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(List.of(buildRowView(1L, 1L), buildRowView(1L, 2L)).iterator());
		when(mockSetValueProcessorFactory.createConValue(any(), any(), any()))
				.thenReturn(Optional.of(new ConValue(ConType.STRING, "newValue")))
				.thenReturn(Optional.empty());

		// call under test
		List<Row> preview = gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		// The skipped row is excluded from the preview.
		assertEquals(1, preview.size());
		assertEquals("1.1", preview.get(0).getRowId());
	}

	@Test
	public void testExecuteGridUpdatePreviewWithNoLimitCapsAtTen() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("colA", "newValue"); // no limit set
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(Collections.emptyIterator());

		// call under test
		gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		ArgumentCaptor<QueryElement> queryCaptor = ArgumentCaptor.forClass(QueryElement.class);
		verify(mockGridReplicaViewManager).getQueryIterator(eq(header), queryCaptor.capture());
		assertEquals(10L, (long) queryCaptor.getValue().getLimit());
	}

	@Test
	public void testExecuteGridUpdatePreviewWithSmallerLimitHonored() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = JDOSecondaryPropertyUtils.createJSONObjectForEntity(new Update()
				.setSet(List.of(new LiteralSetValue().setColumnName("colA").setValue("newValue"))).setLimit(5L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(Collections.emptyIterator());

		// call under test
		gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		ArgumentCaptor<QueryElement> queryCaptor = ArgumentCaptor.forClass(QueryElement.class);
		verify(mockGridReplicaViewManager).getQueryIterator(eq(header), queryCaptor.capture());
		// A caller limit below the preview cap is honored as-is.
		assertEquals(5L, (long) queryCaptor.getValue().getLimit());
	}

	@Test
	public void testExecuteGridUpdatePreviewWithLargeLimitCappedAtTen() throws Exception {
		GridHeader header = buildUpdateHeader();
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = JDOSecondaryPropertyUtils.createJSONObjectForEntity(new Update()
				.setSet(List.of(new LiteralSetValue().setColumnName("colA").setValue("newValue"))).setLimit(50L));
		when(mockGridReplicaViewManager.getQueryIterator(eq(header), any(QueryElement.class)))
				.thenReturn(Collections.emptyIterator());

		// call under test
		gridManager.executeGridUpdatePreview(header, connection, rawUpdate);

		ArgumentCaptor<QueryElement> queryCaptor = ArgumentCaptor.forClass(QueryElement.class);
		verify(mockGridReplicaViewManager).getQueryIterator(eq(header), queryCaptor.capture());
		// A caller limit above the preview cap is clamped down to 10.
		assertEquals(10L, (long) queryCaptor.getValue().getLimit());
	}

	@Test
	public void testExecuteGridUpdatePreviewWithUnknownColumnName() throws Exception {
		GridHeader header = buildUpdateHeader(); // has colA and colB
		GridConnectionInfo connection = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("conn1");
		JSONObject rawUpdate = buildRawUpdate("unknownCol", "value");

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.executeGridUpdatePreview(header, connection, rawUpdate);
		}).getMessage();

		assertEquals("Column name: unknownCol not found.", message);
		verify(mockGridReplicaViewManager, never()).getQueryIterator(any(), any(QueryElement.class));
	}

	// ─── updateGrid ──────────────────────────────────────────────────────────────

	private GridUpdateJobRequest buildUpdateRequest(Long replicaId) {
		return new GridUpdateJobRequest()
				.setSessionId(gridSessionId)
				.setReplicaId(replicaId)
				.setUpdateRequest(new GridUpdateRequest()
						.setUpdate(new UpdateBatch().setBatch(List.of(
								new Update().setSet(List.of(
										new LiteralSetValue().setColumnName("colA").setValue("val1")))))));
	}

	private final GridConnectionInfo apiConnection = new GridConnectionInfo().setConnectionId("api-conn");

	@Test
	public void testUpdateGridWithValidRequest() throws Exception {
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		GridHeader header = buildUpdateHeader();
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId))
				.thenReturn(Optional.of(header));
		doReturn(2L).when(gridManager).executeGridUpdate(eq(header), eq(apiConnection), any(JSONObject.class));

		// call under test
		GridUpdateJobResponse response = gridManager.updateGrid(mockUser, buildUpdateRequest(replicaId), apiConnection);

		assertNotNull(response.getUpdateResponse());
		assertEquals(2L, (long) response.getUpdateResponse().getTotalRowsUpdated());
		verify(mockGridDao, never()).getConnection(any(), any());
		verify(mockGridDao, never()).createConnection(any());
	}

	@Test
	public void testUpdateGridWithNullUser() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateGrid(null, buildUpdateRequest(replicaId), apiConnection);
		});
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithNullSessionId() {
		GridUpdateJobRequest request = buildUpdateRequest(replicaId).setSessionId(null);
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, request, apiConnection);
		});
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithNullReplicaId() {
		GridUpdateJobRequest request = buildUpdateRequest(null);
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, request, apiConnection);
		});
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithNullRequest() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, null, apiConnection);
		});
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithNullPublishingConnection() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, buildUpdateRequest(replicaId), null);
		});
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithUnauthorizedUser() {
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.accessDenied("not allowed"));
		assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, buildUpdateRequest(replicaId), apiConnection);
		});
		verifyNoMoreInteractions(mockGridReplicaViewManager);
		verify(mockGridDao, never()).getSingletonConnection(any(), any());
	}

	@Test
	public void testUpdateGridWithNoInternalConnection() {
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL)).thenReturn(Optional.empty());
		assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, buildUpdateRequest(replicaId), apiConnection);
		});
		verifyNoMoreInteractions(mockGridReplicaViewManager);
	}

	@Test
	public void testUpdateGridWithNoHeader() throws Exception {
		GridConnectionInfo internalConnection = new GridConnectionInfo().setReplicaId(replicaId);
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getSingletonConnection(gridSessionId, EventSource.INTERNAL))
				.thenReturn(Optional.of(internalConnection));
		when(mockGridReplicaViewManager.readHeader(gridSessionId, replicaId, replicaId))
				.thenReturn(Optional.empty());

		assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			gridManager.updateGrid(mockUser, buildUpdateRequest(replicaId), apiConnection);
		});
		verify(gridManager, never()).executeGridUpdate(any(), any(), any());
	}

	// ─── getOrCreateApiConnection ──────────────────────────────────────────────

	@Test
	public void testGetOrCreateApiConnectionWithExistingConnection() {
		when(mockUser.getId()).thenReturn(userId);
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getConnection(gridSessionId, replicaId)).thenReturn(Optional.of(apiConnection));

		// call under test
		GridConnectionInfo result = gridManager.getOrCreateApiConnection(mockUser, gridSessionId, replicaId);

		assertEquals(apiConnection, result);
		verify(mockGridDao, never()).createConnection(any());
	}

	@Test
	public void testGetOrCreateApiConnectionWithNoExistingConnectionCreatesOne() {
		when(mockUser.getId()).thenReturn(userId);
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		when(mockGridDao.getConnection(gridSessionId, replicaId))
				.thenReturn(Optional.empty())
				.thenReturn(Optional.of(apiConnection));

		// call under test
		GridConnectionInfo result = gridManager.getOrCreateApiConnection(mockUser, gridSessionId, replicaId);

		assertEquals(apiConnection, result);
		ArgumentCaptor<GridConnectionInfo> connCaptor = ArgumentCaptor.forClass(GridConnectionInfo.class);
		verify(mockGridDao).createConnection(connCaptor.capture());
		assertEquals(EventSource.API, connCaptor.getValue().getSource());
		assertEquals(gridSessionId, connCaptor.getValue().getSessionId());
		assertEquals(replicaId, connCaptor.getValue().getReplicaId());
		assertEquals(userId, connCaptor.getValue().getCreatedBy());
	}

	@Test
	public void testGetOrCreateApiConnectionWithConnectionCreationFailure() {
		when(mockUser.getId()).thenReturn(userId);
		doNothing().when(gridManager).validGridSessionAccess(mockUser, gridSessionId);
		doNothing().when(gridManager).validateRepicaOwner(mockUser, gridSessionId, replicaId);
		// both getConnection calls return empty — simulates a failed lazy creation
		when(mockGridDao.getConnection(gridSessionId, replicaId)).thenReturn(Optional.empty());

		assertThrows(IllegalStateException.class, () -> {
			// call under test
			gridManager.getOrCreateApiConnection(mockUser, gridSessionId, replicaId);
		});
	}

	@Test
	public void testGetOrCreateApiConnectionWithUnauthorizedUser() {
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.accessDenied("not allowed"));
		assertThrows(UnauthorizedException.class, () -> {
			// call under test
			gridManager.getOrCreateApiConnection(mockUser, gridSessionId, replicaId);
		});
		verify(mockGridDao, never()).createConnection(any());
	}

	@Test
	public void testGetOrCreateApiConnectionWithNullReplicaId() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.getOrCreateApiConnection(mockUser, gridSessionId, null);
		});
		verifyNoMoreInteractions(mockGridDao);
	}

	// ─── getOrCreateUserConnection ─────────────────────────────────────────────

	@Test
	public void testGetOrCreateUserConnectionWithExistingConnection() {
		when(mockUser.getId()).thenReturn(userId);
		GridConnectionInfo existing = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("import-conn");
		when(mockGridDao.getUserConnection(gridSessionId, userId, EventSource.IMPORT)).thenReturn(Optional.of(existing));

		// call under test
		GridConnectionInfo result = gridManager.getOrCreateUserConnection(gridSessionId, mockUser, EventSource.IMPORT);

		assertEquals(existing, result);
		verify(mockGridReplicaConnectionManager, never()).createReplica(any(), any(), anyBoolean(), any());
		verify(mockGridDao, never()).createConnection(any());
	}

	@Test
	public void testGetOrCreateUserConnectionCreatesReplicaAndConnectionWhenAbsent() {
		when(mockUser.getId()).thenReturn(userId);
		GridReplica newReplica = new GridReplica().setReplicaId(replicaId);
		GridConnectionInfo created = new GridConnectionInfo().setReplicaId(replicaId).setConnectionId("import-conn");
		when(mockGridDao.getUserConnection(gridSessionId, userId, EventSource.IMPORT)).thenReturn(Optional.empty());
		when(mockGridReplicaConnectionManager.createReplica(userId, gridSessionId, false, EventSource.IMPORT))
				.thenReturn(newReplica);
		when(mockGridDao.getConnection(gridSessionId, replicaId))
				.thenReturn(Optional.empty())
				.thenReturn(Optional.of(created));

		// call under test
		GridConnectionInfo result = gridManager.getOrCreateUserConnection(gridSessionId, mockUser, EventSource.IMPORT);

		assertEquals(created, result);
		ArgumentCaptor<GridConnectionInfo> connCaptor = ArgumentCaptor.forClass(GridConnectionInfo.class);
		verify(mockGridDao).createConnection(connCaptor.capture());
		assertEquals(EventSource.IMPORT, connCaptor.getValue().getSource());
		assertEquals(gridSessionId, connCaptor.getValue().getSessionId());
		assertEquals(replicaId, connCaptor.getValue().getReplicaId());
		assertEquals(userId, connCaptor.getValue().getCreatedBy());
	}

	@ParameterizedTest
	@EnumSource(value = EventSource.class, names = { "WEBSOCKET", "AGENT", "API", "IMPORT" }, mode = EnumSource.Mode.EXCLUDE)
	public void testGetOrCreateUserConnectionRejectsSingletonOrServiceSource(EventSource source) {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			gridManager.getOrCreateUserConnection(gridSessionId, mockUser, source);
		}).getMessage();

		assertEquals("The source must be a non-singleton, user-origin EventSource.", message);
		verifyNoMoreInteractions(mockGridDao, mockGridReplicaConnectionManager);
	}

	@Test
	public void testUpdateSessionBenefactorIdsDelegatesToDaoAndEvicts() {
		Set<Long> benefactorIds = Set.of(111L, 222L);
		doNothing().when(gridManager).evictUnauthorizedConnections(gridSessionId);

		// call under test
		gridManager.updateSessionBenefactorIds(gridSessionId, benefactorIds);

		verify(mockGridDao).updateSessionBenefactorIds(gridSessionId, benefactorIds);
		verify(gridManager).evictUnauthorizedConnections(gridSessionId);
	}

	@Test
	public void testEvictUnauthorizedConnectionsWithUnauthorizedUser() {
		Long connectedUserId = 999L;
		GridConnectionInfo connection = new GridConnectionInfo()
				.setConnectionId(connectionId)
				.setSource(EventSource.WEBSOCKET)
				.setCreatedBy(connectedUserId);
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(List.of(connection));
		when(mockUserManager.getUserInfo(connectedUserId)).thenReturn(mockUser);
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.accessDenied("no access"));
		when(mockApiGatewayClient.deleteConnection(any(DeleteConnectionRequest.class)))
				.thenReturn(java.util.concurrent.CompletableFuture.completedFuture(
						DeleteConnectionResponse.builder().build()));

		// call under test
		gridManager.evictUnauthorizedConnections(gridSessionId);

		verify(mockApiGatewayClient).deleteConnection(
				eq(DeleteConnectionRequest.builder().connectionId(connectionId).build()));
		verify(mockGridDao, never()).removeConnection(any());
	}

	@Test
	public void testEvictUnauthorizedConnectionsWithAuthorizedUser() {
		Long connectedUserId = 999L;
		GridConnectionInfo connection = new GridConnectionInfo()
				.setConnectionId(connectionId)
				.setSource(EventSource.WEBSOCKET)
				.setCreatedBy(connectedUserId);
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(List.of(connection));
		when(mockUserManager.getUserInfo(connectedUserId)).thenReturn(mockUser);
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.authorized());

		// call under test
		gridManager.evictUnauthorizedConnections(gridSessionId);

		verify(mockApiGatewayClient, never()).deleteConnection(any(DeleteConnectionRequest.class));
		verify(mockGridDao, never()).removeConnection(any());
	}

	@Test
	public void testEvictUnauthorizedConnectionsSkipsNonWebsocket() {
		GridConnectionInfo internalConnection = new GridConnectionInfo()
				.setConnectionId(connectionId)
				.setSource(EventSource.INTERNAL)
				.setCreatedBy(userId);
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(List.of(internalConnection));

		// call under test
		gridManager.evictUnauthorizedConnections(gridSessionId);

		verify(mockUserManager, never()).getUserInfo(any());
		verify(mockGridAuthManager, never()).hasGridSessionAccess(any(), any());
		verify(mockApiGatewayClient, never()).deleteConnection(any(DeleteConnectionRequest.class));
	}

	@Test
	public void testEvictUnauthorizedConnectionsWithDeletedUser() {
		Long connectedUserId = 999L;
		GridConnectionInfo connection = new GridConnectionInfo()
				.setConnectionId(connectionId)
				.setSource(EventSource.WEBSOCKET)
				.setCreatedBy(connectedUserId);
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(List.of(connection));
		when(mockUserManager.getUserInfo(connectedUserId)).thenThrow(new NotFoundException("user deleted"));
		when(mockApiGatewayClient.deleteConnection(any(DeleteConnectionRequest.class)))
				.thenReturn(java.util.concurrent.CompletableFuture.completedFuture(
						DeleteConnectionResponse.builder().build()));

		// call under test — deleted user's stale connection must be force-closed
		gridManager.evictUnauthorizedConnections(gridSessionId);

		verify(mockApiGatewayClient).deleteConnection(
				eq(DeleteConnectionRequest.builder().connectionId(connectionId).build()));
	}

	@Test
	public void testEvictUnauthorizedConnectionsWithGoneConnection() {
		Long connectedUserId = 999L;
		GridConnectionInfo connection = new GridConnectionInfo()
				.setConnectionId(connectionId)
				.setSource(EventSource.WEBSOCKET)
				.setCreatedBy(connectedUserId);
		when(mockGridDao.listConnections(gridSessionId)).thenReturn(List.of(connection));
		when(mockUserManager.getUserInfo(connectedUserId)).thenReturn(mockUser);
		when(mockGridAuthManager.hasGridSessionAccess(mockUser, gridSessionId))
				.thenReturn(AuthorizationStatus.accessDenied("no access"));
		// GoneException wrapped in CompletionException — connection already closed
		when(mockApiGatewayClient.deleteConnection(any(DeleteConnectionRequest.class)))
				.thenReturn(java.util.concurrent.CompletableFuture.failedFuture(
						GoneException.builder().build()));

		// call under test — GoneException causes direct DB cleanup since $disconnect won't fire
		gridManager.evictUnauthorizedConnections(gridSessionId);

		verify(mockGridDao).removeConnection(connectionId);
	}

}
