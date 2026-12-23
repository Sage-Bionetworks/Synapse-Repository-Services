package org.sagebionetworks.repo.manager.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Logger;
import org.json.JSONObject;
import org.sagebionetworks.LoggerProvider;
import org.sagebionetworks.cloudwatch.Consumer;
import org.sagebionetworks.cloudwatch.ProfileData;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.agent.context.AgentContextValidator;
import org.sagebionetworks.repo.manager.agent.handler.OpenApiReturnControlHandler;
import org.sagebionetworks.repo.manager.agent.handler.ReturnControlEvent;
import org.sagebionetworks.repo.manager.agent.handler.ReturnControlHandler;
import org.sagebionetworks.repo.manager.agent.handler.ReturnControlHandlerProvider;
import org.sagebionetworks.repo.manager.agent.parameter.Parameter;
import org.sagebionetworks.repo.manager.agent.specialist.SpecialistCatalog;
import org.sagebionetworks.repo.manager.agent.specialist.SpecialistCatalogEntry;
import org.sagebionetworks.repo.manager.agent.supervisor.CurieSupervisorFactory;
import org.sagebionetworks.repo.manager.agent.tool.AgentTraceCallback;
import org.sagebionetworks.repo.manager.config.AgentSuffix;
import org.sagebionetworks.repo.manager.feature.FeatureManager;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.agent.AgentAccessLevel;
import org.sagebionetworks.repo.model.agent.AgentChatAttachmentState;
import org.sagebionetworks.repo.model.agent.AgentChatAttachmentStatus;
import org.sagebionetworks.repo.model.agent.AgentChatRequest;
import org.sagebionetworks.repo.model.agent.AgentChatResponse;
import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettings;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsRequest;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.CreateAgentSessionRequest;
import org.sagebionetworks.repo.model.agent.DelegatedSpecialist;
import org.sagebionetworks.repo.model.agent.GridAgentSessionContext;
import org.sagebionetworks.repo.model.agent.ListSpecialistsResponse;
import org.sagebionetworks.repo.model.agent.SessionContext;
import org.sagebionetworks.repo.model.agent.SpecialistCard;
import org.sagebionetworks.repo.model.agent.TraceEventsRequest;
import org.sagebionetworks.repo.model.agent.TraceEventsResponse;
import org.sagebionetworks.repo.model.agent.UpdateAgentSessionRequest;
import org.sagebionetworks.repo.model.dao.asynch.AsynchronousJobStatusDAO;
import org.sagebionetworks.repo.model.dbo.agent.AgentDao;
import org.sagebionetworks.repo.model.feature.Feature;
import org.sagebionetworks.repo.model.file.FileHandleAssociation;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.ai.chat.model.ToolContext;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import software.amazon.awssdk.services.bedrockagentruntime.model.ApiInvocationInput;
import software.amazon.awssdk.services.bedrockagentruntime.model.ApiRequestBody;
import software.amazon.awssdk.services.bedrockagentruntime.model.ApiResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.ContentBody;
import software.amazon.awssdk.services.bedrockagentruntime.model.FunctionInvocationInput;
import software.amazon.awssdk.services.bedrockagentruntime.model.FunctionResult;
import software.amazon.awssdk.services.bedrockagentruntime.model.InvocationInputMember;
import software.amazon.awssdk.services.bedrockagentruntime.model.InvocationResultMember;
import software.amazon.awssdk.services.bedrockagentruntime.model.InvokeAgentRequest;
import software.amazon.awssdk.services.bedrockagentruntime.model.InvokeAgentResponseHandler;
import software.amazon.awssdk.services.bedrockagentruntime.model.InvokeAgentResponseHandler.Visitor;
import software.amazon.awssdk.services.bedrockagentruntime.model.OrchestrationModelInvocationOutput;
import software.amazon.awssdk.services.bedrockagentruntime.model.OrchestrationTrace;
import software.amazon.awssdk.services.bedrockagentruntime.model.PropertyParameters;
import software.amazon.awssdk.services.bedrockagentruntime.model.RawResponse;
import software.amazon.awssdk.services.bedrockagentruntime.model.ReturnControlPayload;
import software.amazon.awssdk.services.bedrockagentruntime.model.SessionState;
import software.amazon.awssdk.services.bedrockagentruntime.model.Trace;
import software.amazon.awssdk.services.bedrockagentruntime.model.TracePart;

@Service
public class AgentManagerImpl implements AgentManager {

	public static final int MAX_NUM_RETURN_CONTROL_PER_TURN = 1000;
	public static final String TSTALIASID = "TSTALIASID";
	public static final String PROMPT_SESSION_ATTRIBUTE_ACCESS_LEVEL = "access_level";

	private final AgentDao agentDao;
	private final AgentClientProvider agentClientProvider;
	private final String stackBedrockAgentId;
	private final String stackBedrockGridAgentId;
	private final ReturnControlHandlerProvider handlerProvider;
	private final Clock clock;
	private final AsynchronousJobStatusDAO statusDao;
	private final FeatureManager featureManager;
	private final AgentContextValidator contextValidator;
	private Logger logger;
	private final Consumer cloudWatchConsumer;
	private final UserManager userManager;
	private final CurieSupervisorFactory curieSupervisorFactory;
	private final AgentChatAttachmentStager attachmentStager;
	private final SupervisorRegistrationValidator supervisorRegistrationValidator;
	private final SpecialistCatalog specialistCatalog;

	@Autowired
	public AgentManagerImpl(AgentDao agentDao, AgentClientProvider agentClientProvider,
			Map<AgentSuffix, String> stackBedrockAgentIds, ReturnControlHandlerProvider handlerProvider, Clock clock,
			AsynchronousJobStatusDAO statusDao, FeatureManager featureManager, AgentContextValidator contextValidator,
			Consumer consumer, UserManager userManager, CurieSupervisorFactory curieSupervisorFactory,
			AgentChatAttachmentStager attachmentStager, SupervisorRegistrationValidator supervisorRegistrationValidator,
			SpecialistCatalog specialistCatalog) {
		super();
		this.agentDao = agentDao;
		this.agentClientProvider = agentClientProvider;
		this.stackBedrockAgentId = stackBedrockAgentIds.get(AgentSuffix.basic);
		if (stackBedrockAgentId == null) {
			throw new IllegalArgumentException("AgentId not found for suffix: " + AgentSuffix.basic);
		}
		this.stackBedrockGridAgentId = stackBedrockAgentIds.get(AgentSuffix.grid);
		if (stackBedrockGridAgentId == null) {
			throw new IllegalArgumentException("AgentId not found for suffix: " + AgentSuffix.grid);
		}
		this.clock = clock;
		this.statusDao = statusDao;
		this.handlerProvider = handlerProvider;
		this.featureManager = featureManager;
		this.contextValidator = contextValidator;
		this.cloudWatchConsumer = consumer;
		this.userManager = userManager;
		this.curieSupervisorFactory = curieSupervisorFactory;
		this.attachmentStager = attachmentStager;
		this.supervisorRegistrationValidator = supervisorRegistrationValidator;
		this.specialistCatalog = specialistCatalog;
	}

	@Autowired
	public void setLoggerProvider(LoggerProvider provider) {
		this.logger = provider.getLogger(AgentManagerImpl.class.getName());
	}

	@WriteTransaction
	@Override
	public AgentSession createSession(UserInfo userInfo, CreateAgentSessionRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getAgentAccessLevel(), "request.agentAccessLevel");
		// Anonymous users may only start a session against a registration that the ACT has explicitly opened to
		// anonymous chat, and such a session is always forced to public access.
		if (userInfo.isUserAnonymous()) {
			String registrationId = request.getAgentRegistrationId();
			if (StringUtils.isBlank(registrationId)) {
				throw new UnauthorizedException("Must login to perform this action");
			}
			if (!isAnonymousChatAllowed(registrationId)) {
				throw new UnauthorizedException("This agent is not available to anonymous users.");
			}
			// Anonymous users have no private data; never grant more than public access.
			request.setAgentAccessLevel(AgentAccessLevel.PUBLICLY_ACCESSIBLE);
		}
		SessionContext context = request.getSessionContext() != null
				? contextValidator.validate(userInfo, request.getSessionContext())
				: null;

		String baselineAgentId = request.getSessionContext() instanceof GridAgentSessionContext
				? stackBedrockGridAgentId
				: stackBedrockAgentId;

		AgentRegistration registration = (request.getAgentRegistrationId() == null
				|| request.getAgentRegistrationId().isBlank())
						? agentDao.createOrGetRegistration(AgentType.BASELINE,
								new AgentRegistrationRequest().setAwsAgentId(baselineAgentId).setAwsAliasId(TSTALIASID))
						: getAgentRegistration(request.getAgentRegistrationId());
		validateNoRetiredSpecialists(registration);
		// Chat is not routed to SUPERVISOR registrations until PLFM-10208, so a session for one could never chat.
		ValidateArgument.requirement(!AgentType.SUPERVISOR.equals(registration.getType()),
				"Sessions for SUPERVISOR agents are not supported yet.");
		return agentDao.createSession(userInfo.getId(), request.getAgentAccessLevel(),
				registration.getAgentRegistrationId(), context);
	}

	/**
	 * @throws IllegalArgumentException when the registration delegates to a RETIRED specialist. The message names
	 *                                  the specialist to use instead.
	 */
	void validateNoRetiredSpecialists(AgentRegistration registration) {
		// A specialist can be retired after a registration that names it was created, so the registration-time
		// check alone does not keep a retired specialist out of a session.
		if (registration.getDelegatedSpecialists() == null) {
			return;
		}
		for (DelegatedSpecialist specialist : registration.getDelegatedSpecialists()) {
			specialistCatalog.validateNotRetired(specialist.getSpecialistType());
		}
	}

	@WriteTransaction
	@Override
	public AgentSession updateSession(UserInfo userInfo, UpdateAgentSessionRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getSessionId(), "request.sessionId");
		ValidateArgument.required(request.getAgentAccessLevel(), "request.agentAccessLevel");
		AgentSession s = getAndValidateAgentSession(userInfo, request.getSessionId());
		if (request.getAgentAccessLevel().equals(s.getAgentAccessLevel())) {
			return s;
		}
		return agentDao.updateSession(request.getSessionId(), request.getAgentAccessLevel());
	}

	@WriteTransaction
	@Override
	public AgentChatResponse invokeAgent(UserInfo userInfo, String jobId, AgentChatRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(jobId, "jobId");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getSessionId(), "request.sessionId");
		AgentSession session = getAndValidateAgentSession(userInfo, request.getSessionId());
		// Attachments are staged into the shared code interpreter session, which only the Curie
		// multi-agent supervisor uses; reject them on any other session type rather than silently
		// dropping them.
		boolean experimentalCurie = isExperimentalCurieSession(session);
		List<FileHandleAssociation> attachments = request.getAttachments();
		boolean hasAttachments = attachments != null && !attachments.isEmpty();
		if (hasAttachments && !experimentalCurie) {
			throw new IllegalArgumentException(
					"Attachments are only supported for experimental grid (Curie) chat sessions.");
		}
		// do nothing with an empty of blank input.
		if (request.getChatText() == null || request.getChatText().isBlank()) {
			return new AgentChatResponse().setResponseText("").setSessionId(request.getSessionId());
		}
		// Experimental grid sessions are handled by the Curie multi-agent supervisor rather than the
		// default Bedrock agent.
		if (experimentalCurie) {
			GridAgentSessionContext gridContext = (GridAgentSessionContext) session.getSessionContext();
			// When trace is enabled, record the supervisor's conversation with its specialists
			// against this job. A null callback (trace disabled) records nothing.
			boolean enableTrace = request.getEnableTrace() != null ? request.getEnableTrace() : false;
			AgentTraceCallback traceCallback = enableTrace
					? message -> agentDao.addTraceToJob(jobId, clock.currentTimeMillis(), message)
					: null;
			// Stage the turn's attachments into the shared session before the model runs, then tell the
			// supervisor about the files that staged successfully. Failures are reported to the client via
			// attachmentStatuses; the turn proceeds with whatever staged.
			List<AgentChatAttachmentStatus> attachmentStatuses = attachmentStager.stageAttachments(userInfo,
					session.getSessionId(), attachments);
			List<AgentChatAttachmentStatus> stagedAttachments = attachmentStatuses.stream()
					.filter(status -> AgentChatAttachmentState.STAGED.equals(status.getStatus()))
					.collect(Collectors.toList());
			// The supervisor keys its durable conversation on the user and chat session, provisions the code
			// interpreter session lazily, and flows the grid context, trace callback, and staged attachments
			// through to its specialists. A null trace callback (trace disabled) is simply omitted.
			Map<String, Object> toolContext = new HashMap<>();
			AgentToolContextKey.USER_INFO.put(toolContext, userInfo);
			AgentToolContextKey.CHAT_SESSION_ID.put(toolContext, session.getSessionId());
			AgentToolContextKey.GRID_SESSION_CONTEXT.put(toolContext, gridContext);
			AgentToolContextKey.STAGED_ATTACHMENTS.put(toolContext, stagedAttachments);
			if (traceCallback != null) {
				AgentToolContextKey.TRACE_CALLBACK.put(toolContext, traceCallback);
			}
			String curieResponse = curieSupervisorFactory.create().chat(request.getChatText(),
					new ToolContext(toolContext));
			return new AgentChatResponse().setResponseText(curieResponse).setSessionId(request.getSessionId())
					.setAttachmentStatuses(hasAttachments ? attachmentStatuses : null);
		}
		String responseText = invokeAgentWithText(jobId, session, request);
		return new AgentChatResponse().setResponseText(responseText).setSessionId(request.getSessionId());
	}

	/**
	 * A session is handled by the Curie multi-agent supervisor when it carries a grid context flagged
	 * experimental; all other sessions are handled by the default Bedrock agent.
	 */
	private static boolean isExperimentalCurieSession(AgentSession session) {
		return session.getSessionContext() instanceof GridAgentSessionContext gridContext
				&& Boolean.TRUE.equals(gridContext.getExperimental());
	}

	/**
	 * Helper to get and validate the session for the provided sessionId.
	 *
	 * @param userInfo
	 * @param sessionId
	 * @return
	 */
	AgentSession getAndValidateAgentSession(UserInfo userInfo, String sessionId) {
		AgentSession s = agentDao.getAgentSession(sessionId).orElseThrow(() -> {
			return new NotFoundException("Agent session does not exist");
		});
		if (!userInfo.getId().equals(s.getStartedBy())) {
			throw new UnauthorizedException("Only the user that started a session may access it");
		}
		return s;
	}

	@Override
	public AgentSession getSession(UserInfo userInfo, String sessionId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(sessionId, "sessionId");
		return getAndValidateAgentSession(userInfo, sessionId);
	}

	/**
	 * Send the user's text directly to the agent via an invoke_agent call.
	 * 
	 * @param sessionId
	 * @param inputText
	 * @return
	 */
	String invokeAgentWithText(String jobId, AgentSession session, AgentChatRequest request) {
		boolean enableTrace = request.getEnableTrace() != null ? request.getEnableTrace() : false;

		AgentRegistration agentRegistration = getAgentRegistration(session.getAgentRegistrationId());

		InvokeAgentRequest startRequest = InvokeAgentRequest.builder().agentId(agentRegistration.getAwsAgentId())
				.agentAliasId(agentRegistration.getAwsAliasId()).sessionId(session.getSessionId())
				.enableTrace(enableTrace).inputText(request.getChatText())
				.sessionState(sessionState -> sessionState.promptSessionAttributes(
						Map.of(PROMPT_SESSION_ATTRIBUTE_ACCESS_LEVEL, session.getAgentAccessLevel().toString())))
				.build();

		AgentResponse res = invokeAgentAsync(jobId, agentRegistration.getType(), session, startRequest);
		int count = 0;
		// When the invocation ID is not null, the agent has requested more information
		// with a return_control response.
		while (res.getInvocationId() != null) {
			if (count > MAX_NUM_RETURN_CONTROL_PER_TURN) {
				throw new IllegalStateException(String.format(
						"Max number of %d return_control agent response exceeded.", MAX_NUM_RETURN_CONTROL_PER_TURN));
			}
			int thisCount = count;
			res.getReturnControlEvents().forEach(e -> {
				logger.info(
						"return_control sessionId: '{}', count: '{}', actionGroup: '{}', function: '{}', params: '{}'",
						session.getSessionId(), thisCount, e.getActionGroup(), e.getFunction(),
						e.getParameters().toString());
			});
			// Each time the agent responds with return_control we need to get the requested
			// data and send it with another invoke_agent call.
			List<InvocationResultMember> eventResults = executeEvents(session.getAgentAccessLevel(),
					res.getReturnControlEvents());

			InvokeAgentRequest returnRequest = InvokeAgentRequest.builder().agentId(agentRegistration.getAwsAgentId())
					.agentAliasId(agentRegistration.getAwsAliasId()).sessionId(session.getSessionId())
					.sessionState(SessionState.builder().invocationId(res.getInvocationId())
							.returnControlInvocationResults(eventResults)
							.promptSessionAttributes(Map.of(PROMPT_SESSION_ATTRIBUTE_ACCESS_LEVEL,
									session.getAgentAccessLevel().toString()))
							.build())
					.enableTrace(enableTrace).build();

			res = invokeAgentAsync(jobId, agentRegistration.getType(), session, returnRequest);
			count++;
		}
		return res.getBuilder().toString();
	}

	AgentRegistration getAgentRegistration(String registrationId) {
		return agentDao.getRegeistration(registrationId).orElseThrow(() -> new IllegalArgumentException(
				String.format("AgentRegistrationId='%s' does not exist", registrationId)));
	}

	/**
	 * The main invoke_agent call.
	 * 
	 * @param session
	 * @param invokeAgentRequest
	 * @return
	 */
	AgentResponse invokeAgentAsync(String jobId, AgentType agentType, AgentSession session,
			InvokeAgentRequest invokeAgentRequest) {
		try {
			// This object will capture the response data pushed to the handler.
			AgentResponse response = new AgentResponse();

			var responseStreamHandler = InvokeAgentResponseHandler.builder()
					.subscriber(Visitor.builder().onReturnControl(payload -> {
						/*
						 * The agent has requested more information by providing a return_control
						 * response..
						 */
						Long runAsUser = getRunAsUser(session);
						List<ReturnControlEvent> events = extractEvents(runAsUser, session.getSessionContext(), payload);
						response.setReturnControl(payload.invocationId(), events);
					}).onChunk(chunk -> {
						String chunktoken = chunk.bytes().asUtf8String();
						logger.info("onchunk() '{}'", chunktoken);
						// The agent will return results in chunks that must be concatenated.
						response.appendText(chunk.bytes().asUtf8String());
					}).onTrace(t -> {
						logger.info("onTrace() sessionId: '{}' trace: '{}'", session.getSessionId(), t.toString());
						onTrace(jobId, t);
					}).build()).onResponse(resp -> {
						logger.info("onResponse() sessionId: '{}'", session.getSessionId());
					}).onError(t -> {
						logger.error("onError() sessionId: '{}' errorMessage:'{}'", session.getSessionId(),
								t.getMessage());
					}).build();

			CompletableFuture<Void> future = agentClientProvider.getBedrockAgentRuntimeAsyncClient(agentType)
					.invokeAgent(invokeAgentRequest, responseStreamHandler);
			future.get();
			return response;
		} catch (Exception e) {
			logger.error("Invoke Agent failed", e);
			throw new RuntimeException(e);
		}
	}

	void onTrace(String jobId, TracePart part) {
		part.getValueForField("trace", Trace.class).ifPresent(trace -> {
			trace.getValueForField("orchestrationTrace", OrchestrationTrace.class).ifPresent(o -> {
				o.getValueForField("modelInvocationOutput", OrchestrationModelInvocationOutput.class).ifPresent(m -> {
					m.getValueForField("rawResponse", RawResponse.class).ifPresent(rr -> {
						rr.getValueForField("content", String.class).ifPresent(c -> {
							agentDao.addTraceToJob(jobId, clock.currentTimeMillis(), c);
						});
					});
				});
			});
		});
	}

	/**
	 * Get the ID of the user that should be used for return_control event handlers
	 * based on the session's access level.
	 * 
	 * @param session
	 * @return
	 */
	Long getRunAsUser(AgentSession session) {
		switch (session.getAgentAccessLevel()) {
		case PUBLICLY_ACCESSIBLE:
			UserInfo startedByUserInfo = userManager.getUserInfo(session.getStartedBy());
			return startedByUserInfo.getRealmAnonymousUserId();
		case READ_YOUR_PRIVATE_DATA:
		case WRITE_YOUR_PRIVATE_DATA:
			return session.getStartedBy();
		default:
			throw new IllegalStateException("Unknown agentAccessLevel:" + session.getAgentAccessLevel());
		}
	}

	/**
	 * Execute each of the passed events and return each result in a list.
	 * 
	 * @param events
	 * @return
	 * @throws Exception
	 */
	List<InvocationResultMember> executeEvents(AgentAccessLevel accessLevel, List<ReturnControlEvent> events) {
		List<InvocationResultMember> results = new ArrayList<>();
		for (ReturnControlEvent e : events) {
			ReturnControlHandler handler = handlerProvider.getHandler(e.getActionGroup(), e.getFunction())
					.orElseThrow(() -> new UnsupportedOperationException(
							String.format("No handler for actionGroup: '%s' and function: '%s'", e.getActionGroup(),
									e.getFunction())));
			String responseBody = handleEvent(accessLevel, handler, e);
			Map<String, ContentBody> bodyMap = Map.of("TEXT", ContentBody.builder().body(responseBody).build());
			if (handler instanceof OpenApiReturnControlHandler) {
				OpenApiReturnControlHandler apiHandler = (OpenApiReturnControlHandler) handler;
				results.add(InvocationResultMember.builder()
						.apiResult(ApiResult.builder().actionGroup(apiHandler.getActionGroup())
								.apiPath(apiHandler.getPath()).httpMethod(apiHandler.getHttpMethod().name())
								.httpStatusCode(apiHandler.getSuccessHttpCode().getCode()).responseBody(bodyMap)
								.build())
						.build());
			} else {
				results.add(InvocationResultMember.builder().functionResult(FunctionResult.builder()
						.actionGroup(e.getActionGroup()).function(e.getFunction()).responseBody(bodyMap).build())
						.build());
			}
		}
		return results;
	}

	/**
	 * Handle the provided event bases on provided access level. When write access
	 * is needed but not provided, the resulting message
	 * 
	 * @param accessLevel
	 * @param handler
	 * @param event
	 * @return
	 * @throws Exception
	 */
	String handleEvent(AgentAccessLevel accessLevel, ReturnControlHandler handler, ReturnControlEvent event) {
		try {
			if (handler.needsWriteAccess()) {
				if (!featureManager.isFeatureEnabled(Feature.ALLOW_AGENT_WRITES)) {
					throw new UnsupportedOperationException(
							"The feature to allow agents to write to Synapse is currently disabled.");
				}
				if (!AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA.equals(accessLevel)) {
					throw new UnauthorizedException(String.format(
							"Calling actionGroup: '%s' function: '%s' requires an access level of '%s'. The current session has an access level of '%s'. Please inform the user that they will need to need to change the access level of this session to be '%s' before this function may be called.",
							event.getActionGroup(), event.getFunction(), AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA,
							accessLevel, AgentAccessLevel.WRITE_YOUR_PRIVATE_DATA));
				}
			}
			logInvocationEventToCloudWatch(AgentCloudwatchUtils.AgentCloudwatchEventName.InvocationInput, event.getSessionContext(SessionContext.class).orElse(null), event, null);
			return handler.handleEvent(event);
		} catch (Exception e) {
			logInvocationEventToCloudWatch(AgentCloudwatchUtils.AgentCloudwatchEventName.InvocationInputFailure, event.getSessionContext(SessionContext.class).orElse(null), event, e);
			logger.error("Return_control event execution failed. Will send the following message to the agent: '{}'",
					e.getMessage());
			// on failure provide the error message to the agent in JSON.
			JSONObject error = new JSONObject();
			error.put("errorMessage", e.getMessage());
			return error.toString();
		}
	}

	/**
	 * Helper to extract the events from the payload.
	 * 
	 * @param payload
	 * @return
	 */
	List<ReturnControlEvent> extractEvents(Long userId, SessionContext context, ReturnControlPayload payload) {
		List<ReturnControlEvent> events = new ArrayList<>();
		payload.invocationInputs().forEach(iim -> {
			events.add(fromInvocationInputMember(userId, context, iim));
		});
		return events;
	}

	ReturnControlEvent fromInvocationInputMember(Long userId, SessionContext context, InvocationInputMember member) {
		if (member.functionInvocationInput() != null) {
			return fromFunctionInvocationInput(userId, member.functionInvocationInput());
		} else if (member.apiInvocationInput() != null) {
			return fromApiInvocationInput(userId, context, member.apiInvocationInput());
		}
		throw new IllegalArgumentException("Expected either function or api invocation");
	}

	void logInvocationEventToCloudWatch(AgentCloudwatchUtils.AgentCloudwatchEventName eventName, SessionContext sessionContext, ReturnControlEvent event, Exception optionalException) {
		ProfileData cloudWatchEvent = AgentCloudwatchUtils.generateCloudwatchProfileDataForInvocationInput(eventName, this.getClass().getName(), sessionContext, event, optionalException);
		cloudWatchConsumer.addProfileData(cloudWatchEvent);
	}

	ReturnControlEvent fromFunctionInvocationInput(Long userId, FunctionInvocationInput input) {
		List<Parameter> params = new ArrayList<>();
		input.parameters().forEach(p -> {
			params.add(new Parameter(p.name(), p.type(), p.value()));
		});
		return new ReturnControlEvent(userId, input.actionGroup(), input.function(), params);
	}

	ReturnControlEvent fromApiInvocationInput(Long userId, SessionContext context, ApiInvocationInput input) {
		String function = String.format("%s %s", input.httpMethod().toUpperCase(), input.apiPath());
		List<Parameter> params = new ArrayList<>();
		input.parameters().forEach(p -> {
			params.add(new Parameter(p.name(), p.type(), p.value()));
		});
		List<Parameter> requestBodyParams = getRequestBody(input.requestBody());
		return new ReturnControlEvent(userId, input.actionGroup(), function, params, requestBodyParams, context);
	}

	List<Parameter> getRequestBody(ApiRequestBody body) {
		if (body == null) {
			return null;
		}
		PropertyParameters jsonBody = body.content().get("application/json");
		return jsonBody.properties().stream().map(p -> new Parameter(p.name(), p.type(), p.value()))
				.collect(Collectors.toList());
	}
	

	@Override
	public TraceEventsResponse getChatTrace(UserInfo userInfo, TraceEventsRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getJobId(), "request.jobId");
		var status = statusDao.getJobStatus(request.getJobId());
		if (!status.getStartedByUserId().equals(userInfo.getId())) {
			throw new UnauthorizedException("Only the user that started the job may access the job's trace");
		}
		return new TraceEventsResponse().setJobId(request.getJobId())
				.setPage(agentDao.listTraceEvents(request.getJobId(), request.getNewerThanTimestamp()));
	}

	@WriteTransaction
	@Override
	public AgentRegistration createOrGetAgentRegistration(UserInfo userInfo, AgentRegistrationRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		if (!AuthorizationUtils.isSageEmployeeOrAdmin(userInfo)) {
			throw new UnauthorizedException("Currently, only internal users can register agents.");
		}
		// V1 clients do not send agentType, so a missing type means a CUSTOM (AWS Bedrock agent) registration.
		AgentType agentType = request.getAgentType() == null ? AgentType.CUSTOM : request.getAgentType();
		return switch (agentType) {
		case SUPERVISOR -> agentDao.createOrGetSupervisorRegistration(userInfo.getId(),
				supervisorRegistrationValidator.toValidDefinition(request));
		case CUSTOM -> createOrGetCustomRegistration(request);
		case BASELINE -> throw new IllegalArgumentException("BASELINE agents cannot be registered.");
		};
	}

	AgentRegistration createOrGetCustomRegistration(AgentRegistrationRequest request) {
		if (StringUtils.isBlank(request.getAwsAliasId())) {
			request.setAwsAliasId(TSTALIASID);
		}
		return agentDao.createOrGetRegistration(AgentType.CUSTOM, request);
	}

	@Override
	public AgentRegistration getAgentRegistration(UserInfo userInfo, String agentRegistrationId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(agentRegistrationId, "agentRegistrationId");
		AuthorizationUtils.disallowAnonymous(userInfo);
		return getAgentRegistration(agentRegistrationId);
	}

	@Override
	public ListSpecialistsResponse listSpecialists(String nextPageToken) {
		NextPageToken token = new NextPageToken(nextPageToken);
		List<SpecialistCard> page = specialistCatalog.getEntries().stream().skip(token.getOffset())
				.limit(token.getLimitForQuery()).map(SpecialistCatalogEntry::newCard)
				.collect(Collectors.toCollection(ArrayList::new));
		String next = token.getNextPageTokenForCurrentResults(page);
		return new ListSpecialistsResponse().setPage(page).setNextPageToken(next);
	}

	@WriteTransaction
	@Override
	public AgentRegistrationActSettingsBundle updateAgentRegistrationActSettings(UserInfo userInfo,
			AgentRegistrationActSettingsRequest request) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getAgentRegistrationId(), "request.agentRegistrationId");
		ValidateArgument.required(request.getSettings(), "request.settings");
		if (!AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("Only members of the ACT may modify agent registration settings.");
		}
		// Confirm the registration exists (throws IllegalArgumentException if it does not).
		getAgentRegistration(request.getAgentRegistrationId());
		return agentDao.setAgentRegistrationActSettings(request.getAgentRegistrationId(), userInfo.getId(),
				request.getEtag(), request.getSettings());
	}

	@Override
	public AgentRegistrationActSettingsBundle getAgentRegistrationActSettings(UserInfo userInfo,
			String agentRegistrationId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(agentRegistrationId, "agentRegistrationId");
		if (!AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("Only members of the ACT may read agent registration settings.");
		}
		// Confirm the registration exists (throws IllegalArgumentException if it does not).
		getAgentRegistration(agentRegistrationId);
		return agentDao.getAgentRegistrationActSettings(agentRegistrationId)
				.orElseGet(() -> new AgentRegistrationActSettingsBundle().setAgentRegistrationId(agentRegistrationId)
						.setSettings(new AgentRegistrationActSettings()));
	}

	/**
	 * Whether the ACT has opened the given registration to anonymous chat sessions.
	 */
	boolean isAnonymousChatAllowed(String registrationId) {
		return agentDao.getAgentRegistrationActSettings(registrationId)
				.map(bundle -> Boolean.TRUE.equals(bundle.getSettings().getAllowAnonymousChatSession()))
				.orElse(false);
	}

	public static class AgentResponse {

		private final StringBuilder builder;
		private List<ReturnControlEvent> returnControlEvents;
		private String invocationId;

		public AgentResponse() {
			builder = new StringBuilder();
		}

		/**
		 * Called for a normal response.
		 * 
		 * @param text
		 */
		AgentResponse appendText(String text) {
			builder.append(text);
			return this;
		}

		/**
		 * Called for a return_control response.
		 * 
		 * @param invocationId
		 * @param returnControlEvents
		 */
		AgentResponse setReturnControl(String invocationId, List<ReturnControlEvent> returnControlEvents) {
			this.invocationId = invocationId;
			this.returnControlEvents = returnControlEvents;
			return this;
		}

		public StringBuilder getBuilder() {
			return builder;
		}

		public List<ReturnControlEvent> getReturnControlEvents() {
			return returnControlEvents;
		}

		public String getInvocationId() {
			return invocationId;
		}

		@Override
		public int hashCode() {
			return Objects.hash(builder.toString(), invocationId, returnControlEvents);
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj)
				return true;
			if (obj == null)
				return false;
			if (getClass() != obj.getClass())
				return false;
			AgentResponse other = (AgentResponse) obj;
			return Objects.equals(builder.toString(), other.builder.toString())
					&& Objects.equals(invocationId, other.invocationId)
					&& Objects.equals(returnControlEvents, other.returnControlEvents);
		}

		@Override
		public String toString() {
			return "AgentResponse [builder=" + builder + ", returnControlEvents=" + returnControlEvents
					+ ", invocationId=" + invocationId + "]";
		}

	}
}
