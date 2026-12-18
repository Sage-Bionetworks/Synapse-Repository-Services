package org.sagebionetworks.repo.manager.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager.getScopeHash;
import static org.sagebionetworks.repo.manager.oauth.claimprovider.GA4GHPassportClaimProvider.VISA_CLAIM_NAME;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS;
import static org.sagebionetworks.repo.model.AuthorizationConstants.DEFAULT_REALM_ID;

import java.security.KeyPair;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.StackEncrypter;
import org.sagebionetworks.manager.util.OAuthPermissionUtils;
import org.sagebionetworks.repo.manager.KeyPairUtil;
import org.sagebionetworks.repo.manager.NotificationManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.UserProfileManager;
import org.sagebionetworks.repo.manager.authentication.PersonalAccessTokenManager;
import org.sagebionetworks.repo.manager.oauth.claimprovider.CompanyClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.EmailClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.EmailVerifiedClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.FamilyNameClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.GA4GHPassportClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.GivenNameClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.OIDCClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.TeamClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.UserIdClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.UserNameClaimProvider;
import org.sagebionetworks.repo.manager.oauth.claimprovider.ValidatedAtClaimProvider;
import org.sagebionetworks.repo.model.AccessApprovalDAO;
import org.sagebionetworks.repo.model.AccessRequirementDAO;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.GroupMembersDAO;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.UserProfile;
import org.sagebionetworks.repo.model.auth.AuthenticationDAO;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthDao;
import org.sagebionetworks.repo.model.auth.TokenType;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunOutcome;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.auth.UserStatusDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskRunDao;
import org.sagebionetworks.repo.model.dao.NotificationEmailDAO;
import org.sagebionetworks.repo.model.oauth.GA4GHByType;
import org.sagebionetworks.repo.model.oauth.GA4GHVisaType;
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
import org.sagebionetworks.repo.model.oauth.OIDCSigningAlgorithm;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.oauth.TokenTypeHint;
import org.sagebionetworks.repo.model.principal.PrincipalAliasDAO;
import org.sagebionetworks.repo.model.verification.VerificationState;
import org.sagebionetworks.repo.model.verification.VerificationStateEnum;
import org.sagebionetworks.repo.model.verification.VerificationSubmission;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.web.ForbiddenException;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.repo.web.OAuthBadRequestException;
import org.sagebionetworks.repo.web.OAuthErrorCode;
import org.sagebionetworks.repo.web.OAuthUnauthenticatedException;
import org.sagebionetworks.securitytools.AESEncryptionUtils;
import org.sagebionetworks.util.Clock;

import com.google.common.collect.ImmutableList;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwt;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
	
@ExtendWith(MockitoExtension.class)
public class OpenIDConnectManagerImplUnitTest {
	private static final String USER_ID = "101";
	private static final Long USER_ID_LONG = Long.parseLong(USER_ID);
	private static final List<String> REDIRCT_URIS = Collections.singletonList("https://client.com/redir");
	private static final String OAUTH_CLIENT_ID = "123";
	private static final String OAUTH_CLIENT_NAME = "Client Name";
	private static final String OAUTH_ENDPOINT = "https://repo-prod.prod.sagebase.org/auth/v1";
	private static final String STACK_ISSUER = "http://localhost:8080/services-repository-develop-SNAPSHOT/auth/v1";
	private static final String EMAIL = "me@domain.com";
	private static final String LAST_NAME = "last-name";
	private static final String FIRST_NAME = "first-name";
	private static final String COMPANY = "company";
	private static final String USER_NAME = "user-name";
	private static final long EXPECTED_ACCESS_TOKEN_EXPIRATION_TIME_SECONDS = ACCESS_TOKEN_EXPIRATION_TIME_SECONDS;
	private static final String ACCESS_REQUIREMENT_ID = "1111";
	private String ppid;

	@Mock
	private StackEncrypter mockStackEncrypter;

	@Mock
	private OAuthClientDao mockOauthClientDao;

	@Mock
	private OAuthDao mockOauthDao;

	@Mock
	private AuthenticationDAO mockAuthDao;

	@Mock
	private PrincipalAliasDAO mockPrincipalAliasDao;
	
	@Mock
	private AccessRequirementDAO mockAccessRequirementDao;
	
	@Mock
	private AccessApprovalDAO mockAccessApprovalDao;

	@Mock
	private OIDCTokenManager oidcTokenManager;

	@Mock
	private OAuthRefreshTokenManager oauthRefreshTokenManager;

	@Mock
	private PersonalAccessTokenManager mockPersonalAccessTokenManager;
	
	@Mock
	private NotificationManager mockNotificationManager;

	@Mock
	private TaskRunDao mockTaskRunDao;

	@Mock
	private UserStatusDao mockUserStatusDao;

	@Mock
	private TaskExecutorDao mockTaskExecutorDao;

	@Mock
	private OAuthClientTokenExchangePolicyDao mockExchangePolicyDao;
	
	@InjectMocks
	private JwtBuilder jwtBuilder;

	@Mock
	private JwtBuilder mockJwtBuilder;

	@InjectMocks
	private OpenIDConnectManagerImpl openIDConnectManagerImpl;
	
	@Mock
	private NotificationEmailDAO mockNotificationEmailDao;
	
	@Mock
	private UserProfileManager mockUserProfileManager;
	
	@Mock
	private GroupMembersDAO mockGroupMembersDAO;

	@Mock
	private UserManager mockUserManager;

	@Mock
	private Jwt<JwsHeader,Claims> mockJWT;

	@Mock
	private Claims mockClaims;

	@Mock
	private Clock mockClock;
	
	@Mock
	private StackConfiguration stackConfiguration;
	
	@InjectMocks
	private EmailClaimProvider mockEmailClaimProvider;

	@InjectMocks
	private FamilyNameClaimProvider mockFamilyNameClaimProvider;

	@InjectMocks
	private CompanyClaimProvider mockCompanyClaimProvider;

	@InjectMocks
	private GivenNameClaimProvider mockGivenNameClaimProvider;

	@InjectMocks
	private UserNameClaimProvider mockUserNameClaimProvider;

	@InjectMocks
	private EmailVerifiedClaimProvider mockEmailVerifiedClaimProvider;

	@InjectMocks
	private UserIdClaimProvider mockUserIdClaimProvider;

	@InjectMocks
	private ValidatedAtClaimProvider mockValidatedAtClaimProvider;

	@InjectMocks
	private TeamClaimProvider mockTeamClaimProvider;

	@InjectMocks
	private GA4GHPassportClaimProvider mockPassportClaimProvider;

	@Captor
	private ArgumentCaptor<Map<OIDCClaimName, Object>> userInfoCaptor;
	
	@Captor
	private ArgumentCaptor<List<OAuthScope>> scopesCaptor;
	
	@Captor
	private ArgumentCaptor<Map<OIDCClaimName, OIDCClaimsRequestDetails>> claimsCaptor;
	
	@Captor
	private ArgumentCaptor<OIDCClaimName> oidcClaimNameCaptor;
	
	@Captor
	private ArgumentCaptor<String> authorizationCodeCaptor;
	
	@Captor
	private ArgumentCaptor<OIDCAuthorizationRequest> authorizationRequestCaptor;
	
	private UserInfo userInfo;
	private UserInfo anonymousUserInfo;
	private Date now;
	private String clientSpecificEncodingSecret;
	private OAuthClient oauthClient;
	private Map<OIDCClaimName, OIDCClaimProvider> mockClaimProviders;
	private UserProfile userProfile;
	private VerificationSubmission verificationSubmission;
	
	@BeforeEach
	public void setUp() throws Exception {
		userInfo = new UserInfo(false, USER_ID_LONG, DEFAULT_REALM_ID, Collections.singleton(USER_ID_LONG));
		userInfo.setRealmAnonymousUserId(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());

		anonymousUserInfo = new UserInfo(false, BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId(), DEFAULT_REALM_ID);
		anonymousUserInfo.setRealmAnonymousUserId(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());
		
		oauthClient = new OAuthClient();
		oauthClient.setClient_name(OAUTH_CLIENT_NAME);
		oauthClient.setVerified(true);
		oauthClient.setClient_id(OAUTH_CLIENT_ID);
		oauthClient.setRedirect_uris(REDIRCT_URIS);
		oauthClient.setUserinfo_signed_response_alg(OIDCSigningAlgorithm.RS256);

		clientSpecificEncodingSecret = AESEncryptionUtils.newSecretKey();
		this.ppid = AESEncryptionUtils.encryptDeterministic(USER_ID, clientSpecificEncodingSecret);
		
		now = new Date();

		// we don't wire up all the claim providers, just a representative sample returning a variety of object types
		mockClaimProviders = new HashMap<OIDCClaimName, OIDCClaimProvider>();

		mockClaimProviders.put(OIDCClaimName.email, mockEmailClaimProvider);
		mockClaimProviders.put(OIDCClaimName.email_verified, mockEmailVerifiedClaimProvider);
		mockClaimProviders.put(OIDCClaimName.userid, mockUserIdClaimProvider);
		mockClaimProviders.put(OIDCClaimName.family_name, mockFamilyNameClaimProvider);
		mockClaimProviders.put(OIDCClaimName.given_name, mockGivenNameClaimProvider);
		mockClaimProviders.put(OIDCClaimName.company, mockCompanyClaimProvider);
		mockClaimProviders.put(OIDCClaimName.user_name, mockUserNameClaimProvider);
		
		userProfile = new UserProfile();
		userProfile.setCompany(COMPANY);
		userProfile.setFirstName(FIRST_NAME);
		userProfile.setLastName(LAST_NAME);

		VerificationState verificationState = new VerificationState();
		verificationState.setState(VerificationStateEnum.APPROVED);
		verificationState.setCreatedOn(now);
		verificationSubmission = new VerificationSubmission();
		verificationSubmission.setStateHistory(Collections.singletonList(verificationState));
		mockClaimProviders.put(OIDCClaimName.validated_at, mockValidatedAtClaimProvider);
		
		mockClaimProviders.put(OIDCClaimName.team, mockTeamClaimProvider);
		
		mockClaimProviders.put(OIDCClaimName.ga4gh_passport_v1, mockPassportClaimProvider);
		
		openIDConnectManagerImpl.setClaimProviders(mockClaimProviders);
	}
	
	@Test
	public void testParseScopeString() throws Exception {
		// method under test (happy case)
		List<OAuthScope> scopes = OpenIDConnectManagerImpl.parseScopeString("openid openid");
		List<OAuthScope> expected = new ArrayList<OAuthScope>();
		expected.add(OAuthScope.openid);
		expected.add(OAuthScope.openid);
		assertEquals(expected, scopes);
		
		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			OpenIDConnectManagerImpl.parseScopeString("openid foo");
		});
		assertEquals(OAuthErrorCode.invalid_scope, ex.getError());
		assertEquals("invalid_scope Unrecognized scope: foo", ex.getMessage());
		
		// what if url encoded?
		// method under test
		scopes = OpenIDConnectManagerImpl.parseScopeString("openid+openid");
		assertEquals(expected, scopes);
		
		// method under test
		scopes = OpenIDConnectManagerImpl.parseScopeString("openid%20openid");
		assertEquals(expected, scopes);
		
	}
	
	@Test
	public void testParseScopeString_Empty() throws Exception {
		assertEquals(Collections.EMPTY_LIST, OpenIDConnectManagerImpl.parseScopeString(null));
		assertEquals(Collections.EMPTY_LIST, OpenIDConnectManagerImpl.parseScopeString(""));
	}
	
	@Test
	public void testValidateAuthenticationRequest() {
		OAuthClient client = new OAuthClient();
		client.setRedirect_uris(REDIRCT_URIS);
		client.setVerified(true);

		OIDCAuthorizationRequest authorizationRequest = new OIDCAuthorizationRequest();
		authorizationRequest.setRedirectUri(REDIRCT_URIS.get(0));
		authorizationRequest.setResponseType(OAuthResponseType.code);
		
		// method under test
		OpenIDConnectManagerImpl.validateAuthenticationRequest(authorizationRequest, client);
	}

	@Test
	public void testValidateAuthenticationRequest_invalidUri() {
		OAuthClient client = new OAuthClient();
		client.setRedirect_uris(REDIRCT_URIS);
		client.setVerified(true);

		OIDCAuthorizationRequest authorizationRequest = new OIDCAuthorizationRequest();
		authorizationRequest.setRedirectUri("some invalid uri");
		authorizationRequest.setResponseType(OAuthResponseType.code);
		
		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			OpenIDConnectManagerImpl.validateAuthenticationRequest(authorizationRequest, client);
		});
		assertEquals(OAuthErrorCode.invalid_redirect_uri, ex.getError());
		assertEquals("invalid_redirect_uri Redirect URI is not a valid url: some invalid uri", ex.getMessage());
	}

	@Test
	public void testValidateAuthenticationRequest_invalidResponseType() {
		OAuthClient client = new OAuthClient();
		client.setRedirect_uris(REDIRCT_URIS);
		client.setVerified(true);

		OIDCAuthorizationRequest authorizationRequest = new OIDCAuthorizationRequest();
		authorizationRequest.setRedirectUri(REDIRCT_URIS.get(0));
		authorizationRequest.setResponseType(null);
		
		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			OpenIDConnectManagerImpl.validateAuthenticationRequest(authorizationRequest, client);
		});
		assertEquals(OAuthErrorCode.invalid_request, ex.getError());
		assertEquals("invalid_request Missing response_type.", ex.getMessage());
	}	

	private static final String NONCE = UUID.randomUUID().toString();
	
	// claimsTag must be 'id_token' or 'userinfo'
	private OIDCAuthorizationRequest createAuthorizationRequest(boolean includeIdTokenClaims, boolean includeUserInfoClaims) {
		OIDCAuthorizationRequest authorizationRequest = new OIDCAuthorizationRequest();
		authorizationRequest.setClientId(OAUTH_CLIENT_ID);
		authorizationRequest.setScope(OAuthScope.openid.name() + " " + OAuthScope.offline_access.name());
		OIDCClaimsRequest claims = new OIDCClaimsRequest();
		if (includeIdTokenClaims) {
			Map<String, OIDCClaimsRequestDetails> idTokenClaims = new HashMap<>();
			for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
				idTokenClaims.put(claimName.name(), null);
			}
			claims.setId_token(idTokenClaims);
		}
		if (includeUserInfoClaims) {
			Map<String, OIDCClaimsRequestDetails> userInfoClaims = new HashMap<>();
			for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
				userInfoClaims.put(claimName.name(), null);
			}
			claims.setUserinfo(userInfoClaims);
		}
		authorizationRequest.setClaims(claims);
		authorizationRequest.setResponseType(OAuthResponseType.code);
		authorizationRequest.setRedirectUri(REDIRCT_URIS.get(0));
		authorizationRequest.setNonce(NONCE);
		return authorizationRequest;
	}
	
	private OIDCAuthorizationRequest createAuthorizationRequest() {
		return createAuthorizationRequest(false, false);
	}
		
	@Test
	public void testGetAuthenticationRequestDescription_HappyCase_IdTokenClaims() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		boolean includeIdToken = true;
		boolean includeUserInfo = false;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);
		OIDCAuthorizationRequestDescription description = 
				// method under test
				openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		assertEquals(OAUTH_CLIENT_ID, description.getClientId());
		assertEquals(REDIRCT_URIS.get(0), description.getRedirect_uri());
		Set<String> expectedScope = new HashSet<String>();
		expectedScope.add(OAuthPermissionUtils.scopeDescription(OAuthScope.offline_access));
		for (OIDCClaimProvider provider : mockClaimProviders.values()) {
			expectedScope.add(provider.getDescription());
		}
		// Note, we compare sets, not lists, since we don't enforce order
		assertEquals(expectedScope, new HashSet<String>(description.getScope()));
	}

	@Test
	public void testGetAuthenticationRequestDescription_HappyCase_UserInfoClaims() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		boolean includeIdToken = false;
		boolean includeUserInfo = true;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);
		OIDCAuthorizationRequestDescription description = 
				// method under test
				openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		assertEquals(OAUTH_CLIENT_ID, description.getClientId());
		assertEquals(REDIRCT_URIS.get(0), description.getRedirect_uri());
		Set<String> expectedScope = new HashSet<String>();
		expectedScope.add(OAuthPermissionUtils.scopeDescription(OAuthScope.offline_access));
		for (OIDCClaimProvider provider : mockClaimProviders.values()) {
			expectedScope.add(provider.getDescription());
		}
		// Note, we compare sets, not lists, since we don't enforce order
		assertEquals(expectedScope, new HashSet<String>(description.getScope()));
	}

	@Test
	public void testGetAuthenticationRequestDescription_NoOAuthScope() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setScope(null);
		OIDCAuthorizationRequestDescription description = 
				// method under test
				openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		assertEquals(OAUTH_CLIENT_ID, description.getClientId());
		assertEquals(REDIRCT_URIS.get(0), description.getRedirect_uri());
		// Note, we compare sets, not lists, since we don't enforce order
		assertTrue(description.getScope().isEmpty());
	}

	@Test
	public void testGetAuthenticationRequestDescription_MissingOrInvalidClientId() {
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setClientId("42");
		when(mockOauthClientDao.getOAuthClient("42")).thenThrow(new NotFoundException(""));

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, ()->{
				openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		});
		assertEquals(OAuthErrorCode.invalid_client, ex.getError());
		assertEquals("invalid_client Invalid OAuth Client ID: 42", ex.getMessage());
		
		authorizationRequest.setClientId(null);
		
		assertThrows(IllegalArgumentException.class, () -> {
			// method under test
			openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		});

	}

	@Test
	public void testGetAuthenticationRequestDescription_BadRedirectURI() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setRedirectUri("some other redir uri");

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		});
		assertEquals(OAuthErrorCode.invalid_redirect_uri, ex.getError());
		assertEquals("invalid_redirect_uri Redirect URI is not a valid url: some other redir uri", ex.getMessage());
	}
	
	@Test
	public void testGetAuthenticationRequestDescription_UnverifiedClient() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(false);

		boolean includeIdToken = false;
		boolean includeUserInfo = true;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);
		
		OAuthClientNotVerifiedException ex =  assertThrows(OAuthClientNotVerifiedException.class, () -> {
			// method under test
			openIDConnectManagerImpl.getAuthenticationRequestDescription(authorizationRequest);
		});
		
		assertEquals("The OAuth client (" + OAUTH_CLIENT_ID + ") is not verified.", ex.getMessage());

	}
	
	@Test
	public void tesHasUserGrantedConsent_NoConsentOrExpired() throws Exception {
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		
		String scopeHash = getScopeHash(authorizationRequest);
		
		long now = System.currentTimeMillis();
		Date threshold = new Date(now-365L*24L*3600L*1000L);
		when(mockClock.currentTimeMillis()).thenReturn(now);

		when(mockOauthDao.lookupAuthorizationConsent(eq(userInfo.getId()), 
				eq(Long.valueOf(OAUTH_CLIENT_ID)), 
				eq(scopeHash), eq(threshold))).thenReturn(false);

		// method under test
		boolean result = openIDConnectManagerImpl.hasUserGrantedConsent(userInfo, authorizationRequest);
		
		verify(mockOauthDao).lookupAuthorizationConsent(eq(userInfo.getId()), 
				eq(Long.valueOf(OAUTH_CLIENT_ID)), 
				eq(scopeHash), eq(threshold));
		
		assertFalse(result);
	}

	@Test
	public void tesHasUserGrantedConsent_Granted() throws Exception {
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		
		String scopeHash = getScopeHash(authorizationRequest);
		
		long now = System.currentTimeMillis();
		Date threshold = new Date(now-365L*24L*3600L*1000L);
		when(mockClock.currentTimeMillis()).thenReturn(now);

		when(mockOauthDao.lookupAuthorizationConsent(eq(userInfo.getId()), 
				eq(Long.valueOf(OAUTH_CLIENT_ID)), 
				eq(scopeHash), eq(threshold))).thenReturn(true);

		// method under test
		boolean result = openIDConnectManagerImpl.hasUserGrantedConsent(userInfo, authorizationRequest);
		
		verify(mockOauthDao).lookupAuthorizationConsent(eq(userInfo.getId()), 
				eq(Long.valueOf(OAUTH_CLIENT_ID)), 
				eq(scopeHash), eq(threshold));
		
		assertTrue(result);
	}

	@Test
	public void testAuthorizeClientRecordsIdentityProviderOnTheAuthorizationCode() throws Exception {
		// An authorization code is a UUID and cannot carry this itself, so it has to be recorded on the
		// request persisted against the code, for the token endpoint to read at redemption.
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.now()).thenReturn(new Date());
		when(mockOauthDao.lookupAuthorizationConsent(any(), any(), any(), any())).thenReturn(true);

		// method under test
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.ORCID));
		openIDConnectManagerImpl.authorizeClient(userInfo, createAuthorizationRequest());

		verify(mockOauthDao).createAuthorizationCode(authorizationCodeCaptor.capture(), authorizationRequestCaptor.capture());
		assertEquals(IdentityProviderName.ORCID, authorizationRequestCaptor.getValue().getIdentityProviderName());
	}

	@Test
	public void testAuthorizeClient() throws Exception {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.now()).thenReturn(new Date());
		when(mockOauthDao.lookupAuthorizationConsent(any(), any(), any(), any())).thenReturn(false);
		
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();

		// method under test
		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();
		assertNotNull(code);
		
		verify(mockOauthDao).createAuthorizationCode(authorizationCodeCaptor.capture(), authorizationRequestCaptor.capture());
		assertEquals(code, authorizationCodeCaptor.getValue());
				
		OIDCAuthorizationRequest capturedAuthRequest = authorizationRequestCaptor.getValue();
		
		// make sure authorizedAt was set
		assertNotNull(capturedAuthRequest.getAuthorizedAt());
		
		// if we update the original request with the fields set by the server, it should match the captured value
		authorizationRequest.setUserId(USER_ID);
		authorizationRequest.setAuthorizedAt(capturedAuthRequest.getAuthorizedAt());
		authorizationRequest.setAuthenticatedAt(now);
		assertEquals(authorizationRequest, capturedAuthRequest);
		
		verify(mockNotificationManager).sendTemplatedNotification(userInfo, "message/OAuthClientAuthorizedNotification.html.vtl", "OAuth Client Authorized", 
			Map.of("clientName", OAUTH_CLIENT_NAME, "permissions", List.of("To access the resources authorized here when you are not logged in, until you revoke access from this application."))
		);
		
	}
	
	@Test
	public void testAuthorizeClientWithExistingUserConsent() throws Exception {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.now()).thenReturn(new Date());
		when(mockOauthDao.lookupAuthorizationConsent(any(), any(), any(), any())).thenReturn(true);
		
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();

		// method under test
		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();
		assertNotNull(code);
		
		verify(mockOauthDao).createAuthorizationCode(authorizationCodeCaptor.capture(), authorizationRequestCaptor.capture());
		assertEquals(code, authorizationCodeCaptor.getValue());
				
		OIDCAuthorizationRequest capturedAuthRequest = authorizationRequestCaptor.getValue();
		
		// make sure authorizedAt was set
		assertNotNull(capturedAuthRequest.getAuthorizedAt());
		
		// if we update the original request with the fields set by the server, it should match the captured value
		authorizationRequest.setUserId(USER_ID);
		authorizationRequest.setAuthorizedAt(capturedAuthRequest.getAuthorizedAt());
		authorizationRequest.setAuthenticatedAt(now);
		assertEquals(authorizationRequest, capturedAuthRequest);
		
		verifyNoMoreInteractions(mockNotificationManager);
		
	}

	@Test
	public void testAuthorizeClient_anonynmous() throws Exception {
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();

		assertThrows(OAuthUnauthenticatedException.class, () -> {
			// method under test
			openIDConnectManagerImpl.authorizeClient(anonymousUserInfo, authorizationRequest);
		});
		
		verifyNoMoreInteractions(mockNotificationManager);
	}

	@Test
	public void testAuthorizeClient_InvalidClientId() {
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setClientId("42");
		when(mockOauthClientDao.getOAuthClient("42")).thenThrow(new NotFoundException(""));

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		});
		assertEquals(OAuthErrorCode.invalid_client, ex.getError());
		assertEquals("invalid_client Invalid OAuth Client ID: 42", ex.getMessage());
		
		verifyNoMoreInteractions(mockNotificationManager);
	}

	@Test
	public void testAuthorizeClient_unverified() throws Exception {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(false);

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();

		assertThrows(OAuthClientNotVerifiedException.class, () -> {
			// method under test
			openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		});
		
		verify(mockOauthClientDao).isOauthClientVerified(OAUTH_CLIENT_ID);
		
		verifyNoMoreInteractions(mockNotificationManager);
	}
	
	@Test
	public void testAuthorizeClientInvalidRedirURI() throws Exception {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setRedirectUri("http://unregistered_uri.com");

		// method under test
		OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, ()-> {
			openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		});
		
		assertEquals(OAuthErrorCode.invalid_redirect_uri, e.getError());
		
		verifyNoMoreInteractions(mockNotificationManager);
	}

	@Test
	public void testPPID() {
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);

		// method under test
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		assertEquals(USER_ID, AESEncryptionUtils.decryptDeterministic(ppid, clientSpecificEncodingSecret));
	}

	@Test
	public void testPPIDForSynapse() {
		// method under test
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID);
		assertEquals(USER_ID, ppid);
	}

	@Test
	public void testGetUserIdFromPPID() {
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);

		// method under test		
		assertEquals(USER_ID, openIDConnectManagerImpl.getUserIdFromPPID(ppid, OAUTH_CLIENT_ID));
	}

	@Test
	public void testGetUserIdFromPPIDForSynapse() {
		// method under test		
		assertEquals(USER_ID, openIDConnectManagerImpl.getUserIdFromPPID(USER_ID, AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID));
	}
	
	@Test
	public void testGetUserInfo_internal() {
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockGroupMembersDAO.filterUserGroups(eq(USER_ID), (List<String>)any())).thenReturn(Collections.singletonList("101"));
		
		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		oidcClaims.put(OIDCClaimName.email, null);
		oidcClaims.put(OIDCClaimName.email_verified, null);
		oidcClaims.put(OIDCClaimName.userid, null);
		oidcClaims.put(OIDCClaimName.validated_at, null);
		OIDCClaimsRequestDetails teamRequest = new OIDCClaimsRequestDetails();
		teamRequest.setValues(ImmutableList.of("101", "102"));
		oidcClaims.put(OIDCClaimName.team, teamRequest);
		
		// method under test
		Map<OIDCClaimName, Object> result=openIDConnectManagerImpl.getUserInfo(USER_ID, ppid, Collections.singletonList(OAuthScope.openid), oidcClaims, OAUTH_ENDPOINT);

		assertEquals(EMAIL, result.get(OIDCClaimName.email));
		assertTrue((Boolean)result.get(OIDCClaimName.email_verified));
		assertEquals(USER_ID, result.get(OIDCClaimName.userid));
		assertEquals(new Long(now.getTime()/1000L), (Long)result.get(OIDCClaimName.validated_at));
		assertEquals(Collections.singletonList("101"), result.get(OIDCClaimName.team));
	}

	@Test
	public void testGetUserInfo_internal_email_and_profile_scope() {
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		
		// no claims (empty map)
		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		List<OAuthScope> scopes = Arrays.asList(OAuthScope.openid, OAuthScope.email, OAuthScope.profile);
		
		// method under test
		Map<OIDCClaimName, Object> result=openIDConnectManagerImpl.getUserInfo(USER_ID, ppid, scopes, oidcClaims, OAUTH_ENDPOINT);

		assertEquals(EMAIL, result.get(OIDCClaimName.email));
		assertTrue((Boolean)result.get(OIDCClaimName.email_verified));
		
		assertEquals(LAST_NAME, result.get(OIDCClaimName.family_name));
		assertEquals(FIRST_NAME, result.get(OIDCClaimName.given_name));
		assertEquals(COMPANY, result.get(OIDCClaimName.company));
		assertEquals(USER_NAME, result.get(OIDCClaimName.user_name));
	}

	// make sure we correctly handle when information is unavailable
	@Test
	public void testGetUserInfo_internal_missing_info() {
		VerificationSubmission verificationSubmission = new VerificationSubmission();
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		when(mockGroupMembersDAO.filterUserGroups(eq(USER_ID), (List<String>)any())).thenReturn(Collections.EMPTY_LIST);

		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		oidcClaims.put(OIDCClaimName.validated_at, null);
		OIDCClaimsRequestDetails teamRequest = new OIDCClaimsRequestDetails();
		teamRequest.setValues(ImmutableList.of("101", "102"));
		oidcClaims.put(OIDCClaimName.team, teamRequest);
		
		// method under test
		Map<OIDCClaimName, Object> result=openIDConnectManagerImpl.getUserInfo(USER_ID, ppid, Collections.singletonList(OAuthScope.openid), oidcClaims, OAUTH_ENDPOINT);

		assertFalse(result.containsKey(OIDCClaimName.validated_at));
		assertEquals(Collections.EMPTY_LIST, result.get(OIDCClaimName.team));
	}

	@Test
	public void testGetUserInfo_internal_noOpenIDScope() {
		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		Map<OIDCClaimName, String> result=openIDConnectManagerImpl.getUserInfo(USER_ID, ppid, Collections.EMPTY_LIST, oidcClaims, OAUTH_ENDPOINT);
		assertTrue(result.isEmpty());
	}

	@Test
	public void testGetTokenResponseWithAuthorizationCode() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockClock.now()).thenReturn(new Date());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		when(mockUserManager.getUserInfo(USER_ID_LONG)).thenReturn(userInfo);

		boolean includeIdToken = true;
		boolean includeUserInfo = true;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);
		when(mockOauthDao.redeemAuthorizationCode(anyString())).thenReturn(authorizationRequest);

		// The provider recorded against the code must reach every token issued when the code is redeemed
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.ORCID));
		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();

		String expectedIdToken = "ID-TOKEN";
		when(oidcTokenManager.createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				eq(NONCE), eq(now), anyString(), eq(IdentityProviderName.ORCID), userInfoCaptor.capture())).thenReturn(expectedIdToken);

		OAuthRefreshTokenAndMetadata expectedRefreshTokenAndId = new OAuthRefreshTokenAndMetadata();
		OAuthRefreshTokenInformation expectedMetadata = new OAuthRefreshTokenInformation();
		expectedMetadata.setTokenId("REFRESH-TOKEN-ID");
		expectedRefreshTokenAndId.setRefreshToken("REFRESH-TOKEN");
		expectedRefreshTokenAndId.setMetadata(expectedMetadata);
		when(oauthRefreshTokenManager.createRefreshToken(eq(userInfo), eq(OAUTH_CLIENT_ID), any(), any(), eq(IdentityProviderName.ORCID))).thenReturn(expectedRefreshTokenAndId);

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), eq(IdentityProviderName.ORCID), scopesCaptor.capture(), claimsCaptor.capture())).thenReturn(expectedAccessToken);

		// elsewhere we test that we correctly build up the requested user-info
		// here we just spot check a few fields to make sure everything's wired up

		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);

		verify(mockOauthDao).redeemAuthorizationCode(authorizationCodeCaptor.capture());
		assertEquals(code, authorizationCodeCaptor.getValue());
		
		// verifying the mock token indirectly verifies all param's were correctly passed to oidcTokenHelper.createOIDCIdToken()
		assertEquals(expectedIdToken, tokenResponse.getId_token());
		// just spot check a few fields to make sure everything's wired up
		Map<OIDCClaimName, Object> userInfo = userInfoCaptor.getValue();
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));

		assertEquals(expectedAccessToken, tokenResponse.getAccess_token());
		assertEquals(Arrays.asList(OAuthScope.openid, OAuthScope.offline_access), scopesCaptor.getValue());
		for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
			assertTrue(claimsCaptor.getValue().containsKey(claimName));
			assertNull(claimsCaptor.getValue().get(claimName));
		}

		assertEquals(expectedRefreshTokenAndId.getRefreshToken(), tokenResponse.getRefresh_token());

		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), eq(IdentityProviderName.ORCID), any(), any());

	}

	@Test
	public void testGetTokenResponseWithAuthorizationCode_noRefreshToken() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockClock.now()).thenReturn(new Date());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		
		boolean includeIdToken = true;
		boolean includeUserInfo = true;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);
		// Remove the offline_access scope, which will prevent a refresh token from being issued
		authorizationRequest.setScope(OAuthScope.openid.name());

		when(mockOauthDao.redeemAuthorizationCode(anyString())).thenReturn(authorizationRequest);

		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();

		String expectedIdToken = "ID-TOKEN";
		when(oidcTokenManager.createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				eq(NONCE), eq(now), anyString(), any(), userInfoCaptor.capture())).thenReturn(expectedIdToken);

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), isNull(), anyString(), any(), scopesCaptor.capture(), claimsCaptor.capture())).thenReturn(expectedAccessToken);
		
		// elsewhere we test that we correctly build up the requested user-info
		// here we just spot check a few fields to make sure everything's wired up

		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		
		verify(mockOauthDao).redeemAuthorizationCode(authorizationCodeCaptor.capture());
		assertEquals(code, authorizationCodeCaptor.getValue());
		
		// verifying the mock token indirectly verifies all param's were correctly passed to oidcTokenHelper.createOIDCIdToken()
		assertEquals(expectedIdToken, tokenResponse.getId_token());
		// just spot check a few fields to make sure everything's wired up
		Map<OIDCClaimName, Object> userInfo = userInfoCaptor.getValue();
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));

		assertEquals(expectedAccessToken, tokenResponse.getAccess_token());
		assertEquals(Collections.singletonList(OAuthScope.openid), scopesCaptor.getValue());
		for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
			assertTrue(claimsCaptor.getValue().containsKey(claimName));
			assertNull(claimsCaptor.getValue().get(claimName));
		}

		assertEquals("Bearer", tokenResponse.getToken_type());
		assertEquals(EXPECTED_ACCESS_TOKEN_EXPIRATION_TIME_SECONDS, tokenResponse.getExpires_in());

		verify(oauthRefreshTokenManager, never()).createRefreshToken(any(), any(), any(), any(), any());
		assertNull(tokenResponse.getRefresh_token());
		
		verify(oidcTokenManager).createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				eq(NONCE), eq(now), anyString(), any(), any());

		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), isNull(), anyString(), any(), any(), any());

	}
	
	@Test
	public void testGetTokenResponseWithAuthorizationCode_invalidAuthCode() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		String invalidAuthCode = "some invalid code";
		
		when(mockOauthDao.redeemAuthorizationCode(invalidAuthCode)).thenThrow(new NotFoundException(""));

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(invalidAuthCode, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		});
		assertEquals(OAuthErrorCode.invalid_grant, ex.getError());
	}

	@Test
	public void testGetTokenResponseWithAuthorizationCode_expiredAuthCode() throws Exception {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		// let's doctor the authorization time stamp to be long ago
		when(mockClock.now()).thenReturn(new Date(System.currentTimeMillis()-100000L));
		
		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		when(mockOauthDao.redeemAuthorizationCode(anyString())).thenReturn(authorizationRequest);

		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		
		String code = authResponse.getAccess_code();

		// now let's return the clock to normal, making the token expire
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		});
		assertEquals(OAuthErrorCode.invalid_grant, ex.getError());
		assertEquals("invalid_grant Authorization code has expired.", ex.getMessage());
	}

	@Test
	public void testGetTokenResponseWithAuthorizationCode_mismatchRedirectURI() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockClock.now()).thenReturn(new Date());

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		when(mockOauthDao.redeemAuthorizationCode(anyString())).thenReturn(authorizationRequest);

		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);

		OAuthBadRequestException ex = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(authResponse.getAccess_code(), OAUTH_CLIENT_ID, "wrong redirect uri", OAUTH_ENDPOINT);
		});
		assertEquals(OAuthErrorCode.invalid_grant, ex.getError());
		assertEquals("invalid_grant URI mismatch: https://client.com/redir vs. wrong redirect uri", ex.getMessage());
	}
	
	@Test
	public void testGetTokenResponseWithAuthorizationCode_noOpenIdScope() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockClock.now()).thenReturn(new Date());

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest();
		authorizationRequest.setScope(null); // omit the 'openid' scope.  This should suppress the idToken
		when(mockOauthDao.redeemAuthorizationCode(anyString())).thenReturn(authorizationRequest);

		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), anyString(), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), isNull(), anyString(), any(), (List<OAuthScope>)any(), (Map<OIDCClaimName, OIDCClaimsRequestDetails>)any())).thenReturn(expectedAccessToken);
		
		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		
		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), anyString(), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(now), isNull(), anyString(), any(), (List<OAuthScope>)any(), (Map<OIDCClaimName, OIDCClaimsRequestDetails>)any());

		verify(oidcTokenManager, never()).
			createOIDCIdToken(anyString(), anyString(), anyString(), anyLong(), anyString(), (Date)any(), anyString(), any(), (Map)any());
		
		assertNull(tokenResponse.getId_token());

		assertNotNull(tokenResponse.getAccess_token());
	}
	
	@Test
	public void testGetTokenResponseWithAuthorizationCode_clientUnverified() {
		String code = "Some code";
		
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(false);
		
		assertThrows(OAuthClientNotVerifiedException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, OAUTH_CLIENT_ID, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		});
		
		verify(mockOauthClientDao).isOauthClientVerified(OAUTH_CLIENT_ID);
	}

	@Test
	public void testGetTokenResponseWithAuthorizationCode_mismatchedClient() {
		String otherClientId = "456"; // client id in auth code does not match the one making the request

		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.isOauthClientVerified(otherClientId)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(otherClientId)).thenReturn(clientSpecificEncodingSecret);

		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockClock.now()).thenReturn(new Date());

		boolean includeIdToken = true;
		boolean includeUserInfo = true;

		OIDCAuthorizationRequest authorizationRequest = createAuthorizationRequest(includeIdToken, includeUserInfo);

		OAuthAuthorizationResponse authResponse = openIDConnectManagerImpl.authorizeClient(userInfo, authorizationRequest);
		String code = authResponse.getAccess_code();

		when(mockOauthDao.redeemAuthorizationCode(code)).thenReturn(authorizationRequest);
				
 		OAuthBadRequestException e  = assertThrows(OAuthBadRequestException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithAuthorizationCode(code, otherClientId, REDIRCT_URIS.get(0), OAUTH_ENDPOINT);
		});
		
		assertEquals(OAuthErrorCode.invalid_grant, e.getError());
	}

	private OAuthRefreshTokenAndMetadata createRotatedToken() {
		OAuthRefreshTokenAndMetadata refreshToken = new OAuthRefreshTokenAndMetadata();
		refreshToken.setRefreshToken("new refresh token");
		refreshToken.setMetadata(new OAuthRefreshTokenInformation());
		refreshToken.getMetadata().setTokenId("1234567");
		refreshToken.getMetadata().setClientId(OAUTH_CLIENT_ID);
		refreshToken.getMetadata().setPrincipalId(USER_ID);
		refreshToken.getMetadata().setScopes(Arrays.asList(OAuthScope.openid, OAuthScope.offline_access));
		OIDCClaimsRequest grantedClaims = new OIDCClaimsRequest();
		Map<String, OIDCClaimsRequestDetails> claimsMap = new HashMap<>();
		for (OIDCClaimName claim : mockClaimProviders.keySet()) {
			claimsMap.put(claim.name(), null);
		}
		grantedClaims.setUserinfo(claimsMap);
		grantedClaims.setId_token(claimsMap);
		refreshToken.getMetadata().setClaims(grantedClaims);
		return refreshToken;
	}

	@Test
	public void testGetTokenResponseWithRefreshToken_clientUnverified() {
		String refreshToken = "some-refresh-token";

		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(false);

		assertThrows(OAuthClientNotVerifiedException.class, () -> {
			// method under test
			openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, null, OAUTH_ENDPOINT);
		});

		verify(mockOauthClientDao).isOauthClientVerified(OAUTH_CLIENT_ID);
	}


	@Test
	public void testGetTokenResponseWithRefreshToken() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		Date authenticationTime = new Date(now.getTime()-1000L*3600*24*7); // we logged in a week ago
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(authenticationTime);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);

		// This will be the new token and metadata
		OAuthRefreshTokenAndMetadata expectedRefreshTokenAndId = createRotatedToken();
		Date initalAuthzOn = new Date(System.currentTimeMillis() - 1000 * 60 * 60 * 24);
		expectedRefreshTokenAndId.getMetadata().setAuthorizedOn(initalAuthzOn);
		// The provider recorded on the refresh token must reach the tokens issued from it
		expectedRefreshTokenAndId.getMetadata().setIdentityProviderName(IdentityProviderName.ORCID);

		String refreshToken = "pre-generated refresh token";
		when(oauthRefreshTokenManager.rotateRefreshToken(refreshToken)).thenReturn(expectedRefreshTokenAndId);


		String expectedIdToken = "ID-TOKEN";
		when(oidcTokenManager.createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				isNull(), eq(authenticationTime), anyString(), eq(IdentityProviderName.ORCID), userInfoCaptor.capture())).thenReturn(expectedIdToken);

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), eq(IdentityProviderName.ORCID), scopesCaptor.capture(), claimsCaptor.capture(),
				eq(Collections.emptyMap()))).thenReturn(expectedAccessToken);

		String scope = "openid offline_access";
		// elsewhere we test that we correctly build up the requested user-info
		// here we just spot check a few fields to make sure everything's wired up

		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, scope, OAUTH_ENDPOINT);

		// verifying the mock token indirectly verifies all param's were correctly passed to oidcTokenHelper.createOIDCIdToken()
		assertEquals(expectedIdToken, tokenResponse.getId_token());

		// just spot check a few fields to make sure everything's wired up
		Map<OIDCClaimName, Object> userInfo = userInfoCaptor.getValue();
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));

		assertEquals(expectedAccessToken, tokenResponse.getAccess_token());
		assertEquals(Arrays.asList(OAuthScope.openid, OAuthScope.offline_access), scopesCaptor.getValue());
		for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
			assertTrue(claimsCaptor.getValue().containsKey(claimName));
			assertNull(claimsCaptor.getValue().get(claimName));
		}

		assertEquals(expectedRefreshTokenAndId.getRefreshToken(), tokenResponse.getRefresh_token());
		assertEquals("Bearer", tokenResponse.getToken_type());
		assertEquals(EXPECTED_ACCESS_TOKEN_EXPIRATION_TIME_SECONDS, tokenResponse.getExpires_in());

		verify(oidcTokenManager).createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				isNull(), eq(authenticationTime), anyString(), eq(IdentityProviderName.ORCID), any());

		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), eq(IdentityProviderName.ORCID), any(), any(),
				eq(Collections.emptyMap()));
	}


	@Test
	public void testGetTokenResponseWithRefreshToken_invalidOrExpiredRefreshToken() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		// Just check that the IllegalArgumentException passes through
		String refreshToken = "some-refresh-token";
		when(oauthRefreshTokenManager.rotateRefreshToken(refreshToken)).thenThrow(new IllegalArgumentException());
		// Call under test
		assertThrows(IllegalArgumentException.class, () ->
				openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, "offline_access", OAUTH_ENDPOINT));
	}

	@Test
	public void testGetTokenResponseWithRefreshToken_exceedingScope() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);

		// This will be the new token and metadata
		OAuthRefreshTokenAndMetadata expectedRefreshTokenAndId = createRotatedToken();

		String refreshToken = "pre-generated refresh token";
		when(oauthRefreshTokenManager.rotateRefreshToken(refreshToken)).thenReturn(expectedRefreshTokenAndId);

		String scope = "openid offline_access authorize"; // Authorize was not previously granted

		// method under test
		OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, scope, OAUTH_ENDPOINT));
		assertEquals(OAuthErrorCode.invalid_scope, e.getError());
	}

	@Test
	public void testGetTokenResponseWithRefreshToken_noOpenIdScope() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		Date authenticationTime = new Date(now.getTime()-1000L*3600*24*7); // we logged in a week ago
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(authenticationTime);

		// This will be the new token and metadata
		OAuthRefreshTokenAndMetadata expectedRefreshTokenAndId = createRotatedToken();
		Date initalAuthzOn = new Date(System.currentTimeMillis() - 1000 * 60 * 60 * 24);
		expectedRefreshTokenAndId.getMetadata().setAuthorizedOn(initalAuthzOn);


		String refreshToken = "pre-generated refresh token";
		when(oauthRefreshTokenManager.rotateRefreshToken(refreshToken)).thenReturn(expectedRefreshTokenAndId);

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), 
				anyString(), any(), scopesCaptor.capture(), claimsCaptor.capture(), eq(Collections.emptyMap()))).thenReturn(expectedAccessToken);

		String scope = "offline_access"; // Do not request openid!
		// elsewhere we test that we correctly build up the requested user-info
		// here we just spot check a few fields to make sure everything's wired up

		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, scope, OAUTH_ENDPOINT);

		// verifying the mock token indirectly verifies all param's were correctly passed to oidcTokenHelper.createOIDCIdToken()
		assertNull(tokenResponse.getId_token());

		assertEquals(expectedAccessToken, tokenResponse.getAccess_token());
		assertEquals(Collections.singletonList(OAuthScope.offline_access), scopesCaptor.getValue());
		assertEquals(expectedRefreshTokenAndId.getRefreshToken(), tokenResponse.getRefresh_token());
		
		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), 
				anyString(), any(), any(), any(), eq(Collections.emptyMap()));
	}

	@Test
	public void testGetTokenResponseWithRefreshToken_nullOrEmptyScope() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockUserProfileManager.getCurrentVerificationSubmission(USER_ID_LONG)).thenReturn(verificationSubmission);
		Date authenticationTime = new Date(now.getTime()-1000L*3600*24*7); // we logged in a week ago
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(authenticationTime);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);

		// This will be the new token and metadata
		OAuthRefreshTokenAndMetadata expectedRefreshTokenAndId = createRotatedToken();
		Date initalAuthzOn = new Date(System.currentTimeMillis() - 1000 * 60 * 60 * 24);
		expectedRefreshTokenAndId.getMetadata().setAuthorizedOn(initalAuthzOn);


		String refreshToken = "pre-generated refresh token";
		when(oauthRefreshTokenManager.rotateRefreshToken(refreshToken)).thenReturn(expectedRefreshTokenAndId);


		String expectedIdToken = "ID-TOKEN";
		when(oidcTokenManager.createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				isNull(), eq(authenticationTime), anyString(), any(), userInfoCaptor.capture())).thenReturn(expectedIdToken);

		String expectedAccessToken = "ACCESS-TOKEN";
		when(oidcTokenManager.createOIDCaccessToken(any(), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), any(), scopesCaptor.capture(), claimsCaptor.capture(),
				eq(Collections.emptyMap()))).thenReturn(expectedAccessToken);

		String scope = null; // Null scope = all previously granted scopes
		// elsewhere we test that we correctly build up the requested user-info
		// here we just spot check a few fields to make sure everything's wired up

		// method under test
		OIDCTokenResponse tokenResponse = openIDConnectManagerImpl.generateTokenResponseWithRefreshToken(refreshToken, OAUTH_CLIENT_ID, scope, OAUTH_ENDPOINT);

		// verifying the mock token indirectly verifies all param's were correctly passed to oidcTokenHelper.createOIDCIdToken()
		assertEquals(expectedIdToken, tokenResponse.getId_token());

		// just spot check a few fields to make sure everything's wired up
		Map<OIDCClaimName, Object> userInfo = userInfoCaptor.getValue();
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));

		assertEquals(expectedAccessToken, tokenResponse.getAccess_token());
		assertEquals(Arrays.asList(OAuthScope.openid, OAuthScope.offline_access), scopesCaptor.getValue());
		for (OIDCClaimName claimName : mockClaimProviders.keySet()) {
			assertTrue(claimsCaptor.getValue().containsKey(claimName));
			assertNull(claimsCaptor.getValue().get(claimName));
		}

		assertEquals(expectedRefreshTokenAndId.getRefreshToken(), tokenResponse.getRefresh_token());
		
		verify(oidcTokenManager).createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				isNull(), eq(authenticationTime), anyString(), any(), any());
		
		verify(oidcTokenManager).createOIDCaccessToken(eq(USER_ID_LONG), eq(OAUTH_ENDPOINT), eq(ppid), eq(OAUTH_CLIENT_ID), anyLong(), anyLong(),
				eq(authenticationTime), eq(expectedRefreshTokenAndId.getMetadata().getTokenId()), anyString(), any(), any(), any(),
				eq(Collections.emptyMap()));
	}
	
	private static final String ACCESS_TOKEN = "access token";

	private Claims mockAccessToken(String oAuthClientId) {
		when(oidcTokenManager.parseJWT(ACCESS_TOKEN)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setAudience(oAuthClientId);
		String ppid;
		if (AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID.equals(oAuthClientId)) {
			ppid = USER_ID;
		} else {
			ppid = AESEncryptionUtils.encryptDeterministic(USER_ID, clientSpecificEncodingSecret);
		
		}
		claims.setSubject(ppid);
		List<OAuthScope> scopes = Arrays.asList(OAuthScope.values());
		Map<OIDCClaimName, OIDCClaimsRequestDetails> oidcClaims = new HashMap<OIDCClaimName, OIDCClaimsRequestDetails>();
		oidcClaims.put(OIDCClaimName.userid, null);
		oidcClaims.put(OIDCClaimName.email, null);
		oidcClaims.put(OIDCClaimName.email_verified, null);
		OIDCClaimsRequestDetails passportDetails = new OIDCClaimsRequestDetails();
		passportDetails.setValue("https://synapse/accessRequirement/"+ACCESS_REQUIREMENT_ID);
		oidcClaims.put(OIDCClaimName.ga4gh_passport_v1, passportDetails);
		ClaimsJsonUtil.addAccessClaims(scopes, oidcClaims, claims);
		when(mockJWT.getBody()).thenReturn(claims);
		return claims;
	}
	
	@Test
	public void testGetUserInfoAsMap() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		mockAccessToken(OAUTH_CLIENT_ID);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		
		when(mockAccessApprovalDao.getRequirementsUserHasApprovals(eq(USER_ID), any())).thenReturn(Collections.singleton(ACCESS_REQUIREMENT_ID));
		when(mockAccessRequirementDao.getConcreteTypes(Collections.singleton(ACCESS_REQUIREMENT_ID))).
			thenReturn(Collections.singletonMap(ACCESS_REQUIREMENT_ID, "org.sagebionetworks.repo.model.ManagedACTAccessRequirement"));
		
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		
		// if the client omits a signing algorithm it means it wants the UserInfo as json
		oauthClient.setUserinfo_signed_response_alg(null);
		
		
		/*
		 * Since we mock stack configuration we have to reintroduce a (valid, though NOT production)
		 * RSA key that can be used to sign tokens.
		 */
		when(stackConfiguration.getOIDCSignatureRSAPrivateKeys()).thenReturn(
				Collections.singletonList(JWTTestHelper.TEST_RSA_KEY_PAIR));
		
		when(mockJwtBuilder.createSignedJWT(any()))
		.thenAnswer(invocation -> {
			Claims claims = (Claims) invocation.getArgument(0);
			return jwtBuilder.createSignedJWT(claims);});
	
		// method under test
		Map<OIDCClaimName,Object> userInfo = (Map<OIDCClaimName,Object>)openIDConnectManagerImpl.
				getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, null);

		verify(mockJWT).getBody();
		verify(mockOauthClientDao).getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID);
		
		assertEquals(this.ppid, userInfo.get(OIDCClaimName.sub));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		Object passportClaim = userInfo.get(OIDCClaimName.ga4gh_passport_v1);
		assertNotNull(passportClaim);
		List<String> visaJWTs = (List<String>)passportClaim;
		assertEquals(1, visaJWTs.size());
		String visaJWT = visaJWTs.get(0);
		// parse JWT  and get visa claim
		String testPemEncodedRsaPrivateKey = stackConfiguration.getOIDCSignatureRSAPrivateKeys().get(0);
		KeyPair testKeyPair = KeyPairUtil.getRSAKeyPairFromPrivateKey(testPemEncodedRsaPrivateKey);
		JwtParser parser = Jwts.parserBuilder().setSigningKey(testKeyPair.getPrivate()).build();
		Claims parsedClaims = parser.parseClaimsJws(visaJWT).getBody();
		Map<String,String> visa  = (Map<String,String>)parsedClaims.get(VISA_CLAIM_NAME); 
		assertEquals(GA4GHByType.dac.name(), visa.get("by"));
		assertEquals(GA4GHVisaType.ControlledAccessGrants.name(), visa.get("type"));
	}

	@Test
	public void testGetUserInfoAsJWT() {
		when(mockOauthClientDao.getOAuthClient(OAUTH_CLIENT_ID)).thenReturn(oauthClient);	
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		// The signed response repeats the provider carried by the presented access token
		mockAccessToken(OAUTH_CLIENT_ID).put(OIDCClaimName.identity_provider.name(), IdentityProviderName.ORCID.name());
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);

		// if the client sets a signing algorithm it means it wants the UserInfo json
		// to be encoded as a JWT and signed
		oauthClient.setUserinfo_signed_response_alg(OIDCSigningAlgorithm.RS256);

		String expectedIdToken = "ID-TOKEN";
		when(oidcTokenManager.createOIDCIdToken(eq(OAUTH_ENDPOINT), eq(this.ppid), eq(OAUTH_CLIENT_ID), anyLong(),
				eq(null), eq(now), anyString(), eq(IdentityProviderName.ORCID), userInfoCaptor.capture())).thenReturn(expectedIdToken);

		// method under test
		JWTWrapper jwt = (JWTWrapper)openIDConnectManagerImpl.getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, null);
		
		assertEquals(expectedIdToken, jwt.getJwt());
		
		Map<OIDCClaimName, Object> userInfo = userInfoCaptor.getValue();
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
	}
	
	@Test
	public void testExtractAcceptHeader() {
		
		// method under test
		assertEquals(null, openIDConnectManagerImpl.extractAcceptHeader(null));
		
		// method under test
		assertEquals("application/json", openIDConnectManagerImpl.extractAcceptHeader("something, application/json; charset=UTF-8, something"));
		
		// method under test
		assertEquals("application/jwt", openIDConnectManagerImpl.extractAcceptHeader("something, application/jwt; charset=UTF-8, something"));
		
		// method under test
		assertEquals(null, openIDConnectManagerImpl.extractAcceptHeader("application/json; charset=UTF-8, application/jwt; charset=UTF-8"));
		
	}
	
	@Test
	public void testGetUserInfoAcceptHeaderOverride() {
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(mockClock.currentTimeMillis()).thenReturn(System.currentTimeMillis());
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		mockAccessToken(OAUTH_CLIENT_ID);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);

		// if the client sets a signing algorithm it means it wants the UserInfo json
		// to be encoded as a JWT and signed
		oauthClient.setUserinfo_signed_response_alg(OIDCSigningAlgorithm.RS256);
		
		// method under test
		Object userInfo = openIDConnectManagerImpl.getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, "something, application/json; charset=UTF-8, something");
		assertTrue(userInfo instanceof Map);
		
		oauthClient.setUserinfo_signed_response_alg(null);
		
		// method under test
		userInfo = openIDConnectManagerImpl.getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, "something, application/jwt; charset=UTF-8, something");

		assertTrue(userInfo instanceof JWTWrapper);
		
	}
	
	@Test
	public void testGetUserInfoDefaultClient() {
		mockAccessToken(AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID);
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(USER_ID_LONG)).thenReturn(EMAIL);
		when(mockPrincipalAliasDao.getUserName(USER_ID_LONG)).thenReturn(USER_NAME);
		when(mockUserProfileManager.getUserProfile(USER_ID)).thenReturn(userProfile);

		// method under test
		Map<OIDCClaimName,Object> userInfo = (Map<OIDCClaimName,Object>)
				openIDConnectManagerImpl.getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, null);

		assertEquals(USER_ID, userInfo.get(OIDCClaimName.sub));
		assertEquals(USER_ID, userInfo.get(OIDCClaimName.userid));
		assertEquals(EMAIL, userInfo.get(OIDCClaimName.email));
		assertTrue((Boolean)userInfo.get(OIDCClaimName.email_verified));
		verify(mockOauthClientDao, never()).getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID);
		verify(mockOauthClientDao, never()).isOauthClientVerified(AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID);
	}

	@Test
	public void testGetUserInfoNoAudience() {
		mockAccessToken(null);
		
		// method under test
		assertThrows(IllegalArgumentException.class, () -> openIDConnectManagerImpl.getUserInfo(ACCESS_TOKEN, OAUTH_ENDPOINT, null));
	}

	@Test
	public void testGetUserInfoNoAccessToken() {
		// method under test
		assertThrows(IllegalArgumentException.class, () -> openIDConnectManagerImpl.getUserInfo(null, OAUTH_ENDPOINT, null));
	}

	@Test
	public void testValidateOidcAccessToken() {
		String refreshTokenId = "12345";
		String token = "access token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		claims.put(OIDCClaimName.refresh_token_id.name(), refreshTokenId);
		claims.put(OIDCClaimName.identity_provider.name(), IdentityProviderName.ORCID.name());
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)).thenReturn(true);
		when(oidcTokenManager.doesOIDCAccessTokenExist("tokenId")).thenReturn(true);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertEquals(new ValidatedAccessToken(USER_ID, IdentityProviderName.ORCID), openIDConnectManagerImpl.validateAccessToken(token));

		verify(oidcTokenManager).parseJWT(token);
		// A token that is not delegated costs no lookup of a run
		verifyNoInteractions(mockTaskRunDao);
	}

	private Claims delegatedAccessTokenClaims(String token, String refreshTokenId) {
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		claims.put(OIDCClaimName.refresh_token_id.name(), refreshTokenId);
		claims.putAll(RUN_CLAIMS);
		ClaimsJsonUtil.addAccessClaims(EXECUTOR_SCOPES, Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)).thenReturn(true);
		when(oidcTokenManager.doesOIDCAccessTokenExist("tokenId")).thenReturn(true);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		claims.setSubject(openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID));
		return claims;
	}

	@Test
	public void testValidateAccessTokenWithRunAccessToken() {
		String token = "run access token";
		delegatedAccessTokenClaims(token, RUN_REFRESH_TOKEN_ID.toString());

		// method under test
		assertEquals(new ValidatedAccessToken(USER_ID, null, null, OAUTH_CLIENT_ID, TASK_ID, RUN_ID),
				openIDConnectManagerImpl.validateAccessToken(token));

		// The signed claims bind the token, even once the run is gone
		verifyNoInteractions(mockTaskRunDao);
	}

	@Test
	public void testValidateAccessTokenWithImpersonatingUserIdClaimReturnsImpersonatingUserIdAlongsideTargetUser() {

		// An impersonation token carries an 'impersonating_user_id' claim identifying the real caller.
		// validateAccessToken must return it alongside the target (acting-as) user id, since the
		// AuthenticationFilter forwards it so the AccessRecord can attribute the request to the impersonator.
		String token = "access token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		claims.put(OIDCClaimName.impersonating_user_id.name(), "999");
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(oidcTokenManager.doesOIDCAccessTokenExist("tokenId")).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		claims.setSubject(openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID));

		// method under test
		assertEquals(new ValidatedAccessToken(USER_ID, null, "999", null, null, null), openIDConnectManagerImpl.validateAccessToken(token));
	}

	@Test
	public void testValidateAccessTokenWithNoRefreshTokenId() {
		String token = "access token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		
		boolean accessTokenExists = true;
		
		when(oidcTokenManager.doesOIDCAccessTokenExist("tokenId")).thenReturn(accessTokenExists);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertEquals(new ValidatedAccessToken(USER_ID, null), openIDConnectManagerImpl.validateAccessToken(token));
		
		verify(oidcTokenManager).parseJWT(token);
	}
	
	@Test
	public void testValidateAccessTokenWithRevokedAccessTokenId() {
		String token = "access token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);

		boolean accessTokenExists = false;
		
		when(oidcTokenManager.doesOIDCAccessTokenExist("tokenId")).thenReturn(accessTokenExists);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertThrows(OAuthUnauthenticatedException.class, () -> openIDConnectManagerImpl.validateAccessToken(token));
		
		verify(oidcTokenManager).parseJWT(token);
	}

	@Test
	public void testValidateAccessTokenWithExpiredRefreshToken() {
		String refreshTokenId = "12345";
		String token = "access token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId("tokenId");
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ACCESS_TOKEN.name());
		claims.put(OIDCClaimName.refresh_token_id.name(), refreshTokenId);
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)).thenReturn(false); // inactive RT!
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertThrows(OAuthUnauthenticatedException.class, () -> openIDConnectManagerImpl.validateAccessToken(token));

		verify(oidcTokenManager).parseJWT(token);
		verify(oidcTokenManager, never()).doesOIDCAccessTokenExist(any());
	}
		
	@Test
	public void testValidateAccessToken_idToken() {
		String token = "id token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = Jwts.claims();
		claims.put(OIDCClaimName.token_type.name(), TokenType.OIDC_ID_TOKEN.name());
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertEquals("invalid_token The provided token is a OIDC_ID_TOKEN token and cannot be used to authenticate requests.", 
			assertThrows(OAuthUnauthenticatedException.class, () -> openIDConnectManagerImpl.validateAccessToken(token)).getMessage()
		);

		verify(oidcTokenManager).parseJWT(token);
	}
	
	@Test
	public void testValidateAccessTokenWithWebhookToken() {
		String token = "id token";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = Jwts.claims();
		claims.put(OIDCClaimName.token_type.name(), TokenType.WEBHOOK_MESSAGE_TOKEN.name());
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertEquals("invalid_token The provided token is a WEBHOOK_MESSAGE_TOKEN token and cannot be used to authenticate requests.", 
			assertThrows(OAuthUnauthenticatedException.class, () -> openIDConnectManagerImpl.validateAccessToken(token)).getMessage()
		);

		verify(oidcTokenManager).parseJWT(token);
	}

	@Test
	public void testValidateAccessToken_personalAccessToken_active() {
		String token = "personal access token";
		String tokenId = "9999";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId(tokenId);
		claims.put(OIDCClaimName.token_type.name(), TokenType.PERSONAL_ACCESS_TOKEN.name());
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockPersonalAccessTokenManager.isTokenActive(tokenId)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertEquals(new ValidatedAccessToken(USER_ID, null), openIDConnectManagerImpl.validateAccessToken(token));

		verify(oidcTokenManager).parseJWT(token);
	}

	@Test
	public void testValidateAccessToken_personalAccessToken_inactive() {
		String token = "personal access token";
		String tokenId = "9999";
		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setId(tokenId);
		claims.put(OIDCClaimName.token_type.name(), TokenType.PERSONAL_ACCESS_TOKEN.name());
		ClaimsJsonUtil.addAccessClaims(Collections.emptyList(), Collections.emptyMap(), claims);
		when(mockJWT.getBody()).thenReturn(claims);
		claims.setAudience(OAUTH_CLIENT_ID);
		when(mockPersonalAccessTokenManager.isTokenActive(tokenId)).thenReturn(false);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		String ppid = openIDConnectManagerImpl.ppid(USER_ID, OAUTH_CLIENT_ID);
		claims.setSubject(ppid);

		// method under test
		assertThrows(ForbiddenException.class, () -> openIDConnectManagerImpl.validateAccessToken(token));

		verify(oidcTokenManager).parseJWT(token);
	}


	@Test
	public void testValidateClientVerificationStatusVerified() {
		String clientId = OAUTH_CLIENT_ID;
		
		when(mockOauthClientDao.isOauthClientVerified(clientId)).thenReturn(true);

		// Method under test
		openIDConnectManagerImpl.validateClientVerificationStatus(clientId);
		
		verify(mockOauthClientDao).isOauthClientVerified(OAUTH_CLIENT_ID);
		
	}
	
	@Test
	public void testValidateClientVerificationStatusUnverified() {
		String clientId = OAUTH_CLIENT_ID;
		
		when(mockOauthClientDao.isOauthClientVerified(clientId)).thenReturn(false);
		
		OAuthClientNotVerifiedException ex = assertThrows(OAuthClientNotVerifiedException.class, ()-> {
			// Method under test
			openIDConnectManagerImpl.validateClientVerificationStatus(clientId);
		});
		
		assertEquals("The OAuth client (" + OAUTH_CLIENT_ID + ") is not verified.", ex.getMessage());
		
		verify(mockOauthClientDao).isOauthClientVerified(OAUTH_CLIENT_ID);
	}


	@Test
	public void testRevokeRefreshTokenWithAccessToken() {
		String accessToken = "this would be a signed JWT string";
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken(accessToken);
		revocationRequest.setToken_type_hint(TokenTypeHint.access_token);

		when(oidcTokenManager.parseJWT(accessToken)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(mockClaims);
		String tokenId = "98765";
		when(mockClaims.get(OIDCClaimName.refresh_token_id.name(), String.class)).thenReturn(tokenId);

		// Call under test
		openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);

		verify(oidcTokenManager).parseJWT(accessToken);
		verify(oauthRefreshTokenManager).revokeRefreshToken(oauthClient.getClient_id(), tokenId);
	}

	@Test
	public void testRevokeRefreshTokenWithAccessTokenWithoutHint() {
		String accessToken = "this would be a signed JWT string";
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken(accessToken);
		revocationRequest.setToken_type_hint(null);

		when(oidcTokenManager.parseJWT(accessToken)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(mockClaims);
		String tokenId = "98765";
		when(mockClaims.get(OIDCClaimName.refresh_token_id.name(), String.class)).thenReturn(tokenId);

		// will try to treat the access token as a refresh token but get back a NotFoundEcdeption
		when(oauthRefreshTokenManager.getRefreshTokenMetadataWithToken(oauthClient.getClient_id(), accessToken)).
			thenThrow(new NotFoundException("not found"));

		// Call under test
		openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);

		verify(oidcTokenManager).parseJWT(accessToken);
		verify(oauthRefreshTokenManager).revokeRefreshToken(oauthClient.getClient_id(), tokenId);
	}

	@Test
	public void testRevokeRefreshTokenWithAccessTokenWithNoRefreshTokenId() {
		String accessToken = "this would be a signed JWT string";
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken(accessToken);
		revocationRequest.setToken_type_hint(TokenTypeHint.access_token);

		when(oidcTokenManager.parseJWT(accessToken)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(mockClaims);
		when(mockClaims.get(OIDCClaimName.refresh_token_id.name(), String.class)).thenReturn(null);
		when(mockClaims.getId()).thenReturn("tokenId");

		// Call under test
		openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);

		verify(oidcTokenManager).parseJWT(accessToken);
		verify(oidcTokenManager).revokeOIDCAccessToken("tokenId");
		verify(oauthRefreshTokenManager, never()).revokeRefreshToken(anyString(), anyString());
	}

	@Test
	public void testRevokeRefreshTokenWithRefreshToken() {
		String refreshToken = "some-refresh-token";
		String tokenId = "1234567";
		OAuthRefreshTokenInformation retrievedMetadata = new OAuthRefreshTokenInformation();
		retrievedMetadata.setTokenId(tokenId);
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken(refreshToken);
		revocationRequest.setToken_type_hint(TokenTypeHint.refresh_token);

		when(oauthRefreshTokenManager.getRefreshTokenMetadataWithToken(oauthClient.getClient_id(), refreshToken)).thenReturn(retrievedMetadata);

		// Call under test
		openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);

		verify(oauthRefreshTokenManager).revokeRefreshToken(oauthClient.getClient_id(), tokenId);
	}

	@Test
	public void testRevokeRefreshTokenWithRefreshTokenWithoutHint() {
		String refreshToken = "some-refresh-token";
		String tokenId = "1234567";
		OAuthRefreshTokenInformation retrievedMetadata = new OAuthRefreshTokenInformation();
		retrievedMetadata.setTokenId(tokenId);
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken(refreshToken);
		revocationRequest.setToken_type_hint(null);

		when(oauthRefreshTokenManager.getRefreshTokenMetadataWithToken(oauthClient.getClient_id(), refreshToken)).thenReturn(retrievedMetadata);

		// Call under test
		openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);

		verify(oauthRefreshTokenManager).revokeRefreshToken(oauthClient.getClient_id(), tokenId);
	}

	@Test
	public void testRevokeRefreshTokenWithUnknownHint() {
		OAuthTokenRevocationRequest revocationRequest = new OAuthTokenRevocationRequest();
		revocationRequest.setToken("token");

		// This test will fail if a new token type hint is added without a branch in the method under test.

		for (TokenTypeHint hint : TokenTypeHint.values()) {
			revocationRequest.setToken_type_hint(hint);
			try {
				openIDConnectManagerImpl.revokeToken(oauthClient.getClient_id(), revocationRequest);
			} catch (IllegalArgumentException e) {
				if (e.getMessage().contains("Unable to revoke a token with token_type_hint=")) {
					fail();
				}
				// Otherwise let pass
			} catch (Exception e) {
				// Let pass
			}
		}
	}

	@Test
	public void testNormalizeClaims() {
		OIDCClaimsRequest claims = new OIDCClaimsRequest();
		Map<String, OIDCClaimsRequestDetails> idToken = new HashMap<>();
		idToken.put(OIDCClaimName.team.name(), new OIDCClaimsRequestDetails());
		idToken.put(OIDCClaimName.email.name(), null);
		idToken.put("some_nonsense_claim", new OIDCClaimsRequestDetails());
		claims.setId_token(idToken);
		Map<String, OIDCClaimsRequestDetails> userInfo = new HashMap<>();
		userInfo.put(OIDCClaimName.team.name(), new OIDCClaimsRequestDetails());
		userInfo.put(OIDCClaimName.userid.name(), null);
		userInfo.put("another_nonsense_claim", new OIDCClaimsRequestDetails());
		claims.setUserinfo(userInfo);

		// Expected: same but without the invalid claims
		OIDCClaimsRequest expectedClaims = new OIDCClaimsRequest();
		Map<String, OIDCClaimsRequestDetails> expectedIdToken = new HashMap<>();
		expectedIdToken.put(OIDCClaimName.team.name(), new OIDCClaimsRequestDetails());
		expectedIdToken.put(OIDCClaimName.email.name(), null);
		expectedClaims.setId_token(expectedIdToken);
		Map<String, OIDCClaimsRequestDetails> expectedUserInfo = new HashMap<>();
		expectedUserInfo.put(OIDCClaimName.team.name(), new OIDCClaimsRequestDetails());
		expectedUserInfo.put(OIDCClaimName.userid.name(), null);
		expectedClaims.setUserinfo(expectedUserInfo);

		// Call under test
		assertEquals(expectedClaims, OpenIDConnectManagerImpl.normalizeClaims(claims));
	}
	@Test
	public void testNormalizeClaims_null() {
		OIDCClaimsRequest emptyClaimsRequest = new OIDCClaimsRequest();
		emptyClaimsRequest.setUserinfo(Collections.emptyMap());
		emptyClaimsRequest.setId_token(Collections.emptyMap());
		assertEquals(emptyClaimsRequest, OpenIDConnectManagerImpl.normalizeClaims(null));
	}

	@Test
	public void testNormalizeClaims_nullFields() {
		OIDCClaimsRequest claimsRequestWithNullFields = new OIDCClaimsRequest();
		claimsRequestWithNullFields.setId_token(null);
		claimsRequestWithNullFields.setUserinfo(null);

		OIDCClaimsRequest emptyClaimsRequest = new OIDCClaimsRequest();
		emptyClaimsRequest.setUserinfo(Collections.emptyMap());
		emptyClaimsRequest.setId_token(Collections.emptyMap());
		assertEquals(emptyClaimsRequest, OpenIDConnectManagerImpl.normalizeClaims(claimsRequestWithNullFields));
	}

	private Claims createIntrospectionClaims(TokenType tokenType, String tokenId, String refreshTokenId, Date authTime) {
		ClaimsWithAuthTime claims = ClaimsWithAuthTime.newClaims();
		claims.setId(tokenId);
		claims.setSubject(ppid);
		claims.setAudience(OAUTH_CLIENT_ID);
		claims.setIssuer(OAUTH_ENDPOINT);
		claims.setIssuedAt(now);
		claims.setExpiration(new Date(now.getTime() + 3600_000L));
		claims.put(OIDCClaimName.token_type.name(), tokenType.name());
		if (refreshTokenId != null) {
			claims.put(OIDCClaimName.refresh_token_id.name(), refreshTokenId);
		}
		if (authTime != null) {
			claims.setAuthTime(authTime);
		}
		ClaimsJsonUtil.addAccessClaims(
				Arrays.asList(OAuthScope.openid, OAuthScope.view, OAuthScope.download, OAuthScope.authorize, OAuthScope.modify),
				Collections.emptyMap(),
				claims
		);
		return claims;
	}

	@Test
	public void testIntrospectToken_validOIDCAccessToken() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		String refreshTokenId = "refresh-id-1";
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, refreshTokenId, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(true);
		when(oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)).thenReturn(true);

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertTrue(response.getActive());
		assertEquals(ppid, response.getSub());
		assertEquals(OAUTH_CLIENT_ID, response.getAud());
		assertEquals(OAUTH_ENDPOINT, response.getIss());
		assertEquals(tokenId, response.getJti());
		assertEquals(TokenType.OIDC_ACCESS_TOKEN, response.getToken_type());
		assertNotNull(response.getExp());
		assertNotNull(response.getIat());
		assertNotNull(response.getAuth_time());
		assertEquals("openid view download authorize modify", response.getScope());
	}

	@Test
	public void testIntrospectToken_validIdToken() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ID_TOKEN, tokenId, null, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);

		// method under test - ID tokens should not be introspectable
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertTrue(response.getActive());
		assertEquals(ppid, response.getSub());
		assertEquals(OAUTH_CLIENT_ID, response.getAud());
		assertEquals(OAUTH_ENDPOINT, response.getIss());
		assertEquals(tokenId, response.getJti());
		assertEquals(TokenType.OIDC_ID_TOKEN, response.getToken_type());
		assertNotNull(response.getExp());
		assertNotNull(response.getIat());
		assertNotNull(response.getAuth_time());
		assertEquals("openid view download authorize modify", response.getScope());
	}

	@Test
	public void testIntrospectToken_expiredToken() {
		String token = "expired.jwt.token";

		when(oidcTokenManager.parseJWT(token)).thenThrow(new OAuthUnauthenticatedException(OAuthErrorCode.invalid_token, "Token expired"));

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertFalse(response.getActive());
		assertNull(response.getSub());
	}

	@Test
	public void testIntrospectToken_invalidSignature() {
		String token = "tampered.jwt.token";

		when(oidcTokenManager.parseJWT(token)).thenThrow(new IllegalArgumentException("Invalid signature"));

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertFalse(response.getActive());
	}

	@Test
	public void testIntrospectToken_revokedAccessToken() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, null, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(false);

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertFalse(response.getActive());
	}

	@Test
	public void testIntrospectToken_revokedRefreshToken() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		String refreshTokenId = "refresh-id-1";
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, refreshTokenId, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(true);
		when(oauthRefreshTokenManager.isRefreshTokenActive(refreshTokenId)).thenReturn(false);

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertFalse(response.getActive());
	}

	@Test
	public void testIntrospectToken_validPersonalAccessToken() {
		String token = "some.pat.token";
		String tokenId = "pat-id-1";
		Claims claims = createIntrospectionClaims(TokenType.PERSONAL_ACCESS_TOKEN, tokenId, null, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(mockPersonalAccessTokenManager.isTokenActive(tokenId)).thenReturn(true);

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertTrue(response.getActive());
		assertEquals(ppid, response.getSub());
		assertEquals(TokenType.PERSONAL_ACCESS_TOKEN, response.getToken_type());
	}

	@Test
	public void testIntrospectToken_revokedPersonalAccessToken() {
		String token = "some.pat.token";
		String tokenId = "pat-id-1";
		Claims claims = createIntrospectionClaims(TokenType.PERSONAL_ACCESS_TOKEN, tokenId, null, now);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(mockPersonalAccessTokenManager.isTokenActive(tokenId)).thenReturn(false);

		// method under test
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, null);

		assertFalse(response.getActive());
	}

	@Test
	public void testIntrospectToken_maxAge_withinLimit() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		Date authTime = new Date(now.getTime() - 60_000L); // authenticated 60 seconds ago
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, null, authTime);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(true);
		when(mockClock.currentTimeMillis()).thenReturn(now.getTime());

		// max_age = 120 seconds, auth was 60 seconds ago => within limit
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, 120L);

		assertTrue(response.getActive());
	}

	@Test
	public void testIntrospectToken_maxAge_exceeded() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		Date authTime = new Date(now.getTime() - 300_000L); // authenticated 300 seconds ago
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, null, authTime);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(true);
		when(mockClock.currentTimeMillis()).thenReturn(now.getTime());

		// max_age = 120 seconds, auth was 300 seconds ago => exceeded
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, 120L);

		assertFalse(response.getActive());
	}

	@Test
	public void testIntrospectToken_maxAge_noAuthTime() {
		String token = "some.jwt.token";
		String tokenId = "token-id-1";
		// No auth_time in claims
		Claims claims = createIntrospectionClaims(TokenType.OIDC_ACCESS_TOKEN, tokenId, null, null);

		when(oidcTokenManager.parseJWT(token)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
		when(oidcTokenManager.doesOIDCAccessTokenExist(tokenId)).thenReturn(true);

		// max_age provided but no auth_time => token is still active (can't check)
		OAuthTokenIntrospectionResponse response = openIDConnectManagerImpl.introspectToken(token, 120L);

		assertFalse(response.getActive());
	}


	@Test
	public void testIntrospectToken_nullToken() {
		assertThrows(IllegalArgumentException.class, () -> openIDConnectManagerImpl.introspectToken(null, null));
	}

	private static final String SUBJECT_TOKEN = "subject token";
	private static final String SUBJECT_TOKEN_ID = "subject-token-id";
	private static final Long TASK_ID = 321L;
	private static final Long RUN_ID = 789L;
	private static final Long RUN_REFRESH_TOKEN_ID = 555L;
	private static final String EXECUTOR_ID = "654";
	private static final String RUN_ACCESS_TOKEN = "run access token";
	private static final List<OAuthScope> EXECUTOR_SCOPES = List.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify);
	private static final Map<String, Object> RUN_CLAIMS = Map.of("act", Map.of("sub", OAUTH_CLIENT_ID),
			"synapse_task_id", TASK_ID.toString(), "synapse_run_id", RUN_ID.toString());
	// The scopes in name order, after a prefix that keeps the hash apart from an interactive consent's
	private static final String EXECUTOR_SCOPE_HASH = DigestUtils.sha256Hex("executor:download modify view");
	private static final long POLICY_ACCESS_TOKEN_LIFETIME_SECONDS = 3600L;
	private static final long POLICY_MAX_DELEGATION_LIFETIME_SECONDS = 1_209_600L;

	private static OAuthClientTokenExchangePolicy exchangePolicy() {
		return new OAuthClientTokenExchangePolicy()
				.setClientId(OAUTH_CLIENT_ID)
				.setMaxScopes(EXECUTOR_SCOPES)
				.setSubjectTokenLifetimeSeconds(3600L)
				.setAccessTokenLifetimeSeconds(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS)
				.setAllowRefresh(true)
				.setMaxDelegationLifetimeSeconds(POLICY_MAX_DELEGATION_LIFETIME_SECONDS)
				.setAllowExecutionConsent(true);
	}

	private void stubExchangePolicy(OAuthClientTokenExchangePolicy policy) {
		when(mockExchangePolicyDao.get(OAUTH_CLIENT_ID)).thenReturn(Optional.of(policy));
	}

	private Claims subjectTokenClaims(TokenType tokenType, String audience) {
		Claims claims = ClaimsWithAuthTime.newClaims();
		claims.setAudience(audience).setSubject(ppid).setId(SUBJECT_TOKEN_ID);
		claims.put(OIDCClaimName.token_type.name(), tokenType.name());
		claims.put("may_act", Map.of("client_id", audience));
		claims.put("synapse_task_id", TASK_ID.toString());
		claims.put("synapse_run_id", RUN_ID.toString());
		ClaimsJsonUtil.addAccessClaims(EXECUTOR_SCOPES, Collections.emptyMap(), claims);
		return claims;
	}

	private void stubSubjectToken(Claims claims) {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(oidcTokenManager.parseJWT(SUBJECT_TOKEN)).thenReturn(mockJWT);
		when(mockJWT.getBody()).thenReturn(claims);
	}

	private void stubConsumedSubjectTokenOfActiveUser() {
		stubSubjectToken(subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID));
		when(oidcTokenManager.consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockUserStatusDao.isDisabled(USER_ID_LONG)).thenReturn(false);
		when(mockTaskExecutorDao.getExecutorIdForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.of(EXECUTOR_ID));
	}

	private void stubConsumedSubjectTokenOfActiveUserWithPolicy(OAuthClientTokenExchangePolicy policy) {
		stubConsumedSubjectTokenOfActiveUser();
		when(mockExchangePolicyDao.getForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.of(policy));
	}

	private static TaskRun taskRun(TaskRunState state, String runAs) {
		return new TaskRun().setRunId(RUN_ID).setTaskId(TASK_ID).setExecutorId(EXECUTOR_ID).setSubmittedBy("202").setRunAs(runAs).setState(state);
	}

	private void stubRunRefreshToken(List<OAuthScope> scopes, boolean bound) {
		when(mockUserManager.getUserInfo(USER_ID_LONG)).thenReturn(userInfo);
		OAuthRefreshTokenAndMetadata refreshToken = new OAuthRefreshTokenAndMetadata();
		refreshToken.setRefreshToken("run refresh token");
		refreshToken.setMetadata(new OAuthRefreshTokenInformation().setTokenId(RUN_REFRESH_TOKEN_ID.toString()));
		OIDCClaimsRequest noClaims = new OIDCClaimsRequest().setId_token(Collections.emptyMap()).setUserinfo(Collections.emptyMap());
		when(oauthRefreshTokenManager.createRefreshToken(userInfo, OAUTH_CLIENT_ID, scopes, noClaims, null)).thenReturn(refreshToken);
		when(mockTaskRunDao.bindRefreshToken(RUN_ID, RUN_REFRESH_TOKEN_ID)).thenReturn(bound);
	}

	private void stubExecutorConsent(boolean granted) {
		stubExecutorConsent(EXECUTOR_SCOPE_HASH, granted);
	}

	private void stubExecutorConsent(String scopeHash, boolean granted) {
		when(mockClock.currentTimeMillis()).thenReturn(now.getTime());
		when(mockOauthDao.lookupAuthorizationConsent(USER_ID_LONG, Long.valueOf(OAUTH_CLIENT_ID), scopeHash,
				new Date(now.getTime() - 365L * 24L * 3600L * 1000L))).thenReturn(granted);
	}

	private void stubRunAccessToken(List<OAuthScope> scopes) {
		stubRunAccessToken(scopes, POLICY_ACCESS_TOKEN_LIFETIME_SECONDS);
	}

	private void stubRunAccessToken(List<OAuthScope> scopes, long lifetimeSeconds) {
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(stackConfiguration.getStackIssuer()).thenReturn(STACK_ISSUER);
		when(oidcTokenManager.createOIDCaccessToken(eq(USER_ID_LONG), eq(STACK_ISSUER), eq(ppid), eq(OAUTH_CLIENT_ID), eq(now.getTime()),
				eq(lifetimeSeconds), eq(now), eq(RUN_REFRESH_TOKEN_ID.toString()), anyString(), isNull(), eq(scopes),
				eq(Collections.emptyMap()), eq(RUN_CLAIMS))).thenReturn(RUN_ACCESS_TOKEN);
	}

	private OAuthBadRequestException assertTokenExchangeRejected(String scope) {
		return assertThrows(OAuthBadRequestException.class, () -> {
			// call under test
			openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, scope);
		});
	}

	// Every rejection of a subject token or its run is the same, so that it never says which check failed
	private void assertTokenExchangeRejectedWithInvalidGrant() {
		OAuthBadRequestException e = assertTokenExchangeRejected(null);
		assertEquals(OAuthErrorCode.invalid_grant, e.getError());
		assertEquals("Invalid subject token.", e.getErrorDescription());
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithPendingRun() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		stubExecutorConsent(true);
		stubRunRefreshToken(EXECUTOR_SCOPES, true);
		stubRunAccessToken(EXECUTOR_SCOPES);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, null);

		OIDCTokenResponse expected = new OIDCTokenResponse()
				.setAccess_token(RUN_ACCESS_TOKEN)
				.setRefresh_token("run refresh token")
				.setToken_type("Bearer")
				.setExpires_in(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS)
				.setIssued_token_type("urn:ietf:params:oauth:token-type:access_token");
		assertEquals(expected, response);
		verify(mockTaskRunDao).update(taskRun(TaskRunState.RUNNING, USER_ID));
		verify(mockTaskRunDao).addEvent(new TaskRunEvent().setRunId(RUN_ID).setType(TaskRunEventType.TOKEN_EXCHANGED).setPrincipalId(USER_ID));
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithRefreshDisallowed() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy().setAllowRefresh(false));
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		stubExecutorConsent(true);
		stubRunRefreshToken(EXECUTOR_SCOPES, true);
		stubRunAccessToken(EXECUTOR_SCOPES);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, null);

		// The refresh token still binds the run, so that revoking it revokes the access token
		OIDCTokenResponse expected = new OIDCTokenResponse()
				.setAccess_token(RUN_ACCESS_TOKEN)
				.setToken_type("Bearer")
				.setExpires_in(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS)
				.setIssued_token_type("urn:ietf:params:oauth:token-type:access_token");
		assertEquals(expected, response);
		verify(mockTaskRunDao).bindRefreshToken(RUN_ID, RUN_REFRESH_TOKEN_ID);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithDelegationShorterThanAccessTokenLifetime() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy().setMaxDelegationLifetimeSeconds(600L));
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		stubExecutorConsent(true);
		stubRunRefreshToken(EXECUTOR_SCOPES, true);
		stubRunAccessToken(EXECUTOR_SCOPES, 600L);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, null);

		assertEquals(600L, response.getExpires_in());
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithCancelledRun() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		// The subject token was minted before ACT cancelled the run
		when(mockTaskRunDao.getForUpdate(RUN_ID))
				.thenReturn(Optional.of(taskRun(TaskRunState.COMPLETED, USER_ID).setOutcome(TaskRunOutcome.CANCELLED)));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithNoExchangePolicy() {
		stubConsumedSubjectTokenOfActiveUser();
		when(mockExchangePolicyDao.getForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.empty());

		assertTokenExchangeRejectedWithInvalidGrant();

		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao, mockOauthDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithScopesOutsideMaxScopes() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy().setMaxScopes(List.of(OAuthScope.view, OAuthScope.download)));
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		// The run-as user consented again to the narrowed maxScopes after the subject token was minted with the wider ones
		stubExecutorConsent(DigestUtils.sha256Hex("executor:download view"), true);

		OAuthBadRequestException e = assertTokenExchangeRejected(null);

		assertEquals(OAuthErrorCode.invalid_scope, e.getError());
		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithRunningRunAndScopeSubset() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.RUNNING, USER_ID)));
		stubExecutorConsent(true);
		List<OAuthScope> requestedScopes = List.of(OAuthScope.view, OAuthScope.download);
		stubRunRefreshToken(requestedScopes, true);
		stubRunAccessToken(requestedScopes);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, "view download");

		assertEquals(RUN_ACCESS_TOKEN, response.getAccess_token());
		verify(mockTaskRunDao, never()).update(any(TaskRun.class));
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithUnverifiedClient() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(false);

		assertThrows(OAuthClientNotVerifiedException.class, () -> {
			// call under test
			openIDConnectManagerImpl.generateTokenResponseWithTokenExchange(SUBJECT_TOKEN, OAUTH_CLIENT_ID, null);
		});

		verifyNoInteractions(oidcTokenManager, oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithInvalidSignature() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(oidcTokenManager.parseJWT(SUBJECT_TOKEN)).thenThrow(new IllegalArgumentException("Signature mismatch"));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(oidcTokenManager, never()).consumeTaskRunSubjectToken(anyString());
		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithExpiredSubjectToken() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(oidcTokenManager.parseJWT(SUBJECT_TOKEN)).thenThrow(new OAuthUnauthenticatedException(OAuthErrorCode.invalid_token, "The token has expired."));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(oidcTokenManager, never()).consumeTaskRunSubjectToken(anyString());
		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithAccessToken() {
		stubSubjectToken(subjectTokenClaims(TokenType.OIDC_ACCESS_TOKEN, OAUTH_CLIENT_ID));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(oidcTokenManager, never()).consumeTaskRunSubjectToken(anyString());
		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithOtherAudience() {
		stubSubjectToken(subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, "456"));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(oidcTokenManager, never()).consumeTaskRunSubjectToken(anyString());
		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithOtherMayActClient() {
		Claims claims = subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID);
		claims.put("may_act", Map.of("client_id", "456"));
		stubSubjectToken(claims);

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(oidcTokenManager, never()).consumeTaskRunSubjectToken(anyString());
		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithRunOfOtherTask() {
		Claims claims = subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID);
		claims.put("synapse_task_id", "322");
		stubSubjectToken(claims);
		when(oidcTokenManager.consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockUserStatusDao.isDisabled(USER_ID_LONG)).thenReturn(false);
		when(mockTaskExecutorDao.getExecutorIdForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.of(EXECUTOR_ID));
		when(mockExchangePolicyDao.getForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.of(exchangePolicy()));
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithConsumedSubjectToken() {
		stubSubjectToken(subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID));
		when(oidcTokenManager.consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID)).thenReturn(false);

		assertTokenExchangeRejectedWithInvalidGrant();

		verifyNoInteractions(mockUserStatusDao, oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithDisabledUser() {
		stubSubjectToken(subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID));
		when(oidcTokenManager.consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockUserStatusDao.isDisabled(USER_ID_LONG)).thenReturn(true);

		assertTokenExchangeRejectedWithInvalidGrant();

		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithUnregisteredClient() {
		stubSubjectToken(subjectTokenClaims(TokenType.TASK_RUN_SUBJECT_TOKEN, OAUTH_CLIENT_ID));
		when(oidcTokenManager.consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockUserStatusDao.isDisabled(USER_ID_LONG)).thenReturn(false);
		when(mockTaskExecutorDao.getExecutorIdForShare(OAUTH_CLIENT_ID)).thenReturn(Optional.empty());

		assertTokenExchangeRejectedWithInvalidGrant();

		verifyNoInteractions(oauthRefreshTokenManager, mockTaskRunDao);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithRunOfOtherExecutor() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID).setExecutorId("655")));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithMissingRun() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.empty());

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@ParameterizedTest
	@EnumSource(value = TaskRunState.class, names = { "COMPLETED", "NEEDS_ATTENTION" })
	public void testGenerateTokenResponseWithTokenExchangeWithRunThatCannotStart(TaskRunState state) {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(state, USER_ID)));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithOtherRunAs() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, "202")));

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithConsentRevoked() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		stubExecutorConsent(false);

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithScopeNotGranted() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.PENDING, USER_ID)));
		stubExecutorConsent(true);

		OAuthBadRequestException e = assertTokenExchangeRejected("view authorize");

		assertEquals(OAuthErrorCode.invalid_scope, e.getError());
		verify(mockTaskRunDao).getForUpdate(RUN_ID);
		verifyNoMoreInteractions(mockTaskRunDao);
		verifyNoInteractions(oauthRefreshTokenManager);
	}

	@Test
	public void testGenerateTokenResponseWithTokenExchangeWithRunAlreadyBound() {
		stubConsumedSubjectTokenOfActiveUserWithPolicy(exchangePolicy());
		when(mockTaskRunDao.getForUpdate(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.RUNNING, USER_ID)));
		stubExecutorConsent(true);
		stubRunRefreshToken(EXECUTOR_SCOPES, false);

		assertTokenExchangeRejectedWithInvalidGrant();

		verify(mockTaskRunDao, never()).update(any(TaskRun.class));
		verify(oidcTokenManager).parseJWT(SUBJECT_TOKEN);
		verify(oidcTokenManager).consumeTaskRunSubjectToken(SUBJECT_TOKEN_ID);
		verifyNoMoreInteractions(oidcTokenManager);
	}

	@Test
	public void testGrantExecutorConsentWithMaxScopesInAnyOrder() {
		stubExchangePolicy(exchangePolicy().setMaxScopes(List.of(OAuthScope.modify, OAuthScope.view, OAuthScope.download)));
		when(mockClock.now()).thenReturn(now);

		// call under test
		openIDConnectManagerImpl.grantExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID);

		verify(mockOauthDao).saveAuthorizationConsent(USER_ID_LONG, Long.valueOf(OAUTH_CLIENT_ID), EXECUTOR_SCOPE_HASH, now);
	}

	@Test
	public void testGrantExecutorConsentWithNoExchangePolicy() {
		when(mockExchangePolicyDao.get(OAUTH_CLIENT_ID)).thenReturn(Optional.empty());

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			openIDConnectManagerImpl.grantExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID);
		}).getMessage();

		assertEquals("The OAuth client " + OAUTH_CLIENT_ID + " has no exchange policy that allows execution consent.", message);
		verifyNoInteractions(mockOauthDao);
	}

	@Test
	public void testGrantExecutorConsentWithExecutionConsentDisallowed() {
		stubExchangePolicy(exchangePolicy().setAllowExecutionConsent(false));

		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			openIDConnectManagerImpl.grantExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID);
		});

		verifyNoInteractions(mockOauthDao);
	}

	@Test
	public void testHasExecutorConsentWithConsentFromWithinAYear() {
		stubExchangePolicy(exchangePolicy());
		stubExecutorConsent(true);

		// call under test
		assertTrue(openIDConnectManagerImpl.hasExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID));
	}

	@Test
	public void testHasExecutorConsentWithChangedMaxScopes() {
		stubExchangePolicy(exchangePolicy().setMaxScopes(List.of(OAuthScope.view)));
		// The user consented to the policy's earlier maxScopes, which hash differently
		stubExecutorConsent(DigestUtils.sha256Hex("executor:view"), false);

		// call under test
		assertFalse(openIDConnectManagerImpl.hasExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID));
	}

	@Test
	public void testHasExecutorConsentWithNoExchangePolicy() {
		when(mockExchangePolicyDao.get(OAUTH_CLIENT_ID)).thenReturn(Optional.empty());

		// call under test
		assertFalse(openIDConnectManagerImpl.hasExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID));

		verifyNoInteractions(mockOauthDao);
	}

	@Test
	public void testHasExecutorConsentWithExecutionConsentDisallowed() {
		stubExchangePolicy(exchangePolicy().setAllowExecutionConsent(false));

		// call under test
		assertFalse(openIDConnectManagerImpl.hasExecutorConsent(USER_ID_LONG, OAUTH_CLIENT_ID));

		verifyNoInteractions(mockOauthDao);
	}

		@Test
	public void testCreateTaskRunSubjectTokenWithPairwiseSubject() {
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(oidcTokenManager.createTaskRunSubjectToken(USER_ID_LONG, OAUTH_ENDPOINT, ppid, OAUTH_CLIENT_ID, TASK_ID, RUN_ID, EXECUTOR_SCOPES, 900L))
				.thenReturn(SUBJECT_TOKEN);

		// call under test
		String subjectToken = openIDConnectManagerImpl.createTaskRunSubjectToken(USER_ID_LONG, OAUTH_CLIENT_ID, TASK_ID, RUN_ID, EXECUTOR_SCOPES, 900L,
				OAUTH_ENDPOINT);

		assertEquals(SUBJECT_TOKEN, subjectToken);
	}

	@Test
	public void testCreateTaskRunSubjectTokenWithNullRunId() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			openIDConnectManagerImpl.createTaskRunSubjectToken(USER_ID_LONG, OAUTH_CLIENT_ID, TASK_ID, null, EXECUTOR_SCOPES, 900L, OAUTH_ENDPOINT);
		});

		verifyNoInteractions(oidcTokenManager, mockOauthClientDao);
	}

	private void stubRefreshTokenGrant(Long runId, String issuer, Map<String, Object> additionalClaims) {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockClock.currentTimeMillis()).thenReturn(now.getTime());
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(oauthRefreshTokenManager.rotateRefreshToken("refresh token")).thenReturn(createRotatedToken());
		when(mockTaskRunDao.getRunIdForRefreshToken(1234567L)).thenReturn(Optional.ofNullable(runId));
		when(oidcTokenManager.createOIDCaccessToken(eq(USER_ID_LONG), eq(issuer), eq(ppid), eq(OAUTH_CLIENT_ID), eq(now.getTime()),
				eq(ACCESS_TOKEN_EXPIRATION_TIME_SECONDS), eq(now), eq("1234567"), anyString(), isNull(), eq(List.of(OAuthScope.offline_access)),
				eq(Collections.emptyMap()), eq(additionalClaims))).thenReturn(RUN_ACCESS_TOKEN);
	}

	/**
	 * A run's refresh token, created by the token exchange the given number of seconds ago, after its rotation.
	 */
	private void stubRotatedRunRefreshToken(long delegationAgeSeconds) {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		OAuthRefreshTokenAndMetadata rotated = new OAuthRefreshTokenAndMetadata();
		rotated.setRefreshToken("new refresh token");
		rotated.setMetadata(new OAuthRefreshTokenInformation()
				.setTokenId("1234567")
				.setClientId(OAUTH_CLIENT_ID)
				.setPrincipalId(USER_ID)
				.setScopes(EXECUTOR_SCOPES)
				.setClaims(new OIDCClaimsRequest().setId_token(Collections.emptyMap()).setUserinfo(Collections.emptyMap()))
				.setAuthorizedOn(new Date(now.getTime() - delegationAgeSeconds * 1000L)));
		when(oauthRefreshTokenManager.rotateRefreshToken("refresh token")).thenReturn(rotated);
		when(mockTaskRunDao.getRunIdForRefreshToken(1234567L)).thenReturn(Optional.of(RUN_ID));
		when(mockTaskRunDao.get(RUN_ID)).thenReturn(Optional.of(taskRun(TaskRunState.RUNNING, USER_ID)));
		when(stackConfiguration.getStackIssuer()).thenReturn(STACK_ISSUER);
		when(mockClock.currentTimeMillis()).thenReturn(now.getTime());
	}

	private void stubRefreshedRunAccessToken(long lifetimeSeconds) {
		when(mockOauthClientDao.getSectorIdentifierSecretForClient(OAUTH_CLIENT_ID)).thenReturn(clientSpecificEncodingSecret);
		when(mockAuthDao.getAuthenticatedOn(USER_ID_LONG)).thenReturn(now);
		when(oidcTokenManager.createOIDCaccessToken(eq(USER_ID_LONG), eq(STACK_ISSUER), eq(ppid), eq(OAUTH_CLIENT_ID), eq(now.getTime()),
				eq(lifetimeSeconds), eq(now), eq("1234567"), anyString(), isNull(), eq(List.of(OAuthScope.view)),
				eq(Collections.emptyMap()), eq(RUN_CLAIMS))).thenReturn(RUN_ACCESS_TOKEN);
	}

	private OAuthBadRequestException assertRunRefreshRejected(String scope) {
		OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> {
			// call under test
			openIDConnectManagerImpl.generateTokenResponseWithRefreshToken("refresh token", OAUTH_CLIENT_ID, scope, OAUTH_ENDPOINT);
		});
		verifyNoInteractions(oidcTokenManager, mockAuthDao);
		return e;
	}

	@Test
	public void testGenerateTokenResponseWithRefreshTokenWithRunBoundRefreshToken() {
		stubRotatedRunRefreshToken(24L * 3600L);
		stubExchangePolicy(exchangePolicy());
		stubRefreshedRunAccessToken(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithRefreshToken("refresh token", OAUTH_CLIENT_ID, "view", OAUTH_ENDPOINT);

		OIDCTokenResponse expected = new OIDCTokenResponse()
				.setAccess_token(RUN_ACCESS_TOKEN)
				.setRefresh_token("new refresh token")
				.setToken_type("Bearer")
				.setExpires_in(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS);
		assertEquals(expected, response);
	}

	@Test
	public void testGenerateTokenResponseWithRefreshTokenWithRunOfClientWithNoExchangePolicy() {
		stubRotatedRunRefreshToken(60L);
		when(mockExchangePolicyDao.get(OAUTH_CLIENT_ID)).thenReturn(Optional.empty());

		OAuthBadRequestException e = assertRunRefreshRejected("view");

		assertEquals(OAuthErrorCode.invalid_grant, e.getError());
		assertEquals("The client's exchange policy does not allow refresh.", e.getErrorDescription());
	}

	/**
	 * When a delegation that started the given number of seconds ago is refreshed now.
	 */
	private Date delegatedAgo(long seconds) {
		return new Date(now.getTime() - seconds * 1000L);
	}

	@Test
	public void testAuthorizeRunRefreshWithAccessTokenEndingFirst() {
		// call under test
		long lifetimeSeconds = OpenIDConnectManagerImpl.authorizeRunRefresh(exchangePolicy(), delegatedAgo(24L * 3600L), List.of(OAuthScope.view),
				now.getTime());

		assertEquals(POLICY_ACCESS_TOKEN_LIFETIME_SECONDS, lifetimeSeconds);
	}

	@Test
	public void testAuthorizeRunRefreshWithDelegationEndingFirst() {
		// call under test
		long lifetimeSeconds = OpenIDConnectManagerImpl.authorizeRunRefresh(exchangePolicy(),
				delegatedAgo(POLICY_MAX_DELEGATION_LIFETIME_SECONDS - 600L), EXECUTOR_SCOPES, now.getTime());

		assertEquals(600L, lifetimeSeconds);
	}

	static Stream<Arguments> rejectedRunRefreshes() {
		OAuthClientTokenExchangePolicy narrowed = exchangePolicy().setMaxScopes(List.of(OAuthScope.view, OAuthScope.download));
		return Stream.of(
				Arguments.of(null, 60L, OAuthErrorCode.invalid_grant, "The client's exchange policy does not allow refresh."),
				Arguments.of(exchangePolicy().setAllowRefresh(false), 60L, OAuthErrorCode.invalid_grant,
						"The client's exchange policy does not allow refresh."),
				Arguments.of(exchangePolicy().setAllowExecutionConsent(false), 60L, OAuthErrorCode.invalid_grant,
						"The client's exchange policy does not allow execution consent."),
				Arguments.of(exchangePolicy(), POLICY_MAX_DELEGATION_LIFETIME_SECONDS, OAuthErrorCode.invalid_grant,
						"The delegation has outlived the client's exchange policy's maxDelegationLifetimeSeconds."),
				// The scopes include modify, which the policy no longer allows
				Arguments.of(narrowed, 60L, OAuthErrorCode.invalid_scope, null));
	}

	@ParameterizedTest
	@MethodSource("rejectedRunRefreshes")
	public void testAuthorizeRunRefreshWithRejectedRefresh(OAuthClientTokenExchangePolicy policy, long delegationAgeSeconds,
			OAuthErrorCode expectedError, String expectedDescription) {
		OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> {
			// call under test
			OpenIDConnectManagerImpl.authorizeRunRefresh(policy, delegatedAgo(delegationAgeSeconds), EXECUTOR_SCOPES, now.getTime());
		});

		assertEquals(expectedError, e.getError());
		assertEquals(expectedDescription, e.getErrorDescription());
	}

	@Test
	public void testGetRunAccessTokenLifetimeSecondsWithNewDelegation() {
		// call under test
		assertEquals(600L, OpenIDConnectManagerImpl.getRunAccessTokenLifetimeSeconds(exchangePolicy().setMaxDelegationLifetimeSeconds(600L),
				now, now.getTime()));
	}

	@Test
	public void testGenerateTokenResponseWithRefreshTokenWithUnboundRefreshToken() {
		stubRefreshTokenGrant(null, OAUTH_ENDPOINT, Collections.emptyMap());
		when(mockTaskExecutorDao.isExecutorClient(OAUTH_CLIENT_ID)).thenReturn(false);

		// call under test
		OIDCTokenResponse response = openIDConnectManagerImpl.generateTokenResponseWithRefreshToken("refresh token", OAUTH_CLIENT_ID, "offline_access", OAUTH_ENDPOINT);

		assertEquals(RUN_ACCESS_TOKEN, response.getAccess_token());
	}

	@Test
	public void testGenerateTokenResponseWithRefreshTokenWithExecutorRefreshTokenOfDeletedRun() {
		when(mockOauthClientDao.isOauthClientVerified(OAUTH_CLIENT_ID)).thenReturn(true);
		when(oauthRefreshTokenManager.rotateRefreshToken("refresh token")).thenReturn(createRotatedToken());
		when(mockTaskRunDao.getRunIdForRefreshToken(1234567L)).thenReturn(Optional.empty());
		when(mockTaskExecutorDao.isExecutorClient(OAUTH_CLIENT_ID)).thenReturn(true);

		OAuthBadRequestException e = assertThrows(OAuthBadRequestException.class, () -> {
			// call under test
			openIDConnectManagerImpl.generateTokenResponseWithRefreshToken("refresh token", OAUTH_CLIENT_ID, "offline_access", OAUTH_ENDPOINT);
		});

		assertEquals(OAuthErrorCode.invalid_grant, e.getError());
		assertEquals("The refresh token is bound to no run.", e.getErrorDescription());
		verifyNoInteractions(oidcTokenManager, mockAuthDao);
	}
}
