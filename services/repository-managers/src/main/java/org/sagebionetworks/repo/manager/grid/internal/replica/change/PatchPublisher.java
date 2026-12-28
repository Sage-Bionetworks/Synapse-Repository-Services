package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.IOException;
import java.nio.file.Path;

import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

public interface PatchPublisher {

	/**
	 * Publish a patch written by the connection's replica.
	 * 
	 * @param connection the connection of the replica that wrote the patch
	 * @param patchFile  the patch as compact JSON; the publisher deletes it once it
	 *                   no longer needs it, whether or not this call succeeds
	 * @param patchSpan  the number of clock cycles the patch consumes
	 */
	void publishPatch(GridConnectionInfo connection, Path patchFile, long patchSpan) throws IOException;

}
