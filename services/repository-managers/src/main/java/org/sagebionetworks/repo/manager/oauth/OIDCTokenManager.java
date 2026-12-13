package org.sagebionetworks.repo.manager.oauth;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.sagebionetworks.repo.model.auth.AccessTokenRecord;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.oauth.JsonWebKeySet;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCClaimName;
import org.sagebionetworks.repo.model.oauth.OIDCClaimsRequestDetails;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwt;

public interface OIDCTokenManager {

	/**
	 * Create an OIDC ID Token given the specified meta data and user claims
	 * @param issuer the token issuer, Synapse
	 * @param subject the subject of this token, the Synapse user
	 * @param oauthClientId the ID of the registered OAuth cliewnt
	 * @param now the current time stamp
	 * @param nonce a value from the client, to be returned unmodified
	 * @param authTime The timestamp for the event in which the user most recently logged in to Synapse
	 * @param tokenId a unique ID for this token
	 * @param identityProvider the name of the identity provider that authenticated the user, or null if
	 *        none did
	 * @param userInfo the user claims, i.e. information about the users
	 * @return a serialized JSON Web Token
	 */
	String createOIDCIdToken(String issuer, String subject, String oauthClientId, long now, String nonce,
			Date authTime, String tokenId, IdentityProviderName identityProviderName, Map<OIDCClaimName, Object> userInfo);

	/**
	 * Create an OIDC access token which is used as an OAuth bearer token to authorize requests.  The
	 * authority is specified by the 'scopes' and 'oidcClaims' param's. A record for the access token is 
	 * persisted and the access token can be revoked.
	 * 
	 * @param userId The id of the synapse user
	 * @param issuer the token issuer, Synapse
	 * @param subject the subject of this token, the Synapse user
	 * @param oauthClientId the ID of the registered OAuth cliewnt
	 * @param now the current time stamp
	 * @param expirationTimeSeconds the time, in seconds, until the access token expires
	 * @param authTime The timestamp for the event in which the user most recently logged in to Synapse
	 * @param refreshTokenId the ID of an associated refresh token, if one exists. can be null.
	 * @param accessTokenId a unique ID for this token
	 * @param identityProviderName the name of the identity provider that authenticated the user, or null if
	 *        none did
	 * @param scopes the authorized scopes.  To retrieve user info' claims, the 'openid' scope is required
	 * @param oidcClaims the fine-grained details about what user info can be accessed by this access token
	 * @return a serialized JSON Web Token
	 */
	String createOIDCaccessToken(Long userId, String issuer, String subject, String oauthClientId, long now, long expirationTimeSeconds, Date authTime,
			String refreshTokenId, String accessTokenId, IdentityProviderName identityProviderName, List<OAuthScope> scopes, Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims);

	/**
	 * Like {@link #createOIDCaccessToken(Long, String, String, String, long, long, Date, String, String, IdentityProviderName, List, Map)},
	 * with claims beyond the standard ones.
	 *
	 * @param additionalClaims claims, keyed by name, to add to the access token
	 */
	String createOIDCaccessToken(Long userId, String issuer, String subject, String oauthClientId, long now, long expirationTimeSeconds, Date authTime,
			String refreshTokenId, String accessTokenId, IdentityProviderName identityProviderName, List<OAuthScope> scopes, Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims,
			Map<String, Object> additionalClaims);

	/**
	 * Create the single-use subject token that starts a TaskRun: a token of type TASK_RUN_SUBJECT_TOKEN, naming the
	 * client that may act for the user and the run's task and run, that expires after the given lifetime. A record for the token is persisted so that it can be consumed once with
	 * {@link #consumeTaskRunSubjectToken(String)}.
	 *
	 * @param userId        the user the run acts as
	 * @param issuer        the token issuer, Synapse
	 * @param subject       the pairwise ID of the user for the client
	 * @param oauthClientId the executor's OAuth client, the token's audience and the client that may act
	 * @param taskId        the ID of the run's task
	 * @param runId         the ID of the run
	 * @param scopes        the scopes the run's access token may be granted
	 * @param expirationTimeSeconds how long the token lives
	 * @return a serialized JSON Web Token
	 */
	String createTaskRunSubjectToken(Long userId, String issuer, String subject, String oauthClientId, Long taskId, Long runId,
			List<OAuthScope> scopes, long expirationTimeSeconds);

	/**
	 * Delete the record of a subject token, so that it cannot be consumed again.
	 *
	 * @param tokenId the subject token's 'jti'
	 * @return true if the record existed, false if the token was already consumed or never existed
	 */
	boolean consumeTaskRunSubjectToken(String tokenId);

	/**
	 * Create a personal access token which is used as a bearer token to authorize requests.  The
	 * authority is specified by the 'scopes' and 'oidcClaims' param's.
	 * @param issuer the token issuer, Synapse
	 * @param record the record of the personal access token
	 * @param identityProviderName the name of the identity provider that authenticated the user creating the
	 *        token, or null if none did
	 * @return a serialized JSON Web Token
	 */
	String createPersonalAccessToken(String issuer, AccessTokenRecord record, IdentityProviderName identityProviderName);

	/**
	 * 
	 * @param issuer
	 * @param messageId
	 * @param messageMd5
	 * @param webhookOwnerId
	 * @param expirationInSeconds
	 * @return A JWT token that is valid for a webhook message
	 */
	String createWebhookMessageToken(String issuer, String messageId, String messageMd5, String webhookOwnerId, int expirationInSeconds);

	/**
	 * Return the *public* side of the signature keys in the stack configuration, in the JSON Web Key Set (JWKS) format
	 * @return a JSON object holding the JWKS
	 */
	JsonWebKeySet getJSONWebKeySet();

	/**
	 * Validate the given JWT.
	 * @param a serialized JSON Web Token
	 * @throws IllegalArgumentException if the token is not valid
	 */
	void validateJWT(String token);

	/**
	 * Parse and validate the given JWT
	 * @param a serialized JSON Web Token
	 * @return the parsed and validated JWT
	 * @throws org.sagebionetworks.repo.web.OAuthUnauthenticatedException if the token has expired
	 * @throws IllegalArgumentException if the token is otherwise not valid
	 */
	Jwt<JwsHeader,Claims> parseJWT(String token);

	/**
	 * This used to adapt the existing Synapse auth filter to the 
	 * scoped access token-based system.  Given a Synapse principal
	 * ID it creates a token having 'total access' to the user account,
	 * duplicating the access provided by a Synapse session token.
	 * 
	 * This is for 'internal use only', not to return to the client. The data for the access token is not persisted and cannot be revoked
	 * 
	 * @param principalId
	 * @return
	 */
	String createInternalTotalAccessToken(Long principalId);
	
	/**
	 * Creates a total access token suitable for returning to the client, a record for the access token is 
	 * persisted and the access token can be revoked.
	 * 
	 * @param principalId
	 * @param issuer
	 * @param identityProvider the name of the identity provider that authenticated the user, or null if
	 *        none did, as for an anonymous access token
	 * @return
	 */
	String createClientTotalAccessToken(final Long principalId, final String issuer, final IdentityProviderName identityProviderName);

	/**
	 * Create a persisted access token that authenticates as the target user but carries only the
	 * 'view' and 'download' scopes, so it can read but never modify. The token records the user who
	 * requested it in the 'impersonating_user_id' claim for audit purposes.
	 * 
	 * @param targetUserId   the user the token authenticates as
	 * @param impersonatingUserId the user who is acting as the target
	 * @param issuer
	 * @return
	 */
	String createReadOnlyImpersonationToken(final Long targetUserId, final Long impersonatingUserId, final String issuer);
	
	/**
	 * 
	 * @param tokenId
	 * @return True if an access token with the given id exists
	 */
	boolean doesOIDCAccessTokenExist(String tokenId);
	
	/**
	 * Revokes all the access tokens issued for the given user
	 * 
	 * @param principalId
	 */
	void revokeOIDCAccessTokens(Long principalId);
	
	/**
	 * Revokes an OIDC access token using the token itself if such a token is present
	 * @param tokenId
	 */
	void revokeOIDCAccessToken(String token);
	
	/**
	 * Revokes a batch of expired OIDC access tokens
	 */
	int revokeExpiredOIDCAccessTokens();

}
