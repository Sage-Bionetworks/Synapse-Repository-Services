package org.sagebionetworks.repo.service.auth;

import org.sagebionetworks.repo.model.AccessControlList;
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
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionRequest;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionResponse;
import org.sagebionetworks.repo.model.oauth.OAuthTokenRevocationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequestDescription;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.oauth.OIDConnectConfiguration;
import org.sagebionetworks.repo.web.ServiceUnavailableException;

public interface OpenIDConnectService {
	
	/**
	 * 
	 * @param userId
	 * @param oauthClient
	 * @return
	 * @throws ServiceUnavailableException 
	 */
	public OAuthClient createOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException;
	
	/**
	 * 
	 * @param userId
	 * @param clientId
	 * @return
	 */
	public OAuthClientIdAndSecret createOAuthClientSecret(Long userId, String clientId);
	
	/**
	 * 
	 * @param userId
	 * @param id
	 * @return
	 */
	public OAuthClient getOpenIDConnectClient(Long userId, String id);
	

	/**
	 * 
	 * @param userId
	 * @param nextPageToken
	 * @return
	 */
	public OAuthClientList listOpenIDConnectClients(Long userId, String nextPageToken);
	
	/**
	 * 
	 * @param userId
	 * @param oauthClient
	 * @return
	 */
	public OAuthClientVerificationPrecheckResult reverificationRequiredForUpdatedOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException;
	
	/**
	 * 
	 * @param userId
	 * @param id
	 * @return
	 */
	public AccessControlList getAccessControlList(Long userId, String id);
	
	/**
	 * 
	 * @param userId
	 * @param clientId
	 * @param acl
	 * @return
	 */
	public AccessControlList updateAccessControlList(Long userId, String clientId, AccessControlList acl);
	
	/**
	 * 
	 * @param userId
	 * @param oauthClient
	 * @return
	 * @throws ServiceUnavailableException 
	 */
	public OAuthClient updateOpenIDConnectClient(Long userId, OAuthClient oauthClient) throws ServiceUnavailableException;
	
	/**
	 * 
	 * @param userId
	 * @param clientId
	 * @param verifiedStatus
	 * @return
	 */
	public OAuthClient updateOpenIDConnectClientVerifiedStatus(Long userId, String clientId, String eTag, boolean verifiedStatus);

	/**
	 * @return the OAuth client's exchange policy
	 * @throws org.sagebionetworks.repo.web.NotFoundException if the client has no policy
	 */
	public OAuthClientTokenExchangePolicy getExchangePolicy(Long userId, String clientId);

	/**
	 * Create or replace the exchange policy of the policy's OAuth client; a replacement carries the current etag.
	 */
	public OAuthClientTokenExchangePolicy putExchangePolicy(Long userId, OAuthClientTokenExchangePolicy policy);

	/**
	 * Delete an OAuth client's exchange policy, if it has one.
	 */
	public void deleteExchangePolicy(Long userId, String clientId);
	
	/**
	 * 
	 * @param userId
	 * @param id
	 */
	public void deleteOpenIDConnectClient(Long userId, String id);
	
	/**
	 * 
	 * @return the OIDC Discovery Document
	 */
	public OIDConnectConfiguration getOIDCConfiguration(String endpoint);
	
	/**
	 * Return the public keys used to validate OIDC JSON Web Token signatures
	 */
	public JsonWebKeySet getOIDCJsonWebKeySet();
	
	/**
	 * 
	 * @param authorizationRequest
	 * @return
	 */
	public OIDCAuthorizationRequestDescription getAuthenticationRequestDescription(OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * 
	 * @param userId
	 * @return
	 */
	public boolean hasUserGrantedConsent(Long userId, OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * Authorize OAuth client for the requested scope and return an authorization code
	 * @param userId
	 * @param authorizationRequest
	 * @return authorization code
	 */
	public OAuthAuthorizationResponse authorizeClient(Long userId,  OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * 
	 * @param verifiedClientId
	 * @param grantType the grant_type parameter: the name of an {@link OAuthGrantType}, or for
	 *        {@link OAuthGrantType#token_exchange} its RFC 8693 URN
	 * @param authorizationCode
	 * @param redirectUri
	 * @param refreshToken
	 * @param scope
	 * @param subjectToken
	 * @param subjectTokenType
	 * @return
	 */
	public OIDCTokenResponse getTokenResponse(String verifiedClientId, String grantType, String authorizationCode,
			String redirectUri, String refreshToken, String scope, String subjectToken, String subjectTokenType, String oauthEndpoint);
		
	/**
	 * 
	 * @param accessToken
	 * @param oauthEndpoint
	 * @param acceptHeader
	 * @return
	 */
	public Object getUserInfo(String accessToken, String oauthEndpoint, String acceptHeader);

	OAuthClientAuthorizationHistoryList getClientAuthorizationHistory(Long userId, String nextPageToken);

	OAuthRefreshTokenInformationList getTokenMetadataForGrantedClient(Long userId, String clientId, String nextPageToken);

	void revokeTokensForUserClientPair(Long userId, String clientId);

	void revokeRefreshTokenAsUser(Long userId, String tokenId);

	void revokeToken(String verifiedClientId, OAuthTokenRevocationRequest revokeRequest);

	OAuthRefreshTokenInformation updateRefreshTokenMetadata(Long userId, String tokenId, OAuthRefreshTokenInformation metadata);

	OAuthRefreshTokenInformation getRefreshTokenMetadataAsUser(Long userId, String tokenId);

	OAuthRefreshTokenInformation getRefreshTokenMetadataAsClient(String verifiedClientId, String tokenId);

	OAuthTokenIntrospectionResponse introspectToken(Long userId, OAuthTokenIntrospectionRequest request);
}
