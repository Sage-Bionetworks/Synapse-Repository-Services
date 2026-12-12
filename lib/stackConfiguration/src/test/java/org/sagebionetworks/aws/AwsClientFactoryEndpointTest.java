package org.sagebionetworks.aws;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.amazonaws.regions.Regions;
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
}
