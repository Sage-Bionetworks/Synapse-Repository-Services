package org.sagebionetworks.repo.manager.grid.internal.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequest.Reason;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

public class GridValidationRequestTest {

	private final GridConnectionInfo connection = new GridConnectionInfo().setSessionId("syn123").setReplicaId(7L)
			.setConnectionId("internal");

	@Test
	public void testRowsChanged() {
		// call under test
		assertEquals(new GridValidationRequest("syn123", 7L, Reason.ROWS_CHANGED),
				GridValidationRequest.rowsChanged(connection));
	}

	@Test
	public void testSnapshotApplied() {
		// call under test
		assertEquals(new GridValidationRequest("syn123", 7L, Reason.SNAPSHOT_APPLIED),
				GridValidationRequest.snapshotApplied(connection));
	}

	@Test
	public void testSchemaChanged() {
		// call under test
		assertEquals(new GridValidationRequest("syn123", null, Reason.SCHEMA_CHANGED),
				GridValidationRequest.schemaChanged("syn123"));
	}

	@Test
	public void testToJson() {
		// call under test
		String json = GridValidationRequest.rowsChanged(connection).toJson();

		assertEquals(new JSONObject().put("sessionId", "syn123").put("replicaId", 7L).put("reason", "ROWS_CHANGED")
				.toString(), new JSONObject(json).toString());
	}

	@Test
	public void testJsonRoundTripWithEachReason() {
		for (GridValidationRequest request : new GridValidationRequest[] { GridValidationRequest.rowsChanged(connection),
				GridValidationRequest.snapshotApplied(connection), GridValidationRequest.schemaChanged("syn123") }) {
			// call under test
			assertEquals(request, GridValidationRequest.fromJson(request.toJson()));
		}
	}

	@Test
	public void testToJsonWithNoReplica() {
		// call under test
		String json = GridValidationRequest.schemaChanged("syn123").toJson();

		assertEquals(false, new JSONObject(json).has("replicaId"));
	}

	@Test
	public void testNewWithNullSessionId() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			new GridValidationRequest(null, 7L, Reason.ROWS_CHANGED);
		}).getMessage();
		assertEquals("sessionId is required.", message);
	}

	@Test
	public void testNewWithNullReason() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			new GridValidationRequest("syn123", 7L, null);
		}).getMessage();
		assertEquals("reason is required.", message);
	}
}
