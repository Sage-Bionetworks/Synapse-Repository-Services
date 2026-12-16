package org.sagebionetworks.grid.workers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.grid.workers.message.ConnectionMessage;
import org.sagebionetworks.grid.workers.message.DisconnectedMessage;
import org.sagebionetworks.grid.workers.message.NewPatchFileRegistrationMessage;
import org.sagebionetworks.grid.workers.message.NewPatchRegistrationMessage;
import org.sagebionetworks.grid.workers.message.PingMessage;
import org.sagebionetworks.grid.workers.message.SynchronizeClockMessage;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.grid.GridManager;
import org.sagebionetworks.repo.manager.grid.response.GridEventResponsePublisher;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.internal.Connection;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.EntityFactory;

@ExtendWith(MockitoExtension.class)
public class GridEventListenerTest {

	@Mock
	private GridEventResponsePublisher mockPublisher;
	@Mock
	private UserManager mockUserManager;
	@Mock
	private GridManager mockManager;
	@Mock
	private UserInfo mockUser;
	@Captor
	private ArgumentCaptor<List<EventContext>> contextsCaptor;

	@InjectMocks
	private GridEventListener listener;

	private EventType eventType;
	private EventSource eventSource;
	private String connectionId;
	private EventContext context;
	private PingMessage pingMessgae;
	private Connection connection;
	private ConnectionMessage connectionMessage;
	private Long userId;
	private DisconnectedMessage disconnectMessage;
	private NewPatchRegistrationMessage patchDataRequest;
	private int requestId;
	private String patch;
	private List<LogicalTimestamp> clock;
	private SynchronizeClockMessage synchronizeClockMessage;

	@BeforeEach
	public void before() throws JSONObjectAdapterException {
		userId = 987L;
		eventType = EventType.CONNECT;
		eventSource = EventSource.WEBSOCKET;
		connectionId = "con123";
		context = new EventContext(eventType, eventSource, connectionId);
		pingMessgae = new PingMessage(context, 0, null);
		connection = new Connection().setGridSessionId(123L).setUserId(userId);
		connectionMessage = new ConnectionMessage(context, EntityFactory.createJSONObjectForEntity(connection));
		disconnectMessage = new DisconnectedMessage(context, null, null);
		requestId = 1099;
		patch = "[[[9,1]],[0]]";
		patchDataRequest = new NewPatchRegistrationMessage(context, requestId, new JSONArray(patch));
		clock = List.of(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L));
		synchronizeClockMessage = new SynchronizeClockMessage(context, requestId,
				LogicalTimestampCompactSerializable.serializeClock(clock));
	}

	@Test
	public void testOnPing() {
		// call under test
		listener.onPing(pingMessgae);
		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.Notification, "pong");

	}

	@Test
	public void testOnPingWithNullMessage() {
		pingMessgae = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onPing(pingMessgae);
		}).getMessage();
		assertEquals("ping is required.", message);
	}

	@Test
	public void testOnConnection() {
		when(mockUserManager.getUserInfo(userId)).thenReturn(mockUser);
		List<GridConnectionInfo> activeCons = List.of(
				new GridConnectionInfo().setConnectionId(connectionId).setSource(EventSource.WEBSOCKET),
				new GridConnectionInfo().setConnectionId("con999").setSource(EventSource.INTERNAL),
				new GridConnectionInfo().setConnectionId("con888").setSource(EventSource.WEBSOCKET));
		when(mockManager.listActiveConnections(connectionId)).thenReturn(activeCons);
		// call under test
		listener.onConnection(connectionMessage);
		verify(mockManager).createReplicaConnection(mockUser, context, connection);
		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.Notification, "connected");
		// Verify broadcast to other connections
		verify(mockPublisher).publishEventResponses(contextsCaptor.capture(), eq(JsonRxMessageType.Notification),
				eq("replica-connected"));
		List<EventContext> capturedContexts = contextsCaptor.getValue();
		assertEquals(2, capturedContexts.size());
		assertTrue(capturedContexts.contains(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, "con999")));
		assertTrue(capturedContexts.contains(new EventContext(EventType.MESSAGE, EventSource.WEBSOCKET, "con888")));
	}

	@Test
	public void testOnConnectionWithNullUser() {
		connectionMessage = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onConnection(connectionMessage);
		}).getMessage();
		assertEquals("message is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@Test
	public void testOnConnectionWithNullContext() throws JSONObjectAdapterException {
		connectionMessage = new ConnectionMessage(null, EntityFactory.createJSONObjectForEntity(connection));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onConnection(connectionMessage);
		}).getMessage();
		assertEquals("message.context is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@ParameterizedTest
	@EnumSource(EventType.class)
	public void testOnDisconnected(EventType type) {
		context = new EventContext(type, eventSource, connectionId);
		disconnectMessage = new DisconnectedMessage(context, null, null);
		GridConnectionInfo thisConnection = new GridConnectionInfo().setConnectionId(connectionId)
				.setSource(EventSource.WEBSOCKET);
		when(mockManager.getConnectionInfoOptional(connectionId)).thenReturn(Optional.of(thisConnection));
		List<GridConnectionInfo> activeCons = List.of(thisConnection,
				new GridConnectionInfo().setConnectionId("con999").setSource(EventSource.INTERNAL));
		when(mockManager.listActiveConnections(connectionId)).thenReturn(activeCons);
		// call under test
		listener.onDisconnected(disconnectMessage);
		verify(mockManager).removeReplicatConnection(type, connectionId);
		// Verify broadcast to remaining connections
		verify(mockPublisher).publishEventResponses(contextsCaptor.capture(), eq(JsonRxMessageType.Notification),
				eq("replica-disconnected"));
		List<EventContext> capturedContexts = contextsCaptor.getValue();
		assertEquals(1, capturedContexts.size());
		assertTrue(capturedContexts.contains(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, "con999")));
	}

	@Test
	public void testOnDisconnectedWithNoExistingConnection() {
		when(mockManager.getConnectionInfoOptional(connectionId)).thenReturn(Optional.empty());
		// call under test
		listener.onDisconnected(disconnectMessage);
		verify(mockManager).removeReplicatConnection(eventType, connectionId);
		verify(mockManager, never()).listActiveConnections(any());
		// Still broadcasts with empty list (no-op)
		verify(mockPublisher).publishEventResponses(eq(List.of()), eq(JsonRxMessageType.Notification),
				eq("replica-disconnected"));
	}

	@Test
	public void testOnDisconnectedWithNullMessage() throws JSONObjectAdapterException {
		disconnectMessage = null;

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onDisconnected(disconnectMessage);
		}).getMessage();
		assertEquals("message is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@Test
	public void testOnDisconnectedWithContext() throws JSONObjectAdapterException {
		disconnectMessage = new DisconnectedMessage(null, null, null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onDisconnected(disconnectMessage);
		}).getMessage();
		assertEquals("message.context is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@Test
	public void testOnPatchDataRequest() {
		when(mockManager.savePatch(context, patchDataRequest.getPatchId(), patch)).thenReturn(true);
		List<GridConnectionInfo> activeCons = List.of(new GridConnectionInfo().setConnectionId(connectionId),
				new GridConnectionInfo().setConnectionId("con999").setSource(EventSource.INTERNAL),
				new GridConnectionInfo().setConnectionId("con888").setSource(EventSource.WEBSOCKET));
		when(mockManager.listActiveConnections(connectionId)).thenReturn(activeCons);
		// call under test
		listener.onNewPatchRegistration(patchDataRequest);

		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.ResponseComplete, 1099);
		// Verify batch call with contexts for other connections (excluding the caller)
		verify(mockPublisher).publishEventResponses(contextsCaptor.capture(), eq(JsonRxMessageType.Notification), eq("new-patch"));
		List<EventContext> capturedContexts = contextsCaptor.getValue();
		assertEquals(2, capturedContexts.size());
		assertTrue(capturedContexts.contains(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, "con999")));
		assertTrue(capturedContexts.contains(new EventContext(EventType.MESSAGE, EventSource.WEBSOCKET, "con888")));
	}

	@Test
	public void testOnPatchDataRequestWithPatchExists() {
		when(mockManager.savePatch(context, patchDataRequest.getPatchId(), patch)).thenReturn(false);

		// call under test
		listener.onNewPatchRegistration(patchDataRequest);

		verify(mockManager, never()).listActiveConnections(any());

		verify(mockPublisher, times(1)).publishEventResponse(any(), any(), any(Integer.class));
		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.ResponseComplete, 1099);
	}

	@Test
	public void testOnPatchDataRequestWithNullPatch() {
		patchDataRequest = null;
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onNewPatchRegistration(patchDataRequest);
		}).getMessage();
		assertEquals("message is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@Test
	public void testOnNewPatchFileRegistration() {
		EventContext internalContext = new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId);
		String key = "123/22/0b1e7d3a-6f8c-4c1e-9a52-2f4d1c7e8b90.json";
		NewPatchFileRegistrationMessage message = new NewPatchFileRegistrationMessage(internalContext, requestId,
				new JSONObject().put("key", key));
		when(mockManager.savePatchFile(internalContext, key)).thenReturn(true);
		List<GridConnectionInfo> activeCons = List.of(
				new GridConnectionInfo().setConnectionId(connectionId).setSource(EventSource.INTERNAL),
				new GridConnectionInfo().setConnectionId("con999").setSource(EventSource.INTERNAL),
				new GridConnectionInfo().setConnectionId("con888").setSource(EventSource.WEBSOCKET));
		when(mockManager.listActiveConnections(connectionId)).thenReturn(activeCons);

		// call under test
		listener.onNewPatchFileRegistration(message);

		verify(mockPublisher).publishEventResponse(internalContext, JsonRxMessageType.ResponseComplete, 1099);
		verify(mockPublisher).publishEventResponses(
				List.of(new EventContext(EventType.MESSAGE, EventSource.INTERNAL, "con999"),
						new EventContext(EventType.MESSAGE, EventSource.WEBSOCKET, "con888")),
				JsonRxMessageType.Notification, "new-patch");
		verifyNoMoreInteractions(mockPublisher);
	}

	@Test
	public void testOnNewPatchFileRegistrationWithPatchExists() {
		EventContext internalContext = new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId);
		String key = "123/22/0b1e7d3a-6f8c-4c1e-9a52-2f4d1c7e8b90.json";
		NewPatchFileRegistrationMessage message = new NewPatchFileRegistrationMessage(internalContext, requestId,
				new JSONObject().put("key", key));
		when(mockManager.savePatchFile(internalContext, key)).thenReturn(false);

		// call under test
		listener.onNewPatchFileRegistration(message);

		verify(mockPublisher).publishEventResponse(internalContext, JsonRxMessageType.ResponseComplete, 1099);
		verify(mockManager, never()).listActiveConnections(any());
		verifyNoMoreInteractions(mockPublisher);
	}

	@Test
	public void testOnNewPatchFileRegistrationWithNullMessage() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onNewPatchFileRegistration(null);
		}).getMessage();
		assertEquals("message is required.", message);

		verifyNoMoreInteractions(mockPublisher, mockUserManager, mockManager);
	}

	@Test
	public void testOnNewPatchFileRegistrationWithRejectedPatch() {
		EventContext internalContext = new EventContext(EventType.MESSAGE, EventSource.INTERNAL, connectionId);
		String key = "123/22/0b1e7d3a-6f8c-4c1e-9a52-2f4d1c7e8b90.json";
		NewPatchFileRegistrationMessage message = new NewPatchFileRegistrationMessage(internalContext, requestId,
				new JSONObject().put("key", key));
		when(mockManager.savePatchFile(internalContext, key))
				.thenThrow(new IllegalArgumentException("too big"));

		String error = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			listener.onNewPatchFileRegistration(message);
		}).getMessage();
		assertEquals("too big", error);

		verify(mockManager, never()).listActiveConnections(any());
		verifyNoMoreInteractions(mockPublisher);
	}

	@Test
	public void testOnSynchronizeClock() {
		String message = "some-message";
		when(mockManager.getNextSynchronizeResponse(context, clock)).thenReturn(Optional.of(message));

		// call under test
		listener.onSynchronizeClock(synchronizeClockMessage);
		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.ResponseData, requestId, message);
	}

	@Test
	public void testOnSynchronizeClockEmptyMessage() {
		when(mockManager.getNextSynchronizeResponse(context, clock)).thenReturn(Optional.empty());

		// call under test
		listener.onSynchronizeClock(synchronizeClockMessage);
		verify(mockPublisher).publishEventResponse(context, JsonRxMessageType.ResponseComplete, requestId);
	}
}
