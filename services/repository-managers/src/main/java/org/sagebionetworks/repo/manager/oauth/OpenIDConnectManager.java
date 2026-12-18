package org.sagebionetworks.repo.manager.oauth;

import java.util.List;

import org.apache.commons.codec.digest.DigestUtils;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.oauth.OAuthAuthorizationResponse;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionResponse;
import org.sagebionetworks.repo.model.oauth.OAuthTokenRevocationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequestDescription;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.web.NotFoundException;

/**
 *
 */
public interface OpenIDConnectManager {
	/**
	 * 
	 * @param authorizationRequest
	 * @return
	 */
	OIDCAuthorizationRequestDescription getAuthenticationRequestDescription(OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * 
	 * @param userInfo
	 * @param authorizationRequest
	 * @return
	 */
	OAuthAuthorizationResponse authorizeClient(UserInfo userInfo, OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * Obtain an access token, and conditionally an ID token and/or refresh token using an authorization code
	 * @param authorizationCode
	 * @param verifiedClientId Client ID verified via client authentication
	 * @param redirectUri
	 * @return
	 */
	OIDCTokenResponse generateTokenResponseWithAuthorizationCode(String authorizationCode, String verifiedClientId, String redirectUri, String oauthEndpoint);

	/**
	 * Obtain an access token and a new refresh token, and conditionally an ID token using a refresh token. The access
	 * token of a refresh token bound to a TaskRun carries the claims of the run's access token and, with the ID token, is
	 * issued by {@link org.sagebionetworks.StackConfiguration#getStackIssuer()}; an executor's refresh token that is
	 * bound to no run is rejected with invalid_grant. A run's refresh token is also rejected with invalid_grant when its
	 * client's {@link org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy} is missing, disallows refresh
	 * or execution consent, or its maxDelegationLifetimeSeconds have passed since the token exchange, and with
	 * invalid_scope when the scopes exceed the policy's maxScopes; its access token lives for the policy's
	 * accessTokenLifetimeSeconds or the rest of the delegation, whichever is shorter.
	 * @param refreshToken
	 * @param verifiedClientId Client ID verified via client authentication
	 * @param scope
	 * @param oauthEndpoint
	 * @return
	 */
	OIDCTokenResponse generateTokenResponseWithRefreshToken(String refreshToken, String verifiedClientId, String scope, String oauthEndpoint);

	/**
	 * Obtain a TaskRun's access token and its refresh token by RFC 8693 token exchange of the run's subject token. The
	 * subject token is consumed, so it can be exchanged once. The access token carries an 'act' claim naming the client
	 * and the run's 'synapse_task_id' and 'synapse_run_id', and is issued by
	 * {@link org.sagebionetworks.StackConfiguration#getStackIssuer()}, as is the subject token. Both tokens are bound
	 * to the run: revoking the run's refresh token also revokes the access token. The client's
	 * {@link org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy} sets the access token's lifetime, the
	 * shorter of its accessTokenLifetimeSeconds and maxDelegationLifetimeSeconds, and the response omits the refresh
	 * token unless the policy allows refresh. The exchange is a TOKEN_EXCHANGED event of the run.
	 * 
	 * @param subjectToken     a subject token from {@link #createTaskRunSubjectToken}
	 * @param verifiedClientId Client ID verified via client authentication, which must be the subject token's audience
	 * @param scope            optional, a subset of the subject token's scopes
	 * @throws org.sagebionetworks.repo.model.oauth.OAuthBadRequestException invalid_grant if the subject token is not a
	 *                                                                       valid, unused subject token for the client
	 *                                                                       and a run that can still start, the client
	 *                                                                       has no exchange policy, or its run-as user
	 *                                                                       no longer consents to the policy's
	 *                                                                       maxScopes; invalid_scope if the
	 *                                                                       scopes exceed the subject token's or the
	 *                                                                       policy's maxScopes
	 */
	OIDCTokenResponse generateTokenResponseWithTokenExchange(String subjectToken, String verifiedClientId, String scope);

	/**
	 * Mint the single-use subject token Synapse sends an executor to start a run. It names the run, lives for the given
	 * lifetime, and cannot authenticate any request: it can only be exchanged by the executor's client with
	 * {@link #generateTokenResponseWithTokenExchange}.
	 * 
	 * @param runAsUserId      the user the run acts as
	 * @param executorClientId the executor's OAuth client, the token's audience
	 * @param taskId           the run's task
	 * @param runId
	 * @param scopes           the scopes the exchanged access token grants, the maxScopes of the client's exchange policy
	 * @param lifetimeSeconds  how long the token lives, the subjectTokenLifetimeSeconds of the client's exchange policy
	 * @param oauthEndpoint    the token's issuer
	 */
	String createTaskRunSubjectToken(Long runAsUserId, String executorClientId, Long taskId, Long runId, List<OAuthScope> scopes,
			long lifetimeSeconds, String oauthEndpoint);

	/**
	 * Given an OAuth access token with an audience and subject, 'decode' the
	 * subject to find the Synapse user id and return it.
	 * @param accessToken
	 * @return the user ID of the Synapse user referred to by the access token
	 * @throws UnauthorizedException if an associated refresh token is expired
	 */
	ValidatedAccessToken validateAccessToken(String accessToken) throws UnauthorizedException;

	/**
	 * Record the user's consent for an executor's client to act for them, in a TaskRun, with the maxScopes of the
	 * client's exchange policy. The consent lasts as long as an authorization of a client does, revoking the client's
	 * access deletes it, and a change to the policy's maxScopes leaves it unmatched.
	 *
	 * @throws IllegalArgumentException if the client has no exchange policy that allows execution consent
	 */
	void grantExecutorConsent(Long userId, String clientId);

	/**
	 * @return true if the client's exchange policy allows execution consent, and the user's consent for the executor's
	 *         client to act for them with the policy's maxScopes, in any order, has neither expired nor been revoked
	 */
	boolean hasExecutorConsent(Long userId, String clientId);

	/**
	 * Return true iff the specified user has already granted consent for the given client, socpe and claims
	 * @param userInfo
	 * @param authorizationRequest
	 * @return
	 */
	boolean hasUserGrantedConsent(UserInfo userInfo, OIDCAuthorizationRequest authorizationRequest);
	
	/**
	 * Given the validated access token content, return the up-to-date user info
	 * requested in the scopes / claims embedded in the access token
	 * 
	 * @param accessToken
	 * @param oauthEndpoint
	 * @param acceptHeader
	 * @return either a JWT or a JSON Object, depending on whether the client registered a value for
	 * userinfo_signed_response_alg.  We allow overriding the returned format via the Accept header
	 */
	Object getUserInfo(String accessToken, String oauthEndpoint, String acceptHeader);
	
	/**
	 * 
	 * @param authorizationRequest
	 * @return a hash of the critical fields
	 */
	public static String getScopeHash(OIDCAuthorizationRequest authorizationRequest) {
		return DigestUtils.sha256Hex(authorizationRequest.getScope()+authorizationRequest.getClaims());
	}

	/**
	 * Revokes a refresh token using the token itself. This method is usually invoked by an OAuth client, but a client
	 * ID is not required because if this is called by an unauthorized party, the token should be revoked anyways.
	 * @param verifiedClientId
	 * @param revocationRequest
	 */
	void revokeToken(String verifiedClientId, OAuthTokenRevocationRequest revocationRequest) throws NotFoundException;

	/**
	 * Revoke all access tokens and refresh tokens for a user, also revokes personal access tokens and OAuth consent.
	 * Meant to be used internally, does not perform any authorization checks.
	 * 
	 * @param userId
	 */
	void revokeUserAccess(Long userId);

	/**
	 * Introspect an OAuth 2.0 access token, returning whether the token is active and its claims.
	 *
	 * @param token the access token to introspect
	 * @param maxAge optional maximum authentication age in seconds
	 * @return the introspection response
	 */
	OAuthTokenIntrospectionResponse introspectToken(String token, Long maxAge);

}
