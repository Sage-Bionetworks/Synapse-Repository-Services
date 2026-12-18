package org.sagebionetworks.repo.manager.oauth;


import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.http.HttpStatus;
import org.json.JSONArray;
import org.json.JSONException;
import org.sagebionetworks.repo.manager.AccessControlListManager;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.manager.NotificationManager;
import org.sagebionetworks.repo.manager.PrivateFieldUtils;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AccessControlList;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.ResourceAccess;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.auth.SectorIdentifier;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.dao.AccessControlListUtils;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientIdAndSecret;
import org.sagebionetworks.repo.model.oauth.OAuthClientList;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.repo.web.ServiceUnavailableException;
import org.sagebionetworks.securitytools.AESEncryptionUtils;
import org.sagebionetworks.securitytools.PBKDF2Utils;
import org.sagebionetworks.simpleHttpClient.SimpleHttpClient;
import org.sagebionetworks.simpleHttpClient.SimpleHttpRequest;
import org.sagebionetworks.simpleHttpClient.SimpleHttpResponse;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class OAuthClientManagerImpl implements OAuthClientManager {
	
	private static final String NOTIFICATION_TPL_CLIENT_ADDED = "message/OAuthClientAddedNotification.html.vtl";
	private static final String NOTIFICATION_TPL_CLIENT_REMOVED = "message/OAuthClientRemovedNotification.html.vtl";
	private static final String NOTIFICATION_TPL_CLIENT_SECRET_GENERATED = "message/OAuthClientSecretGeneratedNotification.html.vtl";
	private static final String NOTIFICATION_TPL_CLIENT_VERIFIED = "message/OAuthClientVerifiedNotification.html.vtl";
	private static final String NOTIFICATION_TPL_CLIENT_VERIFICATION_REQUIRED = "message/OAuthClientVerificationRequiredNotification.html.vtl";
	public static final String ACL_DOES_NOT_EXIST = "ACL for '%s' of type '%s' does not exist";

	// A run needs no more, and 'authorize' would let a run's access token issue tokens bound to no run
	private static final Set<OAuthScope> EXCHANGE_SCOPES = EnumSet.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify);
	static final long DEFAULT_SUBJECT_TOKEN_LIFETIME_SECONDS = 300L;
	static final long MAX_SUBJECT_TOKEN_LIFETIME_SECONDS = 3600L;
	static final long MIN_ACCESS_TOKEN_LIFETIME_SECONDS = 60L;
	
	private OAuthClientDao oauthClientDao;
	
	private SimpleHttpClient httpClient;
	
	private AuthorizationManager authManager;
	
	private UserManager userManager;
	
	private NotificationManager notificationManager;

	private AccessControlListManager aclManager;

	private OAuthClientTokenExchangePolicyDao exchangePolicyDao;

	private OAuthRefreshTokenDao oauthRefreshTokenDao;

	@Autowired
	public OAuthClientManagerImpl(OAuthClientDao oauthClientDao, SimpleHttpClient httpClient,
								  AuthorizationManager authManager, UserManager userManager,
								  NotificationManager notificationManager, AccessControlListManager aclManager,
								  OAuthClientTokenExchangePolicyDao exchangePolicyDao, OAuthRefreshTokenDao oauthRefreshTokenDao) {
		super();
		this.oauthClientDao = oauthClientDao;
		this.httpClient = httpClient;
		this.authManager = authManager;
		this.userManager = userManager;
		this.notificationManager = notificationManager;
		this.aclManager = aclManager;
		this.exchangePolicyDao = exchangePolicyDao;
		this.oauthRefreshTokenDao = oauthRefreshTokenDao;
	}

	public static void validateOAuthClientForCreateOrUpdate(OAuthClient oauthClient) {
		ValidateArgument.required(oauthClient.getClient_name(), "OAuth client name");
		ValidateArgument.required(oauthClient.getRedirect_uris(), "OAuth client redirect URI list.");
		ValidateArgument.requirement(!oauthClient.getRedirect_uris().isEmpty(), "OAuth client must register at least one redirect URI.");
		for (String uri: oauthClient.getRedirect_uris()) {
			ValidateArgument.validUrl(uri, "Redirect URI");
		}
		if (StringUtils.isNotEmpty(oauthClient.getSector_identifier_uri())) {
			ValidateArgument.validUrl(oauthClient.getSector_identifier_uri(), "Sector Identifier URI");
		}
	}

	public List<String> readSectorIdentifierFile(URI uri) {
		SimpleHttpRequest request = new SimpleHttpRequest();
		request.setUri(uri.toString());
		SimpleHttpResponse response = null;
		try {
			response = httpClient.get(request);
		} catch (IOException e) {
			throw new IllegalArgumentException("Failed to read the content of "+uri+
					".  Please check the URL and the file at the address, then try again.", e);
		}
		if (response.getStatusCode() != HttpStatus.SC_OK) {
			throw new IllegalArgumentException("Received "+response.getStatusCode()+" status while trying to read the content of "+uri+
					".  Please check the URL and the file at the address, then try again.");
		}
		List<String> result = new ArrayList<String>();
		JSONArray array;
		try {
			array =  new JSONArray(response.getContent());
			for (int i=0; i<array.length(); i++) {
				result.add(array.getString(i));
			}
		} catch (JSONException e) {
			throw new IllegalArgumentException("The content of "+uri+" is not a valid JSON array of strings.", e);
		}
		return result;
	}
	
	public static URI getUri(String s) {
		if (s==null) throw new IllegalArgumentException("null URI is not allowed.");
		try {
			return new URI(s);
		} catch (URISyntaxException e) {
			throw new IllegalArgumentException(s+" is not a valid URI.");
		}
	}

	// implements https://openid.net/specs/openid-connect-core-1_0.html#PairwiseAlg
	public String resolveSectorIdentifier(String sectorIdentifierUriString, List<String> redirectUris) throws ServiceUnavailableException {
		if (StringUtils.isEmpty(sectorIdentifierUriString)) {
			ValidateArgument.required(redirectUris, "Redirect URI list");
			// the sector ID is the host common to all uris in the list
			String result=null;
			for (String uriString: redirectUris) {
				URI uri=getUri(uriString);
				if (result==null) {
					result=uri.getHost();
				} else {
					ValidateArgument.requirement(result.equals(uri.getHost()), 
							"if redirect URIs do not share a common host then you must register a sector identifier URI.");
				}
			}
			ValidateArgument.requirement(result!=null, "Missing redirect URI.");
			return result;
		} else {
			// scheme must be https
			URI uri=getUri(sectorIdentifierUriString);
			ValidateArgument.requirement(uri.getScheme().equalsIgnoreCase("https"), 
					sectorIdentifierUriString+" must use the https scheme.");
			// As per https://openid.net/specs/openid-connect-registration-1_0.html#SectorIdentifierValidation,
			// the sector ID is the host of the sectorIdentifierUri
			return uri.getHost();
		}
	}
	
	private void ensureSectorIdentifierExists(String sectorIdentiferHostName, Long createdBy) {
		if (oauthClientDao.doesSectorIdentifierExistForURI(sectorIdentiferHostName)) {
			return;
		}
		SectorIdentifier sectorIdentifier = new SectorIdentifier();
		sectorIdentifier.setCreatedBy(createdBy);
		sectorIdentifier.setCreatedOn(System.currentTimeMillis());
		String sectorIdentifierSecret = AESEncryptionUtils.newSecretKey();
		sectorIdentifier.setSecret(sectorIdentifierSecret);
		sectorIdentifier.setSectorIdentifierUri(sectorIdentiferHostName);
		oauthClientDao.createSectorIdentifier(sectorIdentifier);
	}

	public static boolean canCreate(UserInfo userInfo) {
		return !userInfo.isUserAnonymous();
	}
	
	AccessControlList createAccessControlList(Long creatorId, String oauthClientId) {
		AccessControlList acl = new AccessControlList();
		acl.setId(oauthClientId);
		acl.setCreatedBy(creatorId.toString());
		Date now = new Date(System.currentTimeMillis());
		acl.setCreationDate(now);
		ResourceAccess ra = new ResourceAccess();
		ra.setPrincipalId(creatorId);
		ra.setAccessType(AccessControlListUtils.ALLOWED_ACCESS_TYPES.get(ObjectType.OAUTH_CLIENT));
		acl.setResourceAccess(Collections.singleton(ra));
		acl.setModifiedBy(creatorId.toString());
		acl.setModifiedOn(now);
		return acl;
	}

	@WriteTransaction
	@Override
	public OAuthClient createOpenIDConnectClient(UserInfo userInfo, OAuthClient oauthClient) throws ServiceUnavailableException {
		if (!canCreate(userInfo)) {
			throw new UnauthorizedException("Anonymous user may not create an OAuth Client");
		}
		validateOAuthClientForCreateOrUpdate(oauthClient);

		oauthClient.setCreatedBy(userInfo.getId().toString());
		oauthClient.setEtag(UUID.randomUUID().toString());
		oauthClient.setVerified(false);

		String resolvedSectorIdentifier = resolveSectorIdentifier(oauthClient.getSector_identifier_uri(), oauthClient.getRedirect_uris());
		oauthClient.setSector_identifier(resolvedSectorIdentifier);
		// find or create SectorIdentifier
		ensureSectorIdentifierExists(resolvedSectorIdentifier, userInfo.getId());

		OAuthClient client = oauthClientDao.createOAuthClient(oauthClient);
		
		AccessControlList acl = createAccessControlList(userInfo.getId(), oauthClient.getClient_id());
		aclManager.create(userInfo, acl, ObjectType.OAUTH_CLIENT, Long.parseLong(client.getCreatedBy()));
		
		Map<String, Object> notificationContext = new HashMap<>();
		
		notificationContext.put("clientName", oauthClient.getClient_name());
		notificationContext.put("redirectUris", oauthClient.getRedirect_uris());
		
		notificationManager.sendTemplatedNotification(userInfo, NOTIFICATION_TPL_CLIENT_ADDED, "OAuth Client Added", notificationContext);
		
		return client;
	}
	
	@Override
	public OAuthClient getOpenIDConnectClient(UserInfo userInfo, String id) {
		OAuthClient result = oauthClientDao.getOAuthClient(id);
		if (!authManager.canAccess(userInfo, id, ObjectType.OAUTH_CLIENT, ACCESS_TYPE.UPDATE).isAuthorized()) {
			PrivateFieldUtils.clearPrivateFields(result);
		}
		return result;
	}

	@Override
	public OAuthClientList listOpenIDConnectClients(UserInfo userInfo, String nextPageToken) {
		return oauthClientDao.listOAuthClients(userInfo.getGroups(), ACCESS_TYPE.UPDATE, nextPageToken);
	}

	@WriteTransaction
	@Override
	public boolean reverificationRequiredForUpdatedOpenIDConnectClient(UserInfo userInfo, OAuthClient toUpdate) throws ServiceUnavailableException {
		ValidateArgument.requiredNotEmpty(toUpdate.getClient_id(), "Client ID");
		authManager.canAccess(userInfo, toUpdate.getClient_id(), ObjectType.OAUTH_CLIENT, ACCESS_TYPE.UPDATE)
			.checkAuthorizationOrElseThrow();
		OAuthClient currentClient = oauthClientDao.selectOAuthClientForUpdate(toUpdate.getClient_id());
		validateOAuthClientForCreateOrUpdate(toUpdate);
		
		ValidateArgument.requiredNotEmpty(toUpdate.getEtag(), "etag");
		if (!currentClient.getEtag().equals(toUpdate.getEtag())) {
			throw new ConflictingUpdateException(
					"OAuth Client was updated since you last fetched it.  Retrieve it again and reapply the update.");
		}
		
		String resolvedSectorIdentifier = resolveSectorIdentifier(toUpdate.getSector_identifier_uri(), toUpdate.getRedirect_uris());
		
		return !resolvedSectorIdentifier.equals(currentClient.getSector_identifier());
	}
	
	@WriteTransaction
	@Override
	public OAuthClient updateOpenIDConnectClient(UserInfo userInfo, OAuthClient toUpdate) throws ServiceUnavailableException {
		ValidateArgument.requiredNotEmpty(toUpdate.getClient_id(), "Client ID");
		OAuthClient currentClient = oauthClientDao.selectOAuthClientForUpdate(toUpdate.getClient_id());
		authManager.canAccess(userInfo, toUpdate.getClient_id(), ObjectType.OAUTH_CLIENT, ACCESS_TYPE.UPDATE)
			.checkAuthorizationOrElseThrow();
		
		validateOAuthClientForCreateOrUpdate(toUpdate);
		
		ValidateArgument.requiredNotEmpty(toUpdate.getEtag(), "etag");
		if (!currentClient.getEtag().equals(toUpdate.getEtag())) {
			throw new ConflictingUpdateException(
					"OAuth Client was updated since you last fetched it.  Retrieve it again and reapply the update.");
		}
		
		String resolvedSectorIdentifier = resolveSectorIdentifier(toUpdate.getSector_identifier_uri(), toUpdate.getRedirect_uris());
		if (!resolvedSectorIdentifier.equals(currentClient.getSector_identifier())) {
			ensureSectorIdentifierExists(resolvedSectorIdentifier, userInfo.getId());
		}
		
		OAuthClient toStore = new OAuthClient();

		// now fill in 'toStore' with info from updatedClient
		// we *never* change: clientID, createdBy, createdOn
		// (1) immutable:
		toStore.setClient_id(currentClient.getClient_id());
		toStore.setCreatedBy(currentClient.getCreatedBy());
		toStore.setCreatedOn(currentClient.getCreatedOn());
		// (2) settable by client
		toStore.setClient_name(toUpdate.getClient_name());
		toStore.setClient_uri(toUpdate.getClient_uri());
		toStore.setPolicy_uri(toUpdate.getPolicy_uri());
		toStore.setTos_uri(toUpdate.getTos_uri());
		toStore.setUserinfo_signed_response_alg(toUpdate.getUserinfo_signed_response_alg());
		toStore.setRedirect_uris(toUpdate.getRedirect_uris());
		toStore.setSector_identifier_uri(toUpdate.getSector_identifier_uri());
		// set by system
		toStore.setModifiedOn(new Date());
		toStore.setEtag(UUID.randomUUID().toString());
		toStore.setVerified(currentClient.getVerified());
		toStore.setSector_identifier(resolvedSectorIdentifier);
		
		if (!resolvedSectorIdentifier.equals(currentClient.getSector_identifier())) {
			toStore.setVerified(false);
		}
		
		OAuthClient client = oauthClientDao.updateOAuthClient(toStore);
		
		if (currentClient.getVerified() && !client.getVerified()) {
			Map<String, Object> notificationContext = new HashMap<>();
			
			notificationContext.put("clientName", client.getClient_name());
			
			UserInfo recipient = userManager.getUserInfo(Long.valueOf(client.getCreatedBy()));
			
			notificationManager.sendTemplatedNotification(recipient, NOTIFICATION_TPL_CLIENT_VERIFICATION_REQUIRED, "OAuth Client Verification Required", notificationContext);
		}
		
		return client;
	}
	
	@WriteTransaction
	@Override
	public OAuthClient updateOpenIDConnectClientVerifiedStatus(UserInfo userInfo, String clientId, String etag, boolean verifiedStatus) {
		ValidateArgument.required(userInfo, "User info");
		ValidateArgument.requiredNotBlank(clientId, "Client ID");
		ValidateArgument.requiredNotBlank(etag, "The etag");
		
		if (!authManager.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("You must be an administrator or a member of the ACT team to update the verification status of a client");
		}
		
		OAuthClient client = oauthClientDao.selectOAuthClientForUpdate(clientId);
		
		if (!client.getEtag().equals(etag)) {
			throw new ConflictingUpdateException("The client etag does not match, the client information might have been updated.");
		}
		
		if (verifiedStatus != BooleanUtils.isTrue(client.getVerified())) {
			if (verifiedStatus) {
				String sectorIdentifierUriString = client.getSector_identifier_uri();
				// if the client uses a sector identifier JSON file, then check its contents now
				if (StringUtils.isNotEmpty(sectorIdentifierUriString)) {
					URI uri=getUri(sectorIdentifierUriString);
					// read the JSON file at the location given by sectorIdentifierUriString
					// and make sure it contains all the values listed in redirectUris
					List<String> siList = readSectorIdentifierFile(uri);
					ValidateArgument.requirement(siList.containsAll(client.getRedirect_uris()), 
							"Not all of the submitted redirect URIs are found in the list hosted at "+uri);
				}
			}
			client.setVerified(verifiedStatus);
			client.setModifiedOn(new Date());
			client.setEtag(UUID.randomUUID().toString());
			client = oauthClientDao.updateOAuthClient(client);
			
			if (client.getVerified()) {
				Map<String, Object> notificationContext = new HashMap<>();
				
				notificationContext.put("clientName", client.getClient_name());
				
				UserInfo recipient = userManager.getUserInfo(Long.valueOf(client.getCreatedBy()));
				
				notificationManager.sendTemplatedNotification(recipient, NOTIFICATION_TPL_CLIENT_VERIFIED, "OAuth Client Verified", notificationContext);
			}
			
		}

		return client;
	}
	
	@Override
	public OAuthClientTokenExchangePolicy getExchangePolicy(UserInfo userInfo, String clientId) {
		ValidateArgument.required(userInfo, "User info");
		// A data manager reads the policy to see the scopes they consent to
		AuthorizationUtils.disallowAnonymous(userInfo);
		ValidateArgument.required(clientId, "clientId");
		return exchangePolicyDao.get(clientId).orElseThrow(() -> new NotFoundException("The OAuth client " + clientId + " has no exchange policy."));
	}

	@WriteTransaction
	@Override
	public OAuthClientTokenExchangePolicy putExchangePolicy(UserInfo userInfo, OAuthClientTokenExchangePolicy policy) {
		checkCanManageExchangePolicy(userInfo);
		ValidateArgument.required(policy, "policy");
		ValidateArgument.required(policy.getClientId(), "clientId");
		oauthClientDao.getOAuthClient(policy.getClientId());
		ValidateArgument.requiredNotEmpty(policy.getMaxScopes(), "maxScopes");
		ValidateArgument.requirement(EXCHANGE_SCOPES.containsAll(policy.getMaxScopes()), "maxScopes may only be view, download and modify.");
		if (policy.getSubjectTokenLifetimeSeconds() == null) {
			policy.setSubjectTokenLifetimeSeconds(DEFAULT_SUBJECT_TOKEN_LIFETIME_SECONDS);
		}
		requireBetween(policy.getSubjectTokenLifetimeSeconds(), 1L, MAX_SUBJECT_TOKEN_LIFETIME_SECONDS, "subjectTokenLifetimeSeconds");
		ValidateArgument.required(policy.getAccessTokenLifetimeSeconds(), "accessTokenLifetimeSeconds");
		requireBetween(policy.getAccessTokenLifetimeSeconds(), MIN_ACCESS_TOKEN_LIFETIME_SECONDS,
				AuthorizationConstants.ACCESS_TOKEN_EXPIRATION_TIME_SECONDS, "accessTokenLifetimeSeconds");
		ValidateArgument.required(policy.getAllowRefresh(), "allowRefresh");
		ValidateArgument.required(policy.getMaxDelegationLifetimeSeconds(), "maxDelegationLifetimeSeconds");
		ValidateArgument.requirement(policy.getMaxDelegationLifetimeSeconds() >= policy.getAccessTokenLifetimeSeconds(),
				"maxDelegationLifetimeSeconds must be at least accessTokenLifetimeSeconds.");
		ValidateArgument.required(policy.getAllowExecutionConsent(), "allowExecutionConsent");
		OAuthClientTokenExchangePolicy replaced = policy.getEtag() == null ? null : exchangePolicyDao.get(policy.getClientId()).orElse(null);
		OAuthClientTokenExchangePolicy stored = exchangePolicyDao.put(userInfo.getId(), policy);
		// A put succeeds only with the etag of the policy read above, so that is the policy it replaced. Revoking after
		// the put's row lock also catches the refresh token of an exchange that held the policy's shared lock, as a
		// delete does.
		if (replaced != null && withdrawsPower(replaced, stored)) {
			oauthRefreshTokenDao.deleteAllTokensForClient(policy.getClientId());
		}
		return stored;
	}

	/**
	 * @return true if the replacement takes away execution consent, refresh or any of the replaced policy's maxScopes,
	 *         which the tokens issued under the replaced policy would otherwise keep
	 */
	static boolean withdrawsPower(OAuthClientTokenExchangePolicy replaced, OAuthClientTokenExchangePolicy replacement) {
		return (replaced.getAllowExecutionConsent() && !replacement.getAllowExecutionConsent())
				|| (replaced.getAllowRefresh() && !replacement.getAllowRefresh())
				|| !replacement.getMaxScopes().containsAll(replaced.getMaxScopes());
	}

	@WriteTransaction
	@Override
	public void deleteExchangePolicy(UserInfo userInfo, String clientId) {
		checkCanManageExchangePolicy(userInfo);
		ValidateArgument.required(clientId, "clientId");
		// The tokens of a client with no policy were never issued under one, so they are left alone
		if (exchangePolicyDao.get(clientId).isPresent()) {
			exchangePolicyDao.delete(clientId);
			oauthRefreshTokenDao.deleteAllTokensForClient(clientId);
		}
	}

	private void checkCanManageExchangePolicy(UserInfo userInfo) {
		ValidateArgument.required(userInfo, "User info");
		// A policy decides what a client may receive when it acts for users, which a run's access token must not change
		if (userInfo.getContext() != null && userInfo.getContext().getActorClientId() != null) {
			throw new UnauthorizedException("A run's access token cannot change an exchange policy.");
		}
		if (!authManager.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("Only the Access and Compliance Team or an administrator may change an exchange policy.");
		}
	}

	private static void requireBetween(long value, long min, long max, String field) {
		ValidateArgument.requirement(value >= min && value <= max, field + " must be from " + min + " to " + max + ".");
	}
	
	@WriteTransaction
	@Override
	public void deleteOpenIDConnectClient(UserInfo userInfo, String id) {
		authManager.canAccess(userInfo, id, ObjectType.OAUTH_CLIENT, ACCESS_TYPE.DELETE).checkAuthorizationOrElseThrow();
		
		OAuthClient client = oauthClientDao.getOAuthClient(id);
		
		aclManager.delete(id, ObjectType.OAUTH_CLIENT);
		oauthClientDao.deleteOAuthClient(id);
		
		Map<String, Object> notificationContext = new HashMap<>();
		
		notificationContext.put("clientName", client.getClient_name());
		
		UserInfo recipient = userManager.getUserInfo(Long.valueOf(client.getCreatedBy()));
		
		notificationManager.sendTemplatedNotification(recipient, NOTIFICATION_TPL_CLIENT_REMOVED, "OAuth Client Removed", notificationContext);
	}
	
	@Override
	public AccessControlList getAccessControlList(UserInfo userInfo, String clientId) {
		authManager.canAccess(userInfo, clientId, ObjectType.OAUTH_CLIENT, ACCESS_TYPE.READ).checkAuthorizationOrElseThrow();
		return  aclManager.getAcl(clientId, ObjectType.OAUTH_CLIENT).orElseThrow(() ->
				new NotFoundException(String.format(ACL_DOES_NOT_EXIST, clientId, ObjectType.OAUTH_CLIENT)));
	}
	
	@WriteTransaction
	@Override
	public AccessControlList updateAccessControlList(UserInfo userInfo, String clientId, AccessControlList acl) {
		ValidateArgument.required(userInfo, "The user");
		ValidateArgument.required(clientId, "The OAuth client id");
		ValidateArgument.required(acl, "The acl");
		ValidateArgument.requirement(clientId.equals(acl.getId()), "Id in URI must match id in ACL object.");
		authManager.canAccess(userInfo, acl.getId(), ObjectType.OAUTH_CLIENT, ACCESS_TYPE.CHANGE_PERMISSIONS).checkAuthorizationOrElseThrow();
		OAuthClient client = oauthClientDao.getOAuthClient(acl.getId());
		aclManager.update(userInfo, acl, ObjectType.OAUTH_CLIENT, Long.parseLong(client.getCreatedBy()));
		return aclManager.getAcl(acl.getId(), ObjectType.OAUTH_CLIENT).orElseThrow(() ->
				new NotFoundException(String.format(ACL_DOES_NOT_EXIST, clientId, ObjectType.OAUTH_CLIENT)));
	}

	@WriteTransaction
	@Override
	public OAuthClientIdAndSecret createClientSecret(UserInfo userInfo, String clientId) {
		authManager.canAccess(userInfo, clientId, ObjectType.OAUTH_CLIENT, ACCESS_TYPE.UPDATE).checkAuthorizationOrElseThrow();
		
		OAuthClient client = oauthClientDao.getOAuthClient(clientId);
		
		String secret = PBKDF2Utils.generateSecureRandomString();
		String secretHash = PBKDF2Utils.hashPassword(secret, null);
		oauthClientDao.setOAuthClientSecretHash(clientId, secretHash, UUID.randomUUID().toString());
		
		OAuthClientIdAndSecret result = new OAuthClientIdAndSecret();
		result.setClient_id(clientId);
		result.setClient_secret(secret);
		
		Map<String, Object> notificationContext = new HashMap<>();
		
		notificationContext.put("clientName", client.getClient_name());
		
		UserInfo recipient = userManager.getUserInfo(Long.valueOf(client.getCreatedBy()));
		
		notificationManager.sendTemplatedNotification(recipient, NOTIFICATION_TPL_CLIENT_SECRET_GENERATED, "OAuth Client Secret Generated", notificationContext);
		
		return result;
	}

	@Override
	public boolean validateClientCredentials(OAuthClientIdAndSecret clientIdAndSecret) {
		ValidateArgument.required(clientIdAndSecret, "Client ID and Secret");
		if (StringUtils.isEmpty(clientIdAndSecret.getClient_id()) || StringUtils.isEmpty(clientIdAndSecret.getClient_secret())) {
			return false;
		}
		try {
			byte[] secretSalt = oauthClientDao.getSecretSalt(clientIdAndSecret.getClient_id());
			String hash = PBKDF2Utils.hashPassword(clientIdAndSecret.getClient_secret(), secretSalt);
			return oauthClientDao.checkOAuthClientSecretHash(clientIdAndSecret.getClient_id(), hash);
		} catch (NotFoundException e) {
			return false;
		}
	}
}
