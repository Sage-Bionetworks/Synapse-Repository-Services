package org.sagebionetworks.repo.manager.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.UncheckedIOException;
import java.net.UnknownHostException;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.search.SemanticEmbeddingBootstrapper;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.services.apigatewayv2.ApiGatewayV2Client;
import software.amazon.awssdk.services.bedrockagent.BedrockAgentClient;
import software.amazon.awssdk.services.opensearchserverless.OpenSearchServerlessClient;

@ExtendWith(MockitoExtension.class)
public class ManagerConfigurationTest {

	@Mock
	private StackConfiguration mockConfig;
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

	@Captor
	private ArgumentCaptor<HttpExecuteRequest> requestCaptor;

	private static final AwsCredentialsProvider CREDENTIALS = StaticCredentialsProvider
			.create(AwsBasicCredentials.create("key", "secret"));

	private ManagerConfiguration managerConfiguration;

	@BeforeEach
	public void before() {
		managerConfiguration = new ManagerConfiguration();
	}

	@Test
	public void testSynSearchOssClientWithOpenSearchDisabled() {
		when(mockConfig.getOpenSearchEnabled()).thenReturn(false);

		// call under test
		OpenSearchClient client = managerConfiguration.synSearchOssClient(mockServerlessClient, CREDENTIALS, mockConfig,
				mockHttpClient);

		assertRequestsGoNowhere(client, "aoss");
		verifyNoInteractions(mockServerlessClient);
	}

	@Test
	public void testSearchIndexManagedClientWithOpenSearchDisabled() {
		when(mockConfig.getOpenSearchEnabled()).thenReturn(false);

		// call under test
		OpenSearchClient client = managerConfiguration.searchIndexManagedClient(mockDomainClient, CREDENTIALS, mockConfig,
				mockHttpClient);

		assertRequestsGoNowhere(client, "es");
		verifyNoInteractions(mockDomainClient);
	}

	/**
	 * The client's request goes to the unreachable host, signed for the service.
	 */
	private void assertRequestsGoNowhere(OpenSearchClient client, String signingService) {
		when(mockHttpClient.prepareRequest(requestCaptor.capture()))
				.thenThrow(new UncheckedIOException(new UnknownHostException(ManagerConfiguration.UNREACHABLE_HOST)));

		assertThrows(Exception.class, () -> client.info());

		SdkHttpRequest request = requestCaptor.getValue().httpRequest();
		assertEquals(ManagerConfiguration.UNREACHABLE_HOST, request.host());
		assertTrue(request.firstMatchingHeader("Authorization").orElseThrow()
				.contains("/us-east-1/" + signingService + "/aws4_request"));
	}

	@Test
	public void testSemanticEmbeddingBootstrapperWithOpenSearchDisabled() {
		when(mockConfig.getOpenSearchEnabled()).thenReturn(false);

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
		when(mockConfig.getBedrockEnabled()).thenReturn(false);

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
		when(mockConfig.getGridWebsocketEnabled()).thenReturn(false);

		// call under test
		WebsocketApi api = managerConfiguration.createWebsocketApi(mockApiGatewayClient, mockConfig);

		assertEquals(new WebsocketApi().setApiId("disabled").setApiEndpoint("wss://localhost.invalid")
				.setApiName("dev-local-grid-websocket").setStageName("disabled"), api);
		assertEquals("https://localhost.invalid/disabled/", api.getHttpUrl());
		verifyNoInteractions(mockApiGatewayClient);
	}
}
