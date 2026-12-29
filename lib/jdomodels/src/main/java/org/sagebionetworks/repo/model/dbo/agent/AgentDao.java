package org.sagebionetworks.repo.model.dbo.agent;

import java.util.List;
import java.util.Optional;

import org.sagebionetworks.repo.model.agent.AgentAccessLevel;
import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettings;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.SessionContext;
import org.sagebionetworks.repo.model.agent.TraceEvent;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;

public interface AgentDao {

	AgentSession createSession(Long userId, AgentAccessLevel accessLevel, String registrationId, SessionContext context);

	Optional<AgentSession> getAgentSession(String sessionId);

	AgentSession updateSession(String sessionId, AgentAccessLevel accessLevel);

	void addTraceToJob(String jobId, long timestamp, String message);

	List<TraceEvent> listTraceEvents(String jobId, Long timestamp);

	void truncateAll();

	/**
	 * Get a registration of any type. For a SUPERVISOR registration, the result includes the supervisor
	 * definition and the user who registered it.
	 *
	 * @param registrationId The ID of the registration.
	 * @return The registration, or {@link Optional#empty()} when it does not exist.
	 */
	Optional<AgentRegistration> getRegeistration(String registrationId);

	/**
	 * Create or get the BASELINE or CUSTOM registration identified by the request's AWS agent ID and alias ID.
	 *
	 * @param type    BASELINE or CUSTOM.
	 * @param request Must include both the AWS agent ID and the AWS alias ID.
	 * @return The new registration, or the existing one with the same AWS IDs.
	 */
	AgentRegistration createOrGetRegistration(AgentType type, AgentRegistrationRequest request);

	/**
	 * Create a SUPERVISOR registration for the given definition, or get the existing registration whose
	 * definition is identical. Definitions are compared by {@link SupervisorAgentDefinitionHash}.
	 *
	 * @param registeredBy The ID of the user registering the agent. When the definition is already registered,
	 *                     the existing registration is returned unchanged, including its original registeredBy.
	 * @param definition   The validated definition, with all defaults applied.
	 * @return The new or existing SUPERVISOR registration.
	 */
	AgentRegistration createOrGetSupervisorRegistration(Long registeredBy, SupervisorAgentDefinition definition);

	/**
	 * Create or update the ACT-managed settings for an agent registration.
	 * <p>
	 * When settings already exist for the registration, the provided etag must match the current etag or a
	 * {@link org.sagebionetworks.repo.model.ConflictingUpdateException} is thrown (optimistic concurrency control).
	 * When no settings exist yet, the etag is ignored and a new row is created.
	 *
	 * @param registrationId The ID of the agent registration.
	 * @param modifiedBy     The principal ID of the ACT member making the change.
	 * @param etag           The etag the caller last saw, or null when creating settings for the first time.
	 * @param settings       The settings to store.
	 * @return The stored settings along with their metadata.
	 */
	AgentRegistrationActSettingsBundle setAgentRegistrationActSettings(String registrationId, Long modifiedBy,
			String etag, AgentRegistrationActSettings settings);

	/**
	 * Get the ACT-managed settings for an agent registration.
	 *
	 * @param registrationId The ID of the agent registration.
	 * @return The stored settings with their metadata, or {@link Optional#empty()} when no settings have been set.
	 */
	Optional<AgentRegistrationActSettingsBundle> getAgentRegistrationActSettings(String registrationId);

}
