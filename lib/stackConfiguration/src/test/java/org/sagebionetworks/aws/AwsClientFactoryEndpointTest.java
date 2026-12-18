package org.sagebionetworks.aws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.amazonaws.regions.Regions;
import com.amazonaws.services.s3.AmazonS3ClientBuilder;
import com.amazonaws.services.sqs.AmazonSQSClientBuilder;

class AwsClientFactoryEndpointTest {

	@Test
	void testWithRegionOrEndpointWithNoOverride() {
		// call under test
		AmazonSQSClientBuilder builder = AwsClientFactory.withRegionOrEndpoint(AmazonSQSClientBuilder.standard(),
				Regions.US_EAST_1, null);

		assertEquals("us-east-1", builder.getRegion());
		assertNull(builder.getEndpoint());
	}

	@Test
	void testWithRegionOrEndpointWithOverride() {
		// call under test
		AmazonSQSClientBuilder builder = AwsClientFactory.withRegionOrEndpoint(AmazonSQSClientBuilder.standard(),
				Regions.US_WEST_2, "http://localhost:4566");

		assertNull(builder.getRegion());
		assertEquals("http://localhost:4566", builder.getEndpoint().getServiceEndpoint());
		assertEquals("us-west-2", builder.getEndpoint().getSigningRegion());
	}

	@Test
	void testS3ClientBuilderWithNoOverride() {
		// call under test
		AmazonS3ClientBuilder builder = AwsClientFactory.s3ClientBuilder(Regions.US_WEST_2, null);

		assertEquals("us-west-2", builder.getRegion());
		assertNull(builder.getEndpoint());
		assertTrue(builder.isPathStyleAccessEnabled());
		assertTrue(builder.isForceGlobalBucketAccessEnabled());
	}

	@Test
	void testS3ClientBuilderWithOverride() {
		// call under test
		AmazonS3ClientBuilder builder = AwsClientFactory.s3ClientBuilder(Regions.US_WEST_2, "http://localhost:4566");

		assertEquals("http://localhost:4566", builder.getEndpoint().getServiceEndpoint());
		assertEquals("us-west-2", builder.getEndpoint().getSigningRegion());
		assertTrue(builder.isPathStyleAccessEnabled());
		assertFalse(builder.isForceGlobalBucketAccessEnabled());
	}

	@Test
	void testEndpointOverrideWithValue() {
		// call under test
		assertEquals("http://localhost:4566", AwsClientFactory.endpointOverride("http://localhost:4566"));
	}

	@Test
	void testEndpointOverrideWithUnsetOrBlankValue() {
		// call under test
		assertNull(AwsClientFactory.endpointOverride(null));
		assertNull(AwsClientFactory.endpointOverride(""));
		assertNull(AwsClientFactory.endpointOverride(" "));
	}
}
