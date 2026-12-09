package org.sagebionetworks.repo.manager.grid;

import java.io.BufferedReader;
import java.nio.file.Path;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * Stores the files that carry changes and patches from server-side writers to
 * the hub, in the grid patch bucket.
 */
public interface PatchFileStore {

	/**
	 * Upload a change set file.
	 * 
	 * @param changeSetFile
	 * @return the S3 key of the change set
	 */
	String putChangeSet(Path changeSetFile);

	/**
	 * Open a change set file for reading. The caller closes the reader.
	 * 
	 * @param key the S3 key from {@link #putChangeSet(Path)}
	 * @return
	 */
	BufferedReader openChangeSet(String key);

	/**
	 * Delete a change set file once its patches are published.
	 * 
	 * @param key
	 */
	void deleteChangeSet(String key);

	/**
	 * Upload a compact patch written by the given replica.
	 * 
	 * @param sessionId
	 * @param replicaId the replica that wrote the patch
	 * @param patchFile
	 * @return the S3 key of the patch, which {@link #isPatchKeyOf(String, String, Long)}
	 *         accepts for the same session and replica
	 */
	String putPatch(String sessionId, Long replicaId, Path patchFile);

	/**
	 * Is the key one that {@link #putPatch(String, Long, Path)} issues for the
	 * given session and replica?
	 * 
	 * @param key
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	boolean isPatchKeyOf(String key, String sessionId, Long replicaId);

	/**
	 * The size of a stored patch.
	 * 
	 * @param key
	 * @return the size in bytes
	 * @throws org.sagebionetworks.repo.web.NotFoundException if there is no such
	 *                                                        object
	 */
	long getPatchSizeBytes(String key);

	/**
	 * Read the ID of a stored patch from its header, without reading the rest of
	 * the patch.
	 * 
	 * @param key
	 * @return
	 * @throws IllegalArgumentException if the patch does not start with a header
	 */
	LogicalTimestamp readPatchId(String key);

}
