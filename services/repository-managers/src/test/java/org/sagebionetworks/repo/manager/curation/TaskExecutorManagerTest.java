package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorResponse;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.web.NotFoundException;

@ExtendWith(MockitoExtension.class)
public class TaskExecutorManagerTest {

	@Mock
	private TaskExecutorDao mockTaskExecutorDao;
	@Mock
	private OAuthClientTokenExchangePolicyDao mockExchangePolicyDao;
	@Mock
	private OAuthClientDao mockOAuthClientDao;
	@Mock
	private OAuthRefreshTokenDao mockOAuthRefreshTokenDao;
	@Mock
	private AuthorizationManager mockAuthorizationManager;
	@Mock
	private StackConfiguration mockStackConfiguration;

	@InjectMocks
	private TaskExecutorManager manager;

	private UserInfo actUser;
	private TaskExecutorRegistration intake;
	private TaskExecutorRegistration created;

	@BeforeEach
	public void before() {
		actUser = new UserInfo(false, 101L, AuthorizationConstants.DEFAULT_REALM_ID);
		actUser.setContext(new CallersContext());
		intake = new TaskExecutorRegistration()
				.setExecutorId("intake")
				.setOauthClientId("555")
				.setEndpointUrl("https://abc123.execute-api.us-east-1.amazonaws.com/prod/invoke")
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()))
				.setDescription("Registers a contributor's batch");
		created = new TaskExecutorRegistration()
				.setExecutorId("intake")
				.setOauthClientId("555")
				.setEndpointUrl(intake.getEndpointUrl())
				.setSupportedTaskProperties(intake.getSupportedTaskProperties())
				.setDescription(intake.getDescription())
				.setCreatedBy("101")
				.setCreatedOn(new Date(1_000L))
				.setModifiedOn(new Date(1_000L));
	}

	private void stubACTAndVerifiedClient(String clientId) {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);
		when(mockOAuthClientDao.isOauthClientVerified(clientId)).thenReturn(true);
	}

	/**
	 * The policy of the Cirro QC workflow's client (PLFM-10220), with modify added.
	 */
	private static OAuthClientTokenExchangePolicy policy(String clientId) {
		return new OAuthClientTokenExchangePolicy()
				.setClientId(clientId)
				.setMaxScopes(List.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify))
				.setSubjectTokenLifetimeSeconds(3600L)
				.setAccessTokenLifetimeSeconds(3600L)
				.setAllowRefresh(true)
				.setMaxDelegationLifetimeSeconds(1_209_600L)
				.setAllowExecutionConsent(true);
	}

	private void stubACTAndVerifiedClientWithPolicy(String clientId) {
		stubACTAndVerifiedClient(clientId);
		when(mockExchangePolicyDao.get(clientId)).thenReturn(Optional.of(policy(clientId)));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"https://abc123.execute-api.us-east-1.amazonaws.com/prod/invoke",
			"https://ABC123.Execute-Api.us-west-2.amazonaws.com",
			"https://xyz789.lambda-url.eu-west-1.on.aws/",
			"https://xyz789.lambda-url.us-east-1.on.aws/invoke/path" })
	public void testCreateWithAllowedEndpoint(String endpointUrl) {
		intake.setEndpointUrl(endpointUrl);
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockTaskExecutorDao.create(101L, intake)).thenReturn(created);

		// call under test
		TaskExecutorRegistration result = manager.create(actUser, intake);

		assertEquals(created, result);
		verifyNoInteractions(mockStackConfiguration);
	}

	@Test
	public void testCreateWithCirroLaunch() {
		TaskExecutorRegistration cirro = new TaskExecutorRegistration()
				.setExecutorId("cirro")
				.setOauthClientId("666")
				.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch")
						.setCirroClientId("cirro-client").setProjectId("cirro-project").setPipelineId("qc-pipeline"))
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()));
		stubACTAndVerifiedClientWithPolicy("666");
		when(mockTaskExecutorDao.create(101L, cirro)).thenReturn(cirro);

		// call under test
		TaskExecutorRegistration result = manager.create(actUser, cirro);

		assertEquals(cirro, result);
	}

	@Test
	public void testCreateWithDisallowedLaunchUrl() {
		TaskExecutorRegistration cirro = new TaskExecutorRegistration()
				.setExecutorId("cirro")
				.setOauthClientId("666")
				.setLaunch(new CirroLaunch().setLaunchUrl("https://example.org/launch"))
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()));
		stubACTAndVerifiedClientWithPolicy("666");

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, cirro));

		verifyNoInteractions(mockTaskExecutorDao, mockStackConfiguration);
	}

		@Test
	public void testCreateWithLocalhostOnDevelopStack() {
		intake.setEndpointUrl("http://localhost:8123/invoke");
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockStackConfiguration.isDevelopStack()).thenReturn(true);
		when(mockTaskExecutorDao.create(101L, intake)).thenReturn(created);

		// call under test
		TaskExecutorRegistration result = manager.create(actUser, intake);

		assertEquals(created, result);
	}

	@Test
	public void testCreateWithLocalhostOnOtherStack() {
		intake.setEndpointUrl("http://localhost:8123/invoke");
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockStackConfiguration.isDevelopStack()).thenReturn(false);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"http://abc123.execute-api.us-east-1.amazonaws.com/invoke",
			"https://abc123.execute-api.us-east-1.amazonaws.com:8443/invoke",
			"https://abc123.execute-api.us-east-1.amazonaws.com/invoke?debug=true",
			"https://abc123.execute-api.us-east-1.amazonaws.com/invoke#fragment",
			"https://a.b.execute-api.us-east-1.amazonaws.com/invoke",
			"https://abc123.execute-api.us-east-1.amazonaws.com.evil.org/invoke",
			"https://example.org/invoke",
			"https://localhost/invoke",
			"http://localhost/invoke",
			"not a url" })
	public void testCreateWithDisallowedEndpoint(String endpointUrl) {
		intake.setEndpointUrl(endpointUrl);
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao, mockStackConfiguration);
	}

	@Test
	public void testCreateWithNotACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(false);

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao, mockOAuthClientDao);
	}

	@Test
	public void testCreateWithUnverifiedClient() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenReturn(false);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("The oauthClientId must name an existing, verified OAuth client.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithUnknownClient() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);
		when(mockOAuthClientDao.isOauthClientVerified("555")).thenThrow(new NotFoundException("no such client"));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("The oauthClientId must name an existing, verified OAuth client.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithEndpointAndLaunch() {
		intake.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch"));
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("Exactly one of endpointUrl and launch must be set.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithNeitherEndpointNorLaunch() {
		intake.setEndpointUrl(null);
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("Exactly one of endpointUrl and launch must be set.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithLaunchWithoutLaunchUrl() {
		intake.setEndpointUrl(null).setLaunch(new CirroLaunch().setPipelineId("qc-pipeline"));
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("launch.launchUrl is required.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithMissingExecutorId() {
		intake.setExecutorId(" ");
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao, mockOAuthClientDao);
	}

	@Test
	public void testCreateWithNoExchangePolicy() {
		stubACTAndVerifiedClient("555");
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.empty());

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("The OAuth client 555 has no exchange policy that allows execution consent.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithExchangePolicyDisallowingExecutionConsent() {
		stubACTAndVerifiedClient("555");
		when(mockExchangePolicyDao.get("555")).thenReturn(Optional.of(policy("555").setAllowExecutionConsent(false)));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("The OAuth client 555 has no exchange policy that allows execution consent.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithEmptySupportedTaskProperties() {
		intake.setSupportedTaskProperties(List.of());
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"https://traces.example.org/trace/{traceId}",
			"https://ui.honeycomb.io/sage/environments/prod/trace?trace_id={traceId}",
			"https://console.aws.amazon.com/cloudwatch/home#xray:traces/{traceId}",
			"https://us-east-1.console.aws.amazon.com/cloudwatch/home?region=us-east-1#xray:traces/{xrayTraceId}" })
	public void testCreateWithTraceUrlTemplate(String traceUrlTemplate) {
		intake.setTraceUrlTemplate(traceUrlTemplate);
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockTaskExecutorDao.create(101L, intake)).thenReturn(created.setTraceUrlTemplate(traceUrlTemplate));

		// call under test
		TaskExecutorRegistration result = manager.create(actUser, intake);

		assertEquals(created, result);
		verifyNoInteractions(mockStackConfiguration);
	}

	@Test
	public void testCreateWithLocalhostTraceUrlTemplateOnDevelopStack() {
		intake.setTraceUrlTemplate("http://localhost:16686/trace/{traceId}");
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockStackConfiguration.isDevelopStack()).thenReturn(true);
		when(mockTaskExecutorDao.create(101L, intake)).thenReturn(created.setTraceUrlTemplate(intake.getTraceUrlTemplate()));

		// call under test
		TaskExecutorRegistration result = manager.create(actUser, intake);

		assertEquals(created, result);
	}

	@Test
	public void testCreateWithLocalhostTraceUrlTemplateOnOtherStack() {
		intake.setTraceUrlTemplate("http://localhost:16686/trace/{traceId}");
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockStackConfiguration.isDevelopStack()).thenReturn(false);

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("traceUrlTemplate must be an https URL.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testCreateWithTraceUrlTemplateWithoutTraceId() {
		intake.setTraceUrlTemplate("https://traces.example.org/trace");
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("traceUrlTemplate must contain {traceId} or {xrayTraceId}.", message);
		verifyNoInteractions(mockTaskExecutorDao, mockStackConfiguration);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"http://traces.example.org/trace/{traceId}",
			"javascript:alert('{traceId}')",
			"ftp://traces.example.org/{traceId}",
			"/trace/{traceId}",
			"https:///trace/{traceId}" })
	public void testCreateWithTraceUrlTemplateNotHttps(String traceUrlTemplate) {
		intake.setTraceUrlTemplate(traceUrlTemplate);
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake)).getMessage();

		assertEquals("traceUrlTemplate must be an https URL.", message);
		verifyNoInteractions(mockTaskExecutorDao, mockStackConfiguration);
	}

	@Test
	public void testCreateWithTraceUrlTemplateNotAUri() {
		intake.setTraceUrlTemplate("https://traces.example.org/trace/{traceId} with spaces");
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.create(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao, mockStackConfiguration);
	}

	@Test
	public void testGetWithAuthenticatedUser() {
		UserInfo anyUser = new UserInfo(false, 202L, AuthorizationConstants.DEFAULT_REALM_ID);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(created));

		// call under test
		TaskExecutorRegistration result = manager.get(anyUser, "intake");

		assertEquals(created, result);
		verifyNoInteractions(mockAuthorizationManager);
	}

	@Test
	public void testGetWithAnonymous() {
		Long anonymousId = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();
		UserInfo anonymous = new UserInfo(false, anonymousId, AuthorizationConstants.DEFAULT_REALM_ID);
		anonymous.setRealmAnonymousUserId(anonymousId);

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.get(anonymous, "intake"));

		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testGetWithNonExistentExecutor() {
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.empty());

		// call under test
		assertThrows(NotFoundException.class, () -> manager.get(actUser, "intake"));
	}

	@Test
	public void testListWithAuthenticatedUser() {
		UserInfo anyUser = new UserInfo(false, 202L, AuthorizationConstants.DEFAULT_REALM_ID);
		TaskExecutorRegistration cirro = new TaskExecutorRegistration().setExecutorId("cirro").setOauthClientId("666")
				.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch"));
		when(mockTaskExecutorDao.list(51L, 0L)).thenReturn(new ArrayList<>(List.of(cirro, created)));

		// call under test
		ListTaskExecutorResponse response = manager.list(anyUser, new ListTaskExecutorRequest());

		assertEquals(new ListTaskExecutorResponse().setPage(List.of(cirro, created)), response);
		verifyNoInteractions(mockAuthorizationManager);
	}

	@Test
	public void testListWithNextPage() {
		TaskExecutorRegistration cirro = new TaskExecutorRegistration().setExecutorId("cirro").setOauthClientId("666");
		when(mockTaskExecutorDao.list(2L, 1L)).thenReturn(new ArrayList<>(List.of(cirro, created)));

		// call under test
		ListTaskExecutorResponse response = manager.list(actUser, new ListTaskExecutorRequest().setNextPageToken("1a1"));

		assertEquals(new ListTaskExecutorResponse().setPage(List.of(cirro)).setNextPageToken("1a2"), response);
	}

	@Test
	public void testListWithAnonymous() {
		Long anonymousId = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();
		UserInfo anonymous = new UserInfo(false, anonymousId, AuthorizationConstants.DEFAULT_REALM_ID);
		anonymous.setRealmAnonymousUserId(anonymousId);

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.list(anonymous, new ListTaskExecutorRequest())).getMessage();

		assertEquals("Must login to perform this action", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testUpdateWithChangedDescription() {
		intake.setDescription("Registers a batch and writes its report");
		TaskExecutorRegistration updated = new TaskExecutorRegistration().setExecutorId("intake").setOauthClientId("555")
				.setDescription("Registers a batch and writes its report");
		stubACTAndVerifiedClientWithPolicy("555");
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(created));
		when(mockTaskExecutorDao.update(intake)).thenReturn(updated);

		// call under test
		TaskExecutorRegistration result = manager.update(actUser, intake);

		assertEquals(updated, result);
	}

	@Test
	public void testUpdateWithChangedClient() {
		intake.setOauthClientId("556");
		stubACTAndVerifiedClientWithPolicy("556");
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(created));

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.update(actUser, intake)).getMessage();

		assertEquals("The oauthClientId of an executor cannot be changed.", message);
		verify(mockTaskExecutorDao, never()).update(any());
	}

	@Test
	public void testUpdateWithTraceUrlTemplateWithoutTraceId() {
		intake.setTraceUrlTemplate("https://traces.example.org/trace");
		stubACTAndVerifiedClientWithPolicy("555");

		// call under test
		String message = assertThrows(IllegalArgumentException.class, () -> manager.update(actUser, intake)).getMessage();

		assertEquals("traceUrlTemplate must contain {traceId} or {xrayTraceId}.", message);
		verifyNoInteractions(mockTaskExecutorDao);
	}

	@Test
	public void testUpdateWithNotACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(false);

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.update(actUser, intake));

		verifyNoInteractions(mockTaskExecutorDao, mockOAuthClientDao);
	}

	@Test
	public void testDeleteWithACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(created));

		// call under test
		manager.delete(actUser, "intake");

		verify(mockTaskExecutorDao).delete("intake");
		verify(mockOAuthRefreshTokenDao).deleteAllTokensForClient(created.getOauthClientId());
	}

	@Test
	public void testDeleteWithUnknownExecutor() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(true);
		when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.empty());

		// call under test
		assertThrows(NotFoundException.class, () -> manager.delete(actUser, "intake"));

		verify(mockTaskExecutorDao, never()).delete("intake");
		verifyNoInteractions(mockOAuthRefreshTokenDao);
	}

	@Test
	public void testDeleteWithRunAccessToken() {
		actUser.setContext(new CallersContext().setActorClientId("789"));

		// call under test
		String message = assertThrows(UnauthorizedException.class, () -> manager.delete(actUser, "intake")).getMessage();

		assertEquals("A run's access token cannot change an executor registration.", message);
		verifyNoInteractions(mockAuthorizationManager, mockTaskExecutorDao, mockOAuthRefreshTokenDao);
	}

	@Test
	public void testDeleteWithNotACT() {
		when(mockAuthorizationManager.isACTTeamMemberOrAdmin(actUser)).thenReturn(false);

		// call under test
		assertThrows(UnauthorizedException.class, () -> manager.delete(actUser, "intake"));

		verifyNoInteractions(mockTaskExecutorDao, mockOAuthRefreshTokenDao);
	}
}
