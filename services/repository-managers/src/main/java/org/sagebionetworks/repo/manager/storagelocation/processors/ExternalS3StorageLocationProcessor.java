package org.sagebionetworks.repo.manager.storagelocation.processors;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.storagelocation.StorageLocationProcessor;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.file.UploadType;
import org.sagebionetworks.repo.model.project.ExternalS3StorageLocationSetting;
import org.sagebionetworks.repo.model.project.StorageLocationSetting;
import org.springframework.stereotype.Service;

@Service
public class ExternalS3StorageLocationProcessor implements StorageLocationProcessor<ExternalS3StorageLocationSetting> {

	public static final String DEFAULT_BUCKET_MSG = "An external S3 storage location cannot use the Synapse default bucket.";

	private final StackConfiguration stackConfiguration;

	public ExternalS3StorageLocationProcessor(StackConfiguration stackConfiguration) {
		this.stackConfiguration = stackConfiguration;
	}

	@Override
	public boolean supports(Class<? extends StorageLocationSetting> storageLocationClass) {
		return ExternalS3StorageLocationSetting.class.isAssignableFrom(storageLocationClass);
	}

	@Override
	public void beforeCreate(UserInfo userInfo, ExternalS3StorageLocationSetting storageLocation) {
		/*
		 * Any user can upload an owner.txt to the default bucket, so the bucket owner check cannot keep them out of
		 * it, and an external storage location there would let its creator register any key in the bucket as a file
		 * handle. Admins are not exempt.
		 */
		if (isDefaultBucket(stackConfiguration, storageLocation.getBucket())) {
			throw new IllegalArgumentException(DEFAULT_BUCKET_MSG);
		}
		storageLocation.setUploadType(UploadType.S3);
	}

	/**
	 * @return true if the given bucket name is the Synapse default bucket. S3 bucket names are lower case, but the
	 *         comparison ignores case so that a differently cased name cannot slip past it.
	 */
	public static boolean isDefaultBucket(StackConfiguration stackConfiguration, String bucket) {
		return bucket != null && bucket.equalsIgnoreCase(stackConfiguration.getS3Bucket());
	}

}
