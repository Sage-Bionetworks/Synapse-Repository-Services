package org.sagebionetworks.repo.manager.grid.internal.replica.validation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.json.JSONObject;
import org.sagebionetworks.grid.db.GridIndexManager;
import org.sagebionetworks.grid.db.GridTransaction;
import org.sagebionetworks.grid.db.PendingValidation;
import org.sagebionetworks.repo.manager.grid.PatchUtils;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.IntendedChange;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.IntendedChangePublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.PatchBuilderPublisher;
import org.sagebionetworks.repo.manager.grid.internal.replica.change.UpdateMetadataChange;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.GridHeader;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowData;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowDataHash;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowMetadata;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowObject;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowValidation;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowView;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.GridReplicaViewManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.QueryElement;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.filter.VectorIdFilterElement;
import org.sagebionetworks.repo.manager.schema.JsonSubject;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.node.ConstantNode;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.EntityFactory;
import org.sagebionetworks.util.ValidateArgument;
import org.sagebionetworks.workers.util.aws.message.RecoverableMessageException;
import org.springframework.stereotype.Service;

import com.google.common.collect.Iterators;

@Service
public class GridReplicaValidationManagerImpl implements GridReplicaValidationManager {

	private static final Logger log = LogManager.getLogger(GridReplicaValidationManagerImpl.class);

	/**
	 * The most pending rows validated together. Finding rows by vector ID reads
	 * the whole grid however few rows it finds, so a large batch costs little more
	 * than a small one: 2.3 s for 5,000 rows against 1.9 s for 1,000 on a
	 * 200,000-row grid (PLFM-10037).
	 */
	public static final int PENDING_VALIDATION_BATCH_SIZE = 5_000;

	private final GridReplicaViewManager gridReplicaViewManager;
	private final GridIndexManager gridIndexManager;
	private final GridDao gridDao;
	private final GridRowValidator gridRowValidator;
	private final PatchBuilderPublisher patchBuilderPublisher;

	public GridReplicaValidationManagerImpl(GridReplicaViewManager gridReplicaViewManager,
			GridIndexManager gridIndexManager, GridDao gridDao, GridRowValidator gridRowValidator,
			PatchBuilderPublisher patchBuilderPublisher) {
		this.gridReplicaViewManager = gridReplicaViewManager;
		this.gridIndexManager = gridIndexManager;
		this.gridDao = gridDao;
		this.gridRowValidator = gridRowValidator;
		this.patchBuilderPublisher = patchBuilderPublisher;
	}

	@GridTransaction(readOnly = true)
	@Override
	public void validateAllRows(String sessionId, Long replicaId) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");

		Optional<GridSession> gridSession = resolveValidSession(sessionId, "validation");
		if (gridSession.isEmpty()) {
			return;
		}

		Optional<GridConnectionInfo> validationConnectionOpt = gridDao.getSingletonConnection(sessionId,
				EventSource.VALIDATION);
		if (validationConnectionOpt.isEmpty()) {
			log.info("No validation connection found for sessionId: {}, skipping validation", sessionId);
			return;
		}

		Optional<GridHeader> header = gridReplicaViewManager.readHeader(sessionId, replicaId);
		if (header.isEmpty()) {
			log.info("No grid header found for sessionId: {}, replicaId: {}, skipping validation", sessionId, replicaId);
			return;
		}

		// For each row in the replica, validate only if the data is newer than the validation result.
		validateRowsInBatches(gridSession.get(), header.get(), validationConnectionOpt.get(),
				this::isDataNewerThanValidationResult);
	}

	/**
	 * Force a full revalidation of every row in the session, because the
	 * session's bound JSON schema changed — unlike {@link #validateAllRows},
	 * this validates every row unconditionally, since the schema (not the data)
	 * is what changed.
	 * <p>
	 * Throws {@link RecoverableMessageException} if the connection to the
	 * VALIDATION replica is not yet available
	 *
	 * @param sessionId
	 */
	@GridTransaction(readOnly = true)
	@Override
	public void validateAfterSchemaChange(String sessionId) {
		ValidateArgument.required(sessionId, "sessionId");

		Optional<GridSession> gridSession = resolveValidSession(sessionId, "schema-change validation");
		if (gridSession.isEmpty()) {
			return;
		}

		Optional<GridConnectionInfo> internalConnectionOpt = gridDao.getSingletonConnection(sessionId, EventSource.INTERNAL);
		if (internalConnectionOpt.isEmpty()) {
			log.info("No internal connection found for sessionId: {}, skipping schema-change validation", sessionId);
			return;
		}

		Optional<GridConnectionInfo> validationConnectionOpt = gridDao.getSingletonConnection(sessionId,
				EventSource.VALIDATION);
		if (validationConnectionOpt.isEmpty()) {
			throw new RecoverableMessageException(
					"A VALIDATION replica connection is being established for sessionId: " + sessionId
							+ ", retrying once it has connected.");
		}

		Optional<GridHeader> header = gridReplicaViewManager.readHeader(sessionId,
				internalConnectionOpt.get().getReplicaId());
		if (header.isEmpty()) {
			log.info("No grid header found for sessionId: {}, skipping schema-change validation", sessionId);
			return;
		}

		validateRowsInBatches(gridSession.get(), header.get(), validationConnectionOpt.get(), row -> true);
	}

	/**
	 * Load the session and verify it is valid for validation (present and bound
	 * to a JSON schema). Logs and returns {@link Optional#empty()} when the
	 * session cannot be validated.
	 *
	 * @param sessionId
	 * @param action    included in the skip log message for context
	 * @return the valid session, or empty if validation should be skipped
	 */
	Optional<GridSession> resolveValidSession(String sessionId, String action) {
		Optional<GridSession> gridSession = gridDao.getGridSession(sessionId);
		if (!hasValidSession(gridSession)) {
			log.info("No valid grid session found for sessionId: {}, skipping {}", sessionId, action);
			return Optional.empty();
		}
		return gridSession;
	}

	/**
	 * Iterate every row in the header in batches, validate the rows that pass the
	 * {@code shouldValidate} predicate, and publish the resulting changes via the
	 * given (VALIDATION) connection.
	 *
	 * @param gridSession
	 * @param header
	 * @param validationConnection
	 * @param shouldValidate       a row is validated only when this predicate is
	 *                             true for it; pass {@code row -> true} to
	 *                             validate every row unconditionally.
	 */
	void validateRowsInBatches(GridSession gridSession, GridHeader header, GridConnectionInfo validationConnection,
			Predicate<RowView> shouldValidate) {
		Iterator<RowView> rowViewIterator = gridReplicaViewManager.getQueryIterator(header,
				new QueryElement().setIncludeDataHash(true));

		try (IntendedChangePublisher publisher = new IntendedChangePublisher(
				validationConnection,
				header.getClockSequenceMaximum(),
				patchBuilderPublisher,
				PatchUtils.MAX_CHANGE_SET_SIZE)) {

			Iterators.partition(rowViewIterator, 1000).forEachRemaining(batch -> {
				List<RowView> rowsToValidate = batch.stream().filter(shouldValidate).collect(Collectors.toList());
				if (rowsToValidate.isEmpty()) {
					return;
				}

				List<IntendedChange> intendedChanges = validateRows(header, gridSession.getGridJsonSchema$Id(),
						rowsToValidate);

				for (IntendedChange change : intendedChanges) {
					publisher.publish(change);
				}
			});
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	@GridTransaction(readOnly = false)
	@Override
	public boolean validateNextPendingBatch(String sessionId, Long replicaId) throws RecoverableMessageException {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		List<PendingValidation> batch = gridIndexManager.getPendingValidation(sessionId, replicaId,
				PENDING_VALIDATION_BATCH_SIZE);
		if (batch.isEmpty()) {
			return false;
		}

		Optional<GridSession> gridSession = resolveValidSession(sessionId, "validation");
		Optional<GridHeader> header = gridSession.isPresent() ? gridReplicaViewManager.readHeader(sessionId, replicaId)
				: Optional.empty();
		if (header.isEmpty()) {
			// Nothing to validate the rows against. Binding a schema later validates every row.
			log.info("Nothing to validate pending rows against for sessionId: {}, replicaId: {}", sessionId, replicaId);
			gridIndexManager.markValidated(sessionId, replicaId, batch);
			return true;
		}
		GridConnectionInfo validationConnection = gridDao.getSingletonConnection(sessionId, EventSource.VALIDATION)
				.orElseThrow(() -> new RecoverableMessageException(
						"A VALIDATION replica connection is being established for sessionId: " + sessionId));

		List<RowView> rowsToValidate = getRowsToValidate(header.get(), batch);
		List<IntendedChange> changes = rowsToValidate.isEmpty() ? List.of()
				: validateRows(header.get(), gridSession.get().getGridJsonSchema$Id(), rowsToValidate);

		// Marked before the results are published, in one transaction: a row that changed while it was validated
		// gets no result from its older data, and stays pending to be validated again.
		Set<LogicalTimestamp> changedSinceRead = gridIndexManager.markValidated(sessionId, replicaId, batch);
		List<IntendedChange> current = new ArrayList<>();
		for (int i = 0; i < changes.size(); i++) {
			if (!changedSinceRead.contains(rowsToValidate.get(i).getRowObject().getData().getVectorId())) {
				current.add(changes.get(i));
			}
		}
		publishChanges(validationConnection, header.get(), current);
		return true;
	}

	private void publishChanges(GridConnectionInfo validationConnection, GridHeader header, List<IntendedChange> changes) {
		if (changes.isEmpty()) {
			return;
		}
		try (IntendedChangePublisher publisher = new IntendedChangePublisher(validationConnection,
				header.getClockSequenceMaximum(), patchBuilderPublisher, PatchUtils.MAX_CHANGE_SET_SIZE)) {
			for (IntendedChange change : changes) {
				publisher.publish(change);
			}
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}

	boolean hasValidSession(Optional<GridSession> gridSession) {
		return gridSession.isPresent() && gridSession.get().getGridJsonSchema$Id() != null;
	}

	/**
	 * Fetch the pending rows that need a new validation result: those validated
	 * at an earlier change, and those whose data is newer than their result.
	 * 
	 * @param header
	 * @param pending
	 * @return
	 */
	List<RowView> getRowsToValidate(GridHeader header, List<PendingValidation> pending) {
		List<LogicalTimestamp> vectorIds = pending.stream().map(PendingValidation::vectorId).toList();
		Set<LogicalTimestamp> validatedBefore = pending.stream().filter(PendingValidation::validatedBefore)
				.map(PendingValidation::vectorId).collect(Collectors.toSet());
		List<RowView> rows = gridReplicaViewManager.querySinglePage(header,
				new QueryElement().setWhere(List.of(new VectorIdFilterElement(vectorIds)))
						.setLimit((long) vectorIds.size() + 1).setOffset(0L).setIncludeDataHash(true));

		/*
		 * A row validated at an earlier change is validated again whatever its result's IDs: the result's IDs come from
		 * the VALIDATION replica's sequence, which can exceed the IDs of an edit made while that result was computed.
		 *
		 * Other rows are filtered out where the validation result is up-to-date (see isDataNewerThanValidationResult).
		 * This is necessary because:
		 *   1. Snapshots may or may not contain validation information (it may be a "new" grid that is pending validation)
		 *   2. Importing a snapshot triggers a change message for every node in the replica's document, and a
		 *      replica rebuilt from its patches (as on a staging stack) has every row pending
		 *   3. We _cannot_ compare new validation results to the previous to opt out of an update, because we
		 * 		 unconditionally update validation data on a change so the client can identify if validation information
		 *       is up-to-date (PLFM-9342)
		 *
		 *  The internal replica exports new snapshots automatically to capture changes since the last snapshot
		 *   ({@link org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaSnapshotManager}). Without this
		 *   opt-out, each snapshot would cause validation results to unnecessarily update, which would trigger another
		 *   snapshot.
		 */
		return rows.stream()
				.filter(row -> validatedBefore.contains(row.getRowObject().getData().getVectorId())
						|| isDataNewerThanValidationResult(row))
				.collect(Collectors.toList());
	}

	/**
	 * Determine if a row's data changed since its validation result was computed, so it needs to be validated
	 * again. Requires a row read with {@link QueryElement#setIncludeDataHash(Boolean)}.
	 * 
	 * @param rowView
	 * @return true if the row has no validation result, or its result was computed from other data.
	 */
	boolean isDataNewerThanValidationResult(RowView rowView) {
		RowData rowData = rowView.getRowObject().getData();
		RowMetadata metadata = rowView.getRowMetadata();
		if (metadata == null || metadata.getRowValidation() == null || metadata.getRowValidation().getConstantId() == null) {
			// If there are no validation results, always validate.
			return true;
		}
		RowValidation rowValidation = metadata.getRowValidation();
		if (rowValidation.getDataHash() != null) {
			return !rowValidation.getDataHash().equals(rowData.getDataHash());
		}
		/*
		 * A result written before results recorded their data hash (PLFM-10230). Its timestamp comparison can call a
		 * result current when an edit was made while it was computed, because a result's ID comes from the VALIDATION
		 * replica's sequence. Such a result is still trusted so that a stack rebuilt from migrated patches does not
		 * validate every row again; any edit to the row replaces it with one that has a hash.
		 */
		LogicalTimestamp resultId = rowValidation.getConstantId();
		return Arrays.stream(rowData.getNodes())
				.filter(Objects::nonNull)
				.map(ConstantNode::getId)
				.anyMatch(id -> id != null && id.compareTo(resultId) > 0);
	}


	/**
	 * Validate a set of rows and generate changes to be sent to the patch builder.
	 * 
	 * @param header
	 * @param schemaId
	 * @param rowsToValidate
	 * @return
	 */
	List<IntendedChange> validateRows(GridHeader header, String schemaId, List<RowView> rowsToValidate) {
		JsonSchema schema = gridRowValidator.getValidationSchema(schemaId);

		List<JsonSubject> subjects = rowsToValidate.stream()
				.map(row -> new JsonObjectSubject(row.getRowObject().getData().getRowJsonDocument())).collect(Collectors.toList());

		List<ValidationResults> results = gridRowValidator.validateBatch(schema, subjects);

		List<IntendedChange> changes = new ArrayList<>();

		for (int i = 0; i < results.size(); i++) {
			ValidationResults validationResults = results.get(i);
			RowView row = rowsToValidate.get(i);

			// Always apply the new validation results, even if the value did not change.
			// The client uses the result's data hash to determine if results are up-to-date with its local changes.
			changes.add(createChange(row, validationResults));
		}

		return changes;
	}

	/**
	 * Helper to build a new IntendedChange for row with new validation results.
	 * 
	 * @param rowView
	 * @param newValidationResults
	 * @return
	 */
	IntendedChange createChange(RowView rowView, ValidationResults newValidationResults) {
		try {
			RowObject rowObject = rowView.getRowObject();
			RowMetadata rowMetadata = rowView.getRowMetadata();
			JSONObject validationState = EntityFactory.createJSONObjectForEntity(newValidationResults);
			if (rowObject != null && rowObject.getData() != null && rowObject.getData().getDataHash() != null) {
				validationState.put(RowDataHash.DATA_HASH_KEY, rowObject.getData().getDataHash());
			}

			return new UpdateMetadataChange()
					.setValidationState(validationState)
					.setRowObjectId(rowObject != null ? rowObject.getObjectId() : null)
					.setRowMetadataId(rowMetadata != null ? rowMetadata.getObjectId() : null);
		} catch (JSONObjectAdapterException e) {
			throw new RuntimeException(e);
		}
	}
}