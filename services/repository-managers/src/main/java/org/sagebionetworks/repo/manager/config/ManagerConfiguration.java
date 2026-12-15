package org.sagebionetworks.repo.manager.config;

import static org.sagebionetworks.repo.manager.file.scanner.BasicFileHandleAssociationScanner.DEFAULT_BATCH_SIZE;

import java.io.File;
import java.io.FileOutputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.runtime.RuntimeConstants;
import org.apache.velocity.runtime.resource.loader.ClasspathResourceLoader;
import org.apache.velocity.runtime.resource.loader.FileResourceLoader;
import org.opensearch.client.json.JsonpDeserializer;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.analysis.TokenFilterDefinition;
import org.opensearch.client.transport.aws.AwsSdk2Transport;
import org.opensearch.client.transport.aws.AwsSdk2TransportOptions;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.util.ValidateArgument;
import org.sagebionetworks.avro.pfb.model.Metadata;
import org.sagebionetworks.aws.AwsClientFactory;
import org.sagebionetworks.aws.v2.AwsCredentialsProviderV2;
import org.sagebionetworks.database.semaphore.CountingSemaphore;
import org.sagebionetworks.evaluation.dbo.SubmissionFileHandleDBO;
import org.sagebionetworks.kinesis.KinesisConfig;
import org.sagebionetworks.markdown.MarkdownClientConfiguration;
import org.sagebionetworks.repo.manager.agent.AgentClientProvider;
import org.sagebionetworks.repo.manager.authentication.TotpManager;
import org.sagebionetworks.repo.manager.file.FileHandleAssociationProvider;
import org.sagebionetworks.repo.manager.file.scanner.BasicFileHandleAssociationScanner;
import org.sagebionetworks.repo.manager.file.scanner.FileHandleAssociationScanner;
import org.sagebionetworks.repo.manager.file.scanner.RowMapperSupplier;
import org.sagebionetworks.repo.manager.file.scanner.SerializedFieldRowMapperSupplier;
import org.sagebionetworks.repo.manager.file.scanner.tables.TableFileHandleScanner;
import org.sagebionetworks.repo.manager.file.scanner.ScannedFileHandleAssociation;
import org.sagebionetworks.repo.manager.limits.ProjectStorageLimitsManager;
import org.sagebionetworks.repo.manager.oauth.AWSCognitoOAuth2Provider;
import org.sagebionetworks.repo.manager.oauth.ArcusBioProvider;
import org.sagebionetworks.repo.manager.oauth.GoogleOAuth2Provider;
import org.sagebionetworks.repo.manager.oauth.NIHRASProvider;
import org.sagebionetworks.repo.manager.oauth.OAuthProviderBinding;
import org.sagebionetworks.repo.manager.oauth.OIDCConfig;
import org.sagebionetworks.repo.manager.oauth.OrcidOAuth2Provider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.OIDCClaimProvider;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingBootstrapper;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingBootstrapperImpl;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingModelRegistrar;
import org.sagebionetworks.repo.manager.table.TableEntityManager;
import org.sagebionetworks.repo.manager.webhook.WebhookMessageDispatcher;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.dbo.dao.AccessRequirementUtils;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.DBOFormTemplateRevision;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.FormTemplateUtils;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.DBORequest;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.DBOSubmission;
import org.sagebionetworks.repo.model.dbo.form.DBOFormData;
import org.sagebionetworks.repo.model.dbo.persistence.DBOAccessRequirementRevision;
import org.sagebionetworks.repo.model.dbo.persistence.DBOMessageContent;
import org.sagebionetworks.repo.model.dbo.persistence.DBORevision;
import org.sagebionetworks.repo.model.dbo.persistence.DBOTeam;
import org.sagebionetworks.repo.model.dbo.persistence.DBOUserProfile;
import org.sagebionetworks.repo.model.dbo.persistence.DBOVerificationSubmissionFile;
import org.sagebionetworks.repo.model.dbo.wikiV2.V2DBOWikiAttachmentReservation;
import org.sagebionetworks.repo.model.dbo.wikiV2.V2DBOWikiMarkdown;
import org.sagebionetworks.repo.model.file.FileHandleAssociateType;
import org.sagebionetworks.repo.model.oauth.OAuthProvider;
import org.sagebionetworks.repo.model.oauth.OIDCClaimName;
import org.sagebionetworks.repo.model.table.ColumnModel;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.simpleHttpClient.SimpleHttpClient;
import org.sagebionetworks.table.cluster.avro.RowPFBWriter;
import org.sagebionetworks.table.cluster.avro.RowPFBWriterProvider;
import org.sagebionetworks.util.DefaultClock;
import org.sagebionetworks.workers.util.semaphore.WriteReadSemaphore;
import org.sagebionetworks.workers.util.semaphore.WriteReadSemaphoreImpl;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.quartz.SimpleTriggerFactoryBean;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import dev.samstevens.totp.code.CodeGenerator;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.recovery.RecoveryCodeGenerator;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.secret.SecretGenerator;
import dev.samstevens.totp.time.SystemTimeProvider;
import dev.samstevens.totp.time.TimeProvider;
import jakarta.json.stream.JsonParser;
import software.amazon.awssdk.arns.Arn;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.apache.ApacheHttpClient;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.apigatewaymanagementapi.ApiGatewayManagementApiAsyncClient;
import software.amazon.awssdk.services.apigatewaymanagementapi.ApiGatewayManagementApiClient;
import software.amazon.awssdk.services.apigatewayv2.ApiGatewayV2Client;
import software.amazon.awssdk.services.apigatewayv2.model.Api;
import software.amazon.awssdk.services.apigatewayv2.model.GetApisRequest;
import software.amazon.awssdk.services.apigatewayv2.model.GetApisResponse;
import software.amazon.awssdk.services.apigatewayv2.model.GetStagesRequest;
import software.amazon.awssdk.services.apigatewayv2.model.Stage;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.bedrockagent.model.ListAgentsRequest;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeAsyncClient;
import software.amazon.awssdk.services.bedrockagentruntime.BedrockAgentRuntimeAsyncClientBuilder;
import software.amazon.awssdk.services.opensearch.model.DomainStatus;
import software.amazon.awssdk.services.opensearchserverless.OpenSearchServerlessClient;
import software.amazon.awssdk.services.opensearchserverless.model.CollectionDetail;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.ListTopicsRequest;
import software.amazon.awssdk.services.sns.model.ListTopicsResponse;
import software.amazon.awssdk.services.sns.model.Topic;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.auth.StsAssumeRoleCredentialsProvider;
import software.amazon.awssdk.services.sts.model.AssumeRoleRequest;

@Configuration
@Import({ MarkdownClientConfiguration.class, KinesisConfig.class })
public class ManagerConfiguration {

	private static final String VELOCITY_RESOURCE_LOADERS = "classpath,file";
	private static final String VELOCITY_PARAM_CLASSPATH_LOADER_CLASS = "resource.loader.classpath.class";
	private static final String VELOCITY_PARAM_FILE_LOADER_CLASS = "resource.loader.file.class";
	private static final String VELOCITY_PARAM_RUNTIME_REFERENCES_STRICT = "runtime.strict_mode.enable";

	/**
	 * @return The velocity engine instance that can be used within the managers
	 */
	@Bean
	public VelocityEngine velocityEngine() {
		VelocityEngine engine = new VelocityEngine();
		engine.setProperty(RuntimeConstants.RESOURCE_LOADERS, VELOCITY_RESOURCE_LOADERS);
		engine.setProperty(VELOCITY_PARAM_CLASSPATH_LOADER_CLASS, ClasspathResourceLoader.class.getName());
		engine.setProperty(VELOCITY_PARAM_FILE_LOADER_CLASS, FileResourceLoader.class.getName());
		engine.setProperty(VELOCITY_PARAM_RUNTIME_REFERENCES_STRICT, true);
		return engine;
	}

	/**
	 * 
	 * @return A general purpose JSON object mapper configured to not fail on
	 *         unkonwn properties and with the Java time module enabled
	 */
	@Bean
	public ObjectMapper jsonObjectMapper() {
		return new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
				.registerModule(new JavaTimeModule());
	}

	@Bean
	public Map<FileHandleAssociateType, FileHandleAssociationProvider> fileHandleAssociationProviderMap(
			List<FileHandleAssociationProvider> providers) {
		return providers.stream().collect(Collectors.toMap(p -> p.getAssociateType(), Function.identity()));
	}

	@Bean
	public Map<FileHandleAssociateType, FileHandleAssociationScanner> fileHandleAssociationScannerMap(
			NamedParameterJdbcTemplate jdbcTemplate, TableEntityManager tableManager) {
		Map<FileHandleAssociateType, FileHandleAssociationScanner> scannerMap = new HashMap<>();

		scannerMap.put(FileHandleAssociateType.TableEntity, tableEntityFileScanner(tableManager));

		scannerMap.put(FileHandleAssociateType.FileEntity, fileEntityFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.SubmissionAttachment, evaluationSubmissionFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.FormData, formFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.MessageAttachment, messageFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.TeamAttachment, teamFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.UserProfileAttachment, userProfileFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.VerificationSubmission, verificationFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.WikiMarkdown, wikiMarkdownFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.WikiAttachment, wikiAttachmentFileScanner(jdbcTemplate));

		scannerMap.put(FileHandleAssociateType.AccessRequirementAttachment, accessRequirementFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.DataAccessRequestAttachment, accessRequestFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.DataAccessSubmissionAttachment, accessSubmissionFileScanner(jdbcTemplate));
		scannerMap.put(FileHandleAssociateType.FormTemplateAttachment, formTemplateFileScanner(jdbcTemplate));

		return scannerMap;
	}

	@Bean
	public FileHandleAssociationScanner tableEntityFileScanner(TableEntityManager tableManager) {
		// Note: for configuration consistency this bean is not annotated with the
		// @Service annotation (e.g. will not be auto-scanned) but we
		// configure it here as a public bean
		return new TableFileHandleScanner(tableManager);
	}

	@Bean
	public FileHandleAssociationScanner fileEntityFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBORevision().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner formFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOFormData().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner messageFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOMessageContent().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner teamFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOTeam().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner userProfileFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOUserProfile().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner verificationFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate,
				new DBOVerificationSubmissionFile().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner wikiMarkdownFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		// Note: the wiki might also contain attachments, those are stored in the
		// serialized field of the wiki but also in a dedicated table
		// that is actually scanned with the scanner provided by the dedicated
		// wikiAttachmentFileScanner
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new V2DBOWikiMarkdown().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner wikiAttachmentFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		// Note: This table contains all the attachments of a wiki plus the wiki id
		// itself
		return new BasicFileHandleAssociationScanner(jdbcTemplate,
				new V2DBOWikiAttachmentReservation().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner evaluationSubmissionFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new SubmissionFileHandleDBO().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner accessRequirementFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		RowMapperSupplier rowMapperSupplier = new SerializedFieldRowMapperSupplier<>(
				AccessRequirementUtils::readSerializedField, AccessRequirementUtils::extractAllFileHandleIds);

		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOAccessRequirementRevision().getTableMapping(),
				DEFAULT_BATCH_SIZE, rowMapperSupplier);
	}

	@Bean
	public FileHandleAssociationScanner formTemplateFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		// Each version is scanned on its own, keyed by the template id, since a file listed by any
		// version stays associated with the template. The JSON column is read as a string rather than
		// the blob that SerializedFieldRowMapperSupplier expects.
		RowMapperSupplier rowMapperSupplier = (objectIdColumnName, fileHandleColumnNames) -> (rs, rowNum) ->
				new ScannedFileHandleAssociation(rs.getLong(objectIdColumnName)).withFileHandleIds(
						FormTemplateUtils.extractAttachmentFileHandleIds(rs.getString(fileHandleColumnNames.get(0))));

		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOFormTemplateRevision().getTableMapping(),
				DEFAULT_BATCH_SIZE, rowMapperSupplier);
	}

	@Bean
	public FileHandleAssociationScanner accessRequestFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBORequest().getTableMapping());
	}

	@Bean
	public FileHandleAssociationScanner accessSubmissionFileScanner(NamedParameterJdbcTemplate jdbcTemplate) {
		return new BasicFileHandleAssociationScanner(jdbcTemplate, new DBOSubmission().getTableMapping());
	}

	@Bean
	public Map<OAuthProvider, OAuthProviderBinding> oauthProvidersBindingMap(StackConfiguration config,
			SimpleHttpClient client) {
		return Map.of(OAuthProvider.GOOGLE_OAUTH_2_0, googleOAuthProvider(config, client),
				OAuthProvider.ORCID, orcidOAuthProvider(config, client),
				OAuthProvider.ARCUS_BIOSCIENCES, arcusBioOAuthProvider(config, client),
				OAuthProvider.SAGE_BIONETWORKS, sageBioOAuthProvider(config, client),
				OAuthProvider.NIH_RESEARCHER_AUTH_SERVICE, nihRASOAuthProvider(config, client)
				);
	}

	@Bean
	public GoogleOAuth2Provider googleOAuthProvider(StackConfiguration config, SimpleHttpClient client) {
		return new GoogleOAuth2Provider(config.getOAuth2GoogleClientId(), config.getOAuth2GoogleClientSecret(),
				new OIDCConfig(client, config.getOAuth2GoogleDiscoveryDocument()));
	}

	@Bean
	public OrcidOAuth2Provider orcidOAuthProvider(StackConfiguration config, SimpleHttpClient client) {
		return new OrcidOAuth2Provider(config.getOAuth2ORCIDClientId(), config.getOAuth2ORCIDClientSecret(),
				new OIDCConfig(client, config.getOAuth2ORCIDDiscoveryDocument()));
	}

	@Bean
	public ArcusBioProvider arcusBioOAuthProvider(StackConfiguration config, SimpleHttpClient client) {
		return new ArcusBioProvider(config.getOAuth2ArcusBioClientId(), config.getOAuth2ArcusBioClientSecret(),
				new OIDCConfig(client, config.getOAuth2ArcusBioDiscoveryDocument()));
	}

	@Bean
	public AWSCognitoOAuth2Provider sageBioOAuthProvider(StackConfiguration config, SimpleHttpClient client) {
		return new AWSCognitoOAuth2Provider(config.getOAuth2SageBioClientId(), config.getOAuth2SageBioClientSecret(),
				new OIDCConfig(client, config.getOAuth2SageBioDiscoveryDocument()));
	}

	@Bean
	public NIHRASProvider nihRASOAuthProvider(StackConfiguration config, SimpleHttpClient client) {
		return new NIHRASProvider(config.getOAuth2NIHRASClientId(), config.getOAuth2NIHRASClientSecret(),
				new OIDCConfig(client, config.getOAuth2NIHRASDiscoveryDocument()));
	}

	@Bean
	public TotpManager totpManager() {
		SecretGenerator secretGenerator = new DefaultSecretGenerator(TotpManager.SECRET_LENGHT);

		TimeProvider timeProvider = new SystemTimeProvider();

		CodeGenerator codeGenerator = new DefaultCodeGenerator(TotpManager.HASH_ALG, TotpManager.DIGITS_COUNT);

		DefaultCodeVerifier codeVerifier = new DefaultCodeVerifier(codeGenerator, timeProvider);
		codeVerifier.setTimePeriod(TotpManager.PERIOD);

		RecoveryCodeGenerator recoveryCodesGenerator = new RecoveryCodeGenerator();

		return new TotpManager(secretGenerator, codeVerifier, recoveryCodesGenerator);
	}

	@Bean
	public Map<OIDCClaimName, OIDCClaimProvider> claimProviders(List<OIDCClaimProvider> providerList) {
		return providerList.stream().collect(Collectors.toMap(OIDCClaimProvider::getName, Function.identity()));
	}

	@Bean
	public WriteReadSemaphore getWriteReadSemaphore(StackConfiguration config, CountingSemaphore countingSemaphore) {
		return new WriteReadSemaphoreImpl(countingSemaphore, config.getWriteReadSemaphoreRunnerMaxReaders(),
				new DefaultClock());
	}

	@Bean
	public ExecutorService cachedThreadPool() {
		return Executors.newCachedThreadPool();
	}

	@Bean
	@Primary
	public HttpClient defaultHttpClient() {
		return HttpClient.newBuilder().connectTimeout(Duration.of(5, ChronoUnit.SECONDS))
				.followRedirects(Redirect.NORMAL).build();
	}

	@Bean
	public HttpClient webhookHttpClient() {
		return HttpClient.newBuilder().connectTimeout(WebhookMessageDispatcher.REQUEST_TIMEOUT)
				.followRedirects(Redirect.NEVER).build();
	}

	@Bean
	public AwsCredentialsProvider createAwsCredentialProviderV2() {
		return AwsCredentialsProviderV2.createCredentialProvider();
	}

	@Bean
	public BedrockAgentRuntimeAsyncClientBuilder createBedrockAgentRuntimeAsyncClientBuilder() {
	    // 1. Configure the Netty HTTP client with appropriate networking thresholds
	    NettyNioAsyncHttpClient.Builder httpClientBuilder = NettyNioAsyncHttpClient.builder()
	            .connectionTimeout(Duration.ofSeconds(10))
	            .readTimeout(Duration.ofMinutes(5))  // Give the LLM Agent up to 5 minutes to complete complex tasks
	            .writeTimeout(Duration.ofSeconds(30))
	            // Crucial for long-running streaming responses: prevents idle drops
	            .connectionMaxIdleTime(Duration.ofMinutes(5));

	    // 2. Configure overall SDK wrapper timeouts to prevent the client wrapper from killing the future early
	    ClientOverrideConfiguration overrideConfig = ClientOverrideConfiguration.builder()
	            .apiCallTimeout(Duration.ofMinutes(5).plusSeconds(10))        // Must be slightly longer than readTimeout
	            .apiCallAttemptTimeout(Duration.ofMinutes(5).plusSeconds(5)) // Time allocated per individual request attempt
	            .build();

	    return BedrockAgentRuntimeAsyncClient.builder()
	            .region(Region.US_EAST_1)
	            .overrideConfiguration(overrideConfig)
	            .httpClientBuilder(httpClientBuilder);
	}

	@Bean
	public BedrockAgentRuntimeAsyncClient defaultBedrockAgentRuntimeAsyncClient(
			AwsCredentialsProvider credentialProvider, BedrockAgentRuntimeAsyncClientBuilder builder) {
		// This client uses the stack's credentials.
		return builder.credentialsProvider(credentialProvider).build();
	}

	@Bean
	public OpenSearchServerlessClient ossManagementClient(AwsCredentialsProvider credentialProvider) {
		return OpenSearchServerlessClient.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1)
				.build();
	}

	@Bean
	public software.amazon.awssdk.services.opensearch.OpenSearchClient searchIndexManagementClient(
			AwsCredentialsProvider credentialProvider) {
		return software.amazon.awssdk.services.opensearch.OpenSearchClient.builder()
				.credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public SdkHttpClient ossHttpClient() {
		return ApacheHttpClient.builder().build();
	}

	@Bean
	public OpenSearchClient synSearchOssClient(OpenSearchServerlessClient openSearchServerlessClient,
			AwsCredentialsProvider credentialProvider, StackConfiguration config, SdkHttpClient httpClient) {
		if (!config.getOpenSearchEnabled()) {
			return openSearchClient(httpClient, credentialProvider, UNREACHABLE_HOST, "aoss");
		}
		String collectionName = config.getStack() + "-" + config.getStackInstance() + "-synsearch";

		CollectionDetail collection = openSearchServerlessClient.batchGetCollection(req -> req.names(collectionName))
				.collectionDetails().stream().findFirst().orElseThrow();

		OpenSearchClient client = openSearchClient(httpClient, credentialProvider,
				collection.collectionEndpoint().replace("https://", ""), "aoss");

		warmAnalysisDeserializers(client);

		return client;
	}

	/**
	 * Data-plane client for the per-entity SearchIndex managed Amazon OpenSearch Service
	 * domain. The domain's endpoint is discovered at bean-init via {@code describeDomain}
	 * (control-plane), mirroring how {@link #synSearchOssClient} discovers the AOSS collection
	 * endpoint via {@code batchGetCollection} — so a developer running the service locally
	 * needs only the stack/instance configuration, not an injected endpoint. A VPC-attached
	 * domain (prod) leaves {@code DomainStatus.endpoint()} null and publishes its host under
	 * the {@code endpoints()} map's {@code "vpc"} key; a domain with no VPCOptions (dev) has a
	 * public endpoint under {@code DomainStatus.endpoint()} instead. Signs requests for the
	 * {@code es} service (managed OpenSearch) rather than {@code aoss} (serverless).
	 */
	@Bean
	public OpenSearchClient searchIndexManagedClient(
			software.amazon.awssdk.services.opensearch.OpenSearchClient searchIndexManagementClient,
			AwsCredentialsProvider credentialProvider, StackConfiguration config, SdkHttpClient httpClient) {
		if (!config.getOpenSearchEnabled()) {
			return openSearchClient(httpClient, credentialProvider, UNREACHABLE_HOST, "es");
		}
		String domainName = config.getStack() + "-" + config.getStackInstance() + "-synidx";

		DomainStatus domainStatus = searchIndexManagementClient.describeDomain(req -> req.domainName(domainName))
				.domainStatus();
		String endpoint = domainStatus.vpcOptions() != null ? domainStatus.endpoints().get("vpc")
				: domainStatus.endpoint();
		ValidateArgument.requiredNotBlank(endpoint, "Endpoint for OpenSearch domain " + domainName);

		OpenSearchClient client = openSearchClient(httpClient, credentialProvider, endpoint.replace("https://", ""), "es");

		warmAnalysisDeserializers(client);

		return client;
	}

	/**
	 * Resolves the SearchIndex domain's ML-Commons embedding model, registering it when the domain
	 * has none. The role its connector hands to Bedrock is named after the domain, so a developer
	 * running the service locally needs only the stack/instance configuration.
	 */
	@Bean
	public SemanticEmbeddingBootstrapper semanticEmbeddingBootstrapper(
			@Qualifier("searchIndexManagedClient") OpenSearchClient searchIndexManagedClient,
			software.amazon.awssdk.services.opensearch.OpenSearchClient searchIndexManagementClient,
			StackConfiguration config) {
		if (!config.getOpenSearchEnabled()) {
			return NO_SEMANTIC_EMBEDDING;
		}
		String domainName = config.getStack() + "-" + config.getStackInstance() + "-synidx";
		String accountId = Arn.fromString(searchIndexManagementClient.describeDomain(req -> req.domainName(domainName))
				.domainStatus().arn()).accountId().orElseThrow();
		return new SemanticEmbeddingBootstrapperImpl(searchIndexManagedClient,
				new SemanticEmbeddingModelRegistrar(searchIndexManagedClient,
						"arn:aws:iam::" + accountId + ":role/" + domainName + "-bedrock-embed"));
	}

	/**
	 * The bootstrapper of a stack with search turned off: no model is ever deployed.
	 */
	static final SemanticEmbeddingBootstrapper NO_SEMANTIC_EMBEDDING = new SemanticEmbeddingBootstrapper() {

		@Override
		public Optional<SemanticEmbeddingModel> getModel() {
			return Optional.empty();
		}

		@Override
		public void bootstrapSemanticEmbedding() {
		}
	};

	/**
	 * The host of the search clients of a stack with search turned off, which are built without looking up a collection
	 * or domain: no such host exists, so their every call fails to connect.
	 */
	static final String UNREACHABLE_HOST = "localhost.invalid";

	/**
	 * @param signingService "aoss" for an OpenSearch Serverless collection, "es" for an OpenSearch domain
	 * @return a client of the host that signs its requests for the service
	 */
	static OpenSearchClient openSearchClient(SdkHttpClient httpClient, AwsCredentialsProvider credentialProvider,
			String host, String signingService) {
		return new OpenSearchClient(new AwsSdk2Transport(httpClient, host, signingService, Region.US_EAST_1,
				AwsSdk2TransportOptions.builder().setCredentials(credentialProvider).build()));
	}

	/**
	 * Workaround for OpenSearch SDK 3.7.0 lazy initialization race condition.
	 * Warms up the analysis deserializers by deserializing sample token filter definitions.
	 * This ensures all deserializer classes are loaded in the current thread before concurrent
	 * traffic hits the SDK.
	 */
	private static void warmAnalysisDeserializers(OpenSearchClient client) {
		try {
			JsonpMapper mapper = client._transport().jsonpMapper();
			JsonpDeserializer<Map<String, TokenFilterDefinition>> mapDeserializer = JsonpDeserializer
					.stringMapDeserializer(TokenFilterDefinition._DESERIALIZER);
			try (JsonParser parser = mapper.jsonProvider().createParser(new StringReader(
					"{\"w\":{\"type\":\"word_delimiter_graph\",\"preserve_original\":true,"
							+ "\"split_on_case_change\":true,\"split_on_numerics\":true,"
							+ "\"catenate_words\":true,\"catenate_numbers\":false,"
							+ "\"stem_english_possessive\":true},"
							+ "\"v\":{\"type\":\"word_delimiter\",\"preserve_original\":true},"
							+ "\"s\":{\"type\":\"stop\",\"stopwords\":\"_english_\"},"
							+ "\"m\":{\"type\":\"stemmer\",\"language\":\"english\"},"
							+ "\"e\":{\"type\":\"edge_ngram\",\"min_gram\":2,\"max_gram\":20}}"))) {
				mapDeserializer.deserialize(parser, mapper);
			}
		} catch (RuntimeException ignored) {
			// Best-effort: in unit tests the OpenSearchClient is a mock without a transport.
			// The race only matters when real concurrent traffic hits the SDK, which never
			// happens in mock-based tests, so silent fall-through is safe here.
		}
	}

	@Bean
	public BedrockAgentRuntimeAsyncClient customBedrockAgentRuntimeAsyncClient(
			AwsCredentialsProvider credentialProvider, BedrockAgentRuntimeAsyncClientBuilder builder,
			StackConfiguration config) {
		String rollSessionName = new StringJoiner("-").add(config.getStack()).add(config.getStackInstance())
				.add(UUID.randomUUID().toString()).toString();
		// The sts client uses the stack's credentials to assume the role.
		StsClient stsClient = StsClient.builder().region(Region.US_EAST_1).credentialsProvider(credentialProvider)
				.build();
		// The provider will renew the STS credentials provided from assuming the role.
		StsAssumeRoleCredentialsProvider p = StsAssumeRoleCredentialsProvider.builder()
				.refreshRequest(AssumeRoleRequest.builder().roleArn(config.getCrossAccountBedrockRoleArn())
						.roleSessionName(rollSessionName).durationSeconds(60 * 60).build())
				.stsClient(stsClient).build();

		return builder.credentialsProvider(p).build();
	}

	@Bean
	public AgentClientProvider createAgentClientProvider(
			@Qualifier("defaultBedrockAgentRuntimeAsyncClient") BedrockAgentRuntimeAsyncClient defaultBedrockAgentRuntimeAsyncClient,
			@Qualifier("customBedrockAgentRuntimeAsyncClient") BedrockAgentRuntimeAsyncClient customBedrockAgentRuntimeAsyncClient) {

		return new AgentClientProvider(Map.of(AgentType.BASELINE, defaultBedrockAgentRuntimeAsyncClient,
				AgentType.CUSTOM, customBedrockAgentRuntimeAsyncClient));
	}

	@Bean
	public BedrockAgentClient createBedrockAgentClient(AwsCredentialsProvider credentialProvider) {
		return BedrockAgentClient.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public Map<AgentSuffix, String> stackBedrockAgentIds(BedrockAgentClient bedrockAgentClient,
			StackConfiguration stackConfig) {
	    if (!stackConfig.getBedrockEnabled()) {
	        // AgentManagerImpl requires an ID for every suffix; this one names no agent
	        return Arrays.stream(AgentSuffix.values())
	                .collect(Collectors.toMap(suffix -> suffix, suffix -> SpringAiConfiguration.BEDROCK_DISABLED_ID));
	    }
	    String stackPrefix = stackConfig.getStack() + "-" + stackConfig.getStackInstance() + "-";
	    
	    return bedrockAgentClient.listAgentsPaginator(ListAgentsRequest.builder().build()).stream()
	            .flatMap(a -> a.agentSummaries().stream())
	            .filter(agent -> agent.agentName().startsWith(stackPrefix))
	            .collect(Collectors.toMap(
	                agent -> AgentSuffix.fromSuffix(agent.agentName().substring(stackPrefix.length())),
	                agent -> agent.agentId(),
	                (existing, replacement) -> existing
	            ));
	}
	

	@Bean
	public SimpleTriggerFactoryBean projectStorageAccessTrigger(ProjectStorageLimitsManager manager) {
		return new SimpleTriggerBuilder().withRepeatInterval(10_000).withStartDelay(10).withTargetObject(manager)
				.withTargetMethod("sendProjectStorageNotifications").build();
	}

	@Bean
	public RowPFBWriterProvider createRowPFBWriterProvider() {
		return (String tableName, List<ColumnModel> columns, List<String> entityIdColumnNames, Metadata metadata, File file) -> 
			new RowPFBWriter(tableName, columns, entityIdColumnNames, metadata, new FileOutputStream(file)
		);
	}

	@Bean
	int viewUpdateVisibilityTimeoutSeconds() {
		return 120;
	}

	@Bean
	public ApiGatewayV2Client createApiGatewayV2Client(AwsCredentialsProvider credentialProvider) {
		return ApiGatewayV2Client.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public WebsocketApi createWebsocketApi(ApiGatewayV2Client client, StackConfiguration stackConfig) {
		String gridWebsocketApiName = String.format("%s-%s-grid-websocket", stackConfig.getStack(),
				stackConfig.getStackInstance());
		if (!stackConfig.getGridWebsocketEnabled()) {
			return new WebsocketApi().setApiId("disabled").setApiEndpoint("wss://" + UNREACHABLE_HOST)
					.setApiName(gridWebsocketApiName).setStageName("disabled");
		}
		Api api = findWebsocketApi(client, gridWebsocketApiName);
		Stage stage = client.getStages(GetStagesRequest.builder().apiId(api.apiId()).build()).items().stream()
				.findFirst().get();

		return new WebsocketApi().setApiId(api.apiId()).setApiEndpoint(api.apiEndpoint()).setApiName(api.name())
				.setStageName(stage.stageName());
	}

	/**
	 * Helper to find a websocket API by name.
	 *
	 * @param client
	 * @param apiName
	 * @return
	 */
	Api findWebsocketApi(ApiGatewayV2Client client, String apiName) {
		String nextToken = null;
		do {
			GetApisResponse res = client.getApis(GetApisRequest.builder().nextToken(nextToken).build());
			Optional<Api> op = res.items().stream().filter(i -> apiName.equals(i.name())).findFirst();
			if (op.isPresent()) {
				return op.get();
			}
			nextToken = res.nextToken();
		} while (nextToken != null);
		throw new NotFoundException("Cannot find websocket apiName: " + apiName);
	}

	@Bean
	public ApiGatewayManagementApiClient createAmazonApiGatewayManagementApi(AwsCredentialsProvider credentialProvider,
			WebsocketApi websocketApi) throws URISyntaxException {
		return ApiGatewayManagementApiClient.builder().endpointOverride(new URI(websocketApi.getHttpUrl()))
				.credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public ApiGatewayManagementApiAsyncClient createApiGatewayManagementApiAsyncClient(
			AwsCredentialsProvider credentialProvider, WebsocketApi websocketApi) throws URISyntaxException {
		return ApiGatewayManagementApiAsyncClient.builder()
				.endpointOverride(new URI(websocketApi.getHttpUrl()))
				.credentialsProvider(credentialProvider)
				.region(Region.US_EAST_1)
				.httpClientBuilder(NettyNioAsyncHttpClient.builder()
						.maxConcurrency(50)
						.connectionTimeout(Duration.ofSeconds(5))
						.connectionAcquisitionTimeout(Duration.ofSeconds(10)))
				.build();
	}

	@Bean
	public S3Client createS3Client(AwsCredentialsProvider credentialProvider) {
		// An endpoint override is one host, which has no name for each bucket under it
		return S3Client.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1)
				.forcePathStyle(AwsClientFactory.isEndpointOverridden()).build();
	}

	@Bean
	public SqsClient createSqsClient(AwsCredentialsProvider credentialProvider) {
		return SqsClient.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public SnsClient createSnsClient(AwsCredentialsProvider credentialProvider) {
		return SnsClient.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public StsClient stsClient(AwsCredentialsProvider credentialProvider) {
		return StsClient.builder().credentialsProvider(credentialProvider).region(Region.US_EAST_1).build();
	}

	@Bean
	public String gridReplicaChangeTopicArn(SnsClient client, StackConfiguration config) {
		return getTopicArnByName(config.getQueueName("GRID_REPLICA_CHANGES"), client);
	}

	/**
	 * Helper to lookup a SNS topic by its name.
	 * 
	 * @param topicName
	 * @param snsClient
	 * @return
	 */
	String getTopicArnByName(String topicName, SnsClient snsClient) {
		String nextToken = null;
		do {
			ListTopicsResponse response = snsClient
					.listTopics(ListTopicsRequest.builder().nextToken(nextToken).build());

			Optional<Topic> foundTopic = response.topics().stream()
					.filter(topic -> topic.topicArn().endsWith(":" + topicName)).findFirst();

			if (foundTopic.isPresent()) {
				return foundTopic.get().topicArn();
			}
			nextToken = response.nextToken();
		} while (nextToken != null);

		throw new RuntimeException("Topic not found: " + topicName);
	}

}
