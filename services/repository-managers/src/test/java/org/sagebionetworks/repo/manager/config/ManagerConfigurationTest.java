package org.sagebionetworks.repo.manager.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingBootstrapper;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.services.apigatewayv2.ApiGatewayV2Client;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.opensearchserverless.OpenSearchServerlessClient;

@ExtendWith(MockitoExtension.class)
public class ManagerConfigurationTest {

	@Mock
	private StackConfiguration mockConfig;
	@Mock
	private AwsCredentialsProvider mockCredentialProvider;
	@Mock
	private SdkHttpClient mockHttpClient;
	@Mock
	private OpenSearchServerlessClient mockServerlessClient;
	@Mock
	private software.amazon.awssdk.services.opensearch.OpenSearchClient mockDomainClient;
	@Mock
	private OpenSearchClient mockSearchIndexClient;
	@Mock
	private BedrockAgentClient mockBedrockAgentClient;
	@Mock
	private ApiGatewayV2Client mockApiGatewayClient;

	private ManagerConfiguration managerConfiguration;

	@BeforeEach
	public void before() {
		managerConfiguration = new ManagerConfiguration();
	}

	@Test
	public void testSynSearchOssClientWithOpenSearchDisabled() {
		when(mockConfig.isOpenSearchEnabled()).thenReturn(false);

		// call under test
		OpenSearchClient client = managerConfiguration.synSearchOssClient(mockServerlessClient, mockCredentialProvider,
				mockConfig, mockHttpClient);

		assertNotNull(client);
		verifyNoInteractions(mockServerlessClient);
	}

	@Test
	public void testSearchIndexManagedClientWithOpenSearchDisabled() {
		when(mockConfig.isOpenSearchEnabled()).thenReturn(false);

		// call under test
		OpenSearchClient client = managerConfiguration.searchIndexManagedClient(mockDomainClient, mockCredentialProvider,
				mockConfig, mockHttpClient);

		assertNotNull(client);
		verifyNoInteractions(mockDomainClient);
	}

	@Test
	public void testSemanticEmbeddingBootstrapperWithOpenSearchDisabled() {
		when(mockConfig.isOpenSearchEnabled()).thenReturn(false);

		// call under test
		SemanticEmbeddingBootstrapper bootstrapper = managerConfiguration
				.semanticEmbeddingBootstrapper(mockSearchIndexClient, mockDomainClient, mockConfig);

		assertSame(ManagerConfiguration.NO_SEMANTIC_EMBEDDING, bootstrapper);
		bootstrapper.bootstrapSemanticEmbedding();
		assertEquals(Optional.empty(), bootstrapper.getModel());
		verifyNoInteractions(mockDomainClient, mockSearchIndexClient);
	}

	@Test
	public void testStackBedrockAgentIdsWithBedrockDisabled() {
		when(mockConfig.isBedrockEnabled()).thenReturn(false);

		// call under test
		Map<AgentSuffix, String> agentIds = managerConfiguration.stackBedrockAgentIds(mockBedrockAgentClient, mockConfig);

		assertEquals(Map.of(AgentSuffix.basic, SpringAiConfiguration.BEDROCK_DISABLED_ID, AgentSuffix.grid,
				SpringAiConfiguration.BEDROCK_DISABLED_ID), agentIds);
		assertEquals(EnumSet.allOf(AgentSuffix.class), agentIds.keySet());
		verifyNoInteractions(mockBedrockAgentClient);
	}

	@Test
	public void testCreateWebsocketApiWithGridWebsocketDisabled() {
		when(mockConfig.getStack()).thenReturn("dev");
		when(mockConfig.getStackInstance()).thenReturn("local");
		when(mockConfig.isGridWebsocketEnabled()).thenReturn(false);

		// call under test
		WebsocketApi api = managerConfiguration.createWebsocketApi(mockApiGatewayClient, mockConfig);

		assertEquals(new WebsocketApi().setApiId("disabled").setApiEndpoint("wss://localhost.invalid")
				.setApiName("dev-local-grid-websocket").setStageName("disabled"), api);
		verifyNoInteractions(mockApiGatewayClient);
	}
}
