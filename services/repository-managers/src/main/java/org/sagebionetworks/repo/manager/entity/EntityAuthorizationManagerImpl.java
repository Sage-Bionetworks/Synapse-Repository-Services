package org.sagebionetworks.repo.manager.entity;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.sagebionetworks.repo.manager.entity.decider.UsersEntityAccessInfo;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.DatastoreException;
import org.sagebionetworks.repo.model.EntityType;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.ar.AccessRestrictionStatusDao;
import org.sagebionetworks.repo.model.ar.UsersRequirementStatus;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.UserEntityPermissions;
import org.sagebionetworks.repo.model.dbo.entity.UserEntityPermissionsState;
import org.sagebionetworks.repo.model.dbo.entity.UsersEntityPermissionsDao;
import org.sagebionetworks.repo.model.dao.table.TableType;
import org.sagebionetworks.repo.model.dbo.file.download.v2.FileActionRequired;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.download.AuthenticateWithIdentityProvider;
import org.sagebionetworks.repo.model.download.DownloadViaDelegatedClient;
import org.sagebionetworks.repo.model.download.EnableTwoFa;
import org.sagebionetworks.repo.model.download.MeetAccessRequirement;
import org.sagebionetworks.repo.model.download.RequestDownload;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class EntityAuthorizationManagerImpl implements EntityAuthorizationManager {

	static final String ERR_MSG_MULTIPLE_AGGREGATE_SOURCES = "This query spans more than one aggregate data source, which is not currently supported.";

	private final AccessRestrictionStatusDao accessRestrictionStatusDao;
	private final UsersEntityPermissionsDao usersEntityPermissionsDao;

	@Autowired
	public EntityAuthorizationManagerImpl(AccessRestrictionStatusDao accessRestrictionStatusDao, UsersEntityPermissionsDao usersEntityPermissionsDao) {
		super();
		this.accessRestrictionStatusDao = accessRestrictionStatusDao;
		this.usersEntityPermissionsDao = usersEntityPermissionsDao;
	}

	@Override
	public AuthorizationStatus hasAccess(UserInfo userInfo, String entityId, ACCESS_TYPE... accessTypes)
			throws NotFoundException, DatastoreException {
		ValidateArgument.required(userInfo, "UserInfo");
		ValidateArgument.required(entityId, "entityId");
		ValidateArgument.required(accessTypes, "accessTypes");
		if (accessTypes.length < 1) {
			throw new IllegalArgumentException("At least one ACCESS_TYPE must be provided");
		}
		EntityStateProvider stateProvider = new LazyEntityStateProvider(accessRestrictionStatusDao,
				usersEntityPermissionsDao, userInfo, KeyFactory.stringToKeySingletonList(entityId));
		AuthorizationStatus lastResult = null;
		for (ACCESS_TYPE accessType : accessTypes) {
			lastResult = EntityAuthorizationUtils.determineAccess(userInfo, KeyFactory.stringToKey(entityId), stateProvider, accessType)
					.getAuthorizationStatus();
			if (!lastResult.isAuthorized()) {
				return lastResult;
			}
		}
		return lastResult;
	}

	@Override
	public AuthorizationStatus canCreate(String parentId, EntityType entityCreateType, UserInfo userInfo)
			throws DatastoreException, NotFoundException {
		ValidateArgument.required(userInfo, "UserInfo");
		ValidateArgument.required(parentId, "parentId");
		ValidateArgument.required(entityCreateType, "entityCreateType");
		UserEntityPermissionsState state = usersEntityPermissionsDao
				.getEntityPermissions(userInfo, KeyFactory.stringToKeySingletonList(parentId)).stream()
				.findFirst().get();
		return EntityAuthorizationUtils.determineCreateAccess(userInfo, state, entityCreateType).getAuthorizationStatus();
	}

	@Override
	public AuthorizationStatus canCreateWiki(String entityId, UserInfo userInfo) {
		ValidateArgument.required(userInfo, "UserInfo");
		ValidateArgument.required(entityId, "entityId");
		UserEntityPermissionsState state = usersEntityPermissionsDao
				.getEntityPermissions(userInfo, KeyFactory.stringToKeySingletonList(entityId)).stream()
				.findFirst().get();
		return EntityAuthorizationUtils.determineCreateAccess(userInfo, state, state.getEntityType()).getAuthorizationStatus();
	}

	@Override
	public UserEntityPermissions getUserPermissionsForEntity(UserInfo userInfo, String entityId)
			throws NotFoundException, DatastoreException {
		EntityStateProvider stateProvider = new LazyEntityStateProvider(accessRestrictionStatusDao,
				usersEntityPermissionsDao, userInfo, KeyFactory.stringToKeySingletonList(entityId));

		return EntityAuthorizationUtils.getUserPermissionsForEntity(userInfo, entityId, stateProvider);
	}

	@Override
	public UserEntityPermissions getUserPermissionsForEntity(UserInfo userInfo, String entityId, EntityStateProvider stateProvider)
			throws NotFoundException, DatastoreException {
		return EntityAuthorizationUtils.getUserPermissionsForEntity(userInfo, entityId, stateProvider);
	}

	@Override
	public List<UsersEntityAccessInfo> batchHasAccess(UserInfo userInfo, List<Long> entityIds, ACCESS_TYPE accessType) {
		ValidateArgument.required(userInfo, "UserInfo");
		ValidateArgument.required(entityIds, "entityId");
		ValidateArgument.required(accessType, "accessType");

		EntityStateProvider stateProvider = new LazyEntityStateProvider(accessRestrictionStatusDao,
				usersEntityPermissionsDao, userInfo, entityIds);
		return entityIds.stream().map(id -> EntityAuthorizationUtils.determineAccess(userInfo, id, stateProvider, accessType))
				.collect(Collectors.toList());
	}

	@Override
	public AuthorizationStatus canDeleteACL(UserInfo userInfo, String entityId) {
		EntityStateProvider stateProvider = new LazyEntityStateProvider(accessRestrictionStatusDao,
				usersEntityPermissionsDao, userInfo, KeyFactory.stringToKeySingletonList(entityId));
		return EntityAuthorizationUtils.determineCanDeleteACL(userInfo, stateProvider.getPermissionsState(KeyFactory.stringToKey(entityId)))
				.getAuthorizationStatus();
	}

	@Override
	public List<FileActionRequired> getActionsRequiredForDownload(UserInfo userInfo, List<Long> entityIds) {
		ValidateArgument.required(userInfo, "The userInfo");
		ValidateArgument.required(entityIds, "The entityIds");

		List<UsersEntityAccessInfo> batchInfo = batchHasAccess(userInfo, entityIds, ACCESS_TYPE.DOWNLOAD);

		List<FileActionRequired> actions = new ArrayList<>(batchInfo.size());

		boolean hasTwoFactorAuthEnabled = userInfo.hasTwoFactorAuthEnabled();
		IdentityProviderName callersIdentityProvider = userInfo.getAuthenticatingIdentityProvider().orElse(null);
		String actorClientId = userInfo.getActorClientId().orElse(null);
		// An administrator is denied only by an access requirement that binds the client acting for them, so needs no
		// other action
		boolean isAdmin = userInfo.isAdmin();

		for (UsersEntityAccessInfo info : batchInfo) {
			ValidateArgument.required(info.getAuthorizationStatus(), "info.authorizationStatus");
			ValidateArgument.required(info.getAccessRestrictions(), "info.accessRestrictions()");
			if (!info.getAuthorizationStatus().isAuthorized() && info.doesEntityExist()) {
				Set<Long> delegatedClientRequirementIds = info.getAccessRestrictions().getAccessRestrictions().stream()
						.filter(UsersRequirementStatus::hasDelegatedClientRequirement).map(UsersRequirementStatus::getRequirementId)
						.collect(Collectors.toSet());
				// First check if the user has any unapproved AR
				if (!info.getUnmetAccessRequirements().isEmpty()) {
					for (long arId : info.getUnmetAccessRequirements()) {
						if (!isAdmin || delegatedClientRequirementIds.contains(arId)) {
							actions.add(new FileActionRequired().withFileId(info.getEntityId()).withAction(
									new MeetAccessRequirement().setAccessRequirementId(arId)
								)
							);
						}
					}
				}

				// The user might need to enable 2FA in order to download data
				Optional<UsersRequirementStatus> twoFaRequirement = info.getAccessRestrictions().getAccessRestrictions().stream().filter(UsersRequirementStatus::isTwoFaRequired).findFirst();
				// The user might need to authenticate through an identity provider that an AR accepts
				Optional<UsersRequirementStatus> identityProviderRequirement = info.getAccessRestrictions().getAccessRestrictions().stream()
						.filter(requirement -> !requirement.isIdentityProviderRequirementMet(callersIdentityProvider)).findFirst();
				// The user might need to download through a client that an AR accepts
				Optional<UsersRequirementStatus> delegatedClientRequirement = info.getAccessRestrictions().getAccessRestrictions().stream()
						.filter(requirement -> !requirement.isDelegatedClientRequirementMet(actorClientId)).findFirst();
				if (!isAdmin && !hasTwoFactorAuthEnabled && twoFaRequirement.isPresent()) {
					actions.add(new FileActionRequired().withFileId(info.getEntityId()).withAction(
							new EnableTwoFa().setAccessRequirementId(twoFaRequirement.get().getRequirementId())
						)
					);
				} else if (!isAdmin && info.getUnmetAccessRequirements().isEmpty()) {
					// Download permission is only worth requesting once the identity provider and the client are accepted
					if (identityProviderRequirement.isEmpty() && delegatedClientRequirement.isEmpty()) {
						// The last check is on the ACL
						actions.add(new FileActionRequired().withFileId(info.getEntityId())
							.withAction(new RequestDownload().setBenefactorId(info.getBenefactorId())));
					}
				}

				if (!isAdmin && identityProviderRequirement.isPresent()) {
					actions.add(new FileActionRequired().withFileId(info.getEntityId()).withAction(
							new AuthenticateWithIdentityProvider().setAccessRequirementId(identityProviderRequirement.get().getRequirementId())
								.setIdentityProviders(identityProviderRequirement.get().getIdentityProviders())
						)
					);
				}

				if (delegatedClientRequirement.isPresent()) {
					actions.add(new FileActionRequired().withFileId(info.getEntityId()).withAction(
							new DownloadViaDelegatedClient().setAccessRequirementId(delegatedClientRequirement.get().getRequirementId())
								.setDelegatedClientIds(delegatedClientRequirement.get().getDelegatedClientIds())
						)
					);
				}
			}
		}

		return actions;
	}

	@Override
	public AuthorizationStatus canQueryTableOrView(UserInfo userInfo, List<TableIdAndType> tableAndDependencies) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(tableAndDependencies, "tableAndDependencies");

		// Load the permission and restriction state for every node with a single
		// batched DB call. The provider caches both maps on first access, so all of the
		// per-node access decisions below reuse that one load.
		List<Long> entityIds = tableAndDependencies.stream().map(node -> KeyFactory.stringToKey(node.tableId()))
				.collect(Collectors.toList());
		EntityStateProvider stateProvider = new LazyEntityStateProvider(accessRestrictionStatusDao,
				usersEntityPermissionsDao, userInfo, entityIds);

		// Every node requires READ. A table/recordset node also requires DOWNLOAD for
		// row-level data. When DOWNLOAD is denied only because a node is AGGREGATE_DATA
		// (denied-but-aggregate-allowed), the user keeps aggregate-only eligibility; any
		// node that is plainly denied fails the whole query.
		AuthorizationStatus aggregateStatus = null;
		for (TableIdAndType node : tableAndDependencies) {
			Long entityId = KeyFactory.stringToKey(node.tableId());
			AuthorizationStatus readStatus = EntityAuthorizationUtils
					.determineAccess(userInfo, entityId, stateProvider, ACCESS_TYPE.READ).getAuthorizationStatus();
			if (!readStatus.isAuthorized()) {
				return readStatus;
			}
			if (TableType.table.equals(node.type()) || TableType.recordset.equals(node.type())) {
				AuthorizationStatus downloadStatus = EntityAuthorizationUtils
						.determineAccess(userInfo, entityId, stateProvider, ACCESS_TYPE.DOWNLOAD).getAuthorizationStatus();
				if (!downloadStatus.isAuthorized()) {
					if (downloadStatus.isAggregateAccessAllowed()) {
						// A single query can gate against only one aggregate source's configuration.
						// A query that spans two distinct aggregate sources is not supported: deny it
						// (without aggregate eligibility) rather than silently honoring just one.
						if (aggregateStatus != null && !aggregateStatus.getAggregateDataSourceId()
								.equals(downloadStatus.getAggregateDataSourceId())) {
							return AuthorizationStatus.accessDenied(ERR_MSG_MULTIPLE_AGGREGATE_SOURCES);
						}
						aggregateStatus = downloadStatus;
					} else {
						return downloadStatus;
					}
				}
			}
		}
		return aggregateStatus != null ? aggregateStatus : AuthorizationStatus.authorized();
	}

}
