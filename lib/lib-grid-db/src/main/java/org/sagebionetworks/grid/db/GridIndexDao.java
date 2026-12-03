package org.sagebionetworks.grid.db;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.sagebionetworks.repo.model.grid.node.ArrayNode;
import org.sagebionetworks.repo.model.grid.node.RGANode;
import org.sagebionetworks.repo.model.grid.node.ConstantNode;
import org.sagebionetworks.repo.model.grid.node.IndexNode;
import org.sagebionetworks.repo.model.grid.node.IndexType;
import org.sagebionetworks.repo.model.grid.node.ObjectNode;
import org.sagebionetworks.repo.model.grid.node.ValueNode;
import org.sagebionetworks.repo.model.grid.node.VectorNode;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Timespan;
import org.sagebionetworks.repo.model.grid.patch.operation.NewVector;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

public interface GridIndexDao {

	/**
	 * Create a new Replica, if it does not already exist. This the first step to
	 * start a new replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 */
	boolean createReplicaIfNotExists(String sessionId, Long replicaId);

	/**
	 * Get the created on for a grid replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	Optional<Timestamp> getReplicaCreatedOn(String sessionId, Long replicaId);

	/**
	 * Delete a replica and all of its data.
	 *
	 * @param sessionId
	 * @param replicaId
	 */
	void deleteReplica(String sessionId, Long replicaId);

	/**
	 * Clear all CRDT data for a replica (index, clock, constants, values, objects,
	 * vectors, arrays, and rows pending validation) without deleting the replica
	 * row or its message chains.
	 * Use this during snapshot application to reset CRDT state while preserving
	 * active message chains in GRID_REPLICA_MESSAGE.
	 *
	 * @param sessionId
	 * @param replicaId
	 */
	void clearReplicaData(String sessionId, Long replicaId);

	/**
	 * Get the a replica's full clock.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	List<LogicalTimestamp> getClock(String sessionId, Long replicaId);

	/**
	 * Get the current sequence number for a clock replica ID if it exists.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param clockIdRep
	 * @return {@link Optional#empty()} if there is no clock for the provided
	 *         patchId.
	 */
	Optional<Long> getClockSequenceNumber(String sessionId, Long replicaId, Long clockIdRep);

	/**
	 * Save a batch of Index objects to a replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param type      The type of objects in the batch.
	 * @param batch     The batch of timestamps to save.
	 */
	void saveIndex(String sessionId, Long replicaId, IndexType type, List<LogicalTimestamp> batch);

	/**
	 * Get a list of indices given their IDs.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param ids
	 * @return
	 */
	List<IndexNode> getIndices(String sessionId, Long replicaId, List<LogicalTimestamp> ids);

	/**
	 * Save a batch of {@link ObjectNode} to a replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param batch
	 */
	void saveObjects(String sessionId, Long replicaId, List<ObjectNode> batch);

	/**
	 * Get a batch of {@link ObjectNode} given their Ids.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param ids
	 * @return
	 */
	List<ObjectNode> getObjects(String sessionId, Long replicaId, List<LogicalTimestamp> ids);

	/**
	 * Save a batch of {@link ConstantNode} to a replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param batch
	 */
	void saveNewConstants(String sessionId, Long replicaId, List<ConstantNode> batch);

	/**
	 * Get a batch of {@link ConstantNode} given their Ids.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param ids
	 * @return
	 */
	List<ConstantNode> getConstants(String sessionId, Long replicaId, List<LogicalTimestamp> ids);

	/**
	 * Set a single clock value for a replica.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param clock
	 */
	void setClock(String sessionId, Long replicaId, LogicalTimestamp clock);

	/**
	 * Set a batch of clock values for a replica.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param clocks
	 */
	void setClocks(String sessionId, Long replicaId, List<LogicalTimestamp> clocks);

	/**
	 * Save a batch of {@link ValueNode} to a replica.
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param batch
	 */
	void saveValues(String sessionIdString, Long replicaId, List<ValueNode> batch);

	/**
	 * Get a batch of {@link ValueNode} from given their IDs.
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param ids
	 * @return
	 */
	List<ValueNode> getValues(String sessionIdString, Long replicaId, List<LogicalTimestamp> ids);

	/**
	 * Save a batch of {@link NewVector} to a replica.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param list
	 */
	void saveVectors(String sessionId, Long replicaId, List<VectorNode> list);

	/**
	 * Get a batch of {@link VectorNode} given their IDs
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param ids
	 * @return
	 */
	List<VectorNode> getVectors(String sessionIdString, Long replicaId, List<LogicalTimestamp> ids);

	/**
	 * Will create an a new empty array for each provided array ID.s
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param arrayIds
	 */
	void createArrayBatch(String sessionIdString, Long replicaId, List<LogicalTimestamp> arrayIds);

	/**
	 * Insert an {@link RGANode} into an array.
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param toInsert
	 */
	void insertIntoRepeatedGrowableArray(String sessionIdString, Long replicaId, RGANode toInsert);

	/**
	 * Batch insert RGA nodes directly without conflict resolution.
	 * Use only when array is guaranteed empty or nodes have correct references already set.
	 * This is a fast path for snapshot imports where arrays are known to be freshly created.
	 *
	 * @param sessionIdString the session ID
	 * @param replicaId the replica ID
	 * @param nodes the list of RGANodes to insert
	 */
	void batchInsertRgaNodes(String sessionIdString, Long replicaId, List<RGANode> nodes);

	/**
	 * Get a single page of ordered {@link RGANode}.
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param arrayId
	 * @param includeTombstones
	 * @param limit
	 * @param offset
	 * @return
	 */
	ArrayNode getArrayNode(String sessionIdString, Long replicaId, LogicalTimestamp arrayId,
			boolean includeTombstones, Long limit, Long offset);


	/**
	 * Returns the last node ID in the given array, or the array node ID itself if the array is empty.
	 * This is intended to be used to append new nodes to the end of an array.
	 * @param sessionIdString
	 * @param replicaId
	 * @param arrayId
	 * 
	 * @return The last node ID in the given array, or the array node ID itself if the array is empty.
	 */
	LogicalTimestamp getArrayLastNodeId(String sessionIdString, Long replicaId, LogicalTimestamp arrayId);
	
	/**
	 * Given a new {@link RGANode} to insert, find the location where the node
	 * should actually be inserted following the RGA insert algorithm (specifically
	 * step three).
	 */
	Optional<LogicalTimestamp> findRgaInsertLocation(String sessionIdString, Long replicaId, RGANode toInsert);

	/**
	 * Marks as deleted all the nodes that belongs to the given arrayId and falls into the given batch of id ranges.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param arrayId
	 * @param idRangeBatch A batch of intervals of logical timestamps
	 */
	void deleteRgaNodes(String sessionId, Long replicaId, LogicalTimestamp arrayId, List<Timespan> idRangeBatch);
	
	/**
	 * Create the next message ID to start a new message chain.The id resets to zero
	 * when it reaches 65535.
	 * 
	 * @see <a href=
	 *      "https://jsonjoy.com/specs/json-rx/messages#Sequence-number-(message-ID)-component">Sequence-number-(message-ID)-component</a>
	 * 
	 * @param sessionIdString
	 * @param replicaId
	 * @param maxValue
	 * @return
	 */
	Integer createNextMessageId(String sessionIdString, Long replicaId, int maxValue);

	/**
	 * Create a new {@link MessageChain} to track this chain as it is executed.
	 * 
	 * @param setMethod
	 * @return
	 */
	MessageChain createMessageChain(MessageChain setMethod,  Duration expires);
	
	/**
	 * Refresh the expiration of the provided message chain.
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 * @param expires
	 * @return
	 */
	boolean refreshMessageChain(String sessionId, Long replicaId, Integer chainId, Duration expires);

	/**
	 * Get a {@link MessageChain} if it exists.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 * @return Optional.empty() if the chain no longer exists
	 */
	Optional<MessageChain> getMessageChain(String sessionId, Long replicaId, Integer chainId);
	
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
	 * Delete a message chain upon completion. This will free up the ID to be
	 * recycled if needed.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @param chainId
	 */
	void deleteMessageChain(String sessionId, Long replicaId, Integer chainId);

	/**
	 * Get the root object of the document.
	 * 
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	Optional<ObjectNode> getRootObject(String sessionId, Long replicaId);

	/**
	 * Run a custom query against the nodes.
	 * 
	 * @param <T>
	 * @param sql
	 * @param paramSource
	 * @param rowMapper
	 * @return
	 */
	<T> List<T> query(String sql, SqlParameterSource paramSource, RowMapper<T> rowMapper);
	
	/**
	 * Delete all grid data from the database.
	 */
	void truncateAll();

	/**
	 * The maximum sequence number from the replica's clock.
	 * @param gridSessionId
	 * @param replicaId
	 * @return
	 */
	Long getClockSequenceMaximum(String gridSessionId, Long replicaId);

	/**
	 * Pass each constant node of a replica to the consumer, ordered by node ID. Rows are streamed from a single query,
	 * so memory use does not grow with the size of the replica. The connection runs no other statement until this
	 * returns, so the consumer must not call back into the database.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param consumer
	 */
	void forEachConstant(String sessionId, Long replicaId, Consumer<? super ConstantNode> consumer);

	/**
	 * Pass each object node of a replica to the consumer, ordered by node ID. Streams like
	 * {@link #forEachConstant(String, Long, Consumer)}.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param consumer
	 */
	void forEachObject(String sessionId, Long replicaId, Consumer<? super ObjectNode> consumer);

	/**
	 * Pass each value node of a replica, except the root (0,0) value, to the consumer, ordered by node ID. Streams
	 * like {@link #forEachConstant(String, Long, Consumer)}.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param consumer
	 */
	void forEachValue(String sessionId, Long replicaId, Consumer<? super ValueNode> consumer);

	/**
	 * Pass each vector node of a replica to the consumer, ordered by node ID. Streams like
	 * {@link #forEachConstant(String, Long, Consumer)}.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param consumer
	 */
	void forEachVector(String sessionId, Long replicaId, Consumer<? super VectorNode> consumer);

	/**
	 * Get all array IDs for a session/replica (from GRID_REPLICA_INDEX WHERE KIND = 'arr').
	 *
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	List<LogicalTimestamp> getAllArrayIds(String sessionId, Long replicaId);

	/**
	 * Record that the given rows changed and need validation: each row's latest
	 * change becomes the given patch.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param vectorIds the IDs of the changed rows' data vectors
	 * @param patchId   the ID of the patch that changed them
	 */
	void addPendingValidation(String sessionId, Long replicaId, Collection<LogicalTimestamp> vectorIds,
			LogicalTimestamp patchId);

	/**
	 * Get up to {@code limit} of a replica's rows whose latest change has not been
	 * validated, ordered by vector ID.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param limit
	 * @return
	 */
	List<PendingValidation> getPendingValidation(String sessionId, Long replicaId, int limit);

	/**
	 * Record that the given rows were validated at the change they were read
	 * with. The rows are locked until the caller's transaction ends.
	 *
	 * @param sessionId
	 * @param replicaId
	 * @param validated rows as read with {@link #getPendingValidation(String, Long, int)}
	 * @return the vector IDs of the rows that changed again since they were read;
	 *         they stay pending
	 */
	Set<LogicalTimestamp> markValidated(String sessionId, Long replicaId, List<PendingValidation> validated);

}
