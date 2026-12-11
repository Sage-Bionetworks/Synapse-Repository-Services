package org.sagebionetworks.grid.db.handler;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.grid.db.OperationHandler;
import org.sagebionetworks.repo.model.grid.node.RGANode;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.operation.InsertArray;
import org.sagebionetworks.repo.model.grid.patch.operation.OperationType;
import org.springframework.stereotype.Component;

/**
 * This handler follows the <a href=
 * "https://jsonjoy.com/specs/json-crdt/model-document/crdt-algorithms#RGA-Insertion-Routine">RGA
 * Insertion Routine</a>.
 */
@Component
public class InsertArrayHandler implements OperationHandler<InsertArray> {

	private final GridIndexDao gridDao;

	public InsertArrayHandler(GridIndexDao gridDao) {
		super();
		this.gridDao = gridDao;
	}

	@Override
	public OperationType getOperationType() {
		return OperationType.ins_arr;
	}

	@Override
	public Set<LogicalTimestamp> handleBatch(String sessionId, Long replicaId, List<InsertArray> batch) {
		Set<LogicalTimestamp> changes = new LinkedHashSet<LogicalTimestamp>();
		for (List<RGANode> run : splitIntoSiblingRuns(expandInsertArrays(batch))) {
			RGANode first = run.get(0);
			LogicalTimestamp reference = first.getReferenceNodeId();
			/*
			 * Find the location in the RGA that this node should be inserted following the
			 * RGA algorithm.
			 */
			Optional<LogicalTimestamp> location = gridDao.findRgaInsertLocation(sessionId, replicaId, first);
			if (location.equals(Optional.of(reference))) {
				/*
				 * The first node goes directly after the reference, and each later node of the run has greater data
				 * than every node before it, so the RGA puts each of them directly after the reference too. The run
				 * therefore ends up in reverse order, written at once instead of re-linking the reference per node.
				 */
				List<RGANode> chain = new ArrayList<>(run.size());
				LogicalTimestamp previous = reference;
				for (int i = run.size() - 1; i >= 0; i--) {
					RGANode node = run.get(i);
					node.setReferenceNodeId(previous);
					chain.add(node);
					previous = node.getNodeId();
				}
				gridDao.insertIntoRepeatedGrowableArray(sessionId, replicaId, chain);
				run.forEach(node -> changes.add(node.getId()));
			} else {
				insertAt(sessionId, replicaId, first, location, changes);
				for (RGANode node : run.subList(1, run.size())) {
					insertAt(sessionId, replicaId, node, gridDao.findRgaInsertLocation(sessionId, replicaId, node),
							changes);
				}
			}
		}
		return changes;
	}

	private void insertAt(String sessionId, Long replicaId, RGANode node, Optional<LogicalTimestamp> location,
			Set<LogicalTimestamp> changes) {
		location.ifPresent(r -> {
			node.setReferenceNodeId(r);
			gridDao.insertIntoRepeatedGrowableArray(sessionId, replicaId, List.of(node));
			changes.add(node.getId());
		});
	}

	/**
	 * Split the nodes into runs of consecutive siblings: nodes of the same array
	 * that reference the same node, each with greater data than the one before.
	 */
	static List<List<RGANode>> splitIntoSiblingRuns(List<RGANode> nodes) {
		List<List<RGANode>> runs = new ArrayList<>();
		List<RGANode> run = null;
		for (RGANode node : nodes) {
			RGANode last = run == null ? null : run.get(run.size() - 1);
			if (last == null || !last.getContainerId().equals(node.getContainerId())
					|| !last.getReferenceNodeId().equals(node.getReferenceNodeId())
					|| last.getDataId().compareTo(node.getDataId()) >= 0) {
				run = new ArrayList<>();
				runs.add(run);
			}
			run.add(node);
		}
		return runs;
	}

	/**
	 * An InsertArray can contain more than one elementId. This is an optimization
	 * that allows multiple elements to be inserted into the array at the same
	 * position. However, if we later need to insert a value between two of these
	 * elements, then we would need to first split the ArrayNode into multiple nodes
	 * before executing the new insert. To avoid the complexity of dynamically
	 * splitting nodes, we automatically add a node for each element at the start.
	 * 
	 * @param batch
	 * @return
	 */
	public List<RGANode> expandInsertArrays(List<InsertArray> batch) {
		return batch.stream().flatMap(insert -> {
			LogicalTimestamp referenceId = insert.getReferenceId();
			List<LogicalTimestamp> elementIds = insert.getElementIds();
			List<RGANode> nodes = new ArrayList<>(elementIds.size());
			for (int i = 0; i < elementIds.size(); i++) {
				LogicalTimestamp nodeId = LogicalTimestamp.newIncrement(insert.getOperationId(), i);
				RGANode node = new RGANode().setNodeId(nodeId).setContainerId(insert.getArrayId())
						.setReferenceNodeId(referenceId).setDataId(elementIds.get(i));
				nodes.add(node);
				// the next node will reference this node.
				referenceId = nodeId;
			}
			return nodes.stream();
		}).collect(Collectors.toList());
	}

}
