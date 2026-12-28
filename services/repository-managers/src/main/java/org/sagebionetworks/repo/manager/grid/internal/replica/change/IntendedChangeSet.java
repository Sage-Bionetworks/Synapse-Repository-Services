package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.util.Objects;

/**
 * A message to the patch builder: the changes a replica intends, stored as a
 * change set file in S3.
 */
public class IntendedChangeSet {

	private String sessionId;
	private Long replicaId;
	private String connectionId;
	private String changesKey;
	private Long clockSequenceMaximum;

	public String getSessionId() {
		return sessionId;
	}

	public IntendedChangeSet setSessionId(String sessionId) {
		this.sessionId = sessionId;
		return this;
	}

	public Long getReplicaId() {
		return replicaId;
	}

	public IntendedChangeSet setReplicaId(Long replicaId) {
		this.replicaId = replicaId;
		return this;
	}

	public String getConnectionId() {
		return connectionId;
	}

	public IntendedChangeSet setConnectionId(String connectionId) {
		this.connectionId = connectionId;
		return this;
	}

	/**
	 * The S3 key of the change set file, which holds one change per line as
	 * written by {@link IntendedChangeSerializable#serialize(IntendedChange)}.
	 * 
	 * @return
	 */
	public String getChangesKey() {
		return changesKey;
	}

	public IntendedChangeSet setChangesKey(String changesKey) {
		this.changesKey = changesKey;
		return this;
	}

	public Long getClockSequenceMaximum() {
		return clockSequenceMaximum;
	}

	public IntendedChangeSet setClockSequenceMaximum(Long clockSequenceMaximum) {
		this.clockSequenceMaximum = clockSequenceMaximum;
		return this;
	}

	@Override
	public int hashCode() {
		return Objects.hash(changesKey, clockSequenceMaximum, connectionId, replicaId, sessionId);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		IntendedChangeSet other = (IntendedChangeSet) obj;
		return Objects.equals(changesKey, other.changesKey)
				&& Objects.equals(clockSequenceMaximum, other.clockSequenceMaximum)
				&& Objects.equals(connectionId, other.connectionId) && Objects.equals(replicaId, other.replicaId)
				&& Objects.equals(sessionId, other.sessionId);
	}

	@Override
	public String toString() {
		return "IntendedChangeSet [sessionId=" + sessionId + ", replicaId=" + replicaId + ", connectionId="
				+ connectionId + ", changesKey=" + changesKey + ", clockSequenceMaximum=" + clockSequenceMaximum
				+ "]";
	}

}
