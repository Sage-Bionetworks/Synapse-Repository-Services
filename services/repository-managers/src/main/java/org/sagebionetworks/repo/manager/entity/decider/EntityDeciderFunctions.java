package org.sagebionetworks.repo.manager.entity.decider;

import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ACCESS_DENIED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ANONYMOUS_USERS_HAVE_ONLY_READ_ACCESS_PERMISSION;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_CANNOT_REMOVE_ACL_OF_PROJECT;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_CERTIFIED_USER_CONTENT;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_ENTITY_IN_TRASH_TEMPLATE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_HAVE_NOT_YET_AGREED_TO_THE_SYNAPSE_TERMS_OF_USE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE;
import static org.sagebionetworks.repo.model.AuthorizationConstants.ERR_MSG_YOU_NEED_TWO_FA;
import static org.sagebionetworks.repo.model.NodeConstants.BOOTSTRAP_NODES.ROOT;

import java.util.Optional;

import org.sagebionetworks.repo.manager.trash.EntityInTrashCanException;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.DataType;
import org.sagebionetworks.repo.model.EntityType;
import org.sagebionetworks.repo.model.NodeConstants.BOOTSTRAP_NODES;
import org.sagebionetworks.repo.model.ar.UsersRequirementStatus;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.manager.util.UserAccessRestrictionUtils;
import org.sagebionetworks.repo.web.NotFoundException;

/**
 * The set of functions that can be used in making entity access decisions.
 *
 */
public enum EntityDeciderFunctions implements AccessDecider {

	/**
	 * Grants access if the user is an administrator.
	 */
	GRANT_IF_ADMIN((c) -> {
		if (c.getUser().isAdmin()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if the the entity is in the trash.
	 */
	DENY_IF_IN_TRASH((c) -> {
		if (BOOTSTRAP_NODES.TRASH.getId().equals(c.getPermissionsState().getBenefactorId())) {
			return Optional.of(new UsersEntityAccessInfo(c,
					AuthorizationStatus
							.accessDenied(new EntityInTrashCanException(String.format(ERR_MSG_ENTITY_IN_TRASH_TEMPLATE,
									c.getPermissionsState().getEntityIdAsString())))));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if the entity does not exist.
	 */
	DENY_IF_DOES_NOT_EXIST((c) -> {
		if (!c.getPermissionsState().doesEntityExist()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(
					new NotFoundException(String.format("Resource: '%s' does not exist", c.getPermissionsState().getEntityIdAsString())))));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if the user has unmet access restrictions on this entity.
	 */
	DENY_IF_NOT_EXEMPT_AND_HAS_UNMET_ACCESS_RESTRICTIONS((c) -> {
		if (!UserAccessRestrictionUtils.getUsersUnmetAccessRestrictionsForEntity(c.getPermissionsState(), c.getRestrictionStatus()).isEmpty()) {
			// Access is denied by an unmet access restriction. When the source is bound to
			// AGGREGATE_DATA, a non-anonymous user who otherwise holds the DOWNLOAD permission
			// is blocked only by the restriction, so they remain eligible for aggregate-level
			// access (row-level data stays denied) — see Cohort Builder. The caller decides
			// whether to offer the gated aggregate read.
			boolean aggregateAllowed = DataType.AGGREGATE_DATA.equals(c.getPermissionsState().getDataType())
					&& c.getPermissionsState().hasDownload()
					&& !c.getUser().isUserAnonymous();
			AuthorizationStatus status = aggregateAllowed
					? AuthorizationStatus.accessDeniedButAggregateAllowed(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS,
							c.getPermissionsState().getEntityIdAsString())
					: AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS);
			return Optional.of(new UsersEntityAccessInfo(c, status));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants access if the data is "OPEN" and the user has the READ permission on
	 * the entity.
	 */
	GRANT_IF_OPEN_DATA_WITH_READ((c) -> {
		if (DataType.OPEN_DATA.equals(c.getPermissionsState().getDataType()) && c.getPermissionsState().hasRead()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the DOWNLOAD permission on the entity.
	 */
	GRANT_IF_HAS_DOWNLOAD((c) -> {
		if (c.getPermissionsState().hasDownload()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the MODERATE permission on the entity.
	 */
	GRANT_IF_HAS_MODERATE((c) -> {
		if (c.getPermissionsState().hasModerate()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the CHANGE_SETTINGS permission on the entity.
	 */
	GRANT_IF_HAS_CHANGE_SETTINGS((c) -> {
		if (c.getPermissionsState().hasChangeSettings()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user is the creator of the entity.
	 */
	GRANT_IF_USER_IS_CREATOR((c) -> {
		if (c.getUser().getId().equals(c.getPermissionsState().getEntityCreatedBy())) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the CHANGE_SETTINGS permission on the entity.
	 */
	GRANT_IF_HAS_CHANGE_PERMISSION((c) -> {
		if (c.getPermissionsState().hasChangePermissions()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the DELETE permission on the entity.
	 */
	GRANT_IF_HAS_DELETE((c) -> {
		if (c.getPermissionsState().hasDelete()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the UPDATE permission on the entity.
	 */
	GRANT_IF_HAS_UPDATE((c) -> {
		if (c.getPermissionsState().hasUpdate()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the CREATE permission on the entity.
	 */
	GRANT_IF_HAS_CREATE((c) -> {
		if (c.getPermissionsState().hasCreate()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Grants if the user has the READ permission on the entity.
	 */
	GRANT_IF_HAS_READ((c) -> {
		if (c.getPermissionsState().hasRead()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.authorized()));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Deny if the user is anonymous.
	 */
	DENY_IF_ANONYMOUS((c) -> {
		if (c.getUser().isUserAnonymous()) {
			return Optional.of(new UsersEntityAccessInfo(c,
					AuthorizationStatus.accessDenied(ERR_MSG_ANONYMOUS_USERS_HAVE_ONLY_READ_ACCESS_PERMISSION)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Deny if the user is not certified.
	 */
	DENY_IF_NOT_CERTIFIED((c) -> {
		if (!AuthorizationUtils.isCertifiedUser(c.getUser())) {
			return Optional
					.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Deny if the entity to create type is not a project and the user is not
	 * certified.
	 */
	DENY_IF_CREATE_TYPE_IS_NOT_PROJECT_AND_NOT_CERTIFIED((c) -> {
		if (!EntityType.project.equals(c.getEntityCreateType()) && !AuthorizationUtils.isCertifiedUser(c.getUser())) {
			return Optional
					.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Deny if the EntityType is not a project and the user is not certified.
	 */
	DENY_IF_NOT_PROJECT_AND_NOT_CERTIFIED((c) -> {
		if (!EntityType.project.equals(c.getPermissionsState().getEntityType()) && !AuthorizationUtils.isCertifiedUser(c.getUser())) {
			return Optional
					.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_CERTIFIED_USER_CONTENT)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Deny if parent is ROOT or null
	 */
	DENY_IF_PARENT_IS_ROOT_OR_NULL((c) -> {
		if (ROOT.getId().equals(c.getPermissionsState().getEntityParentId()) || c.getPermissionsState().getEntityParentId() == null) {
			return Optional.of(new UsersEntityAccessInfo(c,
					AuthorizationStatus.accessDenied(ERR_MSG_CANNOT_REMOVE_ACL_OF_PROJECT)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if the an access requirement required 2FA and the user does not have 2FA enabled
	 */
	DENY_IF_TWO_FA_REQUIREMENT_NOT_MET((c) -> {
		if (!c.getUser().hasTwoFactorAuthEnabled() && c.getRestrictionStatus().getAccessRestrictions().stream().filter(UsersRequirementStatus::isTwoFaRequired).findFirst().isPresent()) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_YOU_NEED_TWO_FA)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if an access requirement restricts the identity providers an accessor may
	 * authenticate through, and the caller did not authenticate through one of them
	 */
	DENY_IF_IDENTITY_PROVIDER_REQUIREMENT_NOT_MET((c) -> {
		// The identity provider is a property of the request rather than of the user, so a user who
		// is approved may be denied in one session and allowed in another.
		IdentityProviderName callersIdentityProvider = c.getUser().getAuthenticatingIdentityProvider().orElse(null);
		if (c.getRestrictionStatus().getAccessRestrictions().stream()
				.anyMatch(requirement -> !requirement.isIdentityProviderRequirementMet(callersIdentityProvider))) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_IDENTITY_PROVIDER_NOT_ACCEPTED)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if the user is neither approved for nor exempt from an access requirement that restricts the
	 * client acting for an accessor
	 */
	DENY_IF_DELEGATED_CLIENT_AR_NOT_APPROVED_OR_EXEMPT((c) -> {
		// Runs ahead of the administrator grant, so administrators are bound too.
		boolean isUserDataContributor = UserAccessRestrictionUtils.isUserDataContributor(c.getPermissionsState());
		if (c.getRestrictionStatus().getAccessRestrictions().stream()
				.anyMatch(requirement -> requirement.hasDelegatedClientRequirement()
						&& UserAccessRestrictionUtils.isUnmetAndNotExempt(requirement, isUserDataContributor))) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_THERE_ARE_UNMET_ACCESS_REQUIREMENTS)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Denies access if an access requirement restricts the client acting for an accessor, and no such client acts
	 * for the caller
	 */
	DENY_IF_DELEGATED_CLIENT_REQUIREMENT_NOT_MET((c) -> {
		// Applies whether the user is approved for, has not met, or is exempt from the requirement: an exemption
		// waives the approval, never the client. Runs ahead of the administrator grant, so administrators are
		// bound too.
		String actorClientId = c.getUser().getActorClientId().orElse(null);
		if (c.getRestrictionStatus().getAccessRestrictions().stream()
				.anyMatch(requirement -> !requirement.isDelegatedClientRequirementMet(actorClientId))) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED)));
		} else {
			return Optional.empty();
		}
	}),
	/**
	 * Unconditional deny.
	 */
	DENY((c) -> {
		if (c.getAccessType() != null) {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(
					String.format(ERR_MSG_YOU_LACK_ACCESS_TO_REQUESTED_ENTITY_TEMPLATE, c.getAccessType().name()))));
		} else {
			return Optional.of(new UsersEntityAccessInfo(c, AuthorizationStatus.accessDenied(ERR_MSG_ACCESS_DENIED)));
		}
	});

	private AccessDecider decider;

	private EntityDeciderFunctions(AccessDecider decider) {
		this.decider = decider;
	}

	@Override
	public Optional<UsersEntityAccessInfo> determineAccess(AccessContext c) {
		return decider.determineAccess(c);
	}

}
