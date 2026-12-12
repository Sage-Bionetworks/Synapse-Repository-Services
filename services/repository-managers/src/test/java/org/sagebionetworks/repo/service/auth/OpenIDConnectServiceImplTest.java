package org.sagebionetworks.repo.service.auth;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.oauth.OIDCTokenManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.oauth.OAuthResponseType;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCSigningAlgorithm;
import org.sagebionetworks.repo.model.oauth.OIDCSubjectIdentifierType;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionRequest;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionResponse;
import org.sagebionetworks.repo.model.oauth.OIDConnectConfiguration;
import org.sagebionetworks.repo.service.auth.OpenIDConnectServiceImpl;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.web.OAuthBadRequestException;
import org.sagebionetworks.repo.web.OAuthErrorCode;

import com.google.common.collect.ImmutableList;

@ExtendWith(MockitoExtension.class)
public class OpenIDConnectServiceImplTest {
	
	@InjectMocks
	private OpenIDConnectServiceImpl oidcServiceImpl;
	
	@Mock 
	private OIDCTokenManager oidcTokenManager;

	@Mock 
	private OpenIDConnectManager oidcManager;


	private static final String OAUTH_ENDPOINT = "https://oauthServerEndpoint";
	
	@Test
	public void testGetOIDCConfiguration() throws Exception {
		
		// method under test
		OIDConnectConfiguration config = oidcServiceImpl.getOIDCConfiguration(OAUTH_ENDPOINT);
		
		assertEquals("http://localhost:8080/authorize", config.getAuthorization_endpoint());
		assertTrue(config.getClaims_parameter_supported());
		assertFalse(config.getClaims_supported().isEmpty());
		assertEquals(Arrays.asList("authorization_code", "refresh_token", "urn:ietf:params:oauth:grant-type:token-exchange"), config.getGrant_types_supported());
		assertEquals(Collections.singletonList(OIDCSigningAlgorithm.RS256), config.getId_token_signing_alg_values_supported());
		assertEquals(OAUTH_ENDPOINT, config.getIssuer());
		assertEquals(OAUTH_ENDPOINT+"/oauth2/jwks", config.getJwks_uri());
		assertEquals(OAUTH_ENDPOINT+"/oauth2/client", config.getRegistration_endpoint());
		assertEquals(Collections.singletonList(OAuthResponseType.code), config.getResponse_types_supported());
		assertEquals(OAUTH_ENDPOINT + "/oauth2/revoke", config.getRevocation_endpoint());
		assertEquals(Arrays.asList(OAuthScope.values()), config.getScopes_supported());
		assertEquals("https://help.synapse.org/docs/", config.getService_documentation());
		assertEquals(Collections.singletonList(OIDCSubjectIdentifierType.pairwise), config.getSubject_types_supported());
		assertEquals(OAUTH_ENDPOINT+"/oauth2/token", config.getToken_endpoint());
		assertEquals(OAUTH_ENDPOINT+"/oauth2/userinfo", config.getUserinfo_endpoint());
		assertEquals(Collections.singletonList(OIDCSigningAlgorithm.RS256), config.getUserinfo_signing_alg_values_supported());
		assertEquals(ImmutableList.of("client_secret_basic","client_secret_post"), config.getToken_endpoint_auth_methods_supported());
		assertTrue(config.getRequest_object_signing_alg_values_supported().isEmpty());
	}
	
	@Test
	public void testGetTokenResponse() throws Exception {
		String verifiedClientId="101";
		String authorizationCode = "xyz";
		String redirectUri = "https://someRedirectUri.com/redir";
		
		// method under test
		oidcServiceImpl.getTokenResponse(verifiedClientId, "authorization_code", authorizationCode, redirectUri, 
				null, null, null, null, OAUTH_ENDPOINT);
		verify(oidcManager).generateTokenResponseWithAuthorizationCode(authorizationCode, verifiedClientId, redirectUri, OAUTH_ENDPOINT);
	}

	@Test
	public void testGetTokenResponseWithRefreshToken() {
		OIDCTokenResponse expected = new OIDCTokenResponse().setAccess_token("access token").setRefresh_token("new refresh token");
		when(oidcManager.generateTokenResponseWithRefreshToken("refresh token", "101", "view", OAUTH_ENDPOINT)).thenReturn(expected);

		// call under test
		OIDCTokenResponse response = oidcServiceImpl.getTokenResponse("101", "refresh_token", null, null, "refresh token", "view", null, null, OAUTH_ENDPOINT);

		assertEquals(expected, response);
	}

	@Test
	public void testGetTokenResponseWithTokenExchange() {
		OIDCTokenResponse expected = new OIDCTokenResponse().setAccess_token("access token").setRefresh_token("refresh token")
				.setIssued_token_type("urn:ietf:params:oauth:token-type:access_token");
		when(oidcManager.generateTokenResponseWithTokenExchange("subject token", "101", "view")).thenReturn(expected);

		// call under test
		OIDCTokenResponse response = oidcServiceImpl.getTokenResponse("101", "urn:ietf:params:oauth:grant-type:token-exchange", null, null, null, "view",
				"subject token", "urn:ietf:params:oauth:token-type:jwt", OAUTH_ENDPOINT);

		assertEquals(expected, response);
	}

	@Test
	public void testGetTokenResponseWithTokenExchangeWithWrongSubjectTokenType() {
		for (String subjectTokenType : Arrays.asList(null, "urn:ietf:params:oauth:token-type:access_token")) {
			OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> {
				// call under test
				oidcServiceImpl.getTokenResponse("101", "urn:ietf:params:oauth:grant-type:token-exchange", null, null, null, null,
						"subject token", subjectTokenType, OAUTH_ENDPOINT);
			});
			assertEquals(OAuthErrorCode.invalid_request, e.getError());
		}

		verifyNoInteractions(oidcManager);
	}

	@Test
	public void testGetTokenResponseWithUnsupportedGrantType() {
		// The token exchange grant type is accepted only by its URN
		for (String grantType : Arrays.asList("token_exchange", "password")) {
			OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> {
				// call under test
				oidcServiceImpl.getTokenResponse("101", grantType, null, null, null, null, "subject token",
						"urn:ietf:params:oauth:token-type:jwt", OAUTH_ENDPOINT);
			});
			assertEquals(OAuthErrorCode.unsupported_grant_type, e.getError());
		}

		verifyNoInteractions(oidcManager);
	}
	
	@Test
	public void testGetUserInfo() throws Exception {
		String accessToken = "acess token";

		// method under test
		oidcServiceImpl.getUserInfo(accessToken, OAUTH_ENDPOINT, null);

		verify(oidcManager).getUserInfo(accessToken, OAUTH_ENDPOINT, null);
	}

	@Test
	public void testIntrospectToken() {
		Long userId = 101L;
		String token = "some.jwt.token";
		Long maxAge = 120L;
		OAuthTokenIntrospectionRequest request = new OAuthTokenIntrospectionRequest();
		request.setToken(token);
		request.setMax_age(maxAge);

		OAuthTokenIntrospectionResponse expectedResponse = new OAuthTokenIntrospectionResponse().setActive(true);
		when(oidcManager.introspectToken(token, maxAge)).thenReturn(expectedResponse);

		// method under test
		OAuthTokenIntrospectionResponse result = oidcServiceImpl.introspectToken(userId, request);

		assertEquals(expectedResponse, result);
		verify(oidcManager).introspectToken(token, maxAge);
	}

	@Test
	public void testIntrospectToken_nullRequest() {
		assertThrows(IllegalArgumentException.class, () -> oidcServiceImpl.introspectToken(101L, null));
	}

	@Test
	public void testIntrospectToken_nullToken() {
		OAuthTokenIntrospectionRequest request = new OAuthTokenIntrospectionRequest();
		assertThrows(IllegalArgumentException.class, () -> oidcServiceImpl.introspectToken(101L, request));
	}
}
