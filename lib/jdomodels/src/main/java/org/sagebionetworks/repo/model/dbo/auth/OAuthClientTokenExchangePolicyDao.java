package org.sagebionetworks.repo.model.dbo.auth;

import java.util.Optional;

import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;

public interface OAuthClientTokenExchangePolicyDao {

	Optional<OAuthClientTokenExchangePolicy> get(String clientId);

	/**
	 * Creates the OAuth client's policy when the given policy has no etag, or replaces every field of the existing
	 * policy when the given etag is its current one; either way the stored policy gets a new etag.
	 * 
	 * @param modifiedBy the principal ID of the user who writes the policy
	 * @throws ConflictingUpdateException if the policy has no etag and the client already has a policy, or its etag is
	 *                                    not the current etag of the client's policy
	 */
	OAuthClientTokenExchangePolicy put(Long modifiedBy, OAuthClientTokenExchangePolicy policy);

	void delete(String clientId);

}
