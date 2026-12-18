package org.sagebionetworks.repo.manager.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.entity.EntityAuthorizationManager.TableIdAndType;
import org.sagebionetworks.repo.manager.entity.decider.AccessContext;
import org.sagebionetworks.repo.manager.entity.decider.UsersEntityAccessInfo;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.DataType;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.ar.AccessRestrictionStatusDao;
import org.sagebionetworks.repo.model.ar.UsersRequirementStatus;
import org.sagebionetworks.repo.model.ar.UsersRestrictionStatus;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.UserEntityPermissions;
import org.sagebionetworks.repo.model.dao.table.TableType;
import org.sagebionetworks.repo.model.dbo.entity.UserEntityPermissionsState;
import org.sagebionetworks.repo.model.dbo.entity.UsersEntityPermissionsDao;
import org.sagebionetworks.repo.model.dbo.file.download.v2.FileActionRequired;
import org.sagebionetworks.repo.model.download.AuthenticateWithIdentityProvider;
import org.sagebionetworks.repo.model.download.DownloadViaDelegatedClient;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.download.EnableTwoFa;
import org.sagebionetworks.repo.model.download.MeetAccessRequirement;
import org.sagebionetworks.repo.model.download.RequestDownload;
import org.sagebionetworks.repo.model.jdo.KeyFactory;

@ExtendWith(MockitoExtension.class)
public class EntityAuthorizationManagerUnitTest {

	@Mock
	private AccessRestrictionStatusDao mockAccessRestrictionStatusDao;
	@Mock
	private UsersEntityPermissionsDao mockUsersEntityPermissionsDao;

	@InjectMocks
	@Spy
	private EntityAuthorizationManagerImpl entityAuthManager;
	
	private UserInfo userInfo;

	private String entityId;
	private Long entityIdLong;
	private List<Long> entityIds;
	private Long benefactorId;
	private UserEntityPermissionsState permissionsState;
	private Map<Long, UserEntityPermissionsState> mapIdToState;
	
	private UsersRestrictionStatus accessRestrictions;
	private Map<Long, UsersRestrictionStatus> mapIdToAccess;
	
	private UsersRestrictionStatus restrictionStatus;
	private AccessContext accessContext;

	@BeforeEach
	public void before() {
		boolean isAdmin = false;
		userInfo = new UserInfo(isAdmin, 123L, AuthorizationConstants.DEFAULT_REALM_ID);
		userInfo.setCertified(true);
		userInfo.getGroups().add(userInfo.getId());
		userInfo.getGroups().add(AuthorizationConstants.BOOTSTRAP_PRINCIPAL.PUBLIC_GROUP.getPrincipalId());
		entityId = "syn456";
		entityIdLong = KeyFactory.stringToKey(entityId);
		entityIds = KeyFactory.stringToKeySingletonList(entityId);
		benefactorId = 789L;

		permissionsState = new UserEntityPermissionsState(entityIdLong).withBenefactorId(benefactorId).withDoesEntityExist(true);
		mapIdToState = new LinkedHashMap<Long, UserEntityPermissionsState>();
		mapIdToState.put(entityIdLong, permissionsState);
		
		accessRestrictions = new UsersRestrictionStatus().withSubjectId(entityIdLong).withUserId(userInfo.getId());
		mapIdToAccess = new LinkedHashMap<Long, UsersRestrictionStatus>();
		mapIdToAccess.put(entityIdLong, accessRestrictions);
		
		restrictionStatus = new UsersRestrictionStatus().withSubjectId(entityIdLong).withUserId(userInfo.getId());
		accessContext = new AccessContext().withUser(userInfo).withPermissionsState(permissionsState)
				.withRestrictionStatus(restrictionStatus);
	}

	@Test
	public void testGetUserPermissionsForEntityWithNoPermissions() {
		userInfo = new UserInfo(false, BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId(), AuthorizationConstants.DEFAULT_REALM_ID);
		userInfo.setRealmAnonymousUserId(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());
		
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		userInfo.setCertified(false);
		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	
	@Test
	public void testGetUserPermissionsForEntityWithCertifiedUser() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		userInfo.setCertified(true);
		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanUpload(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanCreate() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasCreate(true);
		userInfo.setCertified(true);
		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanAddChild(true);
		expected.setCanCertifiedUserAddChild(true);
		expected.setCanUpload(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanCreateButNotCertified() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasCreate(true);
		userInfo.setCertified(false);
		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(false);
		expected.setCanAddChild(false);
		expected.setCanCertifiedUserAddChild(true);
		expected.setCanUpload(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanChangePermission() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasChangePermissions(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanChangePermissions(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanMoveTrue() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasChangePermissions(true);
		permissionsState.withHasUpdate(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanMove(true);
		expected.setCanChangePermissions(true);
		expected.setCanEdit(true);
		expected.setCanCertifiedUserEdit(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanMoveAndNoChangePermissoins() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasChangePermissions(false);
		permissionsState.withHasUpdate(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanMove(false);
		expected.setCanChangePermissions(false);
		expected.setCanEdit(true);
		expected.setCanCertifiedUserEdit(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanMoveAndNoUpdate() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasChangePermissions(true);
		permissionsState.withHasUpdate(false);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanMove(false);
		expected.setCanChangePermissions(true);
		expected.setCanEdit(false);
		expected.setCanCertifiedUserEdit(false);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanChangeSettings() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasChangeSettings(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanChangeSettings(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanDelete() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasDelete(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanDelete(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanEdit() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasUpdate(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanEdit(true);
		expected.setCanCertifiedUserEdit(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanEditNotCertified() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasUpdate(true);
		userInfo.setCertified(false);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(false);
		expected.setCanEdit(false);
		expected.setCanCertifiedUserEdit(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanView() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasRead(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanView(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanPublicRead() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasPublicRead(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanPublicRead(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanDownload() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasDownload(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanDownload(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	/**
	 * Can upload if you accept the terms of use.
	 */
	@Test
	public void testGetUserPermissionsForEntityWithCanUploadFalse() {
		userInfo = new UserInfo(false, BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId(), AuthorizationConstants.DEFAULT_REALM_ID);
		userInfo.setRealmAnonymousUserId(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId());
		
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(false);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	
	/**
	 * Can upload if you accept the terms of use.
	 */
	@Test
	public void testGetUserPermissionsForEntityWithCanUploadTrue() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		permissionsState.withDoesEntityExist(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanModerate() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasModerate(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanModerate(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCreatedBy() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		Long createdBy = 987L;
		permissionsState.withEntityCreatedBy(createdBy);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setOwnerPrincipalId(createdBy);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithCanEnableInheritance() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDoesEntityExist(true);
		permissionsState.withEntityParentId(654L);
		permissionsState.withHasChangePermissions(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanChangePermissions(true);
		expected.setCanEnableInheritance(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithNullDataType() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDataType(null);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanUpload(true);
		expected.setIsEntityOpenData(false);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithDataTypeOpenData() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		
		permissionsState.withDataType(DataType.OPEN_DATA);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanUpload(true);
		expected.setIsEntityOpenData(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityWithDataTypeSensitiveData() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);		
		
		permissionsState.withDataType(DataType.SENSITIVE_DATA);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanUpload(true);
		expected.setIsEntityOpenData(false);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
	}
	
	@Test
	public void testGetUserPermissionsForEntityAsEntityCreator() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		permissionsState
			.withEntityCreatedBy(userInfo.getId())
			.withDoesEntityExist(true)
			.withHasRead(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setCanUpload(true);
		expected.setIsCertifiedUser(true);
		expected.setCanView(true);
		expected.setCanChangeSettings(true);
		expected.setOwnerPrincipalId(userInfo.getId());
		assertEquals(expected, permissions);

		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
	}

	@Test
	public void testGetUserPermissionsForEntityDataContributor() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// To be considered a data contributor, the user must have UPDATE and DELETE access
		permissionsState.withHasUpdate(true);
		permissionsState.withHasDelete(true);

		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanEdit(true);
		expected.setCanCertifiedUserEdit(true);
		expected.setCanUpload(true);
		expected.setCanDelete(true);
		expected.setIsDataContributor(true);
		assertEquals(expected, permissions);

		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
	}
	
	@Test
	public void testGetUserPermissionsWithPassedEntityStateProvider() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);
		
		EntityStateProvider stateProvider = new LazyEntityStateProvider(mockAccessRestrictionStatusDao,
				mockUsersEntityPermissionsDao, userInfo, KeyFactory.stringToKeySingletonList(entityId));
		
		// call under test
		UserEntityPermissions permissions = entityAuthManager.getUserPermissionsForEntity(userInfo, entityId, stateProvider);
		UserEntityPermissions expected = createAllFalseUserEntityPermissions();
		expected.setIsCertifiedUser(true);
		expected.setCanUpload(true);
		assertEquals(expected, permissions);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
		verify(mockAccessRestrictionStatusDao).getEntityStatusAsMap(entityIds, userInfo.getId(), userInfo.getGroups());
	}
	
	@Test
	public void testHasAccessWithNullUser() {
		userInfo = null;
		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ);
		}).getMessage();
		assertEquals("UserInfo is required.", message);
	}
	
	@Test
	public void testHasAccessWithNullEntityId() {
		entityId = null;
		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ);
		}).getMessage();
		assertEquals("entityId is required.", message);
	}
	
	@Test
	public void testHasAccessWithNullAccessType() {
		ACCESS_TYPE[] accessType = null;
		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			entityAuthManager.hasAccess(userInfo, entityId, accessType);
		}).getMessage();
		assertEquals("accessTypes is required.", message);
	}
	
	@Test
	public void testHasAccessWithEmptyAccessType() {
		ACCESS_TYPE[] accessType = {};
		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			entityAuthManager.hasAccess(userInfo, entityId, accessType);
		}).getMessage();
		assertEquals("At least one ACCESS_TYPE must be provided", message);
	}
	
	
	@Test
	public void testHasAccessWithSingleType() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasRead(true);
		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ);
		AuthorizationStatus expected = AuthorizationStatus.authorized();
		assertEquals(expected, status);
		
		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
	}

	@Test
	public void testHasAccessWithSingleTypeFalse() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasRead(false);
		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ);
		AuthorizationStatus expected = AuthorizationStatus
				.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.READ));
		assertEquals(expected, status);

		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
	}
	
	@Test
	public void testHasAccessWithMultipleTypes() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasRead(true);
		permissionsState.withHasDelete(true);
		permissionsState.withHasUpdate(true);
		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ,
				ACCESS_TYPE.DELETE, ACCESS_TYPE.UPDATE);
		AuthorizationStatus expected = AuthorizationStatus.authorized();
		assertEquals(expected, status);

		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
	}
	
	@Test
	public void testHasAccessWithMultipleTypesOneFalse() {
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		permissionsState.withDoesEntityExist(true);
		permissionsState.withHasRead(true);
		permissionsState.withHasDelete(false);
		permissionsState.withHasUpdate(true);
		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.READ,
				ACCESS_TYPE.DELETE, ACCESS_TYPE.UPDATE);
		AuthorizationStatus expected = AuthorizationStatus
				.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.DELETE));
		assertEquals(expected, status);

		verify(mockUsersEntityPermissionsDao).getEntityPermissionsAsMap(userInfo, entityIds);
	}
	
	@Test
	public void testGetActionsRequiredForDownloadWithAuthorized() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.authorized()))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = Collections.emptyList();
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithNoRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new RequestDownload().setBenefactorId(benefactorId))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
		
	}

	@Test
	public void testGetActionsRequiredForDownloadWithNonExistentEntity() {
		permissionsState.withDoesEntityExist(false);
		
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = Collections.emptyList();
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);

	}

	@Test
	public void testGetActionsRequiredForDownloadWithMetRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());
		
		restrictionStatus.withRestrictionStatus(List.of(new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L)));
		
		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new RequestDownload().setBenefactorId(benefactorId))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithMixedRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L),
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(321L)));
		accessContext.withRestrictionStatus(restrictionStatus);

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(321L))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithNullRestrictionStatus() {
		accessContext.withRestrictionStatus(null);
		
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());
		
		String message = assertThrows(IllegalArgumentException.class, () -> {
			manager.getActionsRequiredForDownload(userInfo, entityIds);
		}).getMessage();

		assertEquals("info.accessRestrictions() is required.", message);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithMultipleUnmetRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(432L),
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(321L)));
		accessContext.withRestrictionStatus(restrictionStatus);

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(321L))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}
	
	@Test
	public void testGetActionsRequiredForDownloadWithUnmetRestrictionsAndUnmetTwoFaRestriction() {
		
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(432L).withIsTwoFaRequired(false),
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(789L).withIsTwoFaRequired(true)));
		accessContext.withRestrictionStatus(restrictionStatus);

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(789L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new EnableTwoFa().setAccessRequirementId(789L))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}
	
	@Test
	public void testGetActionsRequiredForDownloadWithMetTwoFaRestriction() {
		
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());
		
		restrictionStatus.withRestrictionStatus(List.of(new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L).withIsTwoFaRequired(true)));
		userInfo.setTwoFactorAuthEnabled(true);

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new RequestDownload().setBenefactorId(benefactorId))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}
	
	@Test
	public void testGetActionsRequiredForDownloadWithUnmetTwoFaRestriction() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		
		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());
		
		restrictionStatus.withRestrictionStatus(List.of(new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L).withIsTwoFaRequired(true)));
		
		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new EnableTwoFa().setAccessRequirementId(432L))
		);
		
		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);
		
		assertEquals(expected, result);
		
		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}
	
	
	@Test
	public void testGetActionsRequiredForDownloadWithUnmetIdentityProviderRestriction() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(321L),
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L)
						.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.SYNAPSE));

		// Signing in through the accepted provider is all the user can do, so download permission is
		// not suggested
		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new AuthenticateWithIdentityProvider().setAccessRequirementId(432L)
					.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);

		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithUnmetIdentityProviderRestrictionAndNoContext() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L)
						.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		userInfo.setContext(null);

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new AuthenticateWithIdentityProvider().setAccessRequirementId(432L)
					.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);

		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithMetIdentityProviderRestriction() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L)
						.withIdentityProviders(List.of(IdentityProviderName.SYNAPSE, IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new RequestDownload().setBenefactorId(benefactorId))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);

		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithUnmetRestrictionAndUnmetIdentityProviderRestriction() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(432L)
						.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		accessContext.withRestrictionStatus(restrictionStatus);
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.SYNAPSE));

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new AuthenticateWithIdentityProvider().setAccessRequirementId(432L)
					.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);

		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithUnmetTwoFaAndUnmetIdentityProviderRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager).batchHasAccess(any(), any(), any());

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L).withIsTwoFaRequired(true),
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(789L)
						.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE))));
		userInfo.setContext(new CallersContext().setIdentityProvider(IdentityProviderName.SYNAPSE));

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new EnableTwoFa().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new AuthenticateWithIdentityProvider().setAccessRequirementId(789L)
					.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);

		verify(manager).batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithApprovedDelegatedClientRestrictionAndNoActor() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager)
				.batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(321L),
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L).withDelegatedClientIds(List.of("1001", "1002"))));
		userInfo.setContext(new CallersContext().setSessionId("session"));

		// Downloading through an accepted client is all the user can do, so download permission is not suggested
		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new DownloadViaDelegatedClient().setAccessRequirementId(432L).setDelegatedClientIds(List.of("1001", "1002")))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithUnmetDelegatedClientRestrictionAndNoActor() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(432L).withDelegatedClientIds(List.of("1001"))));
		accessContext.withRestrictionStatus(restrictionStatus);
		userInfo.setContext(null);

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager)
				.batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new DownloadViaDelegatedClient().setAccessRequirementId(432L).setDelegatedClientIds(List.of("1001")))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithApprovedDelegatedClientRestrictionAndListedActor() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager)
				.batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);

		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(false).withRequirementId(432L).withDelegatedClientIds(List.of("1001"))));
		userInfo.setContext(new CallersContext().setActorClientId("1001"));

		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new RequestDownload().setBenefactorId(benefactorId))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(userInfo, entityIds);

		assertEquals(expected, result);
	}

	@Test
	public void testGetActionsRequiredForDownloadWithAdminAndUnmetTwoFaAndDelegatedClientRestrictions() {
		EntityAuthorizationManagerImpl manager = entityAuthManager;
		UserInfo admin = createAdmin();
		admin.setContext(new CallersContext().setSessionId("session"));
		restrictionStatus.withRestrictionStatus(List.of(
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(321L).withIsTwoFaRequired(true)
						.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE)),
				new UsersRequirementStatus().withIsUnmet(true).withRequirementId(432L).withDelegatedClientIds(List.of("1001"))));
		accessContext.withRestrictionStatus(restrictionStatus);

		doReturn(List.of(new UsersEntityAccessInfo(accessContext, AuthorizationStatus.accessDenied("no")))).when(manager)
				.batchHasAccess(admin, entityIds, ACCESS_TYPE.DOWNLOAD);

		// Once the delegated client requirement is met, the administrator's grant excuses every other requirement
		List<FileActionRequired> expected = List.of(
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new MeetAccessRequirement().setAccessRequirementId(432L)),
			new FileActionRequired().withFileId(entityIdLong)
				.withAction(new DownloadViaDelegatedClient().setAccessRequirementId(432L).setDelegatedClientIds(List.of("1001")))
		);

		// Call under test
		List<FileActionRequired> result = manager.getActionsRequiredForDownload(admin, entityIds);

		assertEquals(expected, result);
	}

	/**
	 * Stubs the permission and restriction state of the entity for the given user, with the given requirements on it.
	 */
	private void setupDownloadState(UserInfo user, UsersRequirementStatus... requirements) {
		UsersRestrictionStatus restrictions = new UsersRestrictionStatus().withSubjectId(entityIdLong).withUserId(user.getId())
				.withRestrictionStatus(List.of(requirements));
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(user, entityIds)).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(entityIds, user.getId(), user.getGroups()))
				.thenReturn(Map.of(entityIdLong, restrictions));
	}

	private UserInfo createAdmin() {
		UserInfo admin = new UserInfo(true, 999L, AuthorizationConstants.DEFAULT_REALM_ID);
		admin.getGroups().add(admin.getId());
		return admin;
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAndSession() {
		permissionsState.withHasDownload(true);
		userInfo.setContext(new CallersContext().setSessionId("session"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAndRunTokenWithoutActor() {
		permissionsState.withHasDownload(true);
		// The run-as user's own run token is bound to a run but names no actor
		userInfo.setContext(new CallersContext().setSessionId("session").setTaskId(11L).setTaskRunId(22L));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAndListedActor() {
		permissionsState.withHasDownload(true);
		userInfo.setContext(new CallersContext().setActorClientId("1001").setTaskId(11L).setTaskRunId(22L));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001", "1002")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testHasAccessDownloadWithExemptDelegatedClientArAndListedActor() {
		permissionsState.withHasDownload(true).withHasUpdate(true).withHasDelete(true);
		userInfo.setContext(new CallersContext().setActorClientId("1001"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true)
				.withIsExemptionEligible(true).withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testHasAccessDownloadWithUnmetDelegatedClientArAndListedActor() {
		permissionsState.withHasDownload(true);
		userInfo.setContext(new CallersContext().setActorClientId("1001"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAndUnlistedActor() {
		permissionsState.withHasDownload(true);
		userInfo.setContext(new CallersContext().setActorClientId("1003"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001", "1002")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAsAdminAndSession() {
		UserInfo admin = createAdmin();
		admin.setContext(new CallersContext().setSessionId("session"));
		setupDownloadState(admin, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(admin, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED), status);
	}

	@Test
	public void testHasAccessDownloadWithUnmetDelegatedClientArAsAdminAndListedActor() {
		UserInfo admin = createAdmin();
		admin.setContext(new CallersContext().setActorClientId("1001"));
		setupDownloadState(admin, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(admin, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedDelegatedClientArAsAdminAndListedActor() {
		UserInfo admin = createAdmin();
		admin.setContext(new CallersContext().setActorClientId("1001"));
		setupDownloadState(admin, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(admin, entityId, ACCESS_TYPE.DOWNLOAD);

		// The run's access token carries none of its user's administrator powers, so it needs DOWNLOAD
		assertEquals(AuthorizationStatus.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.DOWNLOAD)),
				status);
	}

	@Test
	public void testHasAccessDownloadWithExemptDelegatedClientArAsAdminAndListedActor() {
		UserInfo admin = createAdmin();
		permissionsState.withHasUpdate(true).withHasDelete(true).withHasDownload(true);
		admin.setContext(new CallersContext().setActorClientId("1001"));
		setupDownloadState(admin, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true)
				.withIsExemptionEligible(true).withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(admin, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testHasAccessDownloadWithDelegatedClientArAsFileCreatorAndSession() {
		// The creator of a file is not approved for a delegated client requirement by creating it
		permissionsState.withHasDownload(true).withEntityCreatedBy(userInfo.getId());
		userInfo.setContext(new CallersContext().setSessionId("session"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true)
				.withDelegatedClientIds(List.of("1001")));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS), status);
	}

	@Test
	public void testHasAccessDownloadWithUnmetOrdinaryArAsAdmin() {
		UserInfo admin = createAdmin();
		admin.setContext(new CallersContext().setSessionId("session"));
		setupDownloadState(admin, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(true));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(admin, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testHasAccessDownloadWithApprovedOrdinaryArAndSession() {
		permissionsState.withHasDownload(true);
		userInfo.setContext(new CallersContext().setSessionId("session"));
		setupDownloadState(userInfo, new UsersRequirementStatus().withRequirementId(1L).withIsUnmet(false));

		// call under test
		AuthorizationStatus status = entityAuthManager.hasAccess(userInfo, entityId, ACCESS_TYPE.DOWNLOAD);

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanQueryTableOrViewWithNullUser() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			entityAuthManager.canQueryTableOrView(null, List.of(new TableIdAndType(entityId, TableType.table)));
		}).getMessage();
		assertEquals("userInfo is required.", message);
	}

	@Test
	public void testCanQueryTableOrViewWithNullList() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			entityAuthManager.canQueryTableOrView(userInfo, null);
		}).getMessage();
		assertEquals("tableAndDependencies is required.", message);
	}

	@Test
	public void testCanQueryTableOrViewWithReadDenied() {
		// The user lacks READ on the single node.
		permissionsState.withDoesEntityExist(true).withHasRead(false);
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.table)));

		assertEquals(AuthorizationStatus
				.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.READ)),
				status);
		// A READ denial short-circuits before any DOWNLOAD/restriction lookup.
		verifyNoInteractions(mockAccessRestrictionStatusDao);
	}

	@Test
	public void testCanQueryTableOrViewWithDownloadDeniedPlain() {
		// READ is granted, DOWNLOAD is denied with no aggregate eligibility.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(false);
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.table)));

		assertEquals(AuthorizationStatus
				.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.DOWNLOAD)),
				status);
		assertFalse(status.isAggregateAccessAllowed());
	}

	@Test
	public void testCanQueryTableOrViewWithRecordsetDownloadDenied() {
		// A recordset node enforces DOWNLOAD just like a table node (a view type would pass on
		// READ alone). Here READ is granted but DOWNLOAD is denied with no aggregate eligibility.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(false);
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.recordset)));

		assertEquals(AuthorizationStatus
				.accessDenied(String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, ACCESS_TYPE.DOWNLOAD)),
				status);
		assertFalse(status.isAggregateAccessAllowed());
	}

	@Test
	public void testCanQueryTableOrViewWithRecordsetAggregateAllowed() {
		// A recordset bound to AGGREGATE_DATA keeps the non-anonymous user eligible for a gated
		// aggregate-only read when DOWNLOAD is blocked solely by an unmet access restriction.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(true)
				.withDataType(DataType.AGGREGATE_DATA);
		accessRestrictions.withRestrictionStatus(
				List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(111L)));
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.recordset)));

		assertEquals(AuthorizationStatus.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS,
				entityId), status);
		assertTrue(status.isAggregateAccessAllowed());
		assertEquals(Optional.of(entityId), status.getAggregateDataSourceId());
	}

	@Test
	public void testCanQueryTableOrViewWithDownloadDeniedButAggregateAllowed() {
		// READ + DOWNLOAD held, but an unmet AR on an AGGREGATE_DATA source keeps the
		// non-anonymous user eligible for a gated aggregate-only read.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(true)
				.withDataType(DataType.AGGREGATE_DATA);
		accessRestrictions.withRestrictionStatus(
				List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(111L)));
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.table)));

		assertEquals(AuthorizationStatus.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS,
				entityId), status);
		assertFalse(status.isAuthorized());
		assertTrue(status.isAggregateAccessAllowed());
		assertEquals(Optional.of(entityId), status.getAggregateDataSourceId());
	}

	@Test
	public void testCanQueryTableOrViewWithFullAccess() {
		// READ + DOWNLOAD held with no unmet restrictions grants full row-level access.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(true);
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.table)));

		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanQueryTableOrViewWithDependencyTreeAggregate() {
		// A view over an AGGREGATE_DATA source: the view node only requires READ while the
		// underlying table is aggregate-allowed. The whole query is aggregate-only, and all
		// per-node decisions must reuse a single batched load.
		String viewId = "syn456";
		Long viewIdLong = KeyFactory.stringToKey(viewId);
		String sourceId = "syn999";
		Long sourceIdLong = KeyFactory.stringToKey(sourceId);

		UserEntityPermissionsState viewState = new UserEntityPermissionsState(viewIdLong).withDoesEntityExist(true)
				.withHasRead(true);
		UserEntityPermissionsState sourceState = new UserEntityPermissionsState(sourceIdLong).withDoesEntityExist(true)
				.withHasRead(true).withHasDownload(true).withDataType(DataType.AGGREGATE_DATA);

		Map<Long, UserEntityPermissionsState> states = new LinkedHashMap<>();
		states.put(viewIdLong, viewState);
		states.put(sourceIdLong, sourceState);

		UsersRestrictionStatus sourceRestriction = new UsersRestrictionStatus().withSubjectId(sourceIdLong)
				.withUserId(userInfo.getId()).withRestrictionStatus(
						List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(111L)));
		Map<Long, UsersRestrictionStatus> restrictions = new LinkedHashMap<>();
		restrictions.put(viewIdLong, new UsersRestrictionStatus().withSubjectId(viewIdLong).withUserId(userInfo.getId()));
		restrictions.put(sourceIdLong, sourceRestriction);

		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(states);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(restrictions);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(viewId, TableType.materializedview), new TableIdAndType(sourceId, TableType.table)));

		assertEquals(AuthorizationStatus.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS,
				sourceId), status);
		assertEquals(Optional.of(sourceId), status.getAggregateDataSourceId());

		// Each map is loaded exactly once for the whole set of nodes.
		verify(mockUsersEntityPermissionsDao, times(1)).getEntityPermissionsAsMap(any(), any());
		verify(mockAccessRestrictionStatusDao, times(1)).getEntityStatusAsMap(any(), any(), any());
	}

	@Test
	public void testCanQueryTableOrViewWithMultipleAggregateSources() {
		// Two distinct aggregate sources in one query is unsupported: deny the whole query
		// without aggregate eligibility rather than honoring just one.
		String firstId = "syn456";
		Long firstIdLong = KeyFactory.stringToKey(firstId);
		String secondId = "syn999";
		Long secondIdLong = KeyFactory.stringToKey(secondId);

		UserEntityPermissionsState firstState = new UserEntityPermissionsState(firstIdLong).withDoesEntityExist(true)
				.withHasRead(true).withHasDownload(true).withDataType(DataType.AGGREGATE_DATA);
		UserEntityPermissionsState secondState = new UserEntityPermissionsState(secondIdLong).withDoesEntityExist(true)
				.withHasRead(true).withHasDownload(true).withDataType(DataType.AGGREGATE_DATA);

		Map<Long, UserEntityPermissionsState> states = new LinkedHashMap<>();
		states.put(firstIdLong, firstState);
		states.put(secondIdLong, secondState);

		Map<Long, UsersRestrictionStatus> restrictions = new LinkedHashMap<>();
		restrictions.put(firstIdLong, new UsersRestrictionStatus().withSubjectId(firstIdLong).withUserId(userInfo.getId())
				.withRestrictionStatus(List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(111L))));
		restrictions.put(secondIdLong, new UsersRestrictionStatus().withSubjectId(secondIdLong).withUserId(userInfo.getId())
				.withRestrictionStatus(List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(222L))));

		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(states);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(restrictions);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(firstId, TableType.table), new TableIdAndType(secondId, TableType.table)));

		assertEquals(AuthorizationStatus.accessDenied(EntityAuthorizationManagerImpl.ERR_MSG_MULTIPLE_AGGREGATE_SOURCES),
				status);
		assertFalse(status.isAggregateAccessAllowed());
	}

	@Test
	public void testCanQueryTableOrViewWithRepeatedAggregateSource() {
		// Two references to the SAME aggregate source (not two distinct sources) must not be
		// treated as a multi-source conflict: the query stays aggregate-only against that source.
		permissionsState.withDoesEntityExist(true).withHasRead(true).withHasDownload(true)
				.withDataType(DataType.AGGREGATE_DATA);
		accessRestrictions.withRestrictionStatus(
				List.of(new UsersRequirementStatus().withIsUnmet(true).withRequirementId(111L)));
		when(mockUsersEntityPermissionsDao.getEntityPermissionsAsMap(any(), any())).thenReturn(mapIdToState);
		when(mockAccessRestrictionStatusDao.getEntityStatusAsMap(any(), any(), any())).thenReturn(mapIdToAccess);

		// call under test
		AuthorizationStatus status = entityAuthManager.canQueryTableOrView(userInfo,
				List.of(new TableIdAndType(entityId, TableType.table), new TableIdAndType(entityId, TableType.table)));

		assertEquals(AuthorizationStatus.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS,
				entityId), status);
		assertTrue(status.isAggregateAccessAllowed());
		assertEquals(Optional.of(entityId), status.getAggregateDataSourceId());
	}

	public UserEntityPermissions createAllFalseUserEntityPermissions() {
		UserEntityPermissions up =  new UserEntityPermissions();
		up.setCanAddChild(false);
		up.setCanCertifiedUserAddChild(false);
		up.setCanCertifiedUserEdit(false);
		up.setCanChangePermissions(false);
		up.setCanChangeSettings(false);
		up.setCanDelete(false);
		up.setCanDownload(false);
		up.setCanEdit(false);
		up.setCanModerate(false);
		up.setCanPublicRead(false);
		up.setCanUpload(false);
		up.setCanView(false);
		up.setIsCertifiedUser(false);
		up.setCanEnableInheritance(false);
		up.setIsCertificationRequired(true);
		up.setIsEntityOpenData(false);
		up.setCanMove(false);
		up.setIsDataContributor(false);
		return up;
	}

}
