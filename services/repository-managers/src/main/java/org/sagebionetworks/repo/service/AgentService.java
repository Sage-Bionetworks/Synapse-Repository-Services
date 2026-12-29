package org.sagebionetworks.repo.service;

import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsRequest;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.CreateAgentSessionRequest;
import org.sagebionetworks.repo.model.agent.ListSpecialistsResponse;
import org.sagebionetworks.repo.model.agent.TraceEventsRequest;
import org.sagebionetworks.repo.model.agent.TraceEventsResponse;
import org.sagebionetworks.repo.model.agent.UpdateAgentSessionRequest;

public interface AgentService {

	AgentSession createSession(Long userId, CreateAgentSessionRequest request);

	AgentSession updateSession(Long userId, UpdateAgentSessionRequest request);

	AgentSession getSession(Long userId, String sessionId);

	TraceEventsResponse getChatTrace(Long userId, TraceEventsRequest request);

	AgentRegistration createOrGetAgentRegistration(Long userId, AgentRegistrationRequest request);

	AgentRegistration getAgentRegistration(Long userId, String agentRegistrationId);

	ListSpecialistsResponse listSpecialists(String nextPageToken);

	AgentRegistrationActSettingsBundle updateAgentRegistrationActSettings(Long userId,
			AgentRegistrationActSettingsRequest request);

	AgentRegistrationActSettingsBundle getAgentRegistrationActSettings(Long userId, String agentRegistrationId);

}
