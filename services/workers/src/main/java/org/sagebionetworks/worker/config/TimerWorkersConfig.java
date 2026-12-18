package org.sagebionetworks.worker.config;

import org.sagebionetworks.LoggerProvider;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.auth.workers.ExpiredAccessTokenWorker;
import org.sagebionetworks.curation.worker.TaskRunInvocationWorker;
import org.sagebionetworks.dataaccess.workers.EDucSignatureNotificationWorker;
import org.sagebionetworks.database.semaphore.CountingSemaphore;
import org.sagebionetworks.docusign.DocuSignClient;
import org.sagebionetworks.file.worker.FileHandleAssociationScanDispatcherWorker;
import org.sagebionetworks.principal.worker.InactiveUsersWorker;
import org.sagebionetworks.repo.manager.docusign.EDucSignatureNotificationManager;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingBootstrapper;
import org.sagebionetworks.repo.manager.stack.ProdDetector;
import org.sagebionetworks.repo.manager.stack.StackStatusManager;
import org.sagebionetworks.table.worker.ReplicatedToViewConsumerWorker;
import org.sagebionetworks.tos.workers.TermsOfServiceLatestVersionRefreshWorker;
import org.sagebionetworks.worker.SemaphoreGarbageCollection;
import org.sagebionetworks.worker.utils.StackStatusGate;
import org.sagebionetworks.workers.util.semaphore.SemaphoreGatedWorkerStack;
import org.sagebionetworks.workers.util.semaphore.SemaphoreGatedWorkerStackConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.quartz.SimpleTriggerFactoryBean;

/**
 * Configuration for workers that are simply triggered on a timer
 */
@Configuration
public class TimerWorkersConfig {

	private StackStatusGate stackStatusGate;
	private CountingSemaphore countingSemaphore;
	
	public TimerWorkersConfig(StackStatusGate stackStatusGate, CountingSemaphore countingSemaphore) {
		this.stackStatusGate = stackStatusGate;
		this.countingSemaphore = countingSemaphore;
	}
	
	/*
	 * Declared here rather than discovered by component scan: org.sagebionetworks.dataaccess.workers is not
	 * among the scanned packages, and adding it would re-register the beans dataaccess-worker-spb.xml
	 * already declares.
	 */
	@Bean
	public EDucSignatureNotificationWorker eDucSignatureNotificationWorker(
			EDucSignatureNotificationManager notificationManager, DocuSignClient docuSignClient,
			StackStatusManager stackStatusManager, StackConfiguration stackConfiguration, ProdDetector prodDetector,
			LoggerProvider loggerProvider) {
		EDucSignatureNotificationWorker worker = new EDucSignatureNotificationWorker(notificationManager,
				docuSignClient, stackStatusManager, stackConfiguration, prodDetector);
		worker.configureLogger(loggerProvider);
		return worker;
	}

	@Bean
	public SimpleTriggerFactoryBean eDucSignatureNotificationWorkerTrigger(EDucSignatureNotificationWorker worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();

		config.setSemaphoreLockKey("eDucSignatureNotificationWorker");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(60);
		config.setGate(stackStatusGate);

		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(5 * 60 * 1000)
			.withStartDelay(17_000)
			.build();
	}

	@Bean
	public SimpleTriggerFactoryBean fileHandleAssociationScanDispatcherWorkerTrigger(FileHandleAssociationScanDispatcherWorker fileHandleAssociationScanDispatcherWorker) {
		
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();
		
		config.setSemaphoreLockKey("fileHandleAssociationScanDispatcher");
		config.setProgressingRunner(fileHandleAssociationScanDispatcherWorker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(60);
		config.setGate(stackStatusGate);
		
		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			// We do not need to check this often, we run this every 5 days. 
			.withRepeatInterval(1800000)
			// Note: the start delay is actually 2 hours, reason being that when the staging stack is first deployed it might take a while 
			// before we start migration which is when the stack is put to read-only mode.
			// If we do not wait for this the scanner will scan a mostly empty database delaying the next scan for at least 5 days.
			.withStartDelay(7200000)
			.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean expiredAccessTokensWorkerTrigger(ExpiredAccessTokenWorker worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();
		
		config.setSemaphoreLockKey("expiredAccessTokensWorker");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(60);
		config.setGate(stackStatusGate);
		
		return new WorkerTriggerBuilder()
				.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
				.withRepeatInterval(10 * 60 * 1000)
				.withStartDelay(10 * 60 * 1000)
				.build();
	}
	
	@Bean
	public SimpleTriggerFactoryBean tosLatestVersionRefreshWorkerTrigger(TermsOfServiceLatestVersionRefreshWorker worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();
		
		config.setSemaphoreLockKey("tosLatestVersionRefreshWorker");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(30);
		config.setGate(stackStatusGate);
		
		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(60 * 60 * 1000)
			.withStartDelay(337)
			.build();
		
	}
	
	@Bean
	public Long replicatedToViewConsumerWorkerRepeatIntervalMS() {
		return 60_000L;
	}
	
	@Bean
	public SimpleTriggerFactoryBean replicatedToViewConsumerWorkerTrigger(ReplicatedToViewConsumerWorker worker,
			@Qualifier("replicatedToViewConsumerWorkerRepeatIntervalMS") Long replicatedToViewConsumerWorkerRepeatIntervalMS) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();
		
		config.setSemaphoreLockKey("replicatedToViewConsumerWorker");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(30);
		config.setGate(stackStatusGate);
		
		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(replicatedToViewConsumerWorkerRepeatIntervalMS)
			.withStartDelay(10_000)
			.build();
		
	}

	@Bean
	public SimpleTriggerFactoryBean inactiveUsersWorkerTrigger(InactiveUsersWorker worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();

		config.setSemaphoreLockKey("inactiveUsersWorker");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(30);
		config.setGate(stackStatusGate);

		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(30 * 60 * 1000)
			.withStartDelay(10_000)
			.build();

	}

	@Bean
	public SimpleTriggerFactoryBean semanticEmbeddingBootstrapTrigger(SemanticEmbeddingBootstrapper semanticEmbeddingBootstrapper) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();

		config.setSemaphoreLockKey("semanticEmbeddingBootstrap");
		config.setProgressingRunner(progressCallback -> semanticEmbeddingBootstrapper.bootstrapSemanticEmbedding());
		// A single holder keeps two nodes from registering duplicate models; the lease covers a
		// registration's retries and deploy wait.
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(120);
		config.setGate(stackStatusGate);

		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(30 * 60 * 1000)
			// A new stack registers its model shortly after the workers start, before SearchIndex
			// builds and semantic queries need it.
			.withStartDelay(60_000)
			.build();
	}

	@Bean
	public SimpleTriggerFactoryBean semaphoreGarbageCollectionTrigger(SemaphoreGarbageCollection worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();

		// 
		config.setSemaphoreLockKey("semaphoreGarbageCollection");
		config.setProgressingRunner(worker);
		config.setSemaphoreMaxLockCount(1);
		config.setSemaphoreLockTimeoutSec(60);
		config.setGate(stackStatusGate);

		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			// This does not need to run more than every ten minutes
			.withRepeatInterval(600170)
			.withStartDelay(912)
			.build();
	}

	@Bean
	public SimpleTriggerFactoryBean taskRunInvocationWorkerTrigger(TaskRunInvocationWorker worker) {
		SemaphoreGatedWorkerStackConfiguration config = new SemaphoreGatedWorkerStackConfiguration();

		config.setSemaphoreLockKey("taskRunInvocationWorker");
		config.setProgressingRunner(worker);
		// One slow executor must not hold up every other executor's runs; claimAttempt keeps each run to one worker
		config.setSemaphoreMaxLockCount(4);
		config.setSemaphoreLockTimeoutSec(60);
		config.setGate(stackStatusGate);

		return new WorkerTriggerBuilder()
			.withStack(new SemaphoreGatedWorkerStack(countingSemaphore, config))
			.withRepeatInterval(2_017)
			.withStartDelay(1_033)
			.build();
	}

}
