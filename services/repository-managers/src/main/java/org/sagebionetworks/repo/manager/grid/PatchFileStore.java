package org.sagebionetworks.repo.manager.grid;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

import org.json.JSONException;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Stores the files that carry changes and patches from server-side writers to
 * the hub, in the grid patch bucket.
 */
@Service
public class PatchFileStore {

	/**
	 * The ID and size of a stored patch.
	 */
	public record PatchFileHeader(LogicalTimestamp patchId, long sizeBytes) {
	}

	static final String CHANGE_SET_PREFIX = "change-sets/";

	/**
	 * The bytes read from the start of a patch to find its header. A patch written
	 * by a server-side writer has no metadata, so its header is far shorter.
	 */
	static final int HEADER_READ_BYTES = 1024;

	private static final Pattern PATCH_FILE_NAME = Pattern
			.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");

	private final S3Client s3Client;
	private final String gridPatchBucket;

	public PatchFileStore(S3Client s3Client, StackConfiguration config) {
		this.s3Client = s3Client;
		this.gridPatchBucket = String.format("%s.grid.patch.sagebase.org", config.getStack());
	}

	/**
	 * Upload a change set file.
	 * 
	 * @param changeSetFile
	 * @return the S3 key of the change set
	 */
	public String putChangeSet(Path changeSetFile) {
		ValidateArgument.required(changeSetFile, "changeSetFile");
		String key = CHANGE_SET_PREFIX + UUID.randomUUID() + ".jsonl";
		put(key, changeSetFile);
		return key;
	}

	/**
	 * Open a change set file for reading. The caller closes the reader.
	 * 
	 * @param key the S3 key from {@link #putChangeSet(Path)}
	 * @return
	 * @throws NotFoundException if there is no such change set
	 */
	public BufferedReader openChangeSet(String key) {
		ValidateArgument.required(key, "key");
		return new BufferedReader(new InputStreamReader(get(GetObjectRequest.builder().key(key)), StandardCharsets.UTF_8));
	}

	/**
	 * Delete a change set file once its patches are published.
	 * 
	 * @param key
	 */
	public void deleteChangeSet(String key) {
		ValidateArgument.required(key, "key");
		s3Client.deleteObject(DeleteObjectRequest.builder().bucket(gridPatchBucket).key(key).build());
	}

	/**
	 * Upload a compact patch written by the given replica.
	 * 
	 * @param sessionId
	 * @param replicaId the replica that wrote the patch
	 * @param patchFile
	 * @return the S3 key of the patch, which
	 *         {@link #isPatchKeyOf(String, String, Long)} accepts for the same
	 *         session and replica
	 */
	public String putPatch(String sessionId, Long replicaId, Path patchFile) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		ValidateArgument.required(patchFile, "patchFile");
		String key = patchKeyPrefix(sessionId, replicaId) + UUID.randomUUID() + ".json";
		put(key, patchFile);
		return key;
	}

	/**
	 * Is the key one that {@link #putPatch(String, Long, Path)} issues for the
	 * given session and replica?
	 * 
	 * @param key
	 * @param sessionId
	 * @param replicaId
	 * @return
	 */
	public boolean isPatchKeyOf(String key, String sessionId, Long replicaId) {
		ValidateArgument.required(key, "key");
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		String prefix = patchKeyPrefix(sessionId, replicaId);
		return key.startsWith(prefix) && PATCH_FILE_NAME.matcher(key.substring(prefix.length())).matches();
	}

	/**
	 * Read the ID and size of a stored patch with one request for the start of the
	 * file.
	 * 
	 * @param key
	 * @return
	 * @throws NotFoundException        if there is no such patch
	 * @throws IllegalArgumentException if the patch does not start with a header
	 */
	public PatchFileHeader readPatchHeader(String key) {
		ValidateArgument.required(key, "key");
		try (ResponseInputStream<GetObjectResponse> in = get(
				GetObjectRequest.builder().key(key).range("bytes=0-" + (HEADER_READ_BYTES - 1)))) {
			long sizeBytes = totalSizeBytes(in.response(), key);
			try {
				LogicalTimestamp patchId = PatchCompactSerializable
						.peekPatchId(new InputStreamReader(in, StandardCharsets.UTF_8));
				return new PatchFileHeader(patchId, sizeBytes);
			} catch (JSONException e) {
				throw new IllegalArgumentException("The patch file does not start with a patch header: " + key, e);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * The size of the whole object, from the 'Content-Range' of a ranged GET:
	 * <code>bytes 0-1023/&lt;size&gt;</code>.
	 */
	private static long totalSizeBytes(GetObjectResponse response, String key) {
		String contentRange = response.contentRange();
		int slash = contentRange == null ? -1 : contentRange.lastIndexOf('/');
		if (slash < 0) {
			throw new IllegalStateException("No size in the Content-Range of patch file " + key + ": " + contentRange);
		}
		return Long.parseLong(contentRange.substring(slash + 1));
	}

	private static String patchKeyPrefix(String sessionId, Long replicaId) {
		return sessionId + "/" + replicaId + "/";
	}

	private void put(String key, Path file) {
		s3Client.putObject(PutObjectRequest.builder().bucket(gridPatchBucket).key(key).build(),
				RequestBody.fromFile(file));
	}

	private ResponseInputStream<GetObjectResponse> get(GetObjectRequest.Builder request) {
		GetObjectRequest getRequest = request.bucket(gridPatchBucket).build();
		try {
			return s3Client.getObject(getRequest);
		} catch (NoSuchKeyException e) {
			throw new NotFoundException("No object: " + getRequest.key(), e);
		}
	}

}
