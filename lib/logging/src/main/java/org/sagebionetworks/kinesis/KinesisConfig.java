package org.sagebionetworks.kinesis;

import org.sagebionetworks.aws.v2.AwsClientFactoryV2;
import org.sagebionetworks.cloudwatch.CloudWatchConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Scope;

import software.amazon.awssdk.services.firehose.FirehoseClient;

/**
 * Configuration for the kinesis firehose clients and loggers. Imports the {@link CloudWatchConfig} since the batch
 * client publishes a metric when a batch cannot be delivered.
 */
@Configuration
@Import(CloudWatchConfig.class)
@ComponentScan(basePackages = "org.sagebionetworks.kinesis")
public class KinesisConfig {

	@Bean
	@Scope("singleton")
	public FirehoseClient firehoseClient() {
		return AwsClientFactoryV2.createFirehoseClient();
	}

}
