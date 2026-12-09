package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.nio.file.Path;

import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

public interface PatchBuilderPublisher {

	/**
	 * Send a change set file to the patch builder. The file is uploaded before
	 * this returns, so the caller may delete it afterwards.
	 * 
	 * @param connection           the connection of the replica that makes the
	 *                             changes
	 * @param clockSequenceMaximum the maximum clock sequence the writer has
	 *                             observed
	 * @param changeSetFile        one change per line, as written by
	 *                             {@link IntendedChangeSerializable#serialize(IntendedChange)}
	 */
	void sendChangesToPatchBuilder(GridConnectionInfo connection, Long clockSequenceMaximum, Path changeSetFile);

	/**
	 * The most bytes a patch that holds only the given change can have, so a
	 * writer can reject a change the patch builder could never fit in a patch.
	 * 
	 * @param change
	 * @return
	 */
	long getPatchBytes(IntendedChange change);

}
