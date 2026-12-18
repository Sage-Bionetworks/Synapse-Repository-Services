package org.sagebionetworks.repo.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.model.AuthorizationConstants.DEFAULT_REALM_ID;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.CallersContextThreadLocal;
import org.sagebionetworks.repo.model.CertifiedUsersDAO;
import org.sagebionetworks.repo.model.GroupMembersDAO;
import org.sagebionetworks.repo.model.NameConflictException;
import org.sagebionetworks.repo.model.RealmDao;
import org.sagebionetworks.repo.model.SessionIdThreadLocal;
import org.sagebionetworks.repo.model.TeamConstants;
import org.sagebionetworks.repo.model.TraceParentThreadLocal;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserGroup;
import org.sagebionetworks.repo.model.UserGroupDAO;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.UserProfile;
import org.sagebionetworks.repo.model.UserProfileDAO;
import org.sagebionetworks.repo.model.auth.AuthenticationDAO;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.IdentityProvider;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.auth.NewUser;
import org.sagebionetworks.repo.model.auth.OAuthIdentityProvider;
import org.sagebionetworks.repo.model.auth.RealmPrincipal;
import org.sagebionetworks.repo.model.auth.SynapseIdentityProvider;
import org.sagebionetworks.repo.model.dao.NotificationEmailDAO;
import org.sagebionetworks.repo.model.dbo.DBOBasicDao;
import org.sagebionetworks.repo.model.dbo.auth.UserStatusDao;
import org.sagebionetworks.repo.model.dbo.principal.PrincipalOIDCBindingDao;
import org.sagebionetworks.repo.model.dbo.principal.PrincipalOidcBinding;
import org.sagebionetworks.repo.model.oauth.OAuthProvider;
import org.sagebionetworks.repo.model.principal.AliasType;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.model.principal.PrincipalAliasDAO;
import org.sagebionetworks.repo.web.NotFoundException;

import com.google.common.collect.Lists;
import com.google.common.collect.Sets;

@ExtendWith(MockitoExtension.class)
public class UserManagerImplUnitTest {

	@Mock
	private UserGroupDAO mockUserGroupDAO;
	@Mock
	private RealmDao mockRealmDao;
	@Mock
	private UserProfileDAO userProfileDAO;
	@Mock
	private GroupMembersDAO mockGroupMembersDAO;
	@Mock
	private CertifiedUsersDAO mockCertifiedUsersDAO;
	@Mock
	private AuthenticationDAO mockAuthDAO;
	@Mock
	private DBOBasicDao basicDAO;
	@Mock
	private PrincipalAliasDAO mockPrincipalAliasDAO;
	@Mock
	private NotificationEmailDAO notificationEmailDao;
	@Mock
	private PrincipalOIDCBindingDao mockPrincipalOidcDao;
	@Mock
	private UserStatusDao mockUserStatusDao;
	
	@InjectMocks
	private UserManagerImpl userManager;
	
	
	private UserInfo admin;
	private UserInfo notAdmin;
	
	private static final String MOCK_GROUP_ID = "-1";
	@Mock
	private UserGroup mockUserGroup;
	private String alias;
	private PrincipalAlias principalAlias;
	private String sessionId;
	private RealmPrincipal defaultRealmPrincipals;
	private RealmPrincipal altRealmPrincipals;
	
	private static final String REALM_ID = "1";
	private static final String REALM_ANONYMOUS_ID = "101";
	private static final String REALM_AUTH_USERS_ID = "102";
	private static final String REALM_PUBLIC_ID = "103";
	
	@BeforeEach
	public void setUp() throws Exception {
		admin = new UserInfo(true, 1L, DEFAULT_REALM_ID);
		notAdmin = new UserInfo(false, 2L, DEFAULT_REALM_ID);
		
		alias = "alias";
		principalAlias = new PrincipalAlias();
		principalAlias.setAlias(alias);
		principalAlias.setAliasId(3333L);
		principalAlias.setPrincipalId(123L);
		principalAlias.setType(AliasType.USER_NAME);
		sessionId = SessionIdThreadLocal.createNewSessionIdForThread();
		defaultRealmPrincipals = new RealmPrincipal();
		defaultRealmPrincipals.setRealmId(DEFAULT_REALM_ID);
		defaultRealmPrincipals.setAnonymousUser(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString());
		defaultRealmPrincipals.setAuthenticatedUsers(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.AUTHENTICATED_USERS_GROUP.getPrincipalId().toString());
		defaultRealmPrincipals.setPublicGroup(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.PUBLIC_GROUP.getPrincipalId().toString());
		altRealmPrincipals = new RealmPrincipal();
		altRealmPrincipals.setRealmId(REALM_ID);
		altRealmPrincipals.setAnonymousUser(REALM_ANONYMOUS_ID);
		altRealmPrincipals.setAuthenticatedUsers(REALM_AUTH_USERS_ID);
		altRealmPrincipals.setPublicGroup(REALM_PUBLIC_ID);

	}
	
	@AfterEach
	public void after() {
		SessionIdThreadLocal.clearThreadsSessionId();
		CallersContextThreadLocal.clear();
		TraceParentThreadLocal.clearThreadsTraceParent();
	}
	
	@Test
	public void testGetUserInfo() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		
		UserGroup someGroup = new UserGroup();
		someGroup.setIsIndividual(false);
		someGroup.setId("222");
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.singletonList(someGroup));
		when(mockAuthDAO.isTwoFactorAuthEnabled(anyLong())).thenReturn(true);
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);
		when(mockCertifiedUsersDAO.isCertifiedUser(anyString())).thenReturn(true);

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);
		
		assertEquals(new CallersContext().setSessionId(sessionId), userInfo.getContext());
		
		verify(mockAuthDAO).isTwoFactorAuthEnabled(principalId);
		
		assertFalse(userInfo.isAdmin());
		Set<Long> expectedUserGroupIds = new HashSet<Long>();
		expectedUserGroupIds.add(Long.parseLong(someGroup.getId()));
		expectedUserGroupIds.add(principalId);
		expectedUserGroupIds.add(Long.parseLong(REALM_AUTH_USERS_ID));
		expectedUserGroupIds.add(Long.parseLong(REALM_PUBLIC_ID));

		assertEquals(expectedUserGroupIds, userInfo.getGroups());
		assertEquals(principalId, userInfo.getId());
		assertTrue(userInfo.hasTwoFactorAuthEnabled());
	}
	
	@Test
	public void testGetUserInfoWithCallersTokenContext() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.emptyList());
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);

		CallersContextThreadLocal.set(principalId, new CallersContext().setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)
				.setActorClientId("789").setTaskId(9L).setTaskRunId(10L));

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);

		assertEquals(new CallersContext().setSessionId(sessionId).setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)
				.setActorClientId("789").setTaskId(9L).setTaskRunId(10L), userInfo.getContext());
		assertEquals(Optional.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE), userInfo.getAuthenticatingIdentityProvider());
	}

	@Test
	public void testGetUserInfoWithRequestsTraceparent() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.emptyList());
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);
		String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
		TraceParentThreadLocal.setThreadsTraceParent(traceparent);

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);

		assertEquals(new CallersContext().setSessionId(sessionId).setTraceparent(traceparent), userInfo.getContext());
	}

	/**
	 * Stubs a user who is an administrator and a member of the Access and Compliance Team.
	 */
	private void stubAdminAndACTMember(Long principalId) {
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		UserGroup administrators = new UserGroup();
		administrators.setId(TeamConstants.ADMINISTRATORS_TEAM_ID.toString());
		UserGroup act = new UserGroup();
		act.setId(TeamConstants.ACT_TEAM_ID.toString());
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(List.of(administrators, act));
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);
	}

	@Test
	public void testGetUserInfoWithAdminAndACTMembersSession() {
		Long principalId = 111L;
		stubAdminAndACTMember(principalId);

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);

		assertTrue(userInfo.isAdmin());
		assertTrue(AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo));
	}

	@Test
	public void testGetUserInfoWithAdminAndACTMembersRunAccessToken() {
		Long principalId = 111L;
		stubAdminAndACTMember(principalId);
		CallersContextThreadLocal.set(principalId, new CallersContext().setActorClientId("789").setTaskId(9L).setTaskRunId(10L));

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);

		assertFalse(userInfo.isAdmin());
		assertFalse(AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo));
		assertTrue(userInfo.getGroups().containsAll(Set.of(TeamConstants.ADMINISTRATORS_TEAM_ID, TeamConstants.ACT_TEAM_ID)));
	}

	@Test
	public void testGetUserInfoWithOtherPrincipalsTokenContext() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.emptyList());
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);

		// The request authenticated a different principal, so the one whose UserInfo is built gets no
		// identity provider or acting client
		CallersContextThreadLocal.set(999L, new CallersContext().setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)
				.setActorClientId("789").setTaskId(9L).setTaskRunId(10L));

		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);

		assertEquals(new CallersContext().setSessionId(sessionId), userInfo.getContext());
	}

	@Test
	public void testGetUserInfoAnonymous() {
		Long principalId = Long.parseLong(REALM_ANONYMOUS_ID);
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.EMPTY_LIST);
		when(mockAuthDAO.isTwoFactorAuthEnabled(anyLong())).thenReturn(false);
		when(mockRealmDao.getRealmPrincipals(REALM_ID)).thenReturn(altRealmPrincipals);
		when(mockCertifiedUsersDAO.isCertifiedUser(anyString())).thenReturn(true);
		
		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);
		
		assertFalse(userInfo.isAdmin());
		Set<Long> expectedUserGroupIds = new HashSet<Long>();
		expectedUserGroupIds.add(principalId);
		expectedUserGroupIds.add(Long.parseLong(REALM_PUBLIC_ID));

		assertEquals(expectedUserGroupIds, userInfo.getGroups());
		assertEquals(principalId, userInfo.getId());
		assertFalse(userInfo.hasTwoFactorAuthEnabled());
	}
	
	@Test
	public void testGetUserInfoWithNoSessionId() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(DEFAULT_REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		
		UserGroup someGroup = new UserGroup();
		someGroup.setIsIndividual(false);
		someGroup.setId("222");
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.singletonList(someGroup));
		when(mockAuthDAO.isTwoFactorAuthEnabled(anyLong())).thenReturn(true);
		when(mockRealmDao.getRealmPrincipals(DEFAULT_REALM_ID)).thenReturn(defaultRealmPrincipals);
		when(mockCertifiedUsersDAO.isCertifiedUser(anyString())).thenReturn(true);

		SessionIdThreadLocal.clearThreadsSessionId();
		
		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);
		
		assertEquals(new CallersContext().setSessionId("missing"), userInfo.getContext());
	}
	
	@Test
	public void testGetAdminUserInfo() {
		Long principalId = 111L;
		UserGroup principal = new UserGroup();
		principal.setId(principalId.toString());
		principal.setIsIndividual(true);
		principal.setRealmId(DEFAULT_REALM_ID);
		when(mockUserGroupDAO.get(principalId)).thenReturn(principal);
		
		UserGroup adminGroup = new UserGroup();
		adminGroup.setIsIndividual(false);
		adminGroup.setId(TeamConstants.ADMINISTRATORS_TEAM_ID.toString());
		when(mockGroupMembersDAO.getUsersGroups(principalId.toString())).thenReturn(Collections.singletonList(adminGroup));
		when(mockAuthDAO.isTwoFactorAuthEnabled(anyLong())).thenReturn(true);
		when(mockRealmDao.getRealmPrincipals(DEFAULT_REALM_ID)).thenReturn(defaultRealmPrincipals);
		when(mockCertifiedUsersDAO.isCertifiedUser(anyString())).thenReturn(true);
				
		// method under test
		UserInfo userInfo = userManager.getUserInfo(principalId);
		
		verify(mockAuthDAO).isTwoFactorAuthEnabled(principalId);
		
		assertTrue(userInfo.isAdmin());
		Set<Long> expectedUserGroupIds = new HashSet<Long>();
		expectedUserGroupIds.add(Long.parseLong(adminGroup.getId()));
		expectedUserGroupIds.add(principalId);
		expectedUserGroupIds.add(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.AUTHENTICATED_USERS_GROUP.getPrincipalId());
		expectedUserGroupIds.add(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.PUBLIC_GROUP.getPrincipalId());

		assertEquals(expectedUserGroupIds, userInfo.getGroups());
		assertEquals(principalId, userInfo.getId());
		assertTrue(userInfo.hasTwoFactorAuthEnabled());
	}
	
	@Test
	public void testCreateUserAdmin() throws Exception {
		// Call with a non admin
		try {
			userManager.createOrGetTestUser(notAdmin, null, null, true);
			fail();
		} catch (UnauthorizedException e) { }
		
	}
	
	@Test
	public void testCreateOrGetTestUser() throws Exception {
		long principalId=1111L;
		when(mockUserGroup.getId()).thenReturn(""+principalId);
		when(mockUserGroup.getIsIndividual()).thenReturn(true);
		when(mockUserGroup.getRealmId()).thenReturn(DEFAULT_REALM_ID);
		when(mockUserGroupDAO.get(any(Long.class))).thenReturn(mockUserGroup);
		PrincipalAlias alias = new PrincipalAlias();
		alias.setPrincipalId(principalId);
		// Call with an admin
		NewUser nu = new NewUser();
		String username = UUID.randomUUID().toString();
		String email = UUID.randomUUID().toString()+"@testing.com";
		nu.setUserName(username);
		nu.setEmail(email);
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(username)).thenReturn(alias);
		when(mockRealmDao.getRealmPrincipals(DEFAULT_REALM_ID)).thenReturn(defaultRealmPrincipals);
		when(mockCertifiedUsersDAO.isCertifiedUser(anyString())).thenReturn(true);
				
		// method under test
		UserInfo userInfo = userManager.createOrGetTestUser(admin, nu, null, true);
		// we get back the principal ID for the existing user
		assertEquals(principalId, userInfo.getId().longValue());
		
		// check that a new user was never created
		verify(mockUserGroupDAO, never()).create(any());
	}
	
	@Test
	public void testDeleteUserAdmin() throws Exception {
		// Call with an admin
		userManager.deletePrincipal(admin, Long.parseLong(MOCK_GROUP_ID));
		verify(mockUserGroupDAO).delete(anyString());
		
		// Call with a non admin
		try {
			userManager.deletePrincipal(notAdmin, Long.parseLong(MOCK_GROUP_ID));
			fail();
		} catch (UnauthorizedException e) { }
	}
	
	@Test
	public void testBindAlias() throws Exception {
		String aliasName = "name";
		AliasType type = AliasType.USER_OPEN_ID;
		Long principalId = 101L;
		PrincipalAlias expected = new PrincipalAlias();
		expected.setAlias(aliasName);
		expected.setPrincipalId(principalId);
		expected.setType(type);
		when(mockPrincipalAliasDAO.bindAliasToPrincipal(eq(expected))).thenReturn(expected);
		PrincipalAlias result = userManager.bindAlias(aliasName, type, principalId);
		verify(mockPrincipalAliasDAO).bindAliasToPrincipal(eq(expected));
		assertEquals(expected, result);
	}
	
	@Test
	public void testUnBindAlias() throws Exception {
		String aliasName = "name";
		AliasType type = AliasType.USER_OPEN_ID;
		Long principalId = 101L;
		PrincipalAlias principalAlias = new PrincipalAlias();
		principalAlias.setAliasId(999L);
		principalAlias.setAlias(aliasName);
		principalAlias.setPrincipalId(principalId);
		principalAlias.setType(type);
		List<PrincipalAlias> list = Collections.singletonList(principalAlias);
		when(mockPrincipalAliasDAO.
				listPrincipalAliases(principalId, type, aliasName)).
				thenReturn(list);
		
		userManager.unbindAlias(aliasName, type, principalId);
		
		verify(mockPrincipalAliasDAO).listPrincipalAliases(principalId, type, aliasName);
		verify(mockPrincipalAliasDAO).removeAliasFromPrincipal(principalId, 999L);
	}
	
	
	@Test
	public void testGetDistinctUserIdsForAliases(){
		List<String> aliases = Lists.newArrayList("one","two");
		List<AliasType> typeFilter = Lists.newArrayList(AliasType.USER_NAME, AliasType.TEAM_NAME);
		Long limit = 100L;
		Long offset = 0L;
		List<Long> princpalIds = Lists.newArrayList(101L,102L);
		when(mockPrincipalAliasDAO.findPrincipalsWithAliases(aliases, typeFilter)).thenReturn(princpalIds);
		Set<String> principalSet = Sets.newHashSet("101", "102");
		Set<String> finalResults = Sets.newHashSet("101","103","104");
		when(mockGroupMembersDAO.getIndividuals(principalSet, limit, offset)).thenReturn(finalResults);
		
		// call under test
		Set<String> results = userManager.getDistinctUserIdsForAliases(aliases, limit, offset);
		assertNotNull(results);
		assertEquals(finalResults, results);
	}
	
	@Test
	public void testLookupUserByUsernameOrEmail() {
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(eq(alias), any(AliasType[].class))).thenReturn(principalAlias);
		// call under test
		PrincipalAlias pa = userManager.lookupUserByUsernameOrEmail(alias);
		assertEquals(principalAlias, pa);
	}
	
	@Test
	public void testLookupUserByUsernameOrEmailNotFound() {
		// unknown alias
		alias = "unknown";
		
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			userManager.lookupUserByUsernameOrEmail(alias);
		}).getMessage();
		
		assertEquals("Did not find a user with alias: unknown", message);
	}
	
	@Test
	public void testLookupUserByAliasType() {
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(any(), any())).thenReturn(principalAlias);
		// call under test
		PrincipalAlias pa = userManager.lookupUserByAliasType(AliasType.USER_ORCID, alias);
		assertEquals(principalAlias, pa);
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(alias, AliasType.USER_ORCID);
	}
	
	@Test
	public void testLookupUserByAliasTypeNotFound() {
		// unknown alias
		alias = "unknown";
		
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			userManager.lookupUserByAliasType(AliasType.USER_ORCID, alias);
		}).getMessage();
		
		assertEquals("Did not find a user with alias: unknown", message);
	}
	
	@Test
	public void testLookupUserIdByOIDCSubject() {
		
		Optional<PrincipalOidcBinding> expected = Optional.of(new PrincipalOidcBinding().setBindingId(123L));
		
		when(mockPrincipalOidcDao.findBindingForSubject(any(), any())).thenReturn(expected);
		
		// call under test
		Optional<PrincipalOidcBinding> result = userManager.lookupOidcBindingBySubject(OAuthProvider.GOOGLE_OAUTH_2_0, alias);
		
		assertEquals(expected, result);
		
		verify(mockPrincipalOidcDao).findBindingForSubject(OAuthProvider.GOOGLE_OAUTH_2_0, alias);
	}
	
	@Test
	public void testLookupUserIdByOIDCSubjectWithNoProvider() {
		String message = assertThrows(IllegalArgumentException.class, () -> {			
			// call under test
			userManager.lookupOidcBindingBySubject(null, alias);
		}).getMessage();
		
		assertEquals("The provider is required.", message);
	}
	
	@Test
	public void testLookupUserIdByOIDCSubjectWithNoSubject() {
		String message = assertThrows(IllegalArgumentException.class, () -> {			
			// call under test
			userManager.lookupOidcBindingBySubject(OAuthProvider.GOOGLE_OAUTH_2_0, null);
		}).getMessage();
		
		assertEquals("The subject is required and must not be the empty string.", message);
		
	}
	
	@Test
	public void testBindOauthProviderAlias() {
		
		when(mockPrincipalOidcDao.findBindingForSubject(any(), any())).thenReturn(Optional.of(new PrincipalOidcBinding()));
		
		PrincipalAlias alias = new PrincipalAlias().setPrincipalId(123L).setAliasId(456L);
		
		// Call under test
		userManager.bindUserToOidcSubject(alias, OAuthProvider.GOOGLE_OAUTH_2_0, "subject");
		
		verify(mockPrincipalOidcDao).bindPrincipalToSubject(123L, 456L, OAuthProvider.GOOGLE_OAUTH_2_0, "subject");
		
	}
	
	@Test
	public void testBindOauthProviderAliasWithNoProvider() {
		PrincipalAlias alias = new PrincipalAlias().setPrincipalId(123L).setAliasId(456L);
		
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.bindUserToOidcSubject(alias, null, "subject");
		}).getMessage();
		
		assertEquals("The provider is required.", message);
		
	}
	
	@Test
	public void testBindOauthProviderAliasWithNoSubject() {
		PrincipalAlias alias = new PrincipalAlias().setPrincipalId(123L).setAliasId(456L);
		
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.bindUserToOidcSubject(alias, OAuthProvider.GOOGLE_OAUTH_2_0, null);
		}).getMessage();
		
		assertEquals("The subject is required and must not be the empty string.", message);		
	}
	
	@Test
	public void testBindOauthProviderAliasWithNoUserId() {
				
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.bindUserToOidcSubject(null, OAuthProvider.GOOGLE_OAUTH_2_0, alias);
		}).getMessage();
		
		assertEquals("The principalAlias is required.", message);
	}
	
	@Test
	public void testCreateUser() {
		Long userId = 123L;
		
		when(mockUserGroupDAO.create(any())).thenReturn(userId);
		when(mockPrincipalAliasDAO.bindAliasToPrincipal(any())).thenReturn(principalAlias);
		
		NewUser user = new NewUser()
			.setUserName(UUID.randomUUID().toString())
			.setEmail(UUID.randomUUID().toString());
		
		// Call under test
		Long result = userManager.createUser(user);
		
		assertEquals(userId, result);
		
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getUserName());
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getEmail());
		
		UserGroup expectedGroup = new UserGroup()
			.setIsIndividual(true);
		
		ArgumentCaptor<UserGroup> ugCaptor = ArgumentCaptor.forClass(UserGroup.class);
		
		verify(mockUserGroupDAO).create(ugCaptor.capture());
		
		assertEquals(
				expectedGroup.setCreationDate(ugCaptor.getValue().getCreationDate()).setRealmId(AuthorizationConstants.DEFAULT_REALM_ID), 
				ugCaptor.getValue());
		
		verify(mockAuthDAO).createNew(userId);
		verify(mockUserStatusDao).setLastSeenOn(List.of(userId), ugCaptor.getValue().getCreationDate());
		
		UserProfile expectedProfile = new UserProfile()
			.setOwnerId(userId.toString())
			.setUserName(user.getUserName());
		
		verify(userProfileDAO).create(expectedProfile);
		
		PrincipalAlias usernameAlias = new PrincipalAlias()
			.setType(AliasType.USER_NAME)
			.setAlias(user.getUserName())
			.setPrincipalId(userId);
		
		verify(mockPrincipalAliasDAO).bindAliasToPrincipal(usernameAlias);
		
		PrincipalAlias emailAlias = new PrincipalAlias()
			.setType(AliasType.USER_EMAIL)
			.setAlias(user.getEmail())
			.setPrincipalId(userId);
		
		verify(mockPrincipalAliasDAO).bindAliasToPrincipal(emailAlias);
		verify(notificationEmailDao).create(principalAlias);
		verifyNoMoreInteractions(mockPrincipalAliasDAO);
		verifyNoMoreInteractions(mockPrincipalOidcDao);
	}
	
	@Test
	public void testCreateUserWithExistingEmail() {
		NewUser user = new NewUser()
			.setUserName(UUID.randomUUID().toString())
			.setEmail(UUID.randomUUID().toString());
		
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(user.getEmail())).thenReturn(principalAlias);
		
		String result = assertThrows(NameConflictException.class, () -> {			
			// Call under test
			userManager.createUser(user);
		}).getMessage();
		
		assertEquals("User '" + user.getEmail() + "' already exists", result);
		
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getEmail());
		verifyNoMoreInteractions(mockPrincipalAliasDAO);
		
		verifyNoMoreInteractions(mockPrincipalOidcDao);
		verifyNoMoreInteractions(mockUserGroupDAO);
		verifyNoMoreInteractions(mockAuthDAO);
		verifyNoMoreInteractions(userProfileDAO);
		verifyNoMoreInteractions(notificationEmailDao);
	}
	
	@Test
	public void testCreateUserWithExistingUsername() {
		NewUser user = new NewUser()
			.setUserName(UUID.randomUUID().toString())
			.setEmail(UUID.randomUUID().toString());
		
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(user.getEmail())).thenReturn(null);
		when(mockPrincipalAliasDAO.findPrincipalWithAlias(user.getUserName())).thenReturn(principalAlias);
		
		String result = assertThrows(NameConflictException.class, () -> {			
			// Call under test
			userManager.createUser(user);
		}).getMessage();
		
		assertEquals("User '" + user.getUserName() + "' already exists", result);
		
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getEmail());
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getUserName());
		
		verifyNoMoreInteractions(mockPrincipalAliasDAO);
		verifyNoMoreInteractions(mockPrincipalOidcDao);
		verifyNoMoreInteractions(mockUserGroupDAO);
		verifyNoMoreInteractions(mockAuthDAO);
		verifyNoMoreInteractions(userProfileDAO);
		verifyNoMoreInteractions(notificationEmailDao);
	}
	
	@Test
	public void testCreateUserWithExistingOIDCBinding() {
		NewUser user = new NewUser()
			.setUserName(UUID.randomUUID().toString())
			.setEmail(UUID.randomUUID().toString())
			.setOauthProvider(OAuthProvider.GOOGLE_OAUTH_2_0)
			.setSubject(UUID.randomUUID().toString());
		
		when(mockPrincipalOidcDao.findBindingForSubject(any(), any())).thenReturn(Optional.of(new PrincipalOidcBinding()));
		
		String result = assertThrows(NameConflictException.class, () -> {
			// Call under test
			userManager.createUser(user);
		}).getMessage();
		
		assertEquals("The provided '" + OAuthProvider.GOOGLE_OAUTH_2_0 + "' account is already registered with Synapse", result);
		
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getEmail());
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getUserName());
		verify(mockPrincipalOidcDao).findBindingForSubject(user.getOauthProvider(), user.getSubject());
		
		verifyNoMoreInteractions(mockPrincipalAliasDAO);
		verifyNoMoreInteractions(mockPrincipalOidcDao);
		verifyNoMoreInteractions(mockUserGroupDAO);
		verifyNoMoreInteractions(mockAuthDAO);
		verifyNoMoreInteractions(userProfileDAO);
		verifyNoMoreInteractions(notificationEmailDao);
	}
	
	@Test
	public void testCreateUserWithOauthProvider() {
		Long userId = 123L;
		String realmId="3";
		
		when(mockUserGroupDAO.create(any())).thenReturn(userId);
		when(mockPrincipalAliasDAO.bindAliasToPrincipal(any())).thenReturn(principalAlias);
		when(mockPrincipalOidcDao.findBindingForSubject(any(), any())).thenReturn(Optional.empty(), Optional.of(new PrincipalOidcBinding()));
		IdentityProvider identityProvider = new OAuthIdentityProvider().setProvider(OAuthProvider.GOOGLE_OAUTH_2_0);
		when(mockRealmDao.getRealmIdForIdentityProvider(identityProvider)).thenReturn(Optional.of(realmId));
				
		NewUser user = new NewUser()
			.setUserName(UUID.randomUUID().toString())
			.setEmail(UUID.randomUUID().toString())
			.setOauthProvider(OAuthProvider.GOOGLE_OAUTH_2_0)
			.setSubject(UUID.randomUUID().toString());
		
		// Call under test
		Long result = userManager.createUser(user);
		
		assertEquals(userId, result);
		
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getUserName());
		verify(mockPrincipalAliasDAO).findPrincipalWithAlias(user.getEmail());
		verify(mockPrincipalOidcDao, times(2)).findBindingForSubject(user.getOauthProvider(), user.getSubject());
		
		UserGroup expectedGroup = new UserGroup()
			.setIsIndividual(true).setRealmId(realmId);
		
		ArgumentCaptor<UserGroup> ugCaptor = ArgumentCaptor.forClass(UserGroup.class);
		
		verify(mockUserGroupDAO).create(ugCaptor.capture());
		
		assertEquals(expectedGroup.setCreationDate(
			ugCaptor.getValue().getCreationDate()).setRealmId(realmId), 
			ugCaptor.getValue());
		
		verify(mockAuthDAO).createNew(userId);
		
		UserProfile expectedProfile = new UserProfile()
			.setOwnerId(userId.toString())
			.setUserName(user.getUserName());
		
		verify(userProfileDAO).create(expectedProfile);
		
		PrincipalAlias usernameAlias = new PrincipalAlias()
			.setType(AliasType.USER_NAME)
			.setAlias(user.getUserName())
			.setPrincipalId(userId);
		
		verify(mockPrincipalAliasDAO).bindAliasToPrincipal(usernameAlias);
		
		PrincipalAlias emailAlias = new PrincipalAlias()
			.setType(AliasType.USER_EMAIL)
			.setAlias(user.getEmail())
			.setPrincipalId(userId);		
		
		verify(mockPrincipalAliasDAO).bindAliasToPrincipal(emailAlias);
		verify(notificationEmailDao).create(principalAlias);
				
		verify(mockPrincipalOidcDao).bindPrincipalToSubject(principalAlias.getPrincipalId(), principalAlias.getAliasId(), user.getOauthProvider(), user.getSubject());
		verifyNoMoreInteractions(mockPrincipalAliasDAO);
	}
	
	@Test
	public void testSetOidcBindingAlias() {
		
		// Call under test
		userManager.setOidcBindingAlias(new PrincipalOidcBinding().setBindingId(123L), principalAlias);
		
		verify(mockPrincipalOidcDao).setBindingAlias(123L, principalAlias.getAliasId());
	}
	
	@Test
	public void testSetOidcBindingAliasWithNoBinding() {
		
		String result = assertThrows(IllegalArgumentException.class, () -> {			
			// Call under test
			userManager.setOidcBindingAlias(null, principalAlias);
		}).getMessage();
		
		assertEquals("The binding is required.", result);
	}
	
	@Test
	public void testSetOidcBindingAliasWithNoAlias() {
		
		String result = assertThrows(IllegalArgumentException.class, () -> {			
			// Call under test
			userManager.setOidcBindingAlias(new PrincipalOidcBinding(), null);
		}).getMessage();
		
		assertEquals("The principalAlias is required.", result);
	}
	
	@Test
	public void testDeleteOidcBinding() {
		userManager.deleteOidcBinding(123L);
		
		verify(mockPrincipalOidcDao).deleteBinding(123L);
	}
	
	@Test
	public void testDeleteOidcBindingWithNoId() {
		
		String result = assertThrows(IllegalArgumentException.class, () -> {			
			// Call under test
			userManager.deleteOidcBinding(null);
		}).getMessage();
		
		assertEquals("The binding id is required.", result);
	}

	@Test
	public void testDeleteOidcBindingForProvider() {
		// Call under test
		userManager.deleteOidcBinding(123L, OAuthProvider.GOOGLE_OAUTH_2_0);

		verify(mockPrincipalOidcDao).deleteBindingForProvider(123L, OAuthProvider.GOOGLE_OAUTH_2_0);
	}

	@Test
	public void testDeleteOidcBindingForProviderWithNoUserId() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.deleteOidcBinding(null, OAuthProvider.GOOGLE_OAUTH_2_0);
		}).getMessage();

		assertEquals("The user id is required.", result);
	}

	@Test
	public void testDeleteOidcBindingForProviderWithNoProvider() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.deleteOidcBinding(123L, null);
		}).getMessage();

		assertEquals("The provider is required.", result);
	}

	@Test
	public void testClearOidcBindings() {
		userManager.clearOidcBindings(123L);
		
		verify(mockPrincipalOidcDao).clearBindings(123L);
	}
	
	@Test
	public void testClearOidcBindingsWithNoId() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			userManager.clearOidcBindings(null);
		}).getMessage();

		assertEquals("The user id is required.", result);
	}

	@Test
	public void testGetIdentityProvidersWithDefaultRealm() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID);
		when(mockPrincipalOidcDao.getLinkedProviders(123L)).thenReturn(List.of(OAuthProvider.GOOGLE_OAUTH_2_0));

		// call under test
		List<IdentityProvider> result = userManager.getIdentityProviders(userInfo);

		assertEquals(2, result.size());
		assertTrue(result.get(0) instanceof SynapseIdentityProvider);
		assertTrue(result.get(1) instanceof OAuthIdentityProvider);
		assertEquals(OAuthProvider.GOOGLE_OAUTH_2_0, ((OAuthIdentityProvider) result.get(1)).getProvider());
	}

	@Test
	public void testGetIdentityProvidersWithNonDefaultRealm() {
		UserInfo userInfo = new UserInfo(false, 123L, "other-realm");
		when(mockPrincipalOidcDao.getLinkedProviders(123L)).thenReturn(List.of(OAuthProvider.ORCID));

		// call under test
		List<IdentityProvider> result = userManager.getIdentityProviders(userInfo);

		assertEquals(1, result.size());
		assertTrue(result.get(0) instanceof OAuthIdentityProvider);
		assertEquals(OAuthProvider.ORCID, ((OAuthIdentityProvider) result.get(0)).getProvider());
	}

	@Test
	public void testGetIdentityProvidersWithNoLinkedProviders() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID);
		when(mockPrincipalOidcDao.getLinkedProviders(123L)).thenReturn(List.of());

		// call under test
		List<IdentityProvider> result = userManager.getIdentityProviders(userInfo);

		assertEquals(1, result.size());
		assertTrue(result.get(0) instanceof SynapseIdentityProvider);
	}
}
