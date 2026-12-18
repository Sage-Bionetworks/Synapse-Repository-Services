package org.sagebionetworks.repo.manager.oauth;

import org.sagebionetworks.repo.model.AccessControlList;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientIdAndSecret;
import org.sagebionetworks.repo.model.oauth.OAuthClientList;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.web.ServiceUnavailableException;

/**
 *
 */
public interface OAuthClientManager {
	
	/**
	 * Create a new Open ID Connect client.
	 * 
	 * @param userInfo
	 * @param oauthClient
	 * @return the Id and secret of the newly created client
	 */
	OAuthClient createOpenIDConnectClient(UserInfo userInfo, OAuthClient oauthClient) throws ServiceUnavailableException;

	/**
	 * 
	 * Retrieve the metadata for an OpenID client given its ID.
	 *
	 * @param userInfo must be the creator or a Synapse administrator
	 * @param id id of the OAuth client to be retrieved.
	 * @return
	 */
	OAuthClient getOpenIDConnectClient(UserInfo userInfo, String id);

	/**
	 * List the Open ID Connect clients created by the user represented by the userInfo param
	 * @param userInfo
	 * @param nextPageToken
	 * @return
	 */
	OAuthClientList listOpenIDConnectClients(UserInfo userInfo, String nextPageToken);
	
	/**
	 * Returns true iff the proposed update to the OAuth Client would require reverification of the client.
	 * In performing the check this method validates the submitted client information, including
	 * redirect URIs, and will throw an exception if the information is invalid.
	 * 
	 * @param userInfo the user making the request
	 * @param oauthClient the proposed client update
	 * @throws ServiceUnavailableException
	 * @throws ConflictingUpdateException if the etag in the proposed update is incorrect
	 */
	boolean reverificationRequiredForUpdatedOpenIDConnectClient(UserInfo userInfo, OAuthClient oauthClient) throws ServiceUnavailableException;

	/**
	 * Update the metadata for an Open ID Connect client.  userInfo param must be the
	 * creator of the client (or else a Synapse administrator)
	 * @param userInfo
	 * @param oauthClient
	 * @return
	 */
	OAuthClient updateOpenIDConnectClient(UserInfo userInfo, OAuthClient oauthClient) throws ServiceUnavailableException;

	/**
	 * Updates the verified status of the client with the given id. If the verified status matches the given value, no update is performed.
	 * 
	 * @param userInfo The user changing the verified status, must be a synapse administrator or ACT member
	 * @param clientId The id of the client to be updated
	 * @param etag The etag that is used to verify conflict changes
	 * @param verifiedStatus The verified status value
	 * @return
	 */
	OAuthClient updateOpenIDConnectClientVerifiedStatus(UserInfo userInfo, String clientId, String etag, boolean verifiedStatus);

	/**
	 * Get the OAuth client's exchange policy. Any signed-in user may call it.
	 * 
	 * @throws org.sagebionetworks.repo.web.NotFoundException if the client has no policy
	 * @throws org.sagebionetworks.repo.model.UnauthorizedException if the user is anonymous
	 */
	OAuthClientTokenExchangePolicy getExchangePolicy(UserInfo userInfo, String clientId);

	/**
	 * Create the exchange policy of the policy's OAuth client, when the policy has no etag, or replace it, when the policy
	 * carries the stored policy's current etag. A null subjectTokenLifetimeSeconds is the default, 300. A replacement
	 * that turns off allowExecutionConsent or allowRefresh, or drops any of the maxScopes, also deletes every refresh
	 * token of the client and the access tokens they issued. Only an administrator or a member of the ACT team may call
	 * it, never with a run's access token.
	 * 
	 * @throws org.sagebionetworks.repo.web.NotFoundException if the OAuth client does not exist
	 * @throws IllegalArgumentException                       if a field is missing or out of bounds
	 * @throws ConflictingUpdateException                     if the policy has no etag and the client has a policy, or
	 *                                                        its etag is not the current one
	 */
	OAuthClientTokenExchangePolicy putExchangePolicy(UserInfo userInfo, OAuthClientTokenExchangePolicy policy);

	/**
	 * Delete the OAuth client's exchange policy, if it has one, and with it every refresh token of the client and the
	 * access tokens they issued. Only an administrator or a member of the ACT team may call it, never with a run's access
	 * token.
	 */
	void deleteExchangePolicy(UserInfo userInfo, String clientId);
	
	/**
	 * Delete an Open ID Connect client.
	 * userInfo param must be the creator of the client (or else a Synapse administrator)
	 * @param userInfo
	 * @param id
	 */
	void deleteOpenIDConnectClient(UserInfo userInfo, String id);
	
	/**
	 * Get the ACL for the specified OAuth Client
	 * @param userInfo
	 * @param id
	 * @return
	 */
	AccessControlList getAccessControlList(UserInfo userInfo, String id);
	
	/**
	 * Update the ACL for the specified OAuth Client
	 * @param userInfo
	 * @param clientId
	 * @param acl
	 * @return
	 */
	AccessControlList updateAccessControlList(UserInfo userInfo, String clientId, AccessControlList acl);
	
	/**
	 * Generate and return the secret for the given client.
	 * Note:  Only the hash of the secret is stored.
	 * @param clientId
	 * @return The new secret
	 */
	OAuthClientIdAndSecret createClientSecret(UserInfo userInfo, String clientId);
	
	/**
	 * Validate the client ID secret pair
	 * @param idAndSecret
	 * @return true iff the credentials are valid
	 */
	boolean validateClientCredentials(OAuthClientIdAndSecret idAndSecret);
}
