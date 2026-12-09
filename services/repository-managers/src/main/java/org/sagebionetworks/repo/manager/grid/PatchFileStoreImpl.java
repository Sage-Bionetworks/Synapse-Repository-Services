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
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Service
public class PatchFileStoreImpl implements PatchFileStore {

	static final String CHANGE_SET_PREFIX = "change-sets/";

	private static final Pattern PATCH_FILE_NAME = Pattern
			.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json");

	private final S3Client s3Client;
	private final String gridPatchBucket;

	public PatchFileStoreImpl(S3Client s3Client, StackConfiguration config) {
		this.s3Client = s3Client;
		this.gridPatchBucket = String.format("%s.grid.patch.sagebase.org", config.getStack());
	}

	@Override
	public String putChangeSet(Path changeSetFile) {
		ValidateArgument.required(changeSetFile, "changeSetFile");
		String key = CHANGE_SET_PREFIX + UUID.randomUUID() + ".jsonl";
		put(key, changeSetFile);
		return key;
	}

	@Override
	public BufferedReader openChangeSet(String key) {
		ValidateArgument.required(key, "key");
		return new BufferedReader(new InputStreamReader(get(key), StandardCharsets.UTF_8));
	}

	@Override
	public void deleteChangeSet(String key) {
		ValidateArgument.required(key, "key");
		s3Client.deleteObject(DeleteObjectRequest.builder().bucket(gridPatchBucket).key(key).build());
	}

	@Override
	public String putPatch(String sessionId, Long replicaId, Path patchFile) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		ValidateArgument.required(patchFile, "patchFile");
		String key = patchKeyPrefix(sessionId, replicaId) + UUID.randomUUID() + ".json";
		put(key, patchFile);
		return key;
	}

	@Override
	public boolean isPatchKeyOf(String key, String sessionId, Long replicaId) {
		ValidateArgument.required(key, "key");
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(replicaId, "replicaId");
		String prefix = patchKeyPrefix(sessionId, replicaId);
		return key.startsWith(prefix) && PATCH_FILE_NAME.matcher(key.substring(prefix.length())).matches();
	}

	@Override
	public long getPatchSizeBytes(String key) {
		ValidateArgument.required(key, "key");
		try {
			return s3Client.headObject(HeadObjectRequest.builder().bucket(gridPatchBucket).key(key).build())
					.contentLength();
		} catch (NoSuchKeyException e) {
			throw new NotFoundException("No patch file: " + key, e);
		}
	}

	@Override
	public LogicalTimestamp readPatchId(String key) {
		ValidateArgument.required(key, "key");
		try (ResponseInputStream<GetObjectResponse> in = get(key)) {
			try {
				return PatchCompactSerializable.peekPatchId(new InputStreamReader(in, StandardCharsets.UTF_8));
			} catch (JSONException e) {
				throw new IllegalArgumentException("The patch file does not start with a patch header: " + key, e);
			} finally {
				// Only the header is read, so the rest of the object is not downloaded.
				in.abort();
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String patchKeyPrefix(String sessionId, Long replicaId) {
		return sessionId + "/" + replicaId + "/";
	}

	private void put(String key, Path file) {
		s3Client.putObject(PutObjectRequest.builder().bucket(gridPatchBucket).key(key).build(),
				RequestBody.fromFile(file));
	}

	private ResponseInputStream<GetObjectResponse> get(String key) {
		try {
			return s3Client.getObject(GetObjectRequest.builder().bucket(gridPatchBucket).key(key).build());
		} catch (NoSuchKeyException e) {
			throw new NotFoundException("No object: " + key, e);
		}
	}

}
