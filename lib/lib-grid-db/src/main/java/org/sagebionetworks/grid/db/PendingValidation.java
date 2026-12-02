package org.sagebionetworks.grid.db;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * A row of a replica whose data changed since it was last validated.
 *
 * @param vectorId         the ID of the row's data vector
 * @param changeId         the ID of the latest patch that changed the row's
 *                         data
 * @param validatedBefore  true if the row was validated at an earlier change.
 *                         Its data then certainly changed after its current
 *                         validation result was computed, whatever the IDs of
 *                         that result suggest.
 */
public record PendingValidation(LogicalTimestamp vectorId, LogicalTimestamp changeId, boolean validatedBefore) {
}
