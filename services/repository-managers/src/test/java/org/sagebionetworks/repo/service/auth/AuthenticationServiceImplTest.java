package org.sagebionetworks.repo.service.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.model.AuthorizationConstants.DEFAULT_REALM_ID;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.Jwt;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.AuthenticationManager;
import org.sagebionetworks.repo.manager.MessageManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.authentication.TermsOfServiceManager;
import org.sagebionetworks.repo.manager.oauth.AliasAndType;
import org.sagebionetworks.repo.manager.oauth.OAuthManager;
import org.sagebionetworks.repo.manager.oauth.OIDCTokenManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.manager.oauth.ValidatedAccessToken;
import org.sagebionetworks.repo.manager.oauth.ProvidedUserInfo;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.RealmDao;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.auth.AccessTokenGenerationResponse;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.ChangePasswordWithCurrentPassword;
import org.sagebionetworks.repo.model.auth.ChangePasswordWithToken;
import org.sagebionetworks.repo.model.auth.LoginCredentials;
import org.sagebionetworks.repo.model.auth.LoginRequest;
import org.sagebionetworks.repo.model.auth.LoginResponse;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.auth.NewUser;
import org.sagebionetworks.repo.model.auth.PasswordResetSignedToken;
import org.sagebionetworks.repo.model.auth.TermsOfServiceInfo;
import org.sagebionetworks.repo.model.auth.TermsOfServiceRequirements;
import org.sagebionetworks.repo.model.auth.TermsOfServiceSignRequest;
import org.sagebionetworks.repo.model.auth.TermsOfServiceStatus;
import org.sagebionetworks.repo.model.dbo.principal.PrincipalOidcBinding;
import org.sagebionetworks.repo.model.oauth.OAuthAccountCreationRequest;
import org.sagebionetworks.repo.model.oauth.OAuthProvider;
import org.sagebionetworks.repo.model.oauth.OAuthUrlRequest;
import org.sagebionetworks.repo.model.oauth.OAuthUrlResponse;
import org.sagebionetworks.repo.model.oauth.OAuthValidationRequest;
import org.sagebionetworks.repo.model.principal.AliasType;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.web.NotFoundException;

@ExtendWith(MockitoExtension.class)
public class AuthenticationServiceImplTest {

	
	@Mock
	private UserManager mockUserManager;
	@Mock
	private RealmDao mockRealmDao;
	@Mock
	private AuthenticationManager mockAuthenticationManager;
	@Mock
	private TermsOfServiceManager mockTosManager;
	@Mock
	private MessageManager mockMessageManager;
	@Mock
	private OAuthManager mockOAuthManager;
	@Mock
	private OpenIDConnectManager mockOidcManager;
	@Mock
	private OIDCTokenManager mockOidcTokenManger;
	@InjectMocks
	private AuthenticationServiceImpl service;
	
	private LoginCredentials credential;
	private UserInfo userInfo;
	private static String username = "AuthServiceUser";
	private static String password = "NeverUse_thisPassword";
	private static long userId = 123456789L;
	private static String ACCESS_TOKEN = "Some access token";
	private static final String ISSUER = "https://repo-prod.sagebase.org/v1";
	
	String alias, aliasEmail;
	PrincipalAlias principalAlias, principalEmailAlias;
	
	LoginRequest loginRequest;
	LoginResponse loginResponse;
	
	@BeforeEach
	public void setUp() throws Exception {
		credential = new LoginCredentials();
		credential.setEmail(username);
		credential.setPassword(password);
		
		userInfo = new UserInfo(false, userId, DEFAULT_REALM_ID);
		userInfo.setRealmAnonymousUserId(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());
		
		alias = "alias";
		principalAlias = new PrincipalAlias();
		principalAlias.setPrincipalId(userId);
		principalAlias.setAlias(alias);
		principalAlias.setAliasId(2222L);
		principalAlias.setType(AliasType.USER_NAME);
		
		aliasEmail = "user_alternative@test.com";
		principalEmailAlias = new PrincipalAlias();
		principalEmailAlias.setPrincipalId(userId);
		principalEmailAlias.setAliasId(3333L);
		principalEmailAlias.setAlias(aliasEmail);
		principalEmailAlias.setType(AliasType.USER_EMAIL);
		
		loginRequest = new LoginRequest();
		loginRequest.setAuthenticationReceipt("receipt");
		loginRequest.setUsername("username");
		loginRequest.setPassword("password");
		
		loginResponse = new LoginResponse();
		loginResponse.setAcceptsTermsOfUse(true);
		loginResponse.setAuthenticationReceipt("newReceipt");
		loginResponse.setSessionToken("sessionToken");
		
	}
	
	@Test
	public void testSignTermsOfService() {
		TermsOfServiceSignRequest request = new TermsOfServiceSignRequest()
			.setAccessToken(ACCESS_TOKEN)
			.setTermsOfServiceVersion("1.0.0");
		
		when(mockOidcManager.validateAccessToken(ACCESS_TOKEN)).thenReturn(new ValidatedAccessToken(""+userId, null));
		
		// method under test
		service.signTermsOfService(request);
		
		verify(mockOidcManager).validateAccessToken(ACCESS_TOKEN);
		verify(mockTosManager).signTermsOfService(userId, "1.0.0");
	}
	
	@Test
	public void testSignTermsOfServiceWithReadOnlyImpersonationToken() {
		TermsOfServiceSignRequest request = new TermsOfServiceSignRequest()
			.setAccessToken(ACCESS_TOKEN)
			.setTermsOfServiceVersion("1.0.0");
		
		when(mockOidcManager.validateAccessToken(ACCESS_TOKEN)).thenReturn(new ValidatedAccessToken(""+userId, null, "999"));
		
		assertThrows(UnauthorizedException.class, () -> {
			// method under test
			service.signTermsOfService(request);
		});
		
		verify(mockTosManager, never()).signTermsOfService(anyLong(), any());
	}
	
	@SuppressWarnings("unchecked")
	private void mockAudience(String accessToken, String audience) {
		Jwt<JwsHeader, Claims> mockJwt = Mockito.mock(Jwt.class);
		Claims mockClaims = Mockito.mock(Claims.class);
		when(mockOidcTokenManger.parseJWT(accessToken)).thenReturn(mockJwt);
		when(mockJwt.getBody()).thenReturn(mockClaims);
		when(mockClaims.getAudience()).thenReturn(audience);
	}
	
	@Test
	public void testCreateReadOnlyAccessToken() {
		mockAudience(ACCESS_TOKEN, AuthorizationConstants.SYNAPSE_OAUTH_CLIENT_ID);
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockAuthenticationManager.createReadOnlyImpersonationToken(userInfo, 456L, "endpoint")).thenReturn("token");
		
		// method under test
		AccessTokenGenerationResponse response = service.createReadOnlyAccessToken(userId, ACCESS_TOKEN, 456L, "endpoint");
		
		assertEquals(new AccessTokenGenerationResponse().setToken("token"), response);
		verify(mockAuthenticationManager).createReadOnlyImpersonationToken(userInfo, 456L, "endpoint");
	}
	
	@Test
	public void testCreateReadOnlyAccessTokenWithOAuthClientToken() {
		mockAudience(ACCESS_TOKEN, "12345");
		
		assertThrows(UnauthorizedException.class, () -> {
			// method under test
			service.createReadOnlyAccessToken(userId, ACCESS_TOKEN, 456L, "endpoint");
		});
		
		verify(mockAuthenticationManager, never()).createReadOnlyImpersonationToken(any(), any(), any());
	}
	
	@Test
	public void testCreateReadOnlyAccessTokenWithoutBearerToken() {
		assertThrows(UnauthorizedException.class, () -> {
			// method under test
			service.createReadOnlyAccessToken(userId, null, 456L, "endpoint");
		});
		
		verify(mockAuthenticationManager, never()).createReadOnlyImpersonationToken(any(), any(), any());
	}
	
	@Test
	public void testSignTermsOfServiceWithoutVersion() {
		TermsOfServiceSignRequest request = new TermsOfServiceSignRequest()
			.setAccessToken(ACCESS_TOKEN)
			.setTermsOfServiceVersion(null);
		
		when(mockOidcManager.validateAccessToken(ACCESS_TOKEN)).thenReturn(new ValidatedAccessToken(""+userId, null));
		
		// method under test
		service.signTermsOfService(request);
		
		verify(mockOidcManager).validateAccessToken(ACCESS_TOKEN);
		verify(mockTosManager).signTermsOfService(userId, null);
	}
	
	@Test
	public void testGetTermsOfServiceInfo() {
		TermsOfServiceInfo tosInfo = new TermsOfServiceInfo();
		
		when(mockTosManager.getTermsOfServiceInfo()).thenReturn(tosInfo);
		
		assertEquals(tosInfo, service.getTermsOfServiceInfo());
	}
	
	@Test
	public void testGetUserTermsOfServiceStatus() {
		TermsOfServiceStatus status = new TermsOfServiceStatus();
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		
		when(mockTosManager.getUserTermsOfServiceStatus(userInfo)).thenReturn(status);
		
		assertEquals(status, service.getUserTermsOfServiceStatus(userId));
	}
	
	@Test
	public void testUpdateTermsOfServiceRequirements() {
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		
		TermsOfServiceRequirements req = new TermsOfServiceRequirements();
		TermsOfServiceInfo info = new TermsOfServiceInfo();
		
		when(mockTosManager.updateTermsOfServiceRequirements(userInfo, req)).thenReturn(info);
		
		assertEquals(info, service.updateTermsOfServiceRequirements(userId, req));
	}
	
	@Test
	public void testGetOAuthAuthenticationUrl(){
		OAuthUrlRequest request = new OAuthUrlRequest();
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("http://domain.com");
		request.setState("some state");
		String authUrl = "https://auth.org";
		when(mockOAuthManager.getAuthorizationUrl(request.getProvider(), request.getRedirectUrl(), request.getState())).thenReturn(authUrl);
		OAuthUrlResponse response = service.getOAuthAuthenticationUrl(request);
		assertNotNull(response);
		assertEquals(authUrl, response.getAuthorizationUrl());
	}
	
	
	@Test
	public void testValidateOAuthAuthenticationCode() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L)));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verifyNoMoreInteractions(mockUserManager);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithNoBoundAliasAndEmailMatch() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		
		PrincipalOidcBinding oidcBinding = new PrincipalOidcBinding().setUserId(userId).setAliasId(null);
		
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(oidcBinding));
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenReturn(alias);
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail(info.getUsersVerifiedEmail());
		verify(mockUserManager).setOidcBindingAlias(oidcBinding, alias);
		verifyNoMoreInteractions(mockUserManager);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithNoBoundAliasAndAliasMatch() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		info.setAliasAndType(new AliasAndType("alias", AliasType.USER_ORCID));
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		
		PrincipalOidcBinding oidcBinding = new PrincipalOidcBinding().setUserId(userId).setAliasId(null);
		
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(oidcBinding));
		when(mockUserManager.lookupUserByAliasType(any(), any())).thenReturn(alias);
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail(info.getUsersVerifiedEmail());
		verify(mockUserManager).lookupUserByAliasType(AliasType.USER_ORCID, "alias");
		verify(mockUserManager).setOidcBindingAlias(oidcBinding, alias);
		verifyNoMoreInteractions(mockUserManager);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithNoBoundAliasAndNoAliasFound() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
				
		PrincipalOidcBinding oidcBinding = new PrincipalOidcBinding().setBindingId(12345L).setUserId(123L).setAliasId(null);
		
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(oidcBinding));
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenThrow(NotFoundException.class);
		
		String result = assertThrows(NotFoundException.class, () -> {
			//call under test
			service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		}).getMessage();
		
		assertEquals("Could not find a user matching the GOOGLE_OAUTH_2_0 provider information.", result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail(info.getUsersVerifiedEmail());
		verify(mockUserManager).deleteOidcBinding(oidcBinding.getBindingId());
		verifyNoMoreInteractions(mockUserManager);
		verifyNoMoreInteractions(mockAuthenticationManager);
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithNoBoundAliasAndNoAliasFoundNonAliasProvider() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.NIH_RESEARCHER_AUTH_SERVICE);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		long userId = 123L;
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		
		PrincipalOidcBinding oidcBinding = new PrincipalOidcBinding().setBindingId(12345L).setUserId(123L).setAliasId(null);
		
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(oidcBinding));
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verifyNoMoreInteractions(mockUserManager);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithNoBoundAliasAndUserMismatch() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setAliasId(789L);
		alias.setPrincipalId(userId);
		
		PrincipalOidcBinding oidcBinding = new PrincipalOidcBinding().setBindingId(12345L).setUserId(123L).setAliasId(null);
		
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(oidcBinding));
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenReturn(alias);
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
				
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail(info.getUsersVerifiedEmail());
		verify(mockUserManager).deleteOidcBinding(oidcBinding.getBindingId());
		verify(mockUserManager).bindUserToOidcSubject(alias, OAuthProvider.GOOGLE_OAUTH_2_0, "abcd");
		verifyNoMoreInteractions(mockUserManager);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithEmailFallback() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.empty());
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenReturn(alias);
		when(mockUserManager.bindUserToOidcSubject(any(), any(), any())).thenReturn(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");

		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail(info.getUsersVerifiedEmail());
		verify(mockUserManager).bindUserToOidcSubject(alias, request.getProvider(), info.getSubject());
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithAliasFallback() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setSubject("abcd");
		info.setAliasAndType(new AliasAndType("alias", AliasType.USER_ORCID));
		
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.empty());
		when(mockUserManager.lookupUserByAliasType(any(), any())).thenReturn(alias);
		when(mockUserManager.bindUserToOidcSubject(any(), any(), any())).thenReturn(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");

		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByAliasType(AliasType.USER_ORCID, "alias");
		verify(mockUserManager).bindUserToOidcSubject(alias, request.getProvider(), info.getSubject());
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWithEmailNotFoundAndAliasFallback() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		info.setAliasAndType(new AliasAndType("alias", AliasType.USER_ORCID));
		
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.empty());
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenThrow(NotFoundException.class);
		when(mockUserManager.lookupUserByAliasType(any(), any())).thenReturn(alias);
		when(mockUserManager.bindUserToOidcSubject(any(), any(), any())).thenReturn(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");

		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(DEFAULT_REALM_ID));
		
		//call under test
		LoginResponse result = service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		
		assertEquals(authMgrLoginResponse, result);
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail("first.last@domain.com");
		verify(mockUserManager).lookupUserByAliasType(AliasType.USER_ORCID, "alias");
		verify(mockUserManager).bindUserToOidcSubject(alias, request.getProvider(), info.getSubject());
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	// PLFM-10109: an Arcus login whose email matched a Synapse-realm account bound that account to the Arcus subject
	@Test
	public void testValidateOAuthAuthenticationCodeWithNonAliasProviderAndNoBinding() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ARCUS_BIOSCIENCES);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@arcusbio.com");
		info.setSubject("00u2m9l0blAPEL5lB357");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.empty());

		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		}).getMessage();

		assertEquals("Could not find a user matching the ARCUS_BIOSCIENCES provider information.", message);

		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager, never()).lookupUserByUsernameOrEmail(any());
		verify(mockUserManager, never()).bindUserToOidcSubject(any(), any(), any());
		verifyNoMoreInteractions(mockUserManager);
		verifyNoMoreInteractions(mockAuthenticationManager);
	}

	@Test
	public void testValidateOAuthAuthenticationCodeWithNoMatch() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		info.setAliasAndType(new AliasAndType("alias", AliasType.USER_ORCID));
		
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.empty());
		when(mockUserManager.lookupUserByUsernameOrEmail(any())).thenThrow(NotFoundException.class);
		when(mockUserManager.lookupUserByAliasType(any(), any())).thenThrow(NotFoundException.class);
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");

		String result = assertThrows(NotFoundException.class, () -> {			
			service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		}).getMessage();
		
		assertEquals("Could not find a user matching the ORCID provider information.", result);
				
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).lookupOidcBindingBySubject(request.getProvider(), info.getSubject());
		verify(mockUserManager).lookupUserByUsernameOrEmail("first.last@domain.com");
		verify(mockUserManager).lookupUserByAliasType(AliasType.USER_ORCID, "alias");
	}
	
	@Test
	public void testCreateAccountViaOauth() throws NotFoundException{
		OAuthAccountCreationRequest request = new OAuthAccountCreationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		request.setUserName("uname");
		
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		
		when(mockUserManager.createUser((NewUser)any())).thenReturn(userId);
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockAuthenticationManager.loginWithNoPasswordCheck(anyLong(), any(), any())).thenReturn(authMgrLoginResponse);
		
		//call under test
		LoginResponse result = service.createAccountViaOauth(request, ISSUER);
		assertEquals(authMgrLoginResponse, result);
		
		NewUser expectedUser = new NewUser();
		expectedUser.setEmail(info.getUsersVerifiedEmail());
		expectedUser.setFirstName(info.getFirstName());
		expectedUser.setLastName(info.getLastName());
		expectedUser.setUserName(request.getUserName());
		expectedUser.setOauthProvider(request.getProvider());
		expectedUser.setSubject(info.getSubject());
		
		verify(mockOAuthManager).validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl());
		verify(mockUserManager).createUser(expectedUser);
		verify(mockAuthenticationManager).loginWithNoPasswordCheck(userId, ISSUER,
				IdentityProviderName.valueOf(request.getProvider().toString()));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeEmailNull() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail(null);
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), 
				request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);

		//call under test
		assertThrows(IllegalArgumentException.class, ()->service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER));
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeWrongRealm() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L)));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		String otherRealmId="5"; // userInfo is in DEFAULT_REALM ("0"), so we use a mismatching realm ID
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(otherRealmId));
		
		assertThrows(IllegalArgumentException.class, ()-> {
			//call under test
			service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		});
	}
	
	@Test
	public void testValidateOAuthAuthenticationCodeNoRealm() throws NotFoundException{
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		ProvidedUserInfo info = new ProvidedUserInfo();
		info.setUsersVerifiedEmail("first.last@domain.com");
		info.setSubject("abcd");
		when(mockOAuthManager.validateUserWithProvider(request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(info);
		PrincipalAlias alias = new PrincipalAlias();
		long userId = 3456L;
		alias.setPrincipalId(userId);
		when(mockUserManager.lookupOidcBindingBySubject(any(), any())).thenReturn(Optional.of(new PrincipalOidcBinding().setUserId(userId).setAliasId(456L)));
		LoginResponse authMgrLoginResponse = new LoginResponse();
		authMgrLoginResponse.setAcceptsTermsOfUse(true);
		authMgrLoginResponse.setAccessToken(ACCESS_TOKEN);
		authMgrLoginResponse.setAuthenticationReceipt("authentication-receipt");
		
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.empty());
		
		assertThrows(IllegalStateException.class, ()-> {
			//call under test
			service.validateOAuthAuthenticationCodeAndLogin(request, ISSUER);
		});
	}
	
	@Test
	public void testBindExternalID() throws NotFoundException{
		String realmId = "3";
		userInfo = new UserInfo(false, userId, realmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		String aliasName = "name";
		AliasType type = AliasType.USER_ORCID;
		Long principalId = 101L;
		PrincipalAlias principalAlias = new PrincipalAlias();
		principalAlias.setAlias(aliasName);
		principalAlias.setPrincipalId(principalId);
		principalAlias.setType(type);
		when(mockUserManager.bindAlias(aliasName, type, principalId)).thenReturn(principalAlias);
		AliasAndType aliasAndType = new AliasAndType(aliasName, AliasType.USER_ORCID);
		when(mockOAuthManager.retrieveProvidersId(
				request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(aliasAndType);

		when(mockUserManager.getUserInfo(principalId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(realmId));
		
		// method under test
		PrincipalAlias result = service.bindExternalID(principalId, request);
		assertEquals(principalAlias, result);
	}
	
	@Test
	public void testBindExternalIDAnonymous() throws Exception {
		Long anonId = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();
		UserInfo anonUserInfo= new UserInfo(false, anonId, "0");
		anonUserInfo.setRealmAnonymousUserId(anonId);
		when(mockUserManager.getUserInfo(anonId)).thenReturn(anonUserInfo);
		assertThrows(UnauthorizedException.class, ()->service.bindExternalID(
				AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId(), null));
	}

	@Test
	public void testBindExternalIDWrongRealm() throws NotFoundException{
		String userRealmId = "3";
		String requestRealmId = "4";
		userInfo = new UserInfo(false, userId, userRealmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		String aliasName = "name";
		Long principalId = 101L;
		AliasAndType aliasAndType = new AliasAndType(aliasName, AliasType.USER_ORCID);
		when(mockOAuthManager.retrieveProvidersId(
				request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(aliasAndType);

		when(mockUserManager.getUserInfo(principalId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(requestRealmId));
		
		// method under test
		assertThrows(IllegalArgumentException.class, ()->{
			service.bindExternalID(principalId, request);
		});
	}
	

	@Test
	public void testBindExternalIDNoRealm() throws NotFoundException{
		String userRealmId = "3";
		userInfo = new UserInfo(false, userId, userRealmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.ORCID);
		request.setRedirectUrl("https://domain.com");
		String aliasName = "name";
		Long principalId = 101L;
		AliasAndType aliasAndType = new AliasAndType(aliasName, AliasType.USER_ORCID);
		when(mockOAuthManager.retrieveProvidersId(
				request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(aliasAndType);

		when(mockUserManager.getUserInfo(principalId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.empty());
		
		// method under test
		assertThrows(IllegalArgumentException.class, ()->{
			service.bindExternalID(principalId, request);
		});
	}
	

	@Test
	public void testBindOIDCIdentity() {
		String realmId = "3";
		userInfo = new UserInfo(false, userId, realmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");
		String subject = "subject-123";

		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(realmId));
		ProvidedUserInfo providedUserInfo = new ProvidedUserInfo();
		providedUserInfo.setSubject(subject);
		when(mockOAuthManager.validateUserWithProvider(
				request.getProvider(), request.getAuthenticationCode(), request.getRedirectUrl())).thenReturn(providedUserInfo);

		// call under test
		service.bindOIDCIdentity(userId, request);

		PrincipalAlias expectedAlias = new PrincipalAlias().setPrincipalId(userId);
		verify(mockUserManager).bindUserToOidcSubject(eq(expectedAlias), eq(OAuthProvider.GOOGLE_OAUTH_2_0), eq(subject));
	}

	@Test
	public void testBindOIDCIdentityWithAnonymous() {
		Long anonId = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();
		UserInfo anonUserInfo = new UserInfo(false, anonId, "0");
		anonUserInfo.setRealmAnonymousUserId(anonId);
		when(mockUserManager.getUserInfo(anonId)).thenReturn(anonUserInfo);
		assertThrows(UnauthorizedException.class, () -> service.bindOIDCIdentity(anonId, null));
	}

	@Test
	public void testBindOIDCIdentityWithWrongRealm() {
		String userRealmId = "3";
		String requestRealmId = "4";
		userInfo = new UserInfo(false, userId, userRealmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");

		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.of(requestRealmId));

		// call under test
		assertThrows(IllegalArgumentException.class, () -> {
			service.bindOIDCIdentity(userId, request);
		});
		verify(mockOAuthManager, never()).validateUserWithProvider(any(), any(), any());
	}

	@Test
	public void testBindOIDCIdentityWithNoRealm() {
		String userRealmId = "3";
		userInfo = new UserInfo(false, userId, userRealmId);
		OAuthValidationRequest request = new OAuthValidationRequest();
		request.setAuthenticationCode("some code");
		request.setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		request.setRedirectUrl("https://domain.com");

		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockRealmDao.getRealmIdForIdentityProvider(any())).thenReturn(Optional.empty());

		// call under test
		assertThrows(IllegalArgumentException.class, () -> {
			service.bindOIDCIdentity(userId, request);
		});
		verify(mockOAuthManager, never()).validateUserWithProvider(any(), any(), any());
	}

	@Test
	public void testUnbindExternalID() throws NotFoundException{
		Long principalId = 101L;
		when(mockOAuthManager.getAliasTypeForProvider(OAuthProvider.ORCID)).thenReturn(AliasType.USER_ORCID);
		String aliasName = "name";
		when(mockUserManager.getUserInfo(principalId)).thenReturn(userInfo);
		
		service.unbindExternalID(principalId, OAuthProvider.ORCID, aliasName);

		verify(mockOAuthManager).getAliasTypeForProvider(OAuthProvider.ORCID);
		verify(mockUserManager).unbindAlias(aliasName, AliasType.USER_ORCID, principalId);
	}

	@Test
	public void testUnbindOIDCIdentity() {
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);

		// Call under test
		service.unbindOIDCIdentity(userId, OAuthProvider.ORCID);

		verify(mockUserManager).deleteOidcBinding(userInfo.getId(), OAuthProvider.ORCID);
	}

	@Test
	public void testUnbindOIDCIdentityWithAnonymous() {
		Long anonId = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId();
		UserInfo anonUserInfo = new UserInfo(false, anonId, "0");
		anonUserInfo.setRealmAnonymousUserId(anonId);
		when(mockUserManager.getUserInfo(anonId)).thenReturn(anonUserInfo);

		// Call under test
		assertThrows(UnauthorizedException.class, () -> service.unbindOIDCIdentity(anonId, OAuthProvider.ORCID));

		verify(mockUserManager, never()).deleteOidcBinding(any(), any());
	}
	
	@Test
	public void testChangePassword(){
		ChangePasswordWithToken changePassword = new ChangePasswordWithToken();
		when(mockAuthenticationManager.changePassword(changePassword)).thenReturn(userId);


		service.changePassword(changePassword);

		verify(mockAuthenticationManager).changePassword(changePassword);
		verify(mockMessageManager).sendPasswordChangeConfirmationEmail(userId);
	}

	@Test
	public void testChangePasswordWithEmailFailure(){
		ChangePasswordWithCurrentPassword changePassword = new ChangePasswordWithCurrentPassword();
		when(mockAuthenticationManager.changePassword(changePassword)).thenReturn(userId);
		IllegalStateException error = new IllegalStateException("SES unavailable");
		doThrow(error).when(mockMessageManager).sendPasswordChangeConfirmationEmail(userId);

		// call under test
		IllegalStateException result = assertThrows(IllegalStateException.class, () -> service.changePassword(changePassword));

		assertEquals(error, result);
	}

	@Test
	public void testPasswordChangeFailureNoEmailIsSent(){
		ChangePasswordWithCurrentPassword changePassword = new ChangePasswordWithCurrentPassword();
		IllegalArgumentException error = new IllegalArgumentException("Password is too weak");
		when(mockAuthenticationManager.changePassword(changePassword)).thenThrow(error);

		// call under test
		IllegalArgumentException result = assertThrows(IllegalArgumentException.class, () -> service.changePassword(changePassword));

		assertEquals(error, result);
		verify(mockMessageManager, never()).sendPasswordChangeConfirmationEmail(anyLong());
	}

	@Test
	public void testSendPasswordResetEmail(){
		String email = "user@test.com";
		String passwordResetUrlPrefix = "synapse.org";
		PasswordResetSignedToken token = new PasswordResetSignedToken();
		when(mockUserManager.lookupUserByUsernameOrEmail(email)).thenReturn(principalAlias);
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		when(mockAuthenticationManager.createPasswordResetToken(principalAlias.getPrincipalId())).thenReturn(token);

		//method under test
		service.sendPasswordResetEmail(passwordResetUrlPrefix, email);

		verify(mockUserManager).lookupUserByUsernameOrEmail(email);
		verify(mockAuthenticationManager).createPasswordResetToken(principalAlias.getPrincipalId());
		verify(mockMessageManager).sendNewPasswordResetEmail(passwordResetUrlPrefix, token, principalAlias);
	}

	@Test
	public void testSendPasswordResetEmail_UserNotFound(){
		String email = "user@test.com";
		String passwordResetUrlPrefix = "synapse.org";
		when(mockUserManager.lookupUserByUsernameOrEmail(email)).thenThrow(NotFoundException.class);

		//method under test
		service.sendPasswordResetEmail(passwordResetUrlPrefix, email);

		verify(mockUserManager).lookupUserByUsernameOrEmail(email);
		//expect no errors to be throw but the token should never be generated and sent
		verify(mockAuthenticationManager, never()).createPasswordResetToken(anyLong());
		verify(mockMessageManager, never()).sendNewPasswordResetEmail(anyString(), any(), any());
	}
	
	@Test
	public void testSendPasswordResetEmailWithEmailAlias() {
		when(mockUserManager.lookupUserByUsernameOrEmail(aliasEmail)).thenReturn(principalEmailAlias);
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);

		String passwordResetUrlPrefix = "synapse.org";
		
		PasswordResetSignedToken token = new PasswordResetSignedToken();
		
		when(mockAuthenticationManager.createPasswordResetToken(principalEmailAlias.getPrincipalId())).thenReturn(token);
		
		service.sendPasswordResetEmail(passwordResetUrlPrefix, aliasEmail);
		
		verify(mockUserManager).lookupUserByUsernameOrEmail(aliasEmail);
		verify(mockAuthenticationManager).createPasswordResetToken(principalEmailAlias.getPrincipalId());
		verify(mockMessageManager).sendNewPasswordResetEmail(passwordResetUrlPrefix, token, principalEmailAlias);	
	}
	
	@Test
	public void testSendPasswordResetEmailNotInSynapseRealm() {
		String nonSynapseRealmId = "5";
		UserInfo nonSynapseRealmUserInfo = new UserInfo(false, userId, nonSynapseRealmId);
		
		String email = "user@test.com";
		String passwordResetUrlPrefix = "synapse.org";
		PasswordResetSignedToken token = new PasswordResetSignedToken();
		when(mockUserManager.lookupUserByUsernameOrEmail(email)).thenReturn(principalAlias);
		when(mockUserManager.getUserInfo(userId)).thenReturn(nonSynapseRealmUserInfo);

		assertThrows(IllegalArgumentException.class, ()->{
			//method under test
			service.sendPasswordResetEmail(passwordResetUrlPrefix, email);
		});
	}

	@Test
	public void testHasUserAcceptedTermsOfService() {
		when(mockTosManager.hasUserAcceptedTermsOfService(userInfo)).thenReturn(true);
		when(mockUserManager.getUserInfo(userId)).thenReturn(userInfo);
		
		// method under test
		assertTrue(service.hasUserAcceptedTermsOfService(userId));		
	}
	
	@Test
	public void testRevokeSessionAccessToken() {
		service.revokeSessionAccessToken(ACCESS_TOKEN);
		
		verify(mockOidcTokenManger).revokeOIDCAccessToken(ACCESS_TOKEN);
	}
	
	@Test
	public void testRevokeAllSessionAccessTokensWithSameUser() {
		
		service.revokeAllSessionAccessTokens(userId, userId);
		
		verify(mockOidcTokenManger).revokeOIDCAccessTokens(userId);
		verifyNoMoreInteractions(mockUserManager);
	}
	
	@Test
	public void testRevokeAllSessionAccessTokensWithDifferentUserAndAdmin() {
		Long adminUserId = 1L;
		
		when(mockUserManager.getUserInfo(adminUserId)).thenReturn(new UserInfo(true, adminUserId, DEFAULT_REALM_ID));
		
		service.revokeAllSessionAccessTokens(adminUserId, userId);
		
		verify(mockOidcTokenManger).revokeOIDCAccessTokens(userId);
	}
	
	@Test
	public void testRevokeAllSessionAccessTokensWithDifferentUserAndNotAnAdmin() {
		Long otherUserId = 1L;
		
		when(mockUserManager.getUserInfo(otherUserId)).thenReturn(new UserInfo(false, otherUserId, DEFAULT_REALM_ID));
		
		String message = assertThrows(UnauthorizedException.class, () -> {			
			service.revokeAllSessionAccessTokens(otherUserId, userId);
		}).getMessage();
		
		assertEquals("You are not authorized to perform this operation.", message);
		
		verifyNoMoreInteractions(mockOidcTokenManger);
	}
}
