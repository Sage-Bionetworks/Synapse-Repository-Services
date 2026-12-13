package org.sagebionetworks.repo.model;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.HashSet;

import org.junit.Before;
import org.junit.Test;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.auth.CallersContext;

public class AuthorizationUtilsTest {

	@Before
	public void setUp() throws Exception {
	}

	@Test
	public void testIsCertifiedUser() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		assertFalse(AuthorizationUtils.isCertifiedUser(userInfo));
		userInfo.setCertified(true);
		assertTrue(AuthorizationUtils.isCertifiedUser(userInfo));
	}

	@Test
	public void testIsCertifiedUserAdmin() {
		UserInfo userInfo = new UserInfo(true, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		assertTrue(AuthorizationUtils.isCertifiedUser(userInfo));
	}
	
	
	@Test
	public void testIsSageEmployeeOrAdminWitNonAdminNonSage() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		// call under test
		assertFalse(AuthorizationUtils.isSageEmployeeOrAdmin(userInfo));
	}
	
	@Test
	public void testIsSageEmployeeOrAdminWithAdminNonSage() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		// call under test
		assertTrue(AuthorizationUtils.isSageEmployeeOrAdmin(userInfo));
	}
	
	@Test
	public void testIsSageEmployeeOrAdminWithNonAdminSageEmployee() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(
				BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isSageEmployeeOrAdmin(userInfo));
	}
	
	@Test
	public void testIsSageEmployeeOrAdminWithAdminSageEmployee() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(
				BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isSageEmployeeOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPlanManagerOrAdminWithNotAdminOrPlanManager() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertFalse(AuthorizationUtils.isPlanManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPlanManagerOrAdminWithAdminAndNotPlanManager() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPlanManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPlanManagerOrAdminWithNotAdminAndPlanManager() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.PLAN_MANAGERS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPlanManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPlanManagerOrAdminWithAdminAndPlanManager() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.PLAN_MANAGERS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPlanManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPortalManagerOrAdminWithNotAdminOrPortalManager() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertFalse(AuthorizationUtils.isPortalManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPortalManagerOrAdminWithAdminAndNotPortalManager() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.SAGE_BIONETWORKS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPortalManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testIsPortalManagerOrAdminWithNotAdminAndPortalManager() {
		boolean isAdmin = false;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.PORTAL_MANAGERS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPortalManagerOrAdmin(userInfo));
	}
	
	@Test
	public void testisPortalManagerOrAdminWithAdminAndPortalManager() {
		boolean isAdmin = true;
		UserInfo userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.PORTAL_MANAGERS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isPortalManagerOrAdmin(userInfo));
	}

	@Test
	public void testIsReadOnlyImpersonatorWithMember() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.READ_ONLY_IMPERSONATORS.getPrincipalId());
		// call under test
		assertTrue(AuthorizationUtils.isReadOnlyImpersonator(userInfo));
	}
	
	@Test
	public void testIsReadOnlyImpersonatorWithNonMember() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.getGroups().add(BOOTSTRAP_PRINCIPAL.PORTAL_MANAGERS.getPrincipalId());
		// call under test
		assertFalse(AuthorizationUtils.isReadOnlyImpersonator(userInfo));
	}
	
	@Test
	public void testIsReadOnlyImpersonatorWithAdminIsNotABypass() {
		UserInfo userInfo = new UserInfo(true, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		// call under test
		assertFalse(AuthorizationUtils.isReadOnlyImpersonator(userInfo));
	}

	@Test
	public void testIsACTTeamMemberOrAdminWithACTMembersSession() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>(Collections.singleton(TeamConstants.ACT_TEAM_ID)));
		userInfo.setContext(new CallersContext().setSessionId("abc"));
		// call under test
		assertTrue(AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo));
	}

	@Test
	public void testIsACTTeamMemberOrAdminWithACTMembersRunAccessToken() {
		UserInfo userInfo = new UserInfo(false, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>(Collections.singleton(TeamConstants.ACT_TEAM_ID)));
		userInfo.setContext(new CallersContext().setActorClientId("789"));
		// call under test
		assertFalse(AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo));
	}

	@Test
	public void testIsACTTeamMemberOrAdminWithAdminsRunAccessToken() {
		UserInfo userInfo = new UserInfo(true, 123L, AuthorizationConstants.DEFAULT_REALM_ID, new HashSet<Long>());
		userInfo.setContext(new CallersContext().setActorClientId("789"));
		// call under test
		assertFalse(AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo));
	}
}
