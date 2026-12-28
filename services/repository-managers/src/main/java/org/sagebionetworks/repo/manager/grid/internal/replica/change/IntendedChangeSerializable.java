package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.sagebionetworks.util.ValidateArgument;

public class IntendedChangeSerializable {

	/**
	 * Serialize one change as the line that represents it in a change set file,
	 * without the line terminator.
	 * 
	 * @param change
	 * @return
	 */
	public static String serialize(IntendedChange change) {
		ValidateArgument.required(change, "change");
		return new JSONArray().put(change.getType().getCode()).put(change.toJson()).toString();
	}

	/**
	 * Read each change of a change set file, one per line, in order.
	 * 
	 * @param reader   the change set file
	 * @param consumer receives each change as it is read
	 */
	public static void readChanges(BufferedReader reader, Consumer<IntendedChange> consumer) {
		ValidateArgument.required(reader, "reader");
		ValidateArgument.required(consumer, "consumer");
		try {
			String line;
			while ((line = reader.readLine()) != null) {
				JSONArray change = new JSONArray(line);
				IntendedChangeType type = IntendedChangeType.fromCode(change.getInt(0));
				consumer.accept(type.createFromJson(change.getJSONObject(1)));
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Serialize a change set to JSON.
	 * 
	 * @param set
	 * @return
	 */
	public static JSONObject serialize(IntendedChangeSet set) {
		ValidateArgument.required(set, "IntendedChangeSet");
		ValidateArgument.required(set.getConnectionId(), "set.connectionId");
		ValidateArgument.required(set.getReplicaId(), "set.replicaId");
		ValidateArgument.required(set.getSessionId(), "set.sessionId");
		ValidateArgument.required(set.getClockSequenceMaximum(), "set.clockSequenceMaximum");
		ValidateArgument.required(set.getChangesKey(), "set.changesKey");
		JSONObject json = new JSONObject();
		json.put("con", set.getConnectionId());
		json.put("ses", set.getSessionId());
		json.put("rep", set.getReplicaId());
		json.put("max", set.getClockSequenceMaximum());
		json.put("key", set.getChangesKey());
		return json;
	}

	/**
	 * Deserialize the passed JSON object into a change set.
	 * 
	 * @param json
	 * @return
	 */
	public static IntendedChangeSet deserialize(JSONObject json) {
		ValidateArgument.required(json, "json");
		return new IntendedChangeSet().setSessionId(json.getString("ses")).setReplicaId(json.getLong("rep"))
				.setConnectionId(json.getString("con")).setClockSequenceMaximum(json.getLong("max"))
				.setChangesKey(json.getString("key"));
	}

}
