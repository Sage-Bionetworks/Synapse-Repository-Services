package org.sagebionetworks.worker.config;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.asynchronous.workers.concurrent.ConcurrentManager;
import org.sagebionetworks.asynchronous.workers.concurrent.ConcurrentWorkerStack;
import org.sagebionetworks.database.semaphore.CountingSemaphore;
import org.sagebionetworks.file.worker.FileEventRecordWorker;
import org.sagebionetworks.file.worker.FileHandleAssociationScanRangeWorker;
import org.sagebionetworks.file.worker.FileHandleKeysArchiveWorker;
import org.sagebionetworks.grid.workers.GridEventBrokerWorker;
import org.sagebionetworks.grid.workers.GridReplicaPatchBuilderWorker;
import org.sagebionetworks.grid.workers.GridReplicaValidationWorker;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridValidationRequestPublisher;
import org.sagebionetworks.grid.workers.GridReplicaWorker;
import org.sagebionetworks.grid.workers.GridSnapshotExportWorker;
import org.sagebionetworks.limits.workers.ProjectStorageDataRefreshWorker;
import org.sagebionetworks.repo.model.message.ChangeMessage;
import org.sagebionetworks.ses.workers.SESNotificationWorker;
import org.sagebionetworks.table.worker.DefiningSqlSourceUpdateWorker;
import org.sagebionetworks.table.worker.ReplicatedToViewWorker;
import org.sagebionetworks.table.worker.TableSnapshotWorker;
import org.sagebionetworks.table.worker.UpdateQueryCacheWorker;
import org.sagebionetworks.webhook.workers.WebhookMessageWorker;
import org.sagebionetworks.worker.JsonEntityDrivenRunnerAdapter;
import org.sagebionetworks.worker.TypedMessageDrivenRunnerAdapter;
import org.sagebionetworks.worker.utils.StackStatusGate;
import org.sagebionetworks.workers.util.aws.message.MessageDrivenRunner;
import org.sagebionetworks.workers.util.aws.message.MessageDrivenWorkerStack;
import org.sagebionetworks.workers.util.aws.message.MessageDrivenWorkerStackConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.quartz.SimpleTriggerFactoryBean;

import com.amazonaws.services.sqs.AmazonSQSClient;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Configuration for workers that are driven by generic SQS messages (For {@link ChangeMessage} driven workers see {@link ChangeMessageWorkersConfig})
 */
@Configuration
public class MessageDrivenWorkersConfig {
	
	private ConcurrentManager concurrentStackManager;
	private StackStatusGate stackStatusGate; 
	private AmazonSQSClient amazonSQSClient;
	private StackConfiguration stackConfig;
	private CountingSemaphore countingSemaphore;
	private ObjectMapper objectMapper;

	public MessageDrivenWorkersConfig(ConcurrentManager concurrentStackManager, StackStatusGate stackStatusGate, AmazonSQSClient amazonSQSClient, StackConfiguration stackConfig, CountingSemaphore countingSemaphore,
			ObjectMapper objectMapper) {
		this.concurrentStackManager = concurrentStackManager;
		this.stackStatusGate = stackStatusGate;
		this.amazonSQSClient = amazonSQSClient;
		this.stackConfig = stackConfig;
		this.countingSemaphore = countingSemaphore;
		this.objectMapper = objectMapper;
	}

	@Bean
	public SimpleTriggerFactoryBean definingSqlSourceUpdateWorkerTrigger(DefiningSqlSourceUpdateWorker definingSqlSourceUpdateWorker) {

		String queueName = stackConfig.getQueueName("DEFINING_SQL_SOURCE_UPDATE");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(definingSqlSourceUpdateWorker);

		return new WorkerTriggerBuilder()
			.withStack(ConcurrentWorkerStack.builder()
			.withSemaphoreLockKey("definingSqlSourceUpdateWorker")
			.withSemaphoreMaxLockCount(10)
			.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
			.withMaxThreadsPerMachine(2)
			.withSingleton(concurrentStackManager)
			.withCanRunInReadOnly(true)
			.withQueueName(queueName)
			.withWorker(worker)
			.build()
		)
		.withRepeatInterval(934)
		.withStartDelay(578)
		.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean fileHandleKeysArchiveWorkerTrigger(FileHandleKeysArchiveWorker fileHandleKeysArchiveWorker) {
		
		String queueName = stackConfig.getQueueName("FILE_KEY_ARCHIVE");
		MessageDrivenRunner worker = new TypedMessageDrivenRunnerAdapter<>(objectMapper, fileHandleKeysArchiveWorker);
		
		MessageDrivenWorkerStackConfiguration config = new MessageDrivenWorkerStackConfiguration();
		
		config.setGate(stackStatusGate);
		config.setQueueName(queueName);
		config.setRunner(worker);
		config.setSemaphoreLockAndMessageVisibilityTimeoutSec(60);
		config.setSemaphoreMaxLockCount(10);
		config.setSemaphoreLockKey("fileHandleKeysArchiveWorker");
		
		MessageDrivenWorkerStack stack = new MessageDrivenWorkerStack(countingSemaphore, amazonSQSClient, config);
		
		return new WorkerTriggerBuilder()
			.withStack(stack)
			.withRepeatInterval(786)
			.withStartDelay(453)
			.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean fileHandleAssociationScanRangeWorkerTrigger(FileHandleAssociationScanRangeWorker fileHandleAssociationScanRangeWorker) {
		
		String queueName = stackConfig.getQueueName("FILE_HANDLE_SCAN_REQUEST");
		MessageDrivenRunner worker = new TypedMessageDrivenRunnerAdapter<>(objectMapper, fileHandleAssociationScanRangeWorker);
		
		MessageDrivenWorkerStackConfiguration config = new MessageDrivenWorkerStackConfiguration();
		
		config.setGate(stackStatusGate);
		config.setQueueName(queueName);
		config.setRunner(worker);
		config.setSemaphoreLockAndMessageVisibilityTimeoutSec(300);
		config.setSemaphoreMaxLockCount(10);
		config.setSemaphoreLockKey("fileHandleAssociationScanRangeWorker");
		
		MessageDrivenWorkerStack stack = new MessageDrivenWorkerStack(countingSemaphore, amazonSQSClient, config);
				
		return new WorkerTriggerBuilder()
			.withStack(stack)
			.withRepeatInterval(1003)
			.withStartDelay(3465)
			.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean sesNotificationWorkerTrigger(SESNotificationWorker sesNotificationWorker) {
		
		String queueName = stackConfig.getQueueName("SES_NOTIFICATIONS");
		MessageDrivenRunner worker = new TypedMessageDrivenRunnerAdapter<>(objectMapper, sesNotificationWorker);
		
		MessageDrivenWorkerStackConfiguration config = new MessageDrivenWorkerStackConfiguration();
		
		config.setGate(stackStatusGate);
		config.setQueueName(queueName);
		config.setRunner(worker);
		config.setSemaphoreLockAndMessageVisibilityTimeoutSec(60);
		config.setSemaphoreMaxLockCount(8);
		config.setSemaphoreLockKey("sesNotificationWorker");
		
		MessageDrivenWorkerStack stack = new MessageDrivenWorkerStack(countingSemaphore, amazonSQSClient, config);
		
		return new WorkerTriggerBuilder()
			.withStack(stack)
			.withRepeatInterval(1000)
			.withStartDelay(1971)
			.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean tableSnapshotWorkerTrigger(TableSnapshotWorker tableSnapshotWorker) {
		
		String queueName = stackConfig.getQueueName("TABLE_SNAPSHOTS");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(tableSnapshotWorker);
		
		return new WorkerTriggerBuilder()
			.withStack(ConcurrentWorkerStack.builder()
			.withSemaphoreLockKey("tableSnapshotWorker")
			.withSemaphoreMaxLockCount(10)
			.withSemaphoreLockAndMessageVisibilityTimeoutSec(120)
			.withMaxThreadsPerMachine(2)
			.withSingleton(concurrentStackManager)
			.withCanRunInReadOnly(true)
			.withQueueName(queueName)
			.withWorker(worker)
			.build()
		)
		.withRepeatInterval(937)
		.withStartDelay(1045)
		.build();
	}

	@Bean
	public SimpleTriggerFactoryBean fileEventRecordWorkerTrigger(FileEventRecordWorker fileEventRecordWorker) {

		String queueName = stackConfig.getQueueName("FILE_EVENT_RECORDS");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(fileEventRecordWorker);

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("fileEventRecordWorker")
						.withSemaphoreMaxLockCount(5)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(1)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(true)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(934)
				.withStartDelay(578)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean updateQueryCacheTrigger(UpdateQueryCacheWorker cacheWorker) {

		String queueName = stackConfig.getQueueName("UPDATE_QUERY_CACHE");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(cacheWorker);

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("updateQueryCacheWorker")
						.withSemaphoreMaxLockCount(5)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(10)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(true)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(934)
				.withStartDelay(578)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean webhookMessageWorkerTrigger(WebhookMessageWorker webhookMessageWorker) {

		String queueName = stackConfig.getQueueName("WEBHOOK_MESSAGE");

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("webhookMessageWorker")
						.withSemaphoreMaxLockCount(8)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(5)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(webhookMessageWorker)
						.build()
				)
				.withRepeatInterval(2064)
				.withStartDelay(1045)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean replicatedToViewWorkerTrigger(ReplicatedToViewWorker inWorker) {

		String queueName = stackConfig.getQueueName("REPLICATED_EVENT_VIEW_SCOPE");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(inWorker);;

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("replicatedToViewWorker")
						.withSemaphoreMaxLockCount(2)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(2)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(2064)
				.withStartDelay(1045)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean projectStorageDataRefreshWorkerTrigger(ProjectStorageDataRefreshWorker updatedProjectStorageDataWorker) {

		String queueName = stackConfig.getQueueName("REFRESH_PROJECT_STORAGE_DATA");
		MessageDrivenRunner worker = new JsonEntityDrivenRunnerAdapter<>(updatedProjectStorageDataWorker);

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("projectStorageDataRefreshWorker")
						.withSemaphoreMaxLockCount(8)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(3)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(2564)
				.withStartDelay(3065)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean gridMessageBrokerWorkerTrigger(GridEventBrokerWorker gridMessageBroker) {

		String queueName = stackConfig.getQueueName("GRID_WEBSOCKET_MESSAGE.fifo");

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("gridMessageBrokerWorker")
						.withSemaphoreMaxLockCount(8)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(4)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(gridMessageBroker)
						.build()
				)
				.withRepeatInterval(989)
				.withStartDelay(3065)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean gridReplicaWorkerTrigger(GridReplicaWorker worker) {

		String queueName = stackConfig.getQueueName("GRID_INTERNAL_EVENT.fifo");

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("gridReplicaWorker")
						.withSemaphoreMaxLockCount(8)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(3)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(981)
				.withStartDelay(3065)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean gridSnapshotExportWorkerTrigger(GridSnapshotExportWorker worker) {

		String queueName = stackConfig.getQueueName("GRID_SNAPSHOT_EXPORT.fifo");

		/*
		 * Each export holds a long read transaction on the grid database, so this stack caps how many run at once,
		 * apart from the replica worker, which keeps its capacity for applying patches.
		 */
		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("gridSnapshotExportWorker")
						.withSemaphoreMaxLockCount(4)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(120)
						.withMaxThreadsPerMachine(1)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(1013)
				.withStartDelay(3071)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean gridReplicaValidationWorkerTrigger(GridReplicaValidationWorker worker) {

		String queueName = stackConfig.getQueueName(GridValidationRequestPublisher.QUEUE_NAME);

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("gridReplicaValidationWorker")
						.withSemaphoreMaxLockCount(8)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(3)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(971)
				.withStartDelay(3063)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean gridReplicaPatchBuilderWorkerTrigger(GridReplicaPatchBuilderWorker worker) {

		String queueName = stackConfig.getQueueName("GRID_REPLICA_PATCH_BUILDER.fifo");

		return new WorkerTriggerBuilder()
				.withStack(ConcurrentWorkerStack.builder()
						.withSemaphoreLockKey("gridReplicaPatchBuilderWorker")
						.withSemaphoreMaxLockCount(5)
						.withSemaphoreLockAndMessageVisibilityTimeoutSec(30)
						.withMaxThreadsPerMachine(3)
						.withSingleton(concurrentStackManager)
						.withCanRunInReadOnly(false)
						.withQueueName(queueName)
						.withWorker(worker)
						.build()
				)
				.withRepeatInterval(971)
				.withStartDelay(3063)
				.build();
	}

}
