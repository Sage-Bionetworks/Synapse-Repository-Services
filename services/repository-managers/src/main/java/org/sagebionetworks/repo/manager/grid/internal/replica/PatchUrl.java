package org.sagebionetworks.repo.manager.grid.internal.replica;

import java.net.URL;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

/**
 * One entry of a 'patch-urls' sync reply: the ID of a missing patch and a
 * presigned URL that downloads its compact encoding.
 *
 * @param id  the ID of the patch the URL downloads
 * @param url a presigned GET URL
 */
public record PatchUrl(LogicalTimestamp id, URL url) {
}
