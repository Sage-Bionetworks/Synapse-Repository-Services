package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;

/**
 * Captures a set of changes to nodes that occurred when a patch or snapshot was
 * applied to a replica. Can be serialized/deserialized a compact JSON representation.
 */
public class ReplicaChangeSet {

	public enum ChangeSource {
		PATCH,
		SNAPSHOT,
		SCHEMA_CHANGED
	}

	private final String sessionId;
	private final Long replicaId;
	private final ChangeSource changeSource;
	private final Map<IndexType, Set<LogicalTimestamp>> changes;

	private ReplicaChangeSet(String sessionId, Long replicaId, Map<IndexType, Set<LogicalTimestamp>> changes, ChangeSource changeSource) {
		this.sessionId = sessionId;
		this.replicaId = replicaId;
		this.changes = changes;
		this.changeSource = changeSource;
	}

	public static ReplicaChangeSet fromPatch(GridConnectionInfo connection, Map<IndexType, Set<LogicalTimestamp>> changes) {
		return new ReplicaChangeSet(connection.getSessionId(), connection.getReplicaId(), changes,	ChangeSource.PATCH);
	}

	public static ReplicaChangeSet fromSnapshot(GridConnectionInfo connection) {
		return new ReplicaChangeSet(connection.getSessionId(), connection.getReplicaId(), Collections.emptyMap(), ChangeSource.SNAPSHOT);
	}

	public static ReplicaChangeSet fromSchemaChange(String sessionId) {
		return new ReplicaChangeSet(sessionId, null, null, ChangeSource.SCHEMA_CHANGED);
	}

	public ReplicaChangeSet(String jsonString) {
		this(new JSONObject(jsonString));
	}

	public ReplicaChangeSet(JSONObject json) {
		this.sessionId = json.getString("sessionId");
		this.replicaId = json.has("replicaId") ? json.getLong("replicaId") : null;
		String changeSourceStr = json.optString("changeSource", null);
		this.changeSource = changeSourceStr != null ? ChangeSource.valueOf(changeSourceStr) : null;
		JSONObject changeObj = json.optJSONObject("changes");
		this.changes = changeObj != null ? new LinkedHashMap<>() : null;
		if (changes != null) {
			changeObj.keySet().stream().forEach(k -> {
				IndexType type = IndexType.valueOf(k);
				JSONArray array = changeObj.getJSONArray(k);
				LinkedHashSet<LogicalTimestamp> set = new LinkedHashSet<>();
				for (int i = 0; i < array.length(); i++) {
					set.add(LogicalTimestampCompactSerializable.deserialize(array.getJSONArray(i)));
				}
				changes.put(type, set);
			});
		}
	}

	public String toJson() {
		JSONObject json = new JSONObject();
		json.put("sessionId", sessionId);
		if (replicaId != null) {
			json.put("replicaId", replicaId);
		}
		json.put("changeSource", changeSource.name());
		if (changes != null) {
			JSONObject changesObj = new JSONObject();
			changes.forEach((k, s) -> {
				JSONArray subChanges = new JSONArray();
				s.forEach(l -> subChanges.put(LogicalTimestampCompactSerializable.serialize(l)));
				changesObj.put(k.name(), subChanges);
			});
			json.put("changes", changesObj);
		}
		return json.toString();
	}

	/**
	 * Split this change set into change sets whose {@link #toJson()} is at most
	 * {@code maxJsonBytes} UTF-8 bytes. Each part keeps this change set's session,
	 * replica and source, and together the parts hold every changed ID. A part
	 * holds at least one ID, so a single ID larger than the limit gets a part of
	 * its own. Index types with no IDs are not carried into the parts.
	 *
	 * @param maxJsonBytes
	 * @return this change set alone when it already fits or holds no changes;
	 *         otherwise, the parts in order
	 */
	public List<ReplicaChangeSet> splitToMaxJsonBytes(int maxJsonBytes) {
		if (changes == null || jsonBytes(toJson()) <= maxJsonBytes) {
			return List.of(this);
		}
		int emptySize = jsonBytes(withChanges(Collections.emptyMap()).toJson());
		List<ReplicaChangeSet> parts = new ArrayList<>();
		Map<IndexType, Set<LogicalTimestamp>> current = new LinkedHashMap<>();
		int currentSize = emptySize;
		for (Map.Entry<IndexType, Set<LogicalTimestamp>> entry : changes.entrySet()) {
			for (LogicalTimestamp id : entry.getValue()) {
				int added = addedJsonBytes(current, entry.getKey(), id);
				if (!current.isEmpty() && currentSize + added > maxJsonBytes) {
					parts.add(withChanges(current));
					current = new LinkedHashMap<>();
					currentSize = emptySize;
					added = addedJsonBytes(current, entry.getKey(), id);
				}
				current.computeIfAbsent(entry.getKey(), k -> new LinkedHashSet<>()).add(id);
				currentSize += added;
			}
		}
		if (!current.isEmpty()) {
			parts.add(withChanges(current));
		}
		return parts;
	}

	/**
	 * The bytes that adding the ID to the changes adds to their JSON: the ID and
	 * its comma, plus the type's key, brackets and comma when the type is new.
	 */
	private static int addedJsonBytes(Map<IndexType, Set<LogicalTimestamp>> current, IndexType type, LogicalTimestamp id) {
		int idBytes = jsonBytes(LogicalTimestampCompactSerializable.serialize(id).toString());
		Set<LogicalTimestamp> existing = current.get(type);
		if (existing != null) {
			return idBytes + 1;
		}
		// "<type>":[<id>] with a separating comma when other types are present.
		int typeBytes = jsonBytes(JSONObject.quote(type.name())) + ":[]".length();
		return idBytes + typeBytes + (current.isEmpty() ? 0 : 1);
	}

	private ReplicaChangeSet withChanges(Map<IndexType, Set<LogicalTimestamp>> partChanges) {
		return new ReplicaChangeSet(sessionId, replicaId, partChanges, changeSource);
	}

	private static int jsonBytes(String json) {
		return json.getBytes(StandardCharsets.UTF_8).length;
	}

	public String getSessionId() {
		return sessionId;
	}

	public Long getReplicaId() {
		return replicaId;
	}

	public Map<IndexType, Set<LogicalTimestamp>> getChanges() {
		return changes;
	}

	public ChangeSource getChangeSource() {
		return changeSource;
	}

	@Override
	public int hashCode() {
		return Objects.hash(changes, changeSource, replicaId, sessionId);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		ReplicaChangeSet other = (ReplicaChangeSet) obj;
		return Objects.equals(changes, other.changes) && changeSource == other.changeSource
				&& Objects.equals(replicaId, other.replicaId) && Objects.equals(sessionId, other.sessionId);
	}

	@Override
	public String toString() {
		return toJson();
	}

}
