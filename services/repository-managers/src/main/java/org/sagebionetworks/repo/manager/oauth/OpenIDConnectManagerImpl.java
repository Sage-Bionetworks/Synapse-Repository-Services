package org.sagebionetworks.repo.manager.oauth;

import static org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager.getScopeHash;
import static org.sagebionetworks.repo.model.AuthorizationConstants.APPLICATION_JSON_MIME_TYPE_LOWERCASE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.APPLICATION_JWT_MIME_TYPE_LOWERCASE;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.manager.util.OAuthPermissionUtils;
import org.sagebionetworks.repo.manager.NotificationManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.authentication.PersonalAccessTokenManager;
import org.sagebionetworks.repo.manager.oauth.claimprovider.OIDCClaimProvider;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthenticationDAO;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthDao;
import org.sagebionetworks.repo.model.auth.TokenType;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.auth.UserStatusDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.oauth.OAuthAuthorizationResponse;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthRefreshTokenInformation;
import org.sagebionetworks.repo.model.oauth.OAuthResponseType;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OAuthTokenIntrospectionResponse;
import org.sagebionetworks.repo.model.oauth.OAuthTokenRevocationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequest;
import org.sagebionetworks.repo.model.oauth.OIDCAuthorizationRequestDescription;
import org.sagebionetworks.repo.model.oauth.OIDCClaimName;
import org.sagebionetworks.repo.model.oauth.OIDCClaimsRequest;
import org.sagebionetworks.repo.model.oauth.OIDCClaimsRequestDetails;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.ForbiddenException;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.repo.web.OAuthBadRequestException;
import org.sagebionetworks.repo.web.OAuthErrorCode;
import org.sagebionetworks.repo.web.OAuthUnauthenticatedException;
import org.sagebionetworks.securitytools.AESEncryptionUtils;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.EnumKeyedJsonMapUtil;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwt;
import io.jsonwebtoken.JwtException;

@Service
public class OpenIDConnectManagerImpl implements OpenIDConnectManager {
	private static final long AUTHORIZATION_CODE_TIME_LIMIT_MILLIS = 60000L; // one minute

	// user authorization times out after one year
	private static final long AUTHORIZATION_TIME_OUT_MILLIS = 1000L*3600L*24L*365L;
	
	// token_type=Bearer, as per https://openid.net/specs/openid-connect-core-1_0.html#TokenResponse
	private static final String TOKEN_TYPE_BEARER = "Bearer";

	// An interactive consent's hash is of a scope and claims string that ends with "null" or "]", which this never
	// does, so the two cannot collide
	private static final String EXECUTOR_CONSENT_HASH_PREFIX = "executor:";

	private static final Map<OIDCClaimName, OIDCClaimsRequestDetails> EMAIL_CLAIMS;
	static {
		EMAIL_CLAIMS = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		EMAIL_CLAIMS.put(OIDCClaimName.email, null);
		EMAIL_CLAIMS.put(OIDCClaimName.email_verified, null);
	}

	private static final Map<OIDCClaimName, OIDCClaimsRequestDetails> PROFILE_CLAIMS;
	static {
		PROFILE_CLAIMS = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		PROFILE_CLAIMS.put(OIDCClaimName.family_name, null);
		PROFILE_CLAIMS.put(OIDCClaimName.given_name, null);
		PROFILE_CLAIMS.put(OIDCClaimName.company, null);
		PROFILE_CLAIMS.put(OIDCClaimName.user_name, null);
	}
	
	private static final String NOTIFICATION_TPL_CLIENT_AUTHORIZED = "message/OAuthClientAuthorizedNotification.html.vtl";

	private OAuthClientDao oauthClientDao;

	private OAuthRefreshTokenManager oauthRefreshTokenManager;

	private PersonalAccessTokenManager personalAccessTokenManager;

	private AuthenticationDAO authDao;
	
	private OAuthDao oauthDao;

	private OIDCTokenManager oidcTokenManager;
	
	private NotificationManager notificationManager;
	
	private UserManager userManager;

	private Clock clock;

	private Map<OIDCClaimName, OIDCClaimProvider> claimProviders;

	private TaskRunDao taskRunDao;

	private UserStatusDao userStatusDao;

	private TaskExecutorDao taskExecutorDao;

	private OAuthClientTokenExchangePolicyDao exchangePolicyDao;

	private StackConfiguration stackConfiguration;
	
	@Autowired
	public OpenIDConnectManagerImpl(OAuthClientDao oauthClientDao, OAuthRefreshTokenManager oauthRefreshTokenManager,
			PersonalAccessTokenManager personalAccessTokenManager, AuthenticationDAO authDao, OAuthDao oauthDao,
			OIDCTokenManager oidcTokenManager, NotificationManager notificationManager, UserManager userManager, Clock clock,
			Map<OIDCClaimName, OIDCClaimProvider> claimProviders, TaskRunDao taskRunDao, UserStatusDao userStatusDao,
			TaskExecutorDao taskExecutorDao, OAuthClientTokenExchangePolicyDao exchangePolicyDao, StackConfiguration stackConfiguration) {
		this.oauthClientDao = oauthClientDao;
		this.oauthRefreshTokenManager = oauthRefreshTokenManager;
		this.personalAccessTokenManager = personalAccessTokenManager;
		this.authDao = authDao;
		this.oauthDao = oauthDao;
		this.oidcTokenManager = oidcTokenManager;
		this.notificationManager = notificationManager;
		this.userManager = userManager;
		this.clock = clock;
		this.claimProviders = claimProviders;
		this.taskRunDao = taskRunDao;
		this.userStatusDao = userStatusDao;
		this.taskExecutorDao = taskExecutorDao;
		this.exchangePolicyDao = exchangePolicyDao;
		this.stackConfiguration = stackConfiguration;
	}
	
	// For testing
	void setClaimProviders(Map<OIDCClaimName, OIDCClaimProvider> claimProviders) {
		this.claimProviders = claimProviders;
	}

	/*
	 * The scope parameter in an OAuth authorization request is a space-delimited list of scope values.
	 */
	public static List<OAuthScope> parseScopeString(String s) {
		if (StringUtils.isEmpty(s)) {
			return Collections.emptyList();
		}
		String decoded;
		try {
			decoded = URLDecoder.decode(s, "UTF-8");
		} catch (UnsupportedEncodingException e) {
			throw new RuntimeException(e);
		}
		List<OAuthScope> result = new ArrayList<OAuthScope>();
		for (String token : decoded.split("\\s")) {
			OAuthScope scope;
			try {
				scope = OAuthScope.valueOf(token);
			} catch (IllegalArgumentException e) {
				throw new OAuthBadRequestException(OAuthErrorCode.invalid_scope, "Unrecognized scope: "+token, e);
			}
			result.add(scope);
		}
		return result;
	}

	public static void validateAuthenticationRequest(OIDCAuthorizationRequest authorizationRequest, OAuthClient client) {
		try {
			ValidateArgument.validUrl(authorizationRequest.getRedirectUri(), "Redirect URI");
		} catch (IllegalArgumentException e) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_redirect_uri, e);
		}
		if (!client.getRedirect_uris().contains(authorizationRequest.getRedirectUri())) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_redirect_uri, "Redirect URI "+authorizationRequest.getRedirectUri()+
					" is not registered for "+client.getClient_name());
		}		
		if (authorizationRequest.getResponseType()==null) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_request, "Missing response_type.");
		}
		if (OAuthResponseType.code!=authorizationRequest.getResponseType()) {
			throw new OAuthBadRequestException(OAuthErrorCode.unsupported_response_type, "Unsupported response type "+authorizationRequest.getResponseType());
		}
	}

	@Override
	public OIDCAuthorizationRequestDescription getAuthenticationRequestDescription(
			OIDCAuthorizationRequest authorizationRequest) {

		ValidateArgument.required(authorizationRequest, "Authorization Request");
		ValidateArgument.requiredNotEmpty(authorizationRequest.getClientId(), "Client ID");
		OAuthClient client;
		try {
			client = oauthClientDao.getOAuthClient(authorizationRequest.getClientId());
		} catch (NotFoundException e) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_client, "Invalid OAuth Client ID: "+authorizationRequest.getClientId());
		}
		
		validateClientVerificationStatus(client.getClient_id());
		
		validateAuthenticationRequest(authorizationRequest, client);
		
		OIDCAuthorizationRequestDescription result = new OIDCAuthorizationRequestDescription();
		result.setClientId(client.getClient_id());
		result.setRedirect_uri(authorizationRequest.getRedirectUri());
		result.setScope(getScopeDescription(authorizationRequest));
		
		return result;
	}

	private List<String> getScopeDescription(OIDCAuthorizationRequest authorizationRequest) {
		List<OAuthScope> scopes = parseScopeString(authorizationRequest.getScope());
		Set<String> scopeDescriptions = new TreeSet<String>();
		for (OAuthScope scope : scopes) {
			String scopeDescription = null;
			if (scope==OAuthScope.openid) {
				// required for OIDC requests.  Doesn't add anything to what access is requested, so leave description empty
			} else {
				scopeDescription = OAuthPermissionUtils.scopeDescription(scope);
			}
			if (StringUtils.isNotEmpty(scopeDescription)) {
				scopeDescriptions.add(scopeDescription);
			}
		}

		// Use of [the OpenID Connect] extension [to OAuth 2.0] is requested by Clients by including the openid scope value in the Authorization Request.
		// https://openid.net/specs/openid-connect-core-1_0.html#Introduction
		if (scopes.contains(OAuthScope.openid) && authorizationRequest.getClaims() != null) {
			if (authorizationRequest.getClaims().getUserinfo() != null && !authorizationRequest.getClaims().getUserinfo().isEmpty()) {
				Map<OIDCClaimName,OIDCClaimsRequestDetails> userinfoClaims = EnumKeyedJsonMapUtil.convertKeysToEnums(authorizationRequest.getClaims().getUserinfo(), OIDCClaimName.class);
				scopeDescriptions.addAll(getDescriptionsForClaims(userinfoClaims));
			}
			if (authorizationRequest.getClaims().getId_token() != null && !authorizationRequest.getClaims().getId_token().isEmpty()) {
				Map<OIDCClaimName,OIDCClaimsRequestDetails> idTokenClaims = EnumKeyedJsonMapUtil.convertKeysToEnums(authorizationRequest.getClaims().getId_token(), OIDCClaimName.class);
				scopeDescriptions.addAll(getDescriptionsForClaims(idTokenClaims));
			}
		}
		return new ArrayList<>(scopeDescriptions);
	}
	
	private Set<String> getDescriptionsForClaims(Map<OIDCClaimName,OIDCClaimsRequestDetails> idTokenClaimsMap) {
		Set<String> scopeDescriptions = new TreeSet<String>();
		{
			for (OIDCClaimName claim : idTokenClaimsMap.keySet()) {
				OIDCClaimProvider provider = claimProviders.get(claim);
				if (provider!=null) {
					scopeDescriptions.add(provider.getDescription());
				}
			}
		}
		return scopeDescriptions;
	}
	
	@Override
	public boolean hasUserGrantedConsent(UserInfo userInfo, OIDCAuthorizationRequest authorizationRequest) {
		Date notBefore = new Date(clock.currentTimeMillis()-AUTHORIZATION_TIME_OUT_MILLIS);
		return oauthDao.lookupAuthorizationConsent(userInfo.getId(), 
				Long.valueOf(authorizationRequest.getClientId()), 
				getScopeHash(authorizationRequest),
				notBefore);
	}

	@Override
	@WriteTransaction
	public void grantExecutorConsent(Long userId, String clientId) {
		OAuthClientTokenExchangePolicy policy = exchangePolicyDao.get(clientId).filter(p -> Boolean.TRUE.equals(p.getAllowExecutionConsent()))
				.orElseThrow(() -> new IllegalArgumentException("The OAuth client " + clientId + " has no exchange policy that allows execution consent."));
		oauthDao.saveAuthorizationConsent(userId, Long.valueOf(clientId), getExecutorScopeHash(policy.getMaxScopes()), clock.now());
	}

	@Override
	public boolean hasExecutorConsent(Long userId, String clientId) {
		return exchangePolicyDao.get(clientId).map(policy -> hasExecutorConsent(userId, clientId, policy)).orElse(false);
	}

	/*
	 * A consent is to the policy's maxScopes, so a change to them leaves every consent unmatched
	 */
	private boolean hasExecutorConsent(Long userId, String clientId, OAuthClientTokenExchangePolicy policy) {
		if (!Boolean.TRUE.equals(policy.getAllowExecutionConsent())) {
			return false;
		}
		Date notBefore = new Date(clock.currentTimeMillis() - AUTHORIZATION_TIME_OUT_MILLIS);
		return oauthDao.lookupAuthorizationConsent(userId, Long.valueOf(clientId), getExecutorScopeHash(policy.getMaxScopes()), notBefore);
	}

	static String getExecutorScopeHash(List<OAuthScope> scopes) {
		return DigestUtils.sha256Hex(EXECUTOR_CONSENT_HASH_PREFIX + scopes.stream().map(OAuthScope::name).sorted().collect(Collectors.joining(" ")));
	}

	@Override
	@WriteTransaction
	public OAuthAuthorizationResponse authorizeClient(UserInfo userInfo,
			OIDCAuthorizationRequest authorizationRequest) {
		if (userInfo.isUserAnonymous()) {
			throw new OAuthUnauthenticatedException(OAuthErrorCode.login_required, "Anonymous users may not provide access to OAuth clients.");
		}

		OAuthClient client;
		try {
			client = oauthClientDao.getOAuthClient(authorizationRequest.getClientId());
		} catch (NotFoundException e) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_client, "Invalid OAuth Client ID: "+authorizationRequest.getClientId());
		}
		
		validateClientVerificationStatus(client.getClient_id());

		validateAuthenticationRequest(authorizationRequest, client);

		authorizationRequest.setUserId(userInfo.getId().toString());
		authorizationRequest.setAuthorizedAt(clock.now());
		authorizationRequest.setAuthenticatedAt(authDao.getAuthenticatedOn(userInfo.getId()));
		// An authorization code is a UUID and cannot carry this itself, so it is recorded on the request
		// persisted against the code, for the token endpoint to read when the code is redeemed.
		authorizationRequest.setIdentityProviderName(userInfo.getAuthenticatingIdentityProvider().orElse(null));
		
		String authorizationCode = UUID.randomUUID().toString();
		oauthDao.createAuthorizationCode(authorizationCode, authorizationRequest);

		OAuthAuthorizationResponse result = new OAuthAuthorizationResponse().setAccess_code(authorizationCode);
		
		boolean isSendNotification = !hasUserGrantedConsent(userInfo, authorizationRequest);
		
		oauthDao.saveAuthorizationConsent(userInfo.getId(), Long.valueOf(authorizationRequest.getClientId()), getScopeHash(authorizationRequest), new Date());
		
		if (isSendNotification) {
			Map<String, Object> notificationContext = new HashMap<>();
			
			notificationContext.put("clientName", client.getClient_name());
			notificationContext.put("permissions", getScopeDescription(authorizationRequest));
			
			notificationManager.sendTemplatedNotification(userInfo, NOTIFICATION_TPL_CLIENT_AUTHORIZED, "OAuth Client Authorized", notificationContext);
		}
		
		return result;
	}

	// As per, https://openid.net/specs/openid-connect-core-1_0.html#PairwiseAlg
	public String ppid(String userId, String clientId) {
		// we introduce the 'Synapse OAuth client ID' for internal use only,
		// when we construct a token corresponding to a (total access) session token.
		// when treating a subject in the context of this client, we skip encryption/decryption
		if (AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID.equals(clientId)) {
			return userId;
		}
		String sectorIdentifierSecret = oauthClientDao.getSectorIdentifierSecretForClient(clientId);
		return AESEncryptionUtils.encryptDeterministic(userId, sectorIdentifierSecret);
	}

	public String getUserIdFromPPID(String ppid, String clientId) {
		// we introduce the 'Synapse OAuth client ID' for internal use only,
		// when we construct a token corresponding to a (total access) session token.
		// when treating a subject in the context of this client, we skip encryption/decryption
		validateClientVerificationStatus(clientId);
		if (AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID.equals(clientId)) {
			return ppid;
		}
		String sectorIdentifierSecret = oauthClientDao.getSectorIdentifierSecretForClient(clientId);
		return AESEncryptionUtils.decryptDeterministic(ppid, sectorIdentifierSecret);
	}
	
	@Override
	public ValidatedAccessToken validateAccessToken(String jwtToken) {
		// Parsing the JWT handles tokens that have expired
		Claims claims = oidcTokenManager.parseJWT(jwtToken).getBody();

		String userId = getUserIdFromPPID(claims.getSubject(), claims.getAudience());
		TokenType tokenType = TokenType.valueOf(claims.get(OIDCClaimName.token_type.name(), String.class));
		switch (tokenType) {
			case OIDC_ACCESS_TOKEN:
				String tokenId = claims.getId();
				// If the access token has an associated refresh token, we check to see if the refresh token has been revoked.
				String refreshTokenId = claims.get(OIDCClaimName.refresh_token_id.name(), String.class);
				if ((refreshTokenId != null && !oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)) || !oidcTokenManager.doesOIDCAccessTokenExist(tokenId)) {
					throw new OAuthUnauthenticatedException(OAuthErrorCode.invalid_token, "The access token has been revoked.");
				}
				break;
			case PERSONAL_ACCESS_TOKEN:
				String personalAccessTokenId = claims.getId();
				if (personalAccessTokenManager.isTokenActive(personalAccessTokenId)) {
					personalAccessTokenManager.updateLastUsedTime(personalAccessTokenId);
				} else {
					throw new ForbiddenException("The provided personal access token has expired or has been revoked.");
				}
				break;
			default:
				throw new OAuthUnauthenticatedException(OAuthErrorCode.invalid_token, "The provided token is a " + tokenType.name() + " token and cannot be used to authenticate requests.");
	
		}
		String identityProviderNameString = claims.get(OIDCClaimName.identity_provider.name(), String.class);
		IdentityProviderName identityProviderName = null;
		if (StringUtils.isNotEmpty(identityProviderNameString)) {
			identityProviderName = IdentityProviderName.valueOf(identityProviderNameString);
		}
		String impersonatingUserId = claims.get(OIDCClaimName.impersonating_user_id.name(), String.class);
		// A run's access token names its client and its run in signed claims, so it stays bound when the run is gone
		return new ValidatedAccessToken(userId, identityProviderName, StringUtils.isNotEmpty(impersonatingUserId) ? impersonatingUserId : null,
				getClientIdClaim(claims, ClaimsJsonUtil.ACT, Claims.SUBJECT), getLongClaim(claims, ClaimsJsonUtil.SYNAPSE_TASK_ID),
				getLongClaim(claims, ClaimsJsonUtil.SYNAPSE_RUN_ID));
	}

	/*
	 * The client named by the 'act' or 'may_act' claim, or null if the token has none
	 */
	private static String getClientIdClaim(Claims claims, String claimName, String clientIdName) {
		Map<?, ?> claim = claims.get(claimName, Map.class);
		return claim == null ? null : (String) claim.get(clientIdName);
	}

	private static Long getLongClaim(Claims claims, String claimName) {
		String value = claims.get(claimName, String.class);
		return value == null ? null : Long.valueOf(value);
	}
	
	void addClaimsToMap(final String userId,final String subject,  Map<OIDCClaimName, OIDCClaimsRequestDetails> claims, String oauthEndpoint, Map<OIDCClaimName,Object> result) {
		for (Entry<OIDCClaimName, OIDCClaimsRequestDetails> claim : claims.entrySet()) {
			Object claimValue = null;
			OIDCClaimProvider claimProvider = claimProviders.get(claim.getKey());
			if (claimProvider!=null) {
				claimValue = claimProvider.getClaim(userId, subject, claim.getValue(), oauthEndpoint);
			}
			// from https://openid.net/specs/openid-connect-core-1_0.html#UserInfoResponse
			// "If a Claim is not returned, that Claim Name SHOULD be omitted from the JSON object 
			// representing the Claims; it SHOULD NOT be present with a null or empty string value."
			if (claimValue!=null) {
				result.put(claim.getKey(), claimValue);
			}
		}
	}
	
	/*
	 * Given the scopes and additional OIDC claims requested by the user, return the 
	 * user info claims to add to the returned User Info object or JSON Web Token
	 */
	public Map<OIDCClaimName,Object> getUserInfo(final String userId, final String subject, List<OAuthScope> scopes, 
			Map<OIDCClaimName, OIDCClaimsRequestDetails>  oidcClaims, String oauthEndpoint) {
		Map<OIDCClaimName,Object> result = new HashMap<OIDCClaimName,Object>();
		// Use of [the OpenID Connect] extension [to OAuth 2.0] is requested by
		// Clients by including the openid scope value in the Authorization Request.
		// https://openid.net/specs/openid-connect-core-1_0.html#Introduction
		if (!scopes.contains(OAuthScope.openid)) return result;

		addClaimsToMap(userId, subject, oidcClaims, oauthEndpoint, result);

		// 'email' and 'profile' scopes map to specific user claims
		if (scopes.contains(OAuthScope.email)) {
			addClaimsToMap(userId, subject, EMAIL_CLAIMS, oauthEndpoint, result);
		}
		if (scopes.contains(OAuthScope.profile)) {
			addClaimsToMap(userId,subject,  PROFILE_CLAIMS, oauthEndpoint, result);
		}
		return result;
	}

	@Override
	public OIDCTokenResponse generateTokenResponseWithAuthorizationCode(String code, String verifiedClientId, String redirectUri, String oauthEndpoint) {
		ValidateArgument.required(code, "Authorization Code");
		ValidateArgument.required(verifiedClientId, "OAuth Client ID");
		ValidateArgument.required(redirectUri, "Redirect URI");
		ValidateArgument.required(oauthEndpoint, "Authorization Endpoint");
		
		validateClientVerificationStatus(verifiedClientId);
		
		OIDCAuthorizationRequest authorizationRequest = null;
		try {
			authorizationRequest = oauthDao.redeemAuthorizationCode(code);
		} catch (NotFoundException e) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "Invalid authorization code.");
		}

		// enforce expiration of authorization code
		long now = clock.currentTimeMillis();
		if (now > authorizationRequest.getAuthorizedAt().getTime()+AUTHORIZATION_CODE_TIME_LIMIT_MILLIS) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "Authorization code has expired.");
		}

		// ensure redirect URI matches
		if (!authorizationRequest.getRedirectUri().equals(redirectUri)) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "URI mismatch: "+authorizationRequest.getRedirectUri()+" vs. "+redirectUri);
		}

		List<OAuthScope> scopes = parseScopeString(authorizationRequest.getScope());

		OIDCClaimsRequest normalizedClaims = normalizeClaims(authorizationRequest.getClaims());

		Date authTime = authorizationRequest.getAuthenticatedAt();

		// The following implements 'pairwise' subject_type, https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderConfigurationResponse
		// Pairwise Pseudonymous Identifier (PPID)
		String ppid = ppid(authorizationRequest.getUserId(), verifiedClientId);
		String oauthClientId = authorizationRequest.getClientId();
		
		// Ensure the client is permitted to use this refresh token
		if (!oauthClientId.equals(verifiedClientId)) {
			// Defined by https://tools.ietf.org/html/rfc6749#section-5.2
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant);
		}

		OIDCTokenResponse result = new OIDCTokenResponse();

		// Use of [the OpenID Connect] extension [to OAuth 2.0] is requested by Clients by including the openid scope value in the Authorization Request.
		// https://openid.net/specs/openid-connect-core-1_0.html#Introduction
		if (scopes.contains(OAuthScope.openid)) {
			String idTokenId = UUID.randomUUID().toString();
			Map<OIDCClaimName,Object> userInfo = getUserInfo(authorizationRequest.getUserId(), ppid,
					scopes, EnumKeyedJsonMapUtil.convertKeysToEnums(normalizedClaims.getId_token(), OIDCClaimName.class), oauthEndpoint);
			String idToken = oidcTokenManager.createOIDCIdToken(oauthEndpoint, ppid, oauthClientId, now, 
					authorizationRequest.getNonce(), authTime, idTokenId, authorizationRequest.getIdentityProviderName(), userInfo);
			result.setId_token(idToken);
		}

		// A refresh token should only be issued when `offline_access` is requested.
		boolean issueRefreshToken = scopes.contains(OAuthScope.offline_access);
		String refreshTokenId = null;
		if (issueRefreshToken) {
			UserInfo userInfo = userManager.getUserInfo(Long.valueOf(authorizationRequest.getUserId()));
			OAuthRefreshTokenAndMetadata refreshToken = oauthRefreshTokenManager
					.createRefreshToken(userInfo,
							oauthClientId,
							scopes,
							normalizedClaims,
							authorizationRequest.getIdentityProviderName()
					);
			refreshTokenId = refreshToken.getMetadata().getTokenId();
			result.setRefresh_token(refreshToken.getRefreshToken());
		}

		String accessTokenId = UUID.randomUUID().toString();
		String accessToken = oidcTokenManager.createOIDCaccessToken(Long.valueOf(authorizationRequest.getUserId()), oauthEndpoint, ppid,
				oauthClientId, now, AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS, authTime, refreshTokenId, accessTokenId,
				authorizationRequest.getIdentityProviderName(), scopes,
				EnumKeyedJsonMapUtil.convertKeysToEnums(normalizedClaims.getUserinfo(), OIDCClaimName.class));
		result.setAccess_token(accessToken);
		result.setToken_type(TOKEN_TYPE_BEARER);
		result.setExpires_in(AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS);
		return result;
	}

	@WriteTransaction
	@Override
	public OIDCTokenResponse generateTokenResponseWithRefreshToken(String refreshToken, String verifiedClientId, String scope, String oauthEndpoint) {
		ValidateArgument.required(refreshToken, "Refresh Token");
		ValidateArgument.required(verifiedClientId, "OAuth Client ID");
		ValidateArgument.required(oauthEndpoint, "Authorization Endpoint");
		// scopes is not required

		validateClientVerificationStatus(verifiedClientId);
		List<OAuthScope> scopes = parseScopeString(scope);

		// Retrieve the refresh token and rotate it.
		OAuthRefreshTokenAndMetadata rotatedRefreshToken = oauthRefreshTokenManager.rotateRefreshToken(refreshToken);
		OAuthRefreshTokenInformation refreshTokenMetadata = rotatedRefreshToken.getMetadata();

		// Ensure the client is permitted to use this refresh token
		if (!refreshTokenMetadata.getClientId().equals(verifiedClientId)) {
			// Defined by https://tools.ietf.org/html/rfc6749#section-5.2
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant);
		}

		// An executor's refresh tokens are bound to runs; one whose run is gone can no longer act for the user
		Optional<TaskRun> boundRun = taskRunDao.getRunIdForRefreshToken(Long.valueOf(refreshTokenMetadata.getTokenId())).flatMap(taskRunDao::get);
		if (boundRun.isEmpty() && taskExecutorDao.isExecutorClient(verifiedClientId)) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "The refresh token is bound to no run.");
		}
		// Every token of a run has one issuer, which an executor can check against the stack's discovery document
		String issuer = boundRun.isPresent() ? stackConfiguration.getStackIssuer() : oauthEndpoint;

		if (scopes.isEmpty()) {
			// Per RFC-6479 Section 6, if [the requested scope is] omitted[, it] is treated as equal to the scope originally granted by the resource owner. https://tools.ietf.org/html/rfc6749#section-6
			scopes = refreshTokenMetadata.getScopes();
		} else if (!refreshTokenMetadata.getScopes().containsAll(scopes)) { // Ensure the requested scopes are a subset of previously authorized scopes and claims
			// Defined by https://tools.ietf.org/html/rfc6749#section-5.2
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_scope);
		}

		// In the JWT, we will need to supply both the current time and the date/time of the initial authorization
		long now = clock.currentTimeMillis();
		// Rotation keeps the refresh token's authorizedOn, the time of the token exchange that started the run's delegation
		long accessTokenLifetimeSeconds = boundRun.isPresent()
				? authorizeRunRefresh(exchangePolicyDao.get(verifiedClientId).orElse(null), refreshTokenMetadata.getAuthorizedOn(), scopes, now)
				: AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS;
		Date authTime = authDao.getAuthenticatedOn(Long.parseLong(refreshTokenMetadata.getPrincipalId()));

		// The following implements 'pairwise' subject_type, https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderConfigurationResponse
		// Pairwise Pseudonymous Identifier (PPID)
		String ppid = ppid(refreshTokenMetadata.getPrincipalId(), verifiedClientId);
		String oauthClientId = refreshTokenMetadata.getClientId();

		OIDCTokenResponse result = new OIDCTokenResponse();
		result.setRefresh_token(rotatedRefreshToken.getRefreshToken());

		// Use of [the OpenID Connect] extension [to OAuth 2.0] is requested by Clients by including the openid scope value in the Authorization Request.
		// https://openid.net/specs/openid-connect-core-1_0.html#Introduction
		Map<OIDCClaimName, OIDCClaimsRequestDetails> idTokenClaims = EnumKeyedJsonMapUtil.convertKeysToEnums(refreshTokenMetadata.getClaims().getId_token(), OIDCClaimName.class);
		Map<OIDCClaimName, OIDCClaimsRequestDetails> userInfoClaims = EnumKeyedJsonMapUtil.convertKeysToEnums(refreshTokenMetadata.getClaims().getUserinfo(), OIDCClaimName.class);
		if (scopes.contains(OAuthScope.openid)) {
			String idTokenId = UUID.randomUUID().toString();
			Map<OIDCClaimName,Object> userInfo = getUserInfo(refreshTokenMetadata.getPrincipalId(), ppid, scopes, idTokenClaims, issuer);
			String idToken = oidcTokenManager.createOIDCIdToken(issuer, ppid, oauthClientId, now, null, authTime, idTokenId,
					refreshTokenMetadata.getIdentityProviderName(), userInfo);
			result.setId_token(idToken);
		} else {
			idTokenClaims = Collections.emptyMap();
			userInfoClaims = Collections.emptyMap();
		}

		Map<String, Object> additionalClaims = boundRun.map(run -> runAccessTokenClaims(oauthClientId, run)).orElse(Collections.emptyMap());

		String accessTokenId = UUID.randomUUID().toString();
		String accessToken = oidcTokenManager.createOIDCaccessToken(Long.valueOf(refreshTokenMetadata.getPrincipalId()), issuer, ppid,
				oauthClientId, now, accessTokenLifetimeSeconds,  authTime, refreshTokenMetadata.getTokenId(), accessTokenId,
				refreshTokenMetadata.getIdentityProviderName(), scopes, userInfoClaims, additionalClaims);
		result.setAccess_token(accessToken);
		result.setToken_type(TOKEN_TYPE_BEARER);
		result.setExpires_in(accessTokenLifetimeSeconds);
		return result;
	}

	/**
	 * Authorizes the refresh of a run's access token under its client's exchange policy.
	 * 
	 * @param policy      the client's exchange policy, or null if it has none
	 * @param delegatedOn when the token exchange started the run's delegation
	 * @param scopes      the scopes of the refreshed access token
	 * @param now         the time of the refresh, in milliseconds
	 * @return the lifetime of the refreshed access token, in seconds
	 * @throws OAuthBadRequestException invalid_grant if the policy is missing, disallows refresh or execution consent, or
	 *                                  the delegation has outlived its maxDelegationLifetimeSeconds; invalid_scope if
	 *                                  the scopes exceed its maxScopes
	 */
	static long authorizeRunRefresh(OAuthClientTokenExchangePolicy policy, Date delegatedOn, List<OAuthScope> scopes, long now) {
		if (policy == null || !Boolean.TRUE.equals(policy.getAllowRefresh())) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "The client's exchange policy does not allow refresh.");
		}
		if (!Boolean.TRUE.equals(policy.getAllowExecutionConsent())) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "The client's exchange policy does not allow execution consent.");
		}
		long lifetimeSeconds = getRunAccessTokenLifetimeSeconds(policy, delegatedOn, now);
		if (lifetimeSeconds <= 0) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_grant,
					"The delegation has outlived the client's exchange policy's maxDelegationLifetimeSeconds.");
		}
		if (!policy.getMaxScopes().containsAll(scopes)) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_scope);
		}
		return lifetimeSeconds;
	}

	/**
	 * @return how long an access token of a run issued at now may live: the policy's accessTokenLifetimeSeconds or the
	 *         rest of a delegation that started at delegatedOn and lasts the policy's maxDelegationLifetimeSeconds,
	 *         whichever is shorter; not positive once the delegation is over
	 */
	static long getRunAccessTokenLifetimeSeconds(OAuthClientTokenExchangePolicy policy, Date delegatedOn, long now) {
		long remainingSeconds = policy.getMaxDelegationLifetimeSeconds() - (now - delegatedOn.getTime()) / 1000L;
		return Math.min(policy.getAccessTokenLifetimeSeconds(), remainingSeconds);
	}

	/**
	 * Removes null fields and unrecognized claims from the OIDCClaimsRequest. Also replaces
	 * null objects with empty ones (a requirement for the {@link OAuthRefreshTokenManager}, if the
	 * claims are saved)
	 *
	 * Protected access for testing
	 * @param claims
	 * @return
	 */
	protected static OIDCClaimsRequest normalizeClaims(OIDCClaimsRequest claims) {
		if (claims == null) {
			claims = new OIDCClaimsRequest();
		}
		if (claims.getId_token() == null) {
			claims.setId_token(Collections.emptyMap());
		} else {
			// Converting the key to enum and back to string will drop unrecognized claims
			claims.setId_token(
					EnumKeyedJsonMapUtil.convertKeysToStrings(
							EnumKeyedJsonMapUtil.convertKeysToEnums(claims.getId_token(), OIDCClaimName.class)
					)
			);
		}
		if (claims.getUserinfo() == null) {
			claims.setUserinfo(Collections.emptyMap());
		} else {
			claims.setUserinfo(
					EnumKeyedJsonMapUtil.convertKeysToStrings(
							EnumKeyedJsonMapUtil.convertKeysToEnums(claims.getUserinfo(), OIDCClaimName.class)
					)
			);
		}
		return claims;
	}
	
	/*
	 * Returns 
	 * - 'application/json' if that string is in the accept header
	 * - 'application/jwt' if that string is in the accept header
	 * - null if neither or BOTH of these are in the accept header
	 */
	public static String extractAcceptHeader(String acceptHeader) {
		if (acceptHeader==null) return  null;
		boolean hasApplicationJson = acceptHeader.toLowerCase().contains(APPLICATION_JSON_MIME_TYPE_LOWERCASE);
		boolean hasApplicationJwt = acceptHeader.toLowerCase().contains(APPLICATION_JWT_MIME_TYPE_LOWERCASE);
		if (hasApplicationJson) {
			if (hasApplicationJwt) {
				return null; // ambiguous
			} else {
				return APPLICATION_JSON_MIME_TYPE_LOWERCASE;
			}
		} else {
			if (hasApplicationJwt) {
				return APPLICATION_JWT_MIME_TYPE_LOWERCASE;
			} else {
				return null; // neither
			}
		}
	}

	@Override
	public Object getUserInfo(String accessTokenParam, String oauthEndpoint, String acceptHeader) {
		ValidateArgument.required(accessTokenParam, "Access token");
		Jwt<JwsHeader,Claims> accessToken = oidcTokenManager.parseJWT(accessTokenParam);
		Claims accessTokenClaims = accessToken.getBody();
		String oauthClientId = accessTokenClaims.getAudience();

		List<OAuthScope> scopes = ClaimsJsonUtil.getScopeFromClaims(accessTokenClaims);
		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = ClaimsJsonUtil.getOIDCClaimsFromClaimSet(accessTokenClaims);

		String ppid = accessTokenClaims.getSubject();

		// The provider that authenticated the user is carried by the access token being presented, so a
		// signed response repeats it rather than asserting nothing. A token issued without one — one
		// predating this claim, or obtained with no provider involved — carries no name to repeat.
		String identityProviderClaim = accessTokenClaims.get(OIDCClaimName.identity_provider.name(), String.class);
		IdentityProviderName identityProviderName = identityProviderClaim == null ? null
				: IdentityProviderName.valueOf(identityProviderClaim);

		// userId is used to retrieve the user info
		String userId = getUserIdFromPPID(ppid, oauthClientId);

		Map<OIDCClaimName,Object> userInfo = getUserInfo(userId, ppid, scopes, oidcClaims, oauthEndpoint);

		// From https://openid.net/specs/openid-connect-registration-1_0.html#ClientMetadata
		// "If [a signing algorithm] is specified, the response will be JWT serialized, and signed using JWS. 
		// The default, if omitted, is for the UserInfo Response to return the Claims as a UTF-8 
		// encoded JSON object using the application/json content-type."
		// 
		// Note: This leaves ambiguous what to do if the client is registered with a signing algorithm
		// and then sends a request with Accept: application/json or vice versa (registers with no 
		// algorithm and then sends a request with Accept: application/jwt).
		// we allow overriding the registered type with the request's Accept header
		
		boolean returnJson;
		String extractedAcceptHeader = extractAcceptHeader(acceptHeader);
		if (APPLICATION_JSON_MIME_TYPE_LOWERCASE.equals(extractedAcceptHeader)) {
			returnJson=true;
		} else if (APPLICATION_JWT_MIME_TYPE_LOWERCASE.equals(extractedAcceptHeader)) {
			returnJson=false;
		} else {
			// if there is no override, then check the return type registered with the client
			if (oauthClientId.equals(AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID)) {
				returnJson = true;
			} else {
				OAuthClient oauthClient = oauthClientDao.getOAuthClient(oauthClientId);
				returnJson = oauthClient.getUserinfo_signed_response_alg()==null;
			}
		}

		if (returnJson) {
			// https://openid.net/specs/openid-connect-core-1_0.html#UserInfoResponse
			userInfo.put(OIDCClaimName.sub, ppid);
			return userInfo;
		} else {
			Date authTime = authDao.getAuthenticatedOn(Long.parseLong(userId));

			String jwtIdToken = oidcTokenManager.createOIDCIdToken(oauthEndpoint, ppid, oauthClientId, clock.currentTimeMillis(), null,
					authTime, UUID.randomUUID().toString(), identityProviderName, userInfo);

			return new JWTWrapper(jwtIdToken);
		}
	}
	
	/**
	 * Validates that the verified flag is true for the client with the given id
	 * 
	 * @throws OAuthClientNotVerifiedException If the client is not verified
	 * @throws NotFoundException               If a client with the given id does not exist
	 */
	protected void validateClientVerificationStatus(String clientId) throws NotFoundException, OAuthClientNotVerifiedException {
		ValidateArgument.required(clientId, "OAuth Client ID");
		if (clientId.equals(AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID)) {
			// Since the reserved Synapse Oauth Client is not present in the database, we simply return
			return;
		}
		if (!oauthClientDao.isOauthClientVerified(clientId)) {
			throw new OAuthClientNotVerifiedException("The OAuth client (" + clientId + ") is not verified.");
		}
	}
	
	private void revokeAccessToken(String verifiedClientId, OAuthTokenRevocationRequest revocationRequest) {
		// retrieve the refresh token ID from the JWT
		Claims claims = oidcTokenManager.parseJWT(revocationRequest.getToken()).getBody();
		
		String refreshTokenId = claims.get(OIDCClaimName.refresh_token_id.name(), String.class);
		
		if (refreshTokenId != null) {
			// Revoking a refresh token also revokes the access tokens
			oauthRefreshTokenManager.revokeRefreshToken(verifiedClientId, refreshTokenId);
		} else {
			// If the token was not issued with a refresh token we revoke the access token only
			oidcTokenManager.revokeOIDCAccessToken(claims.getId());
		}
	}
	
	/*
	 * throws NotFoundException is token does not exist
	 */
	private void revokeRefreshToken(String verifiedClientId, OAuthTokenRevocationRequest revocationRequest) {
		// retrieve the token ID using the token
		OAuthRefreshTokenInformation metadata = oauthRefreshTokenManager.getRefreshTokenMetadataWithToken(verifiedClientId, revocationRequest.getToken());
		oauthRefreshTokenManager.revokeRefreshToken(verifiedClientId, metadata.getTokenId());
		
	}

	@WriteTransaction
	@Override
	public void revokeToken(String verifiedClientId, OAuthTokenRevocationRequest revocationRequest) {
		if (revocationRequest.getToken_type_hint()==null) {
			// client omitted hint so we have to guess
			try {
				revokeRefreshToken(verifiedClientId, revocationRequest);
			} catch (NotFoundException e) {
				revokeAccessToken(verifiedClientId, revocationRequest);
			}
		} else {
			switch (revocationRequest.getToken_type_hint()) {
			case access_token:
				revokeAccessToken(verifiedClientId, revocationRequest);
				return;
			case refresh_token: 
				revokeRefreshToken(verifiedClientId, revocationRequest);
				return;
			default:
				throw new OAuthBadRequestException(OAuthErrorCode.unsupported_token_type, "Unable to revoke a token with token_type_hint=" + revocationRequest.getToken_type_hint().name());
			}
		}
	}
	
	@Override
	@WriteTransaction
	public void revokeUserAccess(Long userId) {
		// Revoke all the access tokens
		oidcTokenManager.revokeOIDCAccessTokens(userId);
		// Revoke all the refresh tokens
		oauthRefreshTokenManager.revokeAllRefreshTokens(userId);
		// Revoke all authorization consents
		oauthDao.deleteAllAuthorizationConsents(userId);
	}

	private static OAuthTokenIntrospectionResponse inactiveIntrospectionResponse() {
		return new OAuthTokenIntrospectionResponse().setActive(false);
	}

	@Override
	public OAuthTokenIntrospectionResponse introspectToken(String token, Long maxAge) {
		ValidateArgument.required(token, "token");

		// Parse the JWT. If parsing fails (expired, invalid signature, etc.), the token is inactive.
		Jwt<JwsHeader, Claims> jwt;
		try {
			jwt = oidcTokenManager.parseJWT(token);
		} catch (Exception e) {
			return inactiveIntrospectionResponse();
		}

		Claims claims = jwt.getBody();

		// Check token type — only OIDC_ACCESS_TOKEN and PERSONAL_ACCESS_TOKEN are valid
		TokenType tokenType;
		try {
			tokenType = TokenType.valueOf(claims.get(OIDCClaimName.token_type.name(), String.class));
		} catch (Exception e) {
			return inactiveIntrospectionResponse();
		}

		switch (tokenType) {
			case OIDC_ACCESS_TOKEN:
				String tokenId = claims.getId();
				if (!oidcTokenManager.doesOIDCAccessTokenExist(tokenId)) {
					return inactiveIntrospectionResponse();
				}
				String refreshTokenId = claims.get(OIDCClaimName.refresh_token_id.name(), String.class);
				if (refreshTokenId != null && !oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)) {
					return inactiveIntrospectionResponse();
				}
				break;
			case PERSONAL_ACCESS_TOKEN:
				String personalAccessTokenId = claims.getId();
				if (!personalAccessTokenManager.isTokenActive(personalAccessTokenId)) {
					return inactiveIntrospectionResponse();
				}
				break;
			case OIDC_ID_TOKEN:
				// ID tokens cannot be "revoked", so there is nothing to check.
				// The parse step above would have thrown an exception if it expired
				break;
			default:
				return inactiveIntrospectionResponse();
		}

		// Check max_age if provided
		// auth_time is stored as seconds since epoch in the JWT
		Number authTimeValue = claims.get(OIDCClaimName.auth_time.name(), Number.class);
		Long authTimeSeconds = authTimeValue != null ? authTimeValue.longValue() : null;

		if (maxAge != null && authTimeSeconds != null) {
			long nowSeconds = clock.currentTimeMillis() / 1000L;
			if (nowSeconds - authTimeSeconds > maxAge) {
				return inactiveIntrospectionResponse();
			}
		} else if (maxAge != null && authTimeSeconds == null) {
			// max_age was requested but auth_time is not available in the token
			// This should never happen, but fail the request since we cannot guarantee the token is still valid
			return inactiveIntrospectionResponse();
		}

		// Build the active response with claims from the JWT
		OAuthTokenIntrospectionResponse response = new OAuthTokenIntrospectionResponse();
		response.setActive(true);
		response.setSub(claims.getSubject());
		response.setAud(claims.getAudience());
		response.setIss(claims.getIssuer());
		response.setJti(claims.getId());
		response.setToken_type(tokenType);

		if (claims.getExpiration() != null) {
			response.setExp(claims.getExpiration().getTime() / 1000L);
		}
		if (claims.getIssuedAt() != null) {
			response.setIat(claims.getIssuedAt().getTime() / 1000L);
		}
		if (authTimeSeconds != null) {
			response.setAuth_time(authTimeSeconds);
		}

		// space-delimited string containing all scopes
		response.setScope(ClaimsJsonUtil.getScopeFromClaims(claims)
				.stream()
				.map(OAuthScope::name)
				.collect(Collectors.joining(" "))
		);

		return response;
	}



	@WriteTransaction
	@Override
	public OIDCTokenResponse generateTokenResponseWithTokenExchange(String subjectToken, String verifiedClientId, String scope) {
		ValidateArgument.required(subjectToken, "Subject Token");
		ValidateArgument.required(verifiedClientId, "OAuth Client ID");

		validateClientVerificationStatus(verifiedClientId);

		Claims subjectTokenClaims;
		try {
			subjectTokenClaims = oidcTokenManager.parseJWT(subjectToken).getBody();
		} catch (IllegalArgumentException | OAuthUnauthenticatedException | JwtException e) {
			throw invalidSubjectToken();
		}

		// A token presented by any client but the one it names is left unconsumed
		if (!TokenType.TASK_RUN_SUBJECT_TOKEN.name().equals(subjectTokenClaims.get(OIDCClaimName.token_type.name(), String.class))
				|| !verifiedClientId.equals(subjectTokenClaims.getAudience())
				|| !verifiedClientId.equals(getClientIdClaim(subjectTokenClaims, ClaimsJsonUtil.MAY_ACT, ClaimsJsonUtil.MAY_ACT_CLIENT_ID))) {
			throw invalidSubjectToken();
		}
		if (!oidcTokenManager.consumeTaskRunSubjectToken(subjectTokenClaims.getId())) {
			throw invalidSubjectToken();
		}

		String ppid = subjectTokenClaims.getSubject();
		Long userId = Long.valueOf(getUserIdFromPPID(ppid, verifiedClientId));
		if (userStatusDao.isDisabled(userId)) {
			throw invalidSubjectToken();
		}

		Long runId = getLongClaim(subjectTokenClaims, ClaimsJsonUtil.SYNAPSE_RUN_ID);
		Long taskId = getLongClaim(subjectTokenClaims, ClaimsJsonUtil.SYNAPSE_TASK_ID);
		// A delete of the registration or of the policy revokes the client's refresh tokens, so it must not miss the one
		// issued here: the shared locks make it wait, and are taken before the run's lock, in the order the deletes take them
		String executorId = taskExecutorDao.getExecutorIdForShare(verifiedClientId).orElseThrow(OpenIDConnectManagerImpl::invalidSubjectToken);
		OAuthClientTokenExchangePolicy policy = exchangePolicyDao.getForShare(verifiedClientId).orElseThrow(OpenIDConnectManagerImpl::invalidSubjectToken);
		TaskRun run = taskRunDao.getForUpdate(runId)
				.filter(r -> (r.getState() == TaskRunState.PENDING || r.getState() == TaskRunState.RUNNING) && userId.toString().equals(r.getRunAs())
						&& r.getTaskId().equals(taskId) && executorId.equals(r.getExecutorId()))
				.orElseThrow(OpenIDConnectManagerImpl::invalidSubjectToken);

		List<OAuthScope> grantedScopes = ClaimsJsonUtil.getScopeFromClaims(subjectTokenClaims);
		// The run-as user may have revoked the client, or the policy changed, since the subject token was minted
		if (!hasExecutorConsent(userId, verifiedClientId, policy)) {
			throw invalidSubjectToken();
		}
		List<OAuthScope> scopes = parseScopeString(scope);
		if (scopes.isEmpty()) {
			scopes = grantedScopes;
		} else if (!grantedScopes.containsAll(scopes)) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_scope);
		}
		// The policy's maxScopes may have shrunk since the subject token was minted
		if (!policy.getMaxScopes().containsAll(scopes)) {
			throw new OAuthBadRequestException(OAuthErrorCode.invalid_scope);
		}

		// The refresh token is created even when the policy disallows refresh, since the run's binding and revocation
		// hang off it
		OAuthRefreshTokenAndMetadata refreshToken = oauthRefreshTokenManager.createRefreshToken(userManager.getUserInfo(userId), verifiedClientId,
				scopes, normalizeClaims(null), null);
		String refreshTokenId = refreshToken.getMetadata().getTokenId();
		if (!taskRunDao.bindRefreshToken(runId, Long.valueOf(refreshTokenId))) {
			throw invalidSubjectToken();
		}

		if (run.getState() == TaskRunState.PENDING) {
			taskRunDao.update(run.setState(TaskRunState.RUNNING));
		}
		taskRunDao.addEvent(new TaskRunEvent().setRunId(runId).setType(TaskRunEventType.TOKEN_EXCHANGED).setPrincipalId(userId.toString()));

		// The exchange starts the run's delegation
		long now = clock.currentTimeMillis();
		long accessTokenLifetimeSeconds = getRunAccessTokenLifetimeSeconds(policy, new Date(now), now);
		String accessToken = oidcTokenManager.createOIDCaccessToken(userId, stackConfiguration.getStackIssuer(), ppid, verifiedClientId, now,
				accessTokenLifetimeSeconds, authDao.getAuthenticatedOn(userId), refreshTokenId, UUID.randomUUID().toString(),
				null, scopes, Collections.emptyMap(), runAccessTokenClaims(verifiedClientId, run));

		return new OIDCTokenResponse()
				.setAccess_token(accessToken)
				.setRefresh_token(Boolean.TRUE.equals(policy.getAllowRefresh()) ? refreshToken.getRefreshToken() : null)
				.setToken_type(TOKEN_TYPE_BEARER)
				.setExpires_in(accessTokenLifetimeSeconds)
				.setIssued_token_type(AuthorizationConstants.OAUTH2_ACCESS_TOKEN_TOKEN_TYPE);
	}

	/*
	 * The same error for every problem with a subject token or its run, so that it never says which check failed
	 */
	private static OAuthBadRequestException invalidSubjectToken() {
		return new OAuthBadRequestException(OAuthErrorCode.invalid_grant, "Invalid subject token.");
	}

	/*
	 * The 'act' claim names the client acting for the user, as per https://www.rfc-editor.org/rfc/rfc8693#section-4.1
	 */
	private static Map<String, Object> runAccessTokenClaims(String clientId, TaskRun run) {
		return Map.of(ClaimsJsonUtil.ACT, Map.of(Claims.SUBJECT, clientId),
				ClaimsJsonUtil.SYNAPSE_TASK_ID, run.getTaskId().toString(),
				ClaimsJsonUtil.SYNAPSE_RUN_ID, run.getRunId().toString());
	}

	@Override
	public String createTaskRunSubjectToken(Long runAsUserId, String executorClientId, Long taskId, Long runId, List<OAuthScope> scopes,
			long lifetimeSeconds, String oauthEndpoint) {
		ValidateArgument.required(runAsUserId, "runAsUserId");
		ValidateArgument.required(executorClientId, "executorClientId");
		ValidateArgument.required(taskId, "taskId");
		ValidateArgument.required(runId, "runId");
		ValidateArgument.required(scopes, "scopes");
		ValidateArgument.required(oauthEndpoint, "oauthEndpoint");
		return oidcTokenManager.createTaskRunSubjectToken(runAsUserId, oauthEndpoint, ppid(runAsUserId.toString(), executorClientId), executorClientId,
				taskId, runId, scopes, lifetimeSeconds);
	}

}
