package org.sagebionetworks.grid.workers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequest;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequestPublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.GridReplicaValidationManager;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.util.progress.ProgressCallback;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.sagebionetworks.workers.util.semaphore.LockType;
import org.sagebionetworks.workers.util.semaphore.LockUnavilableException;

import com.amazonaws.services.sqs.model.Message;

@ExtendWith(MockitoExtension.class)
public class GridReplicaValidationWorkerTest {

	@Mock
	private GridReplicaValidationManager mockValidationManager;
	@Mock
	private GridValidationRequestPublisher mockRequestPublisher;
	@Mock
	private ProgressCallback mockCallback;

	@InjectMocks
	private GridReplicaValidationWorker worker;

	private String sessionId;
	private Long replicaId;
	private GridConnectionInfo connection;

	@BeforeEach
	public void before() {
		sessionId = "session434";
		replicaId = 2L;
		connection = new GridConnectionInfo().setConnectionId("con123").setReplicaId(replicaId).setSessionId(sessionId);
	}

	private static Message message(GridValidationRequest request) {
		return new Message().withBody(request.toJson());
	}

	@Test
	public void testRunWithRowsChanged() throws Exception {
		when(mockValidationManager.validateNextPendingBatch(sessionId, replicaId)).thenReturn(true, true, false);

		// call under test
		worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));

		// validates batches until none are pending
		verify(mockValidationManager, times(3)).validateNextPendingBatch(sessionId, replicaId);
		verifyNoMoreInteractions(mockValidationManager, mockRequestPublisher);
	}

	@Test
	public void testRunWithRowsChangedAndNonePending() throws Exception {
		when(mockValidationManager.validateNextPendingBatch(sessionId, replicaId)).thenReturn(false);

		// call under test
		worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));

		verify(mockValidationManager).validateNextPendingBatch(sessionId, replicaId);
		verifyNoMoreInteractions(mockValidationManager, mockRequestPublisher);
	}

	@Test
	public void testRunWithRowsChangedAndMoreThanTheBatchLimit() throws Exception {
		when(mockValidationManager.validateNextPendingBatch(sessionId, replicaId)).thenReturn(true);

		// call under test
		worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));

		// stops at the limit and queues the rest, releasing the worker for other sessions
		verify(mockValidationManager, times(GridReplicaValidationWorker.MAX_BATCHES_PER_REQUEST))
				.validateNextPendingBatch(sessionId, replicaId);
		verify(mockRequestPublisher).publish(GridValidationRequest.rowsChanged(connection));
	}

	@Test
	public void testRunWithRowsChangedAndFailure() throws Exception {
		IllegalStateException failure = new IllegalStateException("broken");
		doThrow(failure).when(mockValidationManager).validateNextPendingBatch(sessionId, replicaId);

		RecoverableMessageException thrown = assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));
		});

		// the rows stay pending, so the request is retried
		assertEquals(failure, thrown.getCause());
		verifyNoMoreInteractions(mockRequestPublisher);
	}

	@Test
	public void testRunWithRowsChangedAndLockUnavailable() throws Exception {
		LockUnavilableException exception = new LockUnavilableException(LockType.Read, "key", "context");
		doThrow(exception).when(mockValidationManager).validateNextPendingBatch(sessionId, replicaId);

		RecoverableMessageException thrown = assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));
		});
		assertEquals(exception, thrown.getCause());
	}

	@Test
	public void testRunWithRowsChangedAndRecoverableException() throws Exception {
		RecoverableMessageException exception = new RecoverableMessageException("connecting");
		doThrow(exception).when(mockValidationManager).validateNextPendingBatch(sessionId, replicaId);

		RecoverableMessageException thrown = assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			worker.run(mockCallback, message(GridValidationRequest.rowsChanged(connection)));
		});
		assertEquals(exception, thrown);
	}

	@Test
	public void testRunWithSnapshotApplied() throws Exception {
		// call under test
		worker.run(mockCallback, message(GridValidationRequest.snapshotApplied(connection)));

		verify(mockValidationManager).validateAllRows(sessionId, replicaId);
		verifyNoMoreInteractions(mockValidationManager, mockRequestPublisher);
	}

	@Test
	public void testRunWithSnapshotAppliedAndFailure() throws Exception {
		IllegalStateException failure = new IllegalStateException("broken");
		doThrow(failure).when(mockValidationManager).validateAllRows(sessionId, replicaId);

		IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
			// call under test
			worker.run(mockCallback, message(GridValidationRequest.snapshotApplied(connection)));
		});
		assertEquals(failure, thrown);
	}

	@Test
	public void testRunWithSchemaChanged() throws Exception {
		// call under test
		worker.run(mockCallback, message(GridValidationRequest.schemaChanged(sessionId)));

		verify(mockValidationManager).validateAfterSchemaChange(sessionId);
		verifyNoMoreInteractions(mockValidationManager, mockRequestPublisher);
	}

	@Test
	public void testRunWithSchemaChangedAndRecoverableException() throws Exception {
		RecoverableMessageException exception = new RecoverableMessageException("not yet");
		doThrow(exception).when(mockValidationManager).validateAfterSchemaChange(sessionId);

		RecoverableMessageException thrown = assertThrows(RecoverableMessageException.class, () -> {
			// call under test
			worker.run(mockCallback, message(GridValidationRequest.schemaChanged(sessionId)));
		});
		assertEquals(exception, thrown);
	}
}
