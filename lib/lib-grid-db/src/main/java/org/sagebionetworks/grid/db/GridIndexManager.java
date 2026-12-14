package org.sagebionetworks.grid.db;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.sagebionetworks.repo.model.grid.ClockTable;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;

public interface GridIndexManager {

	/**
	 * Apply the patch in a transaction.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param patch
	 * @return The unique node ids group by type that were changed by the provided
	 *         patch.
	 */
	Map<IndexType, Set<LogicalTimestamp>> applyPatch(String sessionId, Long replicaId, Patch patch);

	/**
	 * Apply the patch in a transaction and, once that transaction commits, pass
	 * the node IDs it changed to {@code afterCommit}. A patch that changes nothing,
	 * including one that was already applied, does not call {@code afterCommit}.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param patch
	 * @param afterCommit Receives the unique node ids, grouped by type, that the
	 *                    patch changed.
	 */
	void applyPatch(String sessionId, Long replicaId, Patch patch,
			Consumer<Map<IndexType, Set<LogicalTimestamp>>> afterCommit);

	/**
	 * Apply the snapshot in a transaction.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param snapshotFile
	 */
	void applySnapshot(String sessionId, Long replicaId, Path snapshotFile);

	/**
	 * Get the a replica's full clock.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	List<LogicalTimestamp> getClock(String sessionId, Long replicaId);

	/**
	 * Start a new message chain.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param method
	 * @return
	 */
	MessageChain startMessageChain(String sessionId, Long replicaId, String method);

	/**
	 * Get an existing message chain given its id.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 * @return Optional.empty() if the chain no longer exists.
	 */
	Optional<MessageChain> getMessageChain(String sessionId, Long replicaId, Integer chainId);

	/**
	 * Complete a message chain. This will delete the chain an free the ID to be
	 * recycled.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 */
	void completeMessageChain(String sessionId, Long replicaId, Integer chainId);
	
	/**
	 * Refresh the expiration on the provided message chain.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 * @return
	 */
	boolean refreshMessageChain(String sessionId, Long replicaId, Integer chainId);

	/**
	 * Determine if a non-expired message chain already exists for the given method name.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param method
	 * @return
	 */
	Optional<MessageChain> getNonExpiredMessageChain(String sessionId, Long replicaId, String method);

	/**
	 * Export the current state of a replica as a CBOR snapshot file.
	 *
	 * @param sessionId    The grid session ID
	 * @param replicaId    The replica ID to export
	 * @param snapshotFile The file to write the snapshot to
	 * @return The ClockTable representing the exported state
	 */
	ClockTable exportSnapshot(String sessionId, Long replicaId, Path snapshotFile);

	void truncateAll();
}
