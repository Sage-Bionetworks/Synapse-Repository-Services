package org.sagebionetworks.repo.manager.storagelocation.processors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.file.UploadType;
import org.sagebionetworks.repo.model.project.ExternalS3StorageLocationSetting;
import org.sagebionetworks.repo.model.project.StorageLocationSetting;

@ExtendWith(MockitoExtension.class)
public class ExternalS3StorageLocationProcessorTest {
	
	@InjectMocks
	private ExternalS3StorageLocationProcessor processor;

	@Mock
	private ExternalS3StorageLocationSetting mockStorageLocation;
	
	@Mock
	private StorageLocationSetting mockUnsupportedStorageLocation;

	@Mock
	private UserInfo mockUserInfo;

	@Mock
	private StackConfiguration mockStackConfiguration;

	private static final String DEFAULT_BUCKET = "devdata.sagebase.org";

	@Test
	public void testSupports() {
		assertTrue(processor.supports(mockStorageLocation.getClass()));
	}
	
	@Test
	public void testSupportsFalse() {
		assertFalse(processor.supports(mockUnsupportedStorageLocation.getClass()));
	}
	
	@Test
	public void testBeforeCreate() throws IOException {

		// Call under test
		processor.beforeCreate(mockUserInfo, mockStorageLocation);

		verify(mockStorageLocation).setUploadType(UploadType.S3);
	}

	@Test
	public void testBeforeCreateWithOtherBucket() {
		when(mockStorageLocation.getBucket()).thenReturn("some-external-bucket");
		when(mockStackConfiguration.getS3Bucket()).thenReturn(DEFAULT_BUCKET);

		// Call under test
		processor.beforeCreate(mockUserInfo, mockStorageLocation);

		verify(mockStorageLocation).setUploadType(UploadType.S3);
	}

	@Test
	public void testBeforeCreateWithDefaultBucket() {
		when(mockStorageLocation.getBucket()).thenReturn(DEFAULT_BUCKET);
		when(mockStackConfiguration.getS3Bucket()).thenReturn(DEFAULT_BUCKET);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			processor.beforeCreate(mockUserInfo, mockStorageLocation);
		}).getMessage();

		assertEquals(ExternalS3StorageLocationProcessor.DEFAULT_BUCKET_MSG, message);
		verify(mockStorageLocation, never()).setUploadType(any());
	}

	@Test
	public void testBeforeCreateWithDefaultBucketInOtherCase() {
		when(mockStorageLocation.getBucket()).thenReturn(DEFAULT_BUCKET.toUpperCase());
		when(mockStackConfiguration.getS3Bucket()).thenReturn(DEFAULT_BUCKET);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			processor.beforeCreate(mockUserInfo, mockStorageLocation);
		}).getMessage();

		assertEquals(ExternalS3StorageLocationProcessor.DEFAULT_BUCKET_MSG, message);
		verify(mockStorageLocation, never()).setUploadType(any());
	}
}
