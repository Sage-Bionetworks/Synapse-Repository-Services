package org.sagebionetworks.repo.service.auth;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.sagebionetworks.StackConfigurationSingleton;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.oauth.OAuthClientManager;
import org.sagebionetworks.repo.manager.oauth.OAuthRefreshTokenManager;
import org.sagebionetworks.repo.manager.oauth.OIDCTokenManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.model.AccessControlList;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.oauth.JsonWebKeySet;
import org.sagebionetworks.repo.model.oauth.OAuthAuthorizationResponse;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientAuthorizationHistoryList;
import org.sagebionetworks.repo.model.oauth.OAuthClientIdAndSecret;
import org.sagebionetworks.repo.model.oauth.OAuthClientList;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthClientVerificationPrecheckResult;
import org.sagebionetworks.repo.model.oauth.OAuthGrantType;
import org.sagebionetworks.repo.model.oauth.OAuthRefreshTokenInformation;
import org.sagebionetworks.repo.model.oauth.OAuthRefreshTokenInformationList;
import org.sagebionetworks.repo.model.oauth.OAuthResponseType;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionRequest;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionResponse;
import org.sagebionetworks.repo.model.oauth.OAuthTokenRevocationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequestDescription;
import org.sagebionetworks.repo.model.oauth.OIDCClaimName;
import org.sagebionetworks.repo.model.oauth.OIDCSigningAlgorithm;
import org.sagebionetworks.repo.model.oauth.OIDCSubjectIdentifierType;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.oauth.OIDConnectConfiguration;
import org.sagebionetworks.repo.web.OAuthBadRequestException;
import org.sagebionetworks.repo.web.OAuthErrorCode;
import org.sagebionetworks.repo.web.ServiceUnavailableException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.google.common.collect.ImmutableList;

@Service
public class OpenIDConnectServiceImpl implements OpenIDConnectService {
	
	public static final String ID_PATH_VARIABLE = "id";
	public static final String ID = "/{"+ID_PATH_VARIABLE+"}";
	
	public static final String AUTH_OAUTH_2 = "/oauth2";
	public static final String OAUTH_2_CLIENT = AUTH_OAUTH_2+"/client";
	public static final String OAUTH_2_CLIENT_ID = OAUTH_2_CLIENT+ID;
	public static final String OAUTH_2_CLIENT_ID_VERIFICATION_PRECHECK = OAUTH_2_CLIENT+ID+"/verificationPrecheck";
	public static final String OAUTH_2_CLIENT_SECRET = OAUTH_2_CLIENT+"/secret"+ID;
	public static final String OAUTH_2_CONSENT = AUTH_OAUTH_2+"/consent";
	public static final String OAUTH_2_CONSENT_CHECK = AUTH_OAUTH_2+"/consentcheck";
	public static final String OAUTH_2_TOKEN = AUTH_OAUTH_2+"/token";
	public static final String OAUTH_2_USER_INFO = AUTH_OAUTH_2+"/userinfo";
	public static final String OAUTH_2_JWKS = AUTH_OAUTH_2+"/jwks";
	public static final String OAUTH_2_AUTH_REQUEST_DESCRIPTION = AUTH_OAUTH_2+"/description";
	public static final String OAUTH_2_REVOKE = AUTH_OAUTH_2+"/revoke";
	public static final String OAUTH_2_INTROSPECT = AUTH_OAUTH_2+"/introspect";
	public static final String OAUTH_2_TOKEN_ID = OAUTH_2_TOKEN + "/{tokenId}";
	public static final String OAUTH_2_TOKEN_ID_METADATA = OAUTH_2_TOKEN_ID + "/metadata";
	
	private static final List<String> TOKEN_ENDPOINT_AUTHENTICATION_TYPES = 
			ImmutableList.of("client_secret_basic", "client_secret_post");
	
	@Autowired
	private UserManager userManager;
	
	@Autowired
	private OAuthClientManager oauthClientManager;

	@Autowired
	private OAuthRefreshTokenManager oauthRefreshTokenManager;

	@Autowired
	private OpenIDConnectManager oidcManager;

	@Autowired
	private OIDCTokenManager oidcTokenManager;

	@Override
	public OAuthClient createOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.createOpenIDConnectClient(userInfo, oauthClient);
	}

	@Override
	public OAuthClientIdAndSecret createOAuthClientSecret(Long userId, String clientId) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.createClientSecret(userInfo, clientId);
	}
	
	@Override
	public OAuthClient getOpenIDConnectClient(Long userId, String id) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.getOpenIDConnectClient(userInfo, id);
	}

	@Override
	public OAuthClientList listOpenIDConnectClients(Long userId, String nextPageToken) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.listOpenIDConnectClients(userInfo, nextPageToken);
	}

	@Override
	public OAuthClientVerificationPrecheckResult reverificationRequiredForUpdatedOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException {
		UserInfo userInfo = userManager.getUserInfo(userId);
		boolean reverificationRequired = oauthClientManager.reverificationRequiredForUpdatedOpenIDConnectClient(userInfo, oauthClient);
		OAuthClientVerificationPrecheckResult result = new OAuthClientVerificationPrecheckResult();
		result.setReverificationRequired(reverificationRequired);
		return result;
	}
	
	@Override
	public OAuthClient updateOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.updateOpenIDConnectClient(userInfo, oauthClient);
	}
	
	@Override
	public OAuthClient updateOpenIDConnectClientVerifiedStatus(Long userId, String clientId, String etag, boolean verifiedStatus) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.updateOpenIDConnectClientVerifiedStatus(userInfo, clientId, etag, verifiedStatus);
	}

	@Override
	public OAuthClientTokenExchangePolicy getExchangePolicy(Long userId, String clientId) {
		return oauthClientManager.getExchangePolicy(userManager.getUserInfo(userId), clientId);
	}

	@Override
	public OAuthClientTokenExchangePolicy putExchangePolicy(Long userId, OAuthClientTokenExchangePolicy policy) {
		return oauthClientManager.putExchangePolicy(userManager.getUserInfo(userId), policy);
	}

	@Override
	public void deleteExchangePolicy(Long userId, String clientId) {
		oauthClientManager.deleteExchangePolicy(userManager.getUserInfo(userId), clientId);
	}

	@Override
	public void deleteOpenIDConnectClient(Long userId, String id) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		oauthClientManager.deleteOpenIDConnectClient(userInfo, id);
	}
	
	@Override
	public AccessControlList getAccessControlList(Long userId, String id) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.getAccessControlList(userInfo, id);
	}
	
	@Override
	public AccessControlList updateAccessControlList(Long userId, String clientId, AccessControlList acl) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthClientManager.updateAccessControlList(userInfo, clientId, acl);
	}

	@Override
	public OIDConnectConfiguration getOIDCConfiguration(String endpoint) {
		ValidateArgument.required(endpoint, "OAuth Endpoint");
		String issuer = endpoint;
		OIDConnectConfiguration result = new OIDConnectConfiguration();
		result.setIssuer(issuer);
		result.setAuthorization_endpoint(StackConfigurationSingleton.singleton().getOAuthAuthorizationEndpoint());
		result.setToken_endpoint(issuer+OAUTH_2_TOKEN);
		result.setUserinfo_endpoint(issuer+OAUTH_2_USER_INFO);
		result.setRevocation_endpoint(issuer+OAUTH_2_REVOKE);
		result.setJwks_uri(issuer+OAUTH_2_JWKS);
		result.setRegistration_endpoint(issuer+OAUTH_2_CLIENT);
		result.setScopes_supported(Arrays.asList(OAuthScope.values()));
		result.setResponse_types_supported(Arrays.asList(OAuthResponseType.values()));
		result.setGrant_types_supported(Arrays.stream(OAuthGrantType.values()).map(OpenIDConnectServiceImpl::grantTypeParameter).toList());
		result.setSubject_types_supported(Arrays.asList(OIDCSubjectIdentifierType.values()));
		result.setId_token_signing_alg_values_supported(Arrays.asList(OIDCSigningAlgorithm.values()));
		// Synapse does not support passing authorization requests by the 'requests' parameter
		result.setRequest_object_signing_alg_values_supported(Collections.EMPTY_LIST);
		result.setClaims_supported(Arrays.asList(OIDCClaimName.values()));
		result.setService_documentation("https://help.synapse.org/docs/");
		result.setClaims_parameter_supported(true);
		result.setUserinfo_signing_alg_values_supported(Arrays.asList(OIDCSigningAlgorithm.values()));
		result.setToken_endpoint_auth_methods_supported(TOKEN_ENDPOINT_AUTHENTICATION_TYPES);
		result.setIntrospection_endpoint(issuer+OAUTH_2_INTROSPECT);
		return result;
	}

	@Override
	public JsonWebKeySet getOIDCJsonWebKeySet() {
		return oidcTokenManager.getJSONWebKeySet();
	}

	@Override
	public OIDCAuthorizationRequestDescription getAuthenticationRequestDescription(OIDCAuthorizationRequest authorizationRequest) {
		return oidcManager.getAuthenticationRequestDescription(authorizationRequest);
	}

	@Override
	public boolean hasUserGrantedConsent(Long userId, OIDCAuthorizationRequest authorizationRequest) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oidcManager.hasUserGrantedConsent(userInfo, authorizationRequest);
		
	}
	
	@Override
	public OAuthAuthorizationResponse authorizeClient(Long userId, OIDCAuthorizationRequest authorizationRequest) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oidcManager.authorizeClient(userInfo, authorizationRequest);
	}

	/*
	 * The value of the grant_type parameter for the given grant type. Token exchange is named by its URN, which an
	 * OAuthGrantType cannot be.
	 */
	private static String grantTypeParameter(OAuthGrantType grantType) {
		return OAuthGrantType.token_exchange == grantType ? AuthorizationConstants.OAUTH2_TOKEN_EXCHANGE_GRANT_TYPE : grantType.name();
	}

	@Override
	public OIDCTokenResponse getTokenResponse(String verifiedClientId, String grantType,
			String authorizationCode, String redirectUri, String refreshToken, String scope, String subjectToken, String subjectTokenType, String oauthEndpoint) {
		OAuthGrantType oauthGrantType = Arrays.stream(OAuthGrantType.values())
				.filter(type -> grantTypeParameter(type).equals(grantType))
				.findFirst()
				.orElseThrow(() -> new OAuthBadRequestException(OAuthErrorCode.unsupported_grant_type, "Unsupported grant type "+grantType));
		return switch (oauthGrantType) {
			case authorization_code -> oidcManager.generateTokenResponseWithAuthorizationCode(authorizationCode, verifiedClientId, redirectUri, oauthEndpoint);
			case refresh_token -> oidcManager.generateTokenResponseWithRefreshToken(refreshToken, verifiedClientId, scope, oauthEndpoint);
			case token_exchange -> {
				if (!AuthorizationConstants.OAUTH2_JWT_TOKEN_TYPE.equals(subjectTokenType)) {
					throw new OAuthBadRequestException(OAuthErrorCode.invalid_request, "subject_token_type must be " + AuthorizationConstants.OAUTH2_JWT_TOKEN_TYPE);
				}
				yield oidcManager.generateTokenResponseWithTokenExchange(subjectToken, verifiedClientId, scope);
			}
		};
	}

	@Override
	public Object getUserInfo(String accessToken, String oauthEndpoint, String acceptHeader) {
		return oidcManager.getUserInfo(accessToken, oauthEndpoint, acceptHeader);
	}

	@Override
	public OAuthClientAuthorizationHistoryList getClientAuthorizationHistory(Long userId, String nextPageToken) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthRefreshTokenManager.getAuthorizedClientHistory(userInfo, nextPageToken);
	}

	@Override
	public OAuthRefreshTokenInformationList getTokenMetadataForGrantedClient(Long userId, String clientId, String nextPageToken) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthRefreshTokenManager.getMetadataForActiveRefreshTokens(userInfo, clientId, nextPageToken);
	}

	@Override
	public void revokeTokensForUserClientPair(Long userId, String clientId) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		oauthRefreshTokenManager.revokeRefreshTokensForUserClientPair(userInfo, clientId);
	}

	@Override
	public void revokeRefreshTokenAsUser(Long userId, String tokenId) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		oauthRefreshTokenManager.revokeRefreshToken(userInfo, tokenId);
	}

	@Override
	public void revokeToken(String verifiedClientId, OAuthTokenRevocationRequest revokeRequest) {
		oidcManager.revokeToken(verifiedClientId, revokeRequest);
	}

	@Override
	public OAuthRefreshTokenInformation updateRefreshTokenMetadata(Long userId, String tokenId, OAuthRefreshTokenInformation metadata) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		ValidateArgument.required(metadata, "OAuthRefreshTokenInformation body");
		if (!tokenId.equals(metadata.getTokenId())) {
			throw new IllegalArgumentException("Conflicting token IDs in path and body");
		}
		return oauthRefreshTokenManager.updateRefreshTokenMetadata(userInfo, metadata);
	}

	@Override
	public OAuthRefreshTokenInformation getRefreshTokenMetadataAsUser(Long userId, String tokenId) {
		UserInfo userInfo = userManager.getUserInfo(userId);
		return oauthRefreshTokenManager.getRefreshTokenMetadata(userInfo, tokenId);
	}

	@Override
	public OAuthRefreshTokenInformation getRefreshTokenMetadataAsClient(String verifiedClientId, String tokenId) {
		return oauthRefreshTokenManager.getRefreshTokenMetadata(verifiedClientId, tokenId);
	}

	@Override
	public OAuthTokenIntrospectionResponse introspectToken(Long userId, OAuthTokenIntrospectionRequest request) {
		ValidateArgument.required(request, "request body");
		ValidateArgument.required(request.getToken(), "token");
		return oidcManager.introspectToken(request.getToken(), request.getMax_age());
	}

}
