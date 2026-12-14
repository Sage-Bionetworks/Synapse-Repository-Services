package org.sagebionetworks.kinesis;

import java.nio.charset.StandardCharsets;

public class AwsKinesisFirehoseConstants {

	public static final int ONE_KiB = 1024;
	
	// 1000 KiB limit for a single record
	public static final int RECORD_SIZE_LIMIT = ONE_KiB * 1000;
	
	// 4MiB limit for a single request
	public static final int REQUEST_SIZE_LIMIT = ONE_KiB * ONE_KiB * 4;
	
	// Kinesis has a record limit of 500 for each batch
	public static final int PUT_BATCH_MAX_RECORD_LIMIT = 500;
	
	// Separator for each json object in a record
	public static final byte[] NEW_LINE_BYTES = "\n".getBytes(StandardCharsets.UTF_8);
	
	public static final int MAX_RETRY_NUMBER = 10;
	
	public static final long BASE_RETRY_DELAY = 250;

	public static final long MAX_RETRY_DELAY = 10000;
	
	public static final double BACKOFF_FACTOR = 2.0;

	// CloudWatch metric published when a batch cannot be delivered. The names are a contract with the alarms
	// defined in Synapse-Stack-Builder (cloudwatch-alarms-template.json.vpt), keep them in sync.
	public static final String CLOUD_WATCH_NAMESPACE_PREFIX = "Kinesis Firehose";

	public static final String CLOUD_WATCH_METRIC_DELIVERY_FAILURE = "DeliveryFailure";

	public static final String CLOUD_WATCH_DIMENSION_STREAM_NAME = "streamName";

}
