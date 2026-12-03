package org.sagebionetworks.repo.manager.grid;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

public interface PatchStore {
	
	/**
	 * Save a patch.
	 * 
	 * @param sessionId
	 * @param patchId
	 * @param body      the patch as compact JSON
	 * @return True if this is a new patch. False if this patch has been saved
	 *         before.
	 * @throws IllegalArgumentException if the body is larger than
	 *                                  {@link PatchUtils#MAX_PATCH_BYTES} in
	 *                                  UTF-8
	 */
	boolean savePatch(String sessionId, LogicalTimestamp patchId, String body);
}
