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
	 */
	boolean savePatch(String sessionId, LogicalTimestamp patchId, String body);
}
