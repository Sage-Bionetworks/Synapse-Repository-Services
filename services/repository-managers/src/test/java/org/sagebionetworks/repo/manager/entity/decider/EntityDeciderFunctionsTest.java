package org.sagebionetworks.repo.manager.entity.decider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ACCESS_DENIED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ANONYMOUS_USERS_HAVE_ONLY_READ_ACCESS_PERMISSION;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_CANNOT_REMOVE_ACL_OF_PROJECT;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_CERTIFIED_USER_CONTENT;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ENTITY_IN_TRASH_TEMPLATE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_NEED_TWO_FA;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.trash.EntityInTrashCanException;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.DataType;
import org.sagebionetworks.repo.model.EntityType;
import org.sagebionetworks.repo.model.NodeConstants;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.ar.AccessRequirementType;
import org.sagebionetworks.repo.model.ar.UsersRequirementStatus;
import org.sagebionetworks.repo.model.ar.UsersRestrictionStatus;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.dbo.entity.UserEntityPermissionsState;
import org.sagebionetworks.repo.web.NotFoundException;

@ExtendWith(MockitoExtension.class)
public class EntityDeciderFunctionsTest {

	UserInfo adminUser;
	UserInfo nonAdminUser;
	UserInfo anonymousUser;
	UserInfo notCertifiedUser;
	UserInfo certifiedUser;

	UsersRestrictionStatus restrictionStatus;
	UserEntityPermissionsState permissionState;
	AccessContext context;

	@BeforeEach
	public void before() {
		Long entityId = 111L;
		permissionState = new UserEntityPermissionsState(entityId);
		adminUser = new UserInfo(true/* isAdmin */, 222L, AuthorizationConstants.DEFAULT_REALM_ID);
		nonAdminUser = new UserInfo(false/* isAdmin */, 333L, AuthorizationConstants.DEFAULT_REALM_ID);
		anonymousUser = new UserInfo(false/* isAdmin */,
				AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId(), AuthorizationConstants.DEFAULT_REALM_ID);
		anonymousUser.setRealmAnonymousUserId(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());
		notCertifiedUser = new UserInfo(false/* isAdmin */, 444L, AuthorizationConstants.DEFAULT_REALM_ID);
		certifiedUser = new UserInfo(false/* isAdmin */, 555L, AuthorizationConstants.DEFAULT_REALM_ID);
		certifiedUser.setCertified(true);

		restrictionStatus = new UsersRestrictionStatus().withSubjectId(entityId).withUserId(nonAdminUser.getId());
		context = new AccessContext().withUser(nonAdminUser).withPermissionsState(permissionState)
				.withRestrictionStatus(restrictionStatus);
	}
	
	
	@Test
	public void testUsersEntityAccessInfoWithBenefactor() {
		Long benefactorId = 789L;
		permissionState.withBenefactorId(benefactorId);
		context = new AccessContext().withUser(adminUser).withPermissionsState(permissionState);
		// call under test
		UsersEntityAccessInfo info = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(info.getBenefactorId(), benefactorId);
	}

	@Test
	public void testGrantIfAdminWithAdmin() {
		context = new AccessContext().withUser(adminUser).withPermissionsState(permissionState);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_ADMIN.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfAdminWithNonAdmin() {
		context = new AccessContext().withUser(nonAdminUser).withPermissionsState(permissionState);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_ADMIN.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfInTrashWithInTrash() {
		permissionState.withBenefactorId(NodeConstants.BOOTSTRAP_NODES.TRASH.getId());
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IN_TRASH
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(new EntityInTrashCanException(
						String.format(ERR_MSG_ENTITY_IN_TRASH_TEMPLATE, permissionState.getEntityIdAsString()))));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfInTrashWithNotInTrash() {
		permissionState.withBenefactorId(888L);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IN_TRASH
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfDoesNotExistWithExistsFalse() {
		permissionState.withDoesEntityExist(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DOES_NOT_EXIST
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.accessDenied(
				new NotFoundException("Resource: 'syn111' does not exist")));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDoesNotExistWithExistsTrue() {
		permissionState.withDoesEntityExist(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DOES_NOT_EXIST
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfHasUnmetAccessRestrictionsWithUnmetWithoutExemptionEligible() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));

		context.withRestrictionStatus(restrictionStatus);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfHasUnmetAccessRestrictionsWithMetWithoutExemptionEligible() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(false)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));

		context.withRestrictionStatus(restrictionStatus);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfHasUnmetAccessRestrictionsWithUnMetAndWithOneExemptionEligibleAR() {
		permissionState.withHasUpdate(true).withHasDelete(true).withHasDownload(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false),
				new UsersRequirementStatus()
						.withRequirementId(2L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithUnMetAndWithExemptionEligible() {
		permissionState.withHasUpdate(true).withHasDelete(true).hasDownload();
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true),
				new UsersRequirementStatus()
						.withRequirementId(2L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(false)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithMetAndWithExemptionEligible() {
		permissionState.withHasUpdate(true).withHasDelete(true).hasDownload();
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(false)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true),
				new UsersRequirementStatus()
						.withRequirementId(2L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(false)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithUnMetAndWithNonContributorUser() {
		permissionState.withHasUpdate(true).withHasDelete(false);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true),
				new UsersRequirementStatus()
						.withRequirementId(2L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(false)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true)
		));

		context.withRestrictionStatus(restrictionStatus);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithUnMetAndWithContributorUserWithoutExemption() {
		permissionState.withHasUpdate(true).withHasDelete(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false),
				new UsersRequirementStatus()
						.withRequirementId(2L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(true)
		));

		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithAggregateDataAndDownload() {
		permissionState.withDataType(DataType.AGGREGATE_DATA).withHasDownload(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus
				.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS, "syn111"));
		assertEquals(expected, resultOptional.get());
		assertTrue(resultOptional.get().getAuthorizationStatus().isAggregateAccessAllowed());
		assertEquals(Optional.of("syn111"),
				resultOptional.get().getAuthorizationStatus().getAggregateDataSourceId());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithAggregateDataAndDownloadButAnonymous() {
		permissionState.withDataType(DataType.AGGREGATE_DATA).withHasDownload(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));
		context.withUser(anonymousUser).withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
		assertFalse(resultOptional.get().getAuthorizationStatus().isAggregateAccessAllowed());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithAggregateDataWithoutDownload() {
		permissionState.withDataType(DataType.AGGREGATE_DATA).withHasDownload(false);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
		assertFalse(resultOptional.get().getAuthorizationStatus().isAggregateAccessAllowed());
	}

	@Test
	public void testDenyIfNotExemptAndHasUnmetAccessRestrictionsWithNonAggregateDataAndDownload() {
		permissionState.withDataType(DataType.SENSITIVE_DATA).withHasDownload(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus()
						.withRequirementId(1L)
						.withRequirementType(AccessRequirementType.MANAGED_ATC)
						.withIsUnmet(true)
						.withIsTwoFaRequired(false)
						.withIsExemptionEligible(false)
		));
		context.withRestrictionStatus(restrictionStatus);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
		assertFalse(resultOptional.get().getAuthorizationStatus().isAggregateAccessAllowed());
	}

	@Test
	public void testGrantIfOpenDataWithBoth() {
		permissionState.withDataType(DataType.OPEN_DATA);
		permissionState.withHasRead(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_OPEN_DATA_WITH_READ
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfOpenDataWithSenstiveDataRead() {
		permissionState.withDataType(DataType.SENSITIVE_DATA);
		permissionState.withHasRead(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_OPEN_DATA_WITH_READ
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testGrantIfOpenDataWithOpenDataNoRead() {
		permissionState.withDataType(DataType.OPEN_DATA);
		permissionState.withHasRead(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_OPEN_DATA_WITH_READ
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testGrantIfHasDownloadWithDownloadTrue() {
		permissionState.withHasDownload(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_DOWNLOAD
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasDownloadWithDownloadFalse() {
		permissionState.withHasDownload(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_DOWNLOAD
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyWithNullAccessType() {
		context.withAccessType(null);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_ACCESS_DENIED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyWithAccessType() {
		context.withAccessType(ACCESS_TYPE.DOWNLOAD);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.accessDenied(
				String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.DOWNLOAD.name())));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasModerateWithModerateTrue() {
		permissionState.withHasModerate(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_MODERATE
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasModerateWithModerateFalse() {
		permissionState.withHasModerate(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_MODERATE
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testGrantIfHasChangeSettingsWithTrue() {
		permissionState.withHasChangeSettings(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CHANGE_SETTINGS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasChangeSettingsWithFalse() {
		permissionState.withHasChangeSettings(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CHANGE_SETTINGS
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testGrantIfHasChangePermissionsWithTrue() {
		permissionState.withHasChangePermissions(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CHANGE_PERMISSION
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasChangePermissionsWithFalse() {
		permissionState.withHasChangePermissions(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CHANGE_PERMISSION
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfHasUpdateWithFalse() {
		permissionState.withHasUpdate(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_UPDATE
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfHasUpdateWithTrue() {
		permissionState.withHasUpdate(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_UPDATE
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasCreateWithFalse() {
		permissionState.withHasCreate(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CREATE
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfHasCreateWithTrue() {
		permissionState.withHasCreate(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_CREATE
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasReadWithFalse() {
		permissionState.withHasRead(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_READ
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfHasReadWithTrue() {
		permissionState.withHasRead(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_READ
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testGrantIfHasDeleteWithFalse() {
		permissionState.withHasDelete(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_DELETE
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfHasDeleteWithTrue() {
		permissionState.withHasDelete(true);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_HAS_DELETE
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}
	

	@Test
	public void testDenyIfAnonymousWithTrue() {
		context = new AccessContext().withUser(anonymousUser).withPermissionsState(permissionState);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_ANONYMOUS
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_ANONYMOUS_USERS_HAVE_ONLY_READ_ACCESS_PERMISSION));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfAnonymousWithFalse() {
		context = new AccessContext().withUser(nonAdminUser).withPermissionsState(permissionState);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_ANONYMOUS
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfNotCertifiedWithNoCertification() {
		context = new AccessContext().withUser(notCertifiedUser).withPermissionsState(permissionState);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_CERTIFIED
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfNotCertifiedWithCertification() {
		context = new AccessContext().withUser(certifiedUser).withPermissionsState(permissionState);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithNullCreateTypeCertifiedFalse() {
		context = new AccessContext().withUser(notCertifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(null);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT));
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithNullCertifiedTrue() {
		context = new AccessContext().withUser(certifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(null);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}

	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithProjectAndCertifiedTrue() {
		context = new AccessContext().withUser(certifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(EntityType.project);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithProjectAndCertifiedFalse() {
		context = new AccessContext().withUser(notCertifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(EntityType.project);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithFileAndCertifiedTrue() {
		context = new AccessContext().withUser(certifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(EntityType.file);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfCreateTypeIsNotProjectAndNotCertifiedWithFileAndCertifiedFalse() {
		context = new AccessContext().withUser(notCertifiedUser).withPermissionsState(permissionState)
				.withEntityCreateType(EntityType.file);
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT));
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testDenyIfNotProjectAndNotCertifiedWithProjectCertifiedFalse() {
		context = new AccessContext().withUser(notCertifiedUser)
				.withPermissionsState(permissionState.withEntityType(EntityType.project));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfNotProjectAndNotCertifiedWithFileCertifiedFalse() {
		context = new AccessContext().withUser(notCertifiedUser)
				.withPermissionsState(permissionState.withEntityType(EntityType.file));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT));
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testDenyIfNotProjectAndNotCertifiedWithProjectCertifiedTrue() {
		context = new AccessContext().withUser(certifiedUser)
				.withPermissionsState(permissionState.withEntityType(EntityType.project));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfNotProjectAndNotCertifiedWithFileCertifiedTrue() {
		context = new AccessContext().withUser(certifiedUser)
				.withPermissionsState(permissionState.withEntityType(EntityType.file));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_NOT_PROJECT_AND_NOT_CERTIFIED
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfParentIsRootOrNullWithParentRoot() {
		context = new AccessContext().withUser(certifiedUser)
				.withPermissionsState(permissionState.withEntityParentId(NodeConstants.BOOTSTRAP_NODES.ROOT.getId()));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_PARENT_IS_ROOT_OR_NULL
				.determineAccess(context);
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CANNOT_REMOVE_ACL_OF_PROJECT));
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testDenyIfParentIsRootOrNullWithNullParent() {
		context = new AccessContext().withUser(certifiedUser)
				.withPermissionsState(permissionState.withEntityParentId(null));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_PARENT_IS_ROOT_OR_NULL
				.determineAccess(context);
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_CANNOT_REMOVE_ACL_OF_PROJECT));
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testDenyIfParentIsRootOrNullWithParentNotRoot() {
		context = new AccessContext().withUser(certifiedUser)
				.withPermissionsState(permissionState.withEntityParentId(123L));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_PARENT_IS_ROOT_OR_NULL
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfUserIsCreatorWithCreator() {
		context = new AccessContext().withUser(nonAdminUser)
				.withPermissionsState(permissionState.withEntityCreatedBy(nonAdminUser.getId()));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_USER_IS_CREATOR
				.determineAccess(context);
		assertTrue(resultOptional.isPresent());
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context, AuthorizationStatus.authorized());
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testGrantIfUserIsCreatorWithNotCreator() {
		context = new AccessContext().withUser(nonAdminUser)
				.withPermissionsState(permissionState.withEntityCreatedBy(nonAdminUser.getId()+1));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_USER_IS_CREATOR
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testGrantIfUserIsCreatorWithNullCreator() {
		context = new AccessContext().withUser(nonAdminUser)
				.withPermissionsState(permissionState.withEntityCreatedBy(null));
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.GRANT_IF_USER_IS_CREATOR
				.determineAccess(context);
		assertFalse(resultOptional.isPresent());
	}
	
	@Test
	public void testDenyIfTwoFactorRequiredAndTwoFactorDisabled() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsTwoFaRequired(false),
		new UsersRequirementStatus().withIsTwoFaRequired(true)));
		
		nonAdminUser.setTwoFactorAuthEnabled(false);
		
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_TWO_FA_REQUIREMENT_NOT_MET
				.determineAccess(context);
		
		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_YOU_NEED_TWO_FA));
		
		assertEquals(expected, resultOptional.get());
	}
	
	@Test
	public void testGrantIfTwoFactorRequiredAndTwoFactorEnabled() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsTwoFaRequired(false),
				new UsersRequirementStatus().withIsTwoFaRequired(true)));
		nonAdminUser.setTwoFactorAuthEnabled(true);
		
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_TWO_FA_REQUIREMENT_NOT_MET
				.determineAccess(context);
				
		assertTrue(resultOptional.isEmpty());
	}
	
	@Test
	public void testGrantIfTwoFactorNotRequiredAndTwoFactorDisabled() {

		nonAdminUser.setTwoFactorAuthEnabled(false);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_TWO_FA_REQUIREMENT_NOT_MET
				.determineAccess(context);
				
		assertTrue(resultOptional.isEmpty());
	}
	
	@Test
	public void testGrantIfTwoFactorNotRequiredAndTwoFactorEnabled() {

		nonAdminUser.setTwoFactorAuthEnabled(true);
		
		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_TWO_FA_REQUIREMENT_NOT_MET
				.determineAccess(context);
				
		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithNonMatchingProvider() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus(),
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		nonAdminUser.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.GOOGLE_OAUTH_2_0));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithMatchingProvider() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.SYNAPSE,
						IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		nonAdminUser.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithMatchingProviderAndSecondRequirementNotMatching() {
		// Every requirement on the entity must accept the caller's provider
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)),
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.ORCID))));
		nonAdminUser.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithNoProviderListed() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIdentityProviders(null),
				new UsersRequirementStatus().withIdentityProviders(List.of())));
		nonAdminUser.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.GOOGLE_OAUTH_2_0));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithNoCallersProvider() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		nonAdminUser.setContext(new CallersContext());

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfIdentityProviderRequirementNotMetWithNoCallersContext() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		nonAdminUser.setContext(null);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithUnmet() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false),
				new UsersRequirementStatus().withRequirementId(2L).withIsUnmet(true).withDelegatedClientIds(List.of("1001"))));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithUnmetAndAdmin() {
		context.withUser(adminUser);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true).withDelegatedClientIds(List.of("1001"))));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithApproved() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false).withDelegatedClientIds(List.of("1001"))));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithExempt() {
		permissionState.withHasUpdate(true).withHasDelete(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true).withIsExemptionEligible(true)
						.withDelegatedClientIds(List.of("1001"))));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithExemptionEligibleButNotDataContributor() {
		permissionState.withHasUpdate(true).withHasDelete(false);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true).withIsExemptionEligible(true)
						.withDelegatedClientIds(List.of("1001"))));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientArNotApprovedOrExemptWithUnmetOrdinaryAr() {
		// An ordinary requirement is left to the deciders that follow the administrator grant
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true),
				new UsersRequirementStatus().withRequirementId(2L).withIsUnmet(true).withDelegatedClientIds(List.of())));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithListedActor() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L),
				new UsersRequirementStatus().withRequirementId(2L).withDelegatedClientIds(List.of("1001", "1002"))));
		nonAdminUser.setContext(new CallersContext().setActorClientId("1002"));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithOtherActor() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withDelegatedClientIds(List.of("1001"))));
		nonAdminUser.setContext(new CallersContext().setActorClientId("1003"));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithNoActor() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false).withDelegatedClientIds(List.of("1001"))));
		nonAdminUser.setContext(new CallersContext().setSessionId("session"));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithNoCallersContext() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withDelegatedClientIds(List.of("1001"))));
		nonAdminUser.setContext(null);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithExemptAndNoActor() {
		// An exemption waives the approval, never the client
		permissionState.withHasUpdate(true).withHasDelete(true);
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true).withIsExemptionEligible(true)
						.withDelegatedClientIds(List.of("1001"))));
		nonAdminUser.setContext(new CallersContext());

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithActorListedBySomeRequirements() {
		// Every requirement on the entity must accept the actor
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withDelegatedClientIds(List.of("1001")),
				new UsersRequirementStatus().withRequirementId(2L).withDelegatedClientIds(List.of("1002"))));
		nonAdminUser.setContext(new CallersContext().setActorClientId("1001"));

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		UsersEntityAccessInfo expected = new UsersEntityAccessInfo(context,
				AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED));
		assertEquals(expected, resultOptional.get());
	}

	@Test
	public void testDenyIfDelegatedClientRequirementNotMetWithNoClientListed() {
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withRequirementId(1L).withDelegatedClientIds(null),
				new UsersRequirementStatus().withRequirementId(2L).withDelegatedClientIds(List.of())));
		nonAdminUser.setContext(null);

		// call under test
		Optional<UsersEntityAccessInfo> resultOptional = EntityDeciderFunctions.DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET
				.determineAccess(context);

		assertTrue(resultOptional.isEmpty());
	}
}
