package org.sagebionetworks.grid.db;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * A row of a replica whose data changed since it was last validated.
 *
 * @param vectorId the ID of the row's data vector
 * @param patchId  the ID of the latest patch that changed the row. A row is
 *                 only removed from the pending rows while this is still its
 *                 latest change, so a change made while the row is being
 *                 validated keeps it pending.
 */
public record PendingValidation(LogicalTimestamp vectorId, LogicalTimestamp patchId) {
}
