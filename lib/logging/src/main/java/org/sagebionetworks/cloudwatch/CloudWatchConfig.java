package org.sagebionetworks.cloudwatch;

import org.sagebionetworks.aws.v2.AwsClientFactoryV2;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.ImportResource;
import org.springframework.context.annotation.Scope;

import software.amazon.awssdk.services.cloudwatch.CloudWatchClient;

/**
 * Configuration for the single CloudWatch {@link Consumer} used to publish custom metrics.
 * <p>
 * The bean names (consumer, cloudWatchClient) are referenced by name in other contexts (e.g. cloudwatch-trigger-spb.xml),
 * do not rename the methods.
 */
@Configuration
@EnableAspectJAutoProxy
@ImportResource("classpath:stack-configuration.spb.xml")
public class CloudWatchConfig {

	@Bean
	@Scope("singleton")
	public CloudWatchClient cloudWatchClient() {
		return AwsClientFactoryV2.createCloudWatchClient();
	}

	@Bean
	@Scope("singleton")
	public Consumer consumer(CloudWatchClient cloudWatchClient) {
		return new Consumer(cloudWatchClient);
	}

}
