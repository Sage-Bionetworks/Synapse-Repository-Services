package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.repo.manager.grid.PatchFileStore;
import org.sagebionetworks.repo.manager.grid.PatchUtils;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.PatchInfo;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

@Service
public class GridReplicaPatchBuilderManagerImpl implements GridReplicaPatchBuilderManager {

	private static final Logger log = LogManager.getLogger(GridReplicaPatchBuilderManagerImpl.class);

	private final GridDao gridDao;
	private final GridIndexDao gridIndexDao;
	private final PatchPublisher patchPublisher;
	private final PatchFileStore patchFileStore;
	private final Map<IntendedChangeType, ChangeHandler<?>> handlers;

	public GridReplicaPatchBuilderManagerImpl(GridDao gridDao, GridIndexDao gridIndexDao, PatchPublisher patchPublisher,
			PatchFileStore patchFileStore, List<ChangeHandler<?>> handlers) {
		this.gridDao = gridDao;
		this.gridIndexDao = gridIndexDao;
		this.patchPublisher = patchPublisher;
		this.patchFileStore = patchFileStore;
		this.handlers = handlers.stream().collect(Collectors.toMap(ChangeHandler::getType, h -> h));
	}

	@Override
	public void buildPatch(IntendedChangeSet changeSet) throws IOException {
		validateChangeSet(changeSet);
		try {
			Optional<GridConnectionInfo> connectionOp = gridDao.getConnection(changeSet.getConnectionId());
			if (connectionOp.isEmpty()) {
				log.info("No connection found for: '{}' the message will be ignored", changeSet.getConnectionId());
				return;
			}
			buildPatch(changeSet, connectionOp.get());
		} finally {
			// The patch builder never retries a change set, so once built or failed its file is not needed.
			patchFileStore.deleteChangeSet(changeSet.getChangesKey());
		}
	}

	private void buildPatch(IntendedChangeSet changeSet, GridConnectionInfo connection) throws IOException {
		/*
		 * The new IDs must be greater than everything this writer has observed (the header maximum of the replica it
		 * read, Lamport's receive rule) and greater than every ID it has already issued (its persisted high-water
		 * mark). The high-water mark lives in the main database because the index database starts empty on each new
		 * stack.
		 */
		Long highWater = gridDao.getReplicaSequenceHighWater(changeSet.getSessionId(), changeSet.getReplicaId())
				.orElse(0L);
		Long patchSequence = Math.max(changeSet.getClockSequenceMaximum(), highWater);
		LogicalTimestamp patchId = new LogicalTimestamp().setReplicaId(changeSet.getReplicaId())
				.setSequenceNumber(patchSequence);

		try (BufferedPatchPublisher buffer = createNewBufferedPatchPublisher();
				ChangePatchBuilder builder = createChangePatchBuilder(buffer, connection, patchId);
				BufferedReader changes = patchFileStore.openChangeSet(changeSet.getChangesKey())) {
			IntendedChangeSerializable.readChanges(changes, change -> processChange(builder, change));
			builder.finish();
			if (buffer.getTotalPatchSpan() < 1) {
				return;
			}
			// Reserve the range before any patch is published: a patch that never reaches the hub only leaves a gap.
			gridDao.setReplicaSequenceHighWater(changeSet.getSessionId(), changeSet.getReplicaId(),
					patchSequence + buffer.getTotalPatchSpan());
			buffer.publishAll(patchPublisher);
		}
	}

	BufferedPatchPublisher createNewBufferedPatchPublisher() {
		return new BufferedPatchPublisher();
	}

	ChangePatchBuilder createChangePatchBuilder(PatchPublisher patchPublisher, GridConnectionInfo connection,
			LogicalTimestamp currentClock) {
		return new ChangePatchBuilder(patchPublisher, connection, currentClock, PatchUtils.MAX_PATCH_BYTES);
	}

	void validateChangeSet(IntendedChangeSet changeSet) {
		ValidateArgument.required(changeSet, "changeset");
		ValidateArgument.required(changeSet.getSessionId(), "changeset.sessionId");
		ValidateArgument.required(changeSet.getReplicaId(), "changeset.replicaId");
		ValidateArgument.required(changeSet.getConnectionId(), "changeset.connectionId");
		ValidateArgument.required(changeSet.getClockSequenceMaximum(), "changeset.clockSequenceMaximum");
		ValidateArgument.required(changeSet.getChangesKey(), "changeset.changesKey");
	}

	void processChange(ChangePatchBuilder builder, IntendedChange change) {
		ChangeHandler<?> handler = handlers.get(change.getType());
		if (handler == null) {
			throw new IllegalArgumentException("No handler for: " + change.getType());
		}
		((ChangeHandler<IntendedChange>) handler).handleChange(builder, change);
		builder.endChange();
	}

	@Override
	public Optional<LogicalTimestamp> getCurrentClockIfAllPatchesApplied(String sessionId, Long replicaId) {
		List<PatchInfo> missingPatches = gridDao.listMissingPatchInfoForClock(sessionId, gridIndexDao.getClock(sessionId, replicaId), 1);
		if (!missingPatches.isEmpty()) {
			return Optional.empty();
		}
		Optional<Long> sequenceNumber = gridIndexDao.getClockSequenceNumber(sessionId, replicaId, replicaId);
		return Optional.of(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(sequenceNumber.orElse(0L)));
	}

	/**
	 * Holds the patch files of a change set, so the total span is known before any
	 * of them is published. Closing it deletes the files not yet published.
	 */
	static class BufferedPatchPublisher implements PatchPublisher, Closeable {

		record BufferedPatch(GridConnectionInfo connection, Path patchFile, long patchSpan) {
		}

		private final Deque<BufferedPatch> patches = new ArrayDeque<>();

		private long totalPatchSpan = 0L;

		@Override
		public void publishPatch(GridConnectionInfo connection, Path patchFile, long patchSpan) {
			patches.add(new BufferedPatch(connection, patchFile, patchSpan));
			totalPatchSpan += patchSpan;
		}

		public long getTotalPatchSpan() {
			return totalPatchSpan;
		}

		/**
		 * Publish the buffered patches, in the order they were built, to the given
		 * publisher, which takes over each file.
		 */
		public void publishAll(PatchPublisher publisher) throws IOException {
			while (!patches.isEmpty()) {
				BufferedPatch p = patches.removeFirst();
				publisher.publishPatch(p.connection(), p.patchFile(), p.patchSpan());
			}
		}

		@Override
		public void close() throws IOException {
			while (!patches.isEmpty()) {
				Files.deleteIfExists(patches.removeFirst().patchFile());
			}
		}

	}

}
