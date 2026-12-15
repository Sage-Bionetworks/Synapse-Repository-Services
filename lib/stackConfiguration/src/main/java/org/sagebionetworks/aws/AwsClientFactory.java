package org.sagebionetworks.aws;

import java.util.HashMap;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import com.amazonaws.auth.AWSCredentialsProvider;
import com.amazonaws.client.builder.AwsClientBuilder;
import com.amazonaws.client.builder.AwsClientBuilder.EndpointConfiguration;
import com.amazonaws.regions.Regions;
import com.amazonaws.services.athena.AmazonAthena;
import com.amazonaws.services.athena.AmazonAthenaClientBuilder;
import com.amazonaws.services.glue.AWSGlue;
import com.amazonaws.services.glue.AWSGlueClientBuilder;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.AmazonS3ClientBuilder;
import com.amazonaws.services.s3.model.Region;
import com.amazonaws.services.s3.transfer.TransferManager;
import com.amazonaws.services.sqs.AmazonSQS;
import com.amazonaws.services.sqs.AmazonSQSClientBuilder;

/**
 * A factory for creating AWS clients using credential chains.
 * <p>
 * When the AWS SDK's standard endpoint override, the <code>AWS_ENDPOINT_URL</code> environment variable, is set (for
 * example to an AWS emulator), every client this factory builds sends its requests there. The SDK v2 clients honor
 * the same variable on their own.
 */
public class AwsClientFactory {

	static final String ENDPOINT_OVERRIDE = endpointOverride(System.getenv("AWS_ENDPOINT_URL"));

	/**
	 * @return true when <code>AWS_ENDPOINT_URL</code> sends every AWS request to one endpoint, such as an AWS
	 *         emulator, instead of AWS
	 */
	public static boolean isEndpointOverridden() {
		return ENDPOINT_OVERRIDE != null;
	}

	/**
	 * @param value the value of <code>AWS_ENDPOINT_URL</code>
	 * @return the endpoint every request goes to, or null when the value is unset or blank
	 */
	static String endpointOverride(String value) {
		if (value == null || value.trim().isEmpty()) {
			return null;
		}
		// On a real stack, every SDK v1 call, the startup secrets read included, would leave AWS
		LogManager.getLogger(AwsClientFactory.class).warn("Every AWS SDK v1 client sends its requests to AWS_ENDPOINT_URL={}", value);
		return value;
	}

	/**
	 * @param endpointOverride the endpoint every request goes to, or null for the region's AWS endpoint
	 * @return the builder, set to the given region, or to the override signed for that region
	 */
	static <B extends AwsClientBuilder<B, ?>> B withRegionOrEndpoint(B builder, Regions region, String endpointOverride) {
		if (endpointOverride == null) {
			return builder.withRegion(region);
		}
		return builder.withEndpointConfiguration(new EndpointConfiguration(endpointOverride, region.getName()));
	}

	/*
	 * AmazonS3ClientBuilder takes as a parameter a value from com.amazonaws.regions.Regions,
	 * which has String values like US_EAST_1, US_WEST_1, CA_CENTRAL_1.
	 *
	 * AmazonS3.getBucketLocation() returns a String representation of an instance of
	 * com.amazonaws.services.s3.model.Region, which has String values like null (for us-east-1),
	 * us-west-1, ca-central-1.
	 *
	 * To make things more complicated, there is a utility to map from Regions to Region but it's
	 * com.amazonaws.regions.Region, not com.amazonaws.services.s3.model.Region, and it has values
	 * like us-east-1, us-west-1, ca-central-1.
	 *
	 * So we have to map in two steps:
	 */
	public static Region getS3RegionForAWSRegions(Regions awsRegion) {
		if (awsRegion==Regions.US_EAST_1) return Region.US_Standard; // string value of Region.US_Standard is null!
		com.amazonaws.regions.Region regionsRegion = com.amazonaws.regions.Region.getRegion(awsRegion);
		return Region.fromValue(regionsRegion.getName()); // this wouldn't work for us-east-1
	}

	/**
	 * Create all region-specific instances of the AmazonS3 client using a credential chain.
	 *
	 * @return
	 */
	public static SynapseS3Client createAmazonS3Client() {
		Map<Region, AmazonS3> regionSpecificS3Clients = new HashMap<Region, AmazonS3>();
		for (Regions region: Regions.values() ) {
			AmazonS3 amazonS3 = s3ClientBuilder(region, ENDPOINT_OVERRIDE).build();
			regionSpecificS3Clients.put(getS3RegionForAWSRegions(region), amazonS3);
		}
		return new SynapseS3ClientImpl(regionSpecificS3Clients);
	}

	/**
	 * @param credentials the credentials the client signs its requests with, in place of the credential chain
	 * @return the region's path-style S3 client
	 */
	public static AmazonS3 createAmazonS3ClientWithCredentials(Regions region, AWSCredentialsProvider credentials) {
		return s3ClientBuilder(region, ENDPOINT_OVERRIDE).withCredentials(credentials).build();
	}

	/**
	 * @param endpointOverride the endpoint every request goes to, or null for the region's AWS endpoint
	 * @return a builder of the region's path-style S3 client, using the credential chain
	 */
	static AmazonS3ClientBuilder s3ClientBuilder(Regions region, String endpointOverride) {
		AmazonS3ClientBuilder builder = AmazonS3ClientBuilder.standard();
		builder.withCredentials(SynapseAWSCredentialsProviderChain.getInstance());
		withRegionOrEndpoint(builder, region, endpointOverride);
		builder.withPathStyleAccessEnabled(true);
		// Global bucket access retries a request at the bucket's real regional endpoint, bypassing an override.
		builder.withForceGlobalBucketAccessEnabled(endpointOverride == null);
		return builder;
	}

	/**
	 * Create an instance of the TransferManager using a credential chain.
	 *
	 * @return
	 */
	public static TransferManager createTransferManager() {
		if (ENDPOINT_OVERRIDE != null) {
			return new TransferManager(s3ClientBuilder(Regions.US_EAST_1, ENDPOINT_OVERRIDE).build());
		}
		return new TransferManager(SynapseAWSCredentialsProviderChain.getInstance());
	}

	/**
	 * Create an instance of the AmazonSQS using a credential chain.
	 *
	 * @return
	 */
	public static AmazonSQS createAmazonSQSClient() {
		AmazonSQSClientBuilder builder = AmazonSQSClientBuilder.standard();
		withRegionOrEndpoint(builder, Regions.US_EAST_1, ENDPOINT_OVERRIDE);
		builder.withCredentials(SynapseAWSCredentialsProviderChain.getInstance());
		return builder.build();
	}

	/**
	 * @return An instance of AmazonAthena client using the synapse credential chain
	 */
	public static AmazonAthena createAmazonAthenaClient() {
		return withRegionOrEndpoint(AmazonAthenaClientBuilder.standard(), Regions.US_EAST_1, ENDPOINT_OVERRIDE)
				.withCredentials(SynapseAWSCredentialsProviderChain.getInstance())
				.build();
	}

	/**
	 * @return An instance of AWSGlue client using the synapse credential chain
	 */
	public static AWSGlue createAmazonGlueClient() {
		return withRegionOrEndpoint(AWSGlueClientBuilder.standard(), Regions.US_EAST_1, ENDPOINT_OVERRIDE)
				.withCredentials(SynapseAWSCredentialsProviderChain.getInstance())
				.build();
	}

}
