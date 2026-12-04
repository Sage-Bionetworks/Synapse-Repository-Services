package org.sagebionetworks.grid.db;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * A row of a replica whose data changed and has not been validated since.
 *
 * @param vectorId the ID of the row's data vector
 * @param patchId  the ID of the latest patch that changed the row's data
 */
public record PendingValidation(LogicalTimestamp vectorId, LogicalTimestamp patchId) {
}
