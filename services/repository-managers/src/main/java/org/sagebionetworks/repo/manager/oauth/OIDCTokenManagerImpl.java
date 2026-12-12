package org.sagebionetworks.repo.manager.oauth;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.annotation.PostConstruct;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.KeyPairUtil;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.SessionIdThreadLocal;
import org.sagebionetworks.repo.model.auth.AccessTokenRecord;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.auth.JSONWebTokenHelper;
import org.sagebionetworks.repo.model.auth.TokenType;
import org.sagebionetworks.repo.model.dbo.auth.OAuthAccessTokenDao;
import org.sagebionetworks.repo.model.dbo.auth.OIDCAccessTokenData;
import org.sagebionetworks.repo.model.oauth.JsonWebKeySet;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCClaimName;
import org.sagebionetworks.repo.model.oauth.OIDCClaimsRequestDetails;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.EnumKeyedJsonMapUtil;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwt;

@Service
public class OIDCTokenManagerImpl implements OIDCTokenManager {
	
	private static final String NONCE = "nonce";
	// the time window during which the client will consider the returned claims to be valid
	private static final long ID_TOKEN_EXPIRATION_TIME_SECONDS = 60L; // a minute
	private static final long TASK_RUN_SUBJECT_TOKEN_EXPIRATION_TIME_SECONDS = 300L;
	
	private JsonWebKeySet jsonWebKeySet;

	@Autowired
	private StackConfiguration stackConfiguration;

	@Autowired
	private JwtBuilder jwtBuilder;

	@Autowired
	private Clock clock;

	@Autowired
	private OAuthAccessTokenDao accessTokenDao;

	@PostConstruct
	public void afterPropertiesSet() {
		List<String> pemEncodedRsaPrivateKeys = stackConfiguration.getOIDCSignatureRSAPrivateKeys();
		this.jsonWebKeySet = KeyPairUtil.getJSONWebKeySetForPEMEncodedRsaKeys(pemEncodedRsaPrivateKeys);
	}
	
	@Override
	public JsonWebKeySet getJSONWebKeySet() {
		return jsonWebKeySet;
	}

	
	@Override
	public String createOIDCIdToken(
			String issuer,
			String subject, 
			String oauthClientId,
			long now, 
			String nonce, 
			Date authTime,
			String tokenId,
			IdentityProviderName identityProviderName,
			Map<OIDCClaimName,Object> userInfo) {
		
		ClaimsWithAuthTime claims = ClaimsWithAuthTime.newClaims();
		
		for (OIDCClaimName claimName: userInfo.keySet()) {
			claims.put(claimName.name(), userInfo.get(claimName));
		}
		
		claims.setAuthTime(authTime)
			.setIssuer(issuer)
			.setAudience(oauthClientId)
			.setExpiration(new Date(now+ID_TOKEN_EXPIRATION_TIME_SECONDS*1000L))
			.setNotBefore(new Date(now))
			.setIssuedAt(new Date(now))
			.setId(tokenId)
			.setSubject(subject);

		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ID_TOKEN);

		addIdentityProvider(claims, identityProviderName);

		if (nonce!=null) claims.put(NONCE, nonce);

		return jwtBuilder.createSignedJWT(claims);
	}
	
	String createOIDCaccessToken(
			Long userId,
			String issuer,
			String subject, 
			String oauthClientId,
			long now,
			long expirationTimeSeconds,
			Date authTime,
			String refreshTokenId,
			String accessTokenId,
			IdentityProviderName identityProviderName,
			List<OAuthScope> scopes,
			Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims,
			boolean persistToken) {
		return createOIDCaccessToken(userId, issuer, subject, oauthClientId, now, expirationTimeSeconds, authTime, refreshTokenId, accessTokenId, identityProviderName, scopes, oidcClaims, persistToken, Collections.emptyMap());
	}
	
	/**
	 * @param additionalClaims added after every other claim, so they replace any claim of the same name
	 */
	String createOIDCaccessToken(
			Long userId,
			String issuer,
			String subject, 
			String oauthClientId,
			long now,
			long expirationTimeSeconds,
			Date authTime,
			String refreshTokenId,
			String accessTokenId,
			IdentityProviderName identityProviderName,
			List<OAuthScope> scopes,
			Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims,
			boolean persistToken,
			Map<String, Object> additionalClaims) {
		
		ClaimsWithAuthTime claims = ClaimsWithAuthTime.newClaims();
		
		ClaimsJsonUtil.addAccessClaims(scopes, oidcClaims, claims);
		
		claims.setAuthTime(authTime)
			.setIssuer(issuer)
			.setAudience(oauthClientId)
			.setExpiration(new Date(now+expirationTimeSeconds*1000L))
			.setNotBefore(new Date(now))
			.setIssuedAt(new Date(now))
			.setId(accessTokenId)
			.setSubject(subject);

		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN);

		addIdentityProvider(claims, identityProviderName);

		if (refreshTokenId!=null) {
			claims.put(OIDCClaimName.refresh_token_id.name(), refreshTokenId);
		}
		
		claims.putAll(additionalClaims);
		
		if (persistToken) {
			accessTokenDao.storeAccessTokenRecord(new OIDCAccessTokenData()
				.setTokenId(accessTokenId)
				.setPrincipalId(userId)
				.setClientId(Long.valueOf(oauthClientId))
				.setCreatedOn(claims.getIssuedAt())
				.setExpiresOn(claims.getExpiration())
				.setRefreshTokenId(refreshTokenId != null ? Long.valueOf(refreshTokenId) : null)
				.setSessionId(SessionIdThreadLocal.getThreadsSessionId().orElse(null))
			);
		}
		
		return jwtBuilder.createSignedJWT(claims);
	}
	
	@Override
	@WriteTransaction
	public String createOIDCaccessToken(
			Long userId,
			String issuer,
			String subject, 
			String oauthClientId,
			long now,
			long expirationTimeSeconds,
			Date authTime,
			String refreshTokenId,
			String accessTokenId,
			IdentityProviderName identityProviderName,
			List<OAuthScope> scopes,
			Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims) {
		
		boolean persistToken = true;
		
		return createOIDCaccessToken(userId, issuer, subject, oauthClientId, now, expirationTimeSeconds, authTime, refreshTokenId, accessTokenId, identityProviderName, scopes, oidcClaims, persistToken);
	}

	@Override
	@WriteTransaction
	public String createOIDCaccessToken(
			Long userId,
			String issuer,
			String subject, 
			String oauthClientId,
			long now,
			long expirationTimeSeconds,
			Date authTime,
			String refreshTokenId,
			String accessTokenId,
			IdentityProviderName identityProviderName,
			List<OAuthScope> scopes,
			Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims,
			Map<String, Object> additionalClaims) {
		return createOIDCaccessToken(userId, issuer, subject, oauthClientId, now, expirationTimeSeconds, authTime, refreshTokenId, accessTokenId, identityProviderName, scopes, oidcClaims, true, additionalClaims);
	}

	@Override
	@WriteTransaction
	public String createTaskRunSubjectToken(Long userId, String issuer, String subject, String oauthClientId, Long taskId, Long runId,
			List<OAuthScope> scopes) {
		// Persisted like an access token so that it can be consumed once, but with its own token_type, which no request
		// can authenticate with
		Map<String, Object> subjectTokenClaims = Map.of(
				OIDCClaimName.token_type.name(), TokenType.TASK_RUN_SUBJECT_TOKEN,
				ClaimsJsonUtil.MAY_ACT, Map.of(ClaimsJsonUtil.MAY_ACT_CLIENT_ID, oauthClientId),
				ClaimsJsonUtil.SYNAPSE_TASK_ID, taskId.toString(),
				ClaimsJsonUtil.SYNAPSE_RUN_ID, runId.toString());
		return createOIDCaccessToken(userId, issuer, subject, oauthClientId, clock.currentTimeMillis(), TASK_RUN_SUBJECT_TOKEN_EXPIRATION_TIME_SECONDS,
				null, null, UUID.randomUUID().toString(), null, scopes, Collections.emptyMap(), true, subjectTokenClaims);
	}

	@Override
	@WriteTransaction
	public boolean consumeTaskRunSubjectToken(String tokenId) {
		return accessTokenDao.deleteAccessTokenRecord(tokenId);
	}

	@Override
	public String createPersonalAccessToken(String issuer, AccessTokenRecord record, IdentityProviderName identityProviderName) {
		ClaimsWithAuthTime claims = ClaimsWithAuthTime.newClaims();

		ClaimsJsonUtil.addAccessClaims(record.getScopes(), EnumKeyedJsonMapUtil.convertKeysToEnums(record.getUserInfoClaims(), OIDCClaimName.class), claims);

		claims.put(OIDCClaimName.token_type.name(), TokenType.PERSONAL_ACCESS_TOKEN);

		addIdentityProvider(claims, identityProviderName);

		claims.setIssuer(issuer)
				.setAudience(AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID)
				.setNotBefore(record.getCreatedOn())
				.setIssuedAt(record.getCreatedOn())
				.setId(record.getId())
				.setSubject(record.getUserId());

		return jwtBuilder.createSignedJWT(claims);
	}

	@Override
	public String createInternalTotalAccessToken(Long principalId) {
		String issuer = null; // doesn't matter -- it's only important to the client (which will never see this token, used internally)
		String subject = principalId.toString(); // we don't encrypt the subject
		String oauthClientId = ""+AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID;
		String tokenId = UUID.randomUUID().toString();
		long expirationInSeconds = 60L; // it's for internal use only, just has to last the duration of the current request
		List<OAuthScope> allScopes = Arrays.asList(OAuthScope.values());  // everything!
		// This is a token used internally created ad-hoc and not returned to the user
		boolean persistToken = false;
		IdentityProviderName identityProviderName = null; // nothing authenticated to obtain this token
		return createOIDCaccessToken(principalId, issuer, subject, oauthClientId, clock.currentTimeMillis(), expirationInSeconds, null,
				null, tokenId, identityProviderName, allScopes, Collections.emptyMap(), persistToken);
	}

	@Override
	@WriteTransaction
	public String createClientTotalAccessToken(final Long principalId, final String issuer, final IdentityProviderName identityProviderName) {
		String subject = principalId.toString(); // we don't encrypt the subject
		String oauthClientId = ""+AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID;
		String tokenId = UUID.randomUUID().toString();
		List<OAuthScope> allScopes = Arrays.asList(OAuthScope.values());  // everything!
		long expirationInSeconds = AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS;
		return createOIDCaccessToken(principalId, issuer, subject, oauthClientId, clock.currentTimeMillis(), expirationInSeconds, null,
				null, tokenId, identityProviderName, allScopes, Collections.emptyMap());
	}
	
	@Override
	@WriteTransaction
	public String createReadOnlyImpersonationToken(final Long targetUserId, final Long impersonatingUserId, final String issuer) {
		ValidateArgument.required(targetUserId, "targetUserId");
		ValidateArgument.required(impersonatingUserId, "impersonatingUserId");
		String subject = targetUserId.toString(); // we don't encrypt the subject
		String oauthClientId = ""+AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID;
		String tokenId = UUID.randomUUID().toString();
		// Read-only: no 'modify' and no 'authorize' (so the token cannot be used to mint other tokens)
		List<OAuthScope> readOnlyScopes = Arrays.asList(OAuthScope.view, OAuthScope.download);
		long expirationInSeconds = AuthorizationConstants.READ_ONLY_IMPERSONATION_TOKEN_EXPIRATION_TIME_SECONDS;
		// No identity provider authenticated the target user, and no refresh token is issued
		return createOIDCaccessToken(targetUserId, issuer, subject, oauthClientId, clock.currentTimeMillis(), expirationInSeconds, null,
				null, tokenId, null, readOnlyScopes, Collections.emptyMap(), true,
				Map.of(OIDCClaimName.impersonating_user_id.name(), impersonatingUserId.toString()));
	}
	
	/**
	 * Records which identity provider authenticated, when one did. A token obtained without any
	 * identity provider — an anonymous access token, or one created for internal use — carries no such
	 * claim rather than a claim naming nothing.
	 */
	private static void addIdentityProvider(ClaimsWithAuthTime claims, IdentityProviderName identityProvider) {
		if (identityProvider != null) {
			claims.put(OIDCClaimName.identity_provider.name(), identityProvider);
		}
	}

	@Override
	public String createWebhookMessageToken(String issuer, String messageId, String messageMd5, String webhookOwnerId, int expirationInSeconds) {
		Date now = clock.now();
		
		ClaimsWithAuthTime claims = ClaimsWithAuthTime.newClaims();

		claims.put(OIDCClaimName.token_type.name(), TokenType.WEBHOOK_MESSAGE_TOKEN);
		
		claims.put("message_md5", messageMd5);
		
		claims.setIssuer(issuer)
			.setSubject(messageId)
			.setAudience(webhookOwnerId)
			.setIssuedAt(now)
			.setExpiration(new Date(now.getTime() + expirationInSeconds * 1000));

		return jwtBuilder.createSignedJWT(claims);
	}
	
	@Override
	public Jwt<JwsHeader,Claims> parseJWT(String token) {
		return JSONWebTokenHelper.parseJWT(token, jsonWebKeySet);
	}
	
	@Override
	public void validateJWT(String token) {
		JSONWebTokenHelper.parseJWT(token, jsonWebKeySet);
	}
	
	@Override
	public boolean doesOIDCAccessTokenExist(String tokenId) {
		return accessTokenDao.doesAccessTokenRecordExist(tokenId);
	}
	
	@Override
	@WriteTransaction
	public void revokeOIDCAccessTokens(Long principalId) {
		accessTokenDao.deleteAccessTokenRecords(principalId);
	}

	@Override
	@WriteTransaction
	public void revokeOIDCAccessToken(String token) {
		Claims tokenClaims = parseJWT(token).getBody();
		
		String tokenId = tokenClaims.getId();
		
		accessTokenDao.deleteAccessTokenRecord(tokenId);
	}
	
	@Override
	public int revokeExpiredOIDCAccessTokens() {
		return accessTokenDao.deleteExpiredTokens();
	}
	
}
