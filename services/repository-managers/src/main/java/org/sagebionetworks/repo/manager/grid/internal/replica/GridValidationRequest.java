package org.sagebionetworks.repo.manager.grid.internal.replica;

import org.json.JSONObject;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.util.ValidateArgument;

/**
 * A request to validate rows of a session's internal replica. It names no rows:
 * the rows to validate are in the replica's grid database, so a request of any
 * size is a small message.
 *
 * @param sessionId
 * @param replicaId the internal replica, or null for {@link Reason#SCHEMA_CHANGED}
 * @param reason
 */
public record GridValidationRequest(String sessionId, Long replicaId, Reason reason) {

	public enum Reason {
		/**
		 * Patches changed rows, which are now pending validation in the replica.
		 */
		ROWS_CHANGED,
		/**
		 * A snapshot replaced the replica's rows.
		 */
		SNAPSHOT_APPLIED,
		/**
		 * The session's bound JSON schema changed, so every row needs validation.
		 */
		SCHEMA_CHANGED
	}

	public GridValidationRequest {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(reason, "reason");
	}

	public static GridValidationRequest rowsChanged(GridConnectionInfo connection) {
		return new GridValidationRequest(connection.getSessionId(), connection.getReplicaId(), Reason.ROWS_CHANGED);
	}

	public static GridValidationRequest snapshotApplied(GridConnectionInfo connection) {
		return new GridValidationRequest(connection.getSessionId(), connection.getReplicaId(), Reason.SNAPSHOT_APPLIED);
	}

	public static GridValidationRequest schemaChanged(String sessionId) {
		return new GridValidationRequest(sessionId, null, Reason.SCHEMA_CHANGED);
	}

	public static GridValidationRequest fromJson(String json) {
		JSONObject object = new JSONObject(json);
		return new GridValidationRequest(object.getString("sessionId"),
				object.has("replicaId") ? object.getLong("replicaId") : null, Reason.valueOf(object.getString("reason")));
	}

	public String toJson() {
		JSONObject json = new JSONObject();
		json.put("sessionId", sessionId);
		if (replicaId != null) {
			json.put("replicaId", replicaId);
		}
		json.put("reason", reason.name());
		return json.toString();
	}
}
