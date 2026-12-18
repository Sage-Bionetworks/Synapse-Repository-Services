package org.sagebionetworks.repo.manager.oauth;

import org.sagebionetworks.repo.model.auth.IdentityProviderName;

/**
 * What a validated access token says about its bearer.
 *
 * @param userId the Synapse user the token authenticates
 * @param identityProvider the name of the identity provider that authenticated that user, or null if
 *        none did — as for an anonymous access token, or one issued before this was recorded
 * @param impersonatingUserId the user acting as {@code userId} (read-only impersonation), or null when the
 *        token was issued directly to {@code userId}
 * @param actorClientId the OAuth client acting for {@code userId}, named by the token's 'act' claim, or null
 *        when the token is not a TaskRun's access token
 * @param taskId the task of the TaskRun the token is bound to, from its 'synapse_task_id' claim, or null
 * @param taskRunId the TaskRun the token is bound to, from its 'synapse_run_id' claim, or null
 */
public record ValidatedAccessToken(String userId, IdentityProviderName identityProvider, String impersonatingUserId,
		String actorClientId, Long taskId, Long taskRunId) {

	public ValidatedAccessToken(String userId, IdentityProviderName identityProvider) {
		this(userId, identityProvider, null, null, null, null);
	}
}
