package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.net.URL;
import java.util.List;

import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.util.progress.ProgressCallback;

public interface GridReplicaManager {

	public static final String SYNCHRONIZE_CLOCK = "synchronize-clock";
	/**
	 * How many consecutive times a replica re-sends its clock to replace refused
	 * patch URLs before it gives up.
	 */
	public static final int MAX_EXPIRED_URL_ATTEMPTS = 3;

	/**
	 * Called when a new connection to an internal replica is established.
	 * 
	 * @param callback
	 * @param connection
	 */
	void onConnected(ProgressCallback callback, GridConnectionInfo connection);

	/**
	 * Called when a new patch is available for an internal replica.
	 * 
	 * @param callback
	 * @param connection
	 */
	void onNewPatch(ProgressCallback callback, GridConnectionInfo connection);

	/**
	 * Called to apply a new patch to an internal grid replica.
	 *
	 * @param callback
	 * @param connection
	 * @param messageId
	 * @param patches
	 */
	void onApplyPatches(ProgressCallback callback, GridConnectionInfo connection, Integer messageId, List<Patch> patches);

	/**
	 * Called to apply the patches of a 'patch-urls' reply to an internal grid
	 * replica. Every URL is downloaded to disk before any patch is applied; the
	 * patches are then decoded and applied one at a time, in list order, and the
	 * replica's clock is sent to the hub. A patch that fails to decode or apply
	 * leaves the patches before it applied.
	 * <p>
	 * When a URL is refused (403, typically expired), nothing is applied and the
	 * clock is sent again so the hub replies with fresh URLs, at most
	 * {@value #MAX_EXPIRED_URL_ATTEMPTS} consecutive times per connection.
	 *
	 * @param callback
	 * @param connection
	 * @param messageId
	 * @param patchUrls  in the order the patches must be applied
	 * @throws IllegalArgumentException if a URL is not found (404), a download is
	 *                                  not a compact patch, or a patch ID does not
	 *                                  match its entry
	 */
	void onApplyPatchUrls(ProgressCallback callback, GridConnectionInfo connection, Integer messageId, List<PatchUrl> patchUrls);

	/**
	 * Called to apply a new snapshot to an internal grid replica.
	 *
	 * @param callback
	 * @param connection
	 * @param messageId
	 * @param snapshotPresignedUrl
	 */
	void onApplySnapshot(ProgressCallback callback, GridConnectionInfo connection, Integer messageId, URL snapshotPresignedUrl);

	/**
	 * Called when a response message chain is completed.
	 * @param callback
	 * @param connection
	 * @param methodId
	 */
	void onResponseComplete(ProgressCallback callback, GridConnectionInfo connection, Integer methodId);

}
