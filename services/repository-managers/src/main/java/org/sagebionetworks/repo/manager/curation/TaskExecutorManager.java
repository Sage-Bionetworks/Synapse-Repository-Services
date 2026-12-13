package org.sagebionetworks.repo.manager.curation;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.OAuthRefreshTokenDao;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorRequest;
import org.sagebionetworks.repo.model.curation.execution.ListTaskExecutorResponse;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.dbo.auth.OAuthClientTokenExchangePolicyDao;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

/**
 * The registry of the executors that run curation tasks. Only the Access and Compliance Team or an administrator may
 * change it, and only for an OAuth client whose exchange policy allows execution consent; any authenticated user may
 * read it.
 */
@Service
public class TaskExecutorManager {

	private static final String CHANGE_REGISTRATION = "change an executor registration";
	private static final Pattern EXECUTOR_HOST = Pattern.compile(
			"[a-z0-9-]+\\.(execute-api\\.[a-z0-9-]+\\.amazonaws\\.com|lambda-url\\.[a-z0-9-]+\\.on\\.aws)",
			Pattern.CASE_INSENSITIVE);
	// The W3C trace ID, and the same ID in X-Ray's 1-<8 hex>-<24 hex> form
	private static final String TRACE_ID_VARIABLE = "{traceId}";
	private static final String XRAY_TRACE_ID_VARIABLE = "{xrayTraceId}";

	private final TaskExecutorDao taskExecutorDao;
	private final OAuthClientTokenExchangePolicyDao exchangePolicyDao;
	private final OAuthClientDao oauthClientDao;
	private final OAuthRefreshTokenDao oauthRefreshTokenDao;
	private final AuthorizationManager authorizationManager;
	private final StackConfiguration stackConfiguration;

	public TaskExecutorManager(TaskExecutorDao taskExecutorDao, OAuthClientTokenExchangePolicyDao exchangePolicyDao,
			OAuthClientDao oauthClientDao, OAuthRefreshTokenDao oauthRefreshTokenDao, AuthorizationManager authorizationManager,
			StackConfiguration stackConfiguration) {
		this.taskExecutorDao = taskExecutorDao;
		this.exchangePolicyDao = exchangePolicyDao;
		this.oauthClientDao = oauthClientDao;
		this.oauthRefreshTokenDao = oauthRefreshTokenDao;
		this.authorizationManager = authorizationManager;
		this.stackConfiguration = stackConfiguration;
	}

	/**
	 * @return the URL Synapse POSTs an invocation of the executor to
	 */
	public static String getInvocationUrl(TaskExecutorRegistration registration) {
		return registration.getLaunch() == null ? registration.getEndpointUrl() : registration.getLaunch().getLaunchUrl();
	}

	@WriteTransaction
	public TaskExecutorRegistration create(UserInfo user, TaskExecutorRegistration registration) {
		validate(user, registration);
		return taskExecutorDao.create(user.getId(), registration);
	}

	public TaskExecutorRegistration get(UserInfo user, String executorId) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(executorId, "executorId");
		AuthorizationUtils.disallowAnonymous(user);
		return getRegistration(executorId);
	}

	/**
	 * A page of every registration, ordered by executorId.
	 *
	 * @throws UnauthorizedException if the caller is anonymous
	 */
	public ListTaskExecutorResponse list(UserInfo user, ListTaskExecutorRequest request) {
		ValidateArgument.required(user, "user");
		ValidateArgument.required(request, "request");
		AuthorizationUtils.disallowAnonymous(user);
		NextPageToken token = new NextPageToken(request.getNextPageToken());
		List<TaskExecutorRegistration> page = taskExecutorDao.list(token.getLimitForQuery(), token.getOffset());
		return new ListTaskExecutorResponse().setPage(page).setNextPageToken(token.getNextPageTokenForCurrentResults(page));
	}

	/**
	 * The executor's OAuth client cannot be changed.
	 */
	@WriteTransaction
	public TaskExecutorRegistration update(UserInfo user, TaskExecutorRegistration registration) {
		validate(user, registration);
		TaskExecutorRegistration existing = get(user, registration.getExecutorId());
		ValidateArgument.requirement(existing.getOauthClientId().equals(registration.getOauthClientId()),
				"The oauthClientId of an executor cannot be changed.");
		return taskExecutorDao.update(registration);
	}

	/**
	 * Deletes the registration and every refresh token of its OAuth client, with the access tokens they issued.
	 */
	@WriteTransaction
	public void delete(UserInfo user, String executorId) {
		checkACTOrAdmin(authorizationManager, user, CHANGE_REGISTRATION);
		ValidateArgument.required(executorId, "executorId");
		String clientId = getRegistration(executorId).getOauthClientId();
		taskExecutorDao.delete(executorId);
		oauthRefreshTokenDao.deleteAllTokensForClient(clientId);
	}

	private TaskExecutorRegistration getRegistration(String executorId) {
		return taskExecutorDao.get(executorId).orElseThrow(() -> new NotFoundException("Executor not found: " + executorId));
	}

	private void validate(UserInfo user, TaskExecutorRegistration registration) {
		checkACTOrAdmin(authorizationManager, user, CHANGE_REGISTRATION);
		ValidateArgument.required(registration, "registration");
		ValidateArgument.requiredNotBlank(registration.getExecutorId(), "executorId");
		ValidateArgument.required(registration.getOauthClientId(), "oauthClientId");
		ValidateArgument.requirement(isClientVerified(oauthClientDao, registration.getOauthClientId()),
				"The oauthClientId must name an existing, verified OAuth client.");
		ValidateArgument.requirement(
				exchangePolicyDao.get(registration.getOauthClientId()).map(p -> Boolean.TRUE.equals(p.getAllowExecutionConsent())).orElse(false),
				"The OAuth client " + registration.getOauthClientId() + " has no exchange policy that allows execution consent.");
		ValidateArgument.requirement((registration.getEndpointUrl() == null) != (registration.getLaunch() == null),
				"Exactly one of endpointUrl and launch must be set.");
		String invocationUrl = getInvocationUrl(registration);
		ValidateArgument.required(invocationUrl, "launch.launchUrl");
		validateEndpoint(invocationUrl);
		ValidateArgument.requiredNotEmpty(registration.getSupportedTaskProperties(), "supportedTaskProperties");
		if (registration.getTraceUrlTemplate() != null) {
			validateTraceUrlTemplate(registration.getTraceUrlTemplate());
		}
	}

	/**
	 * @param action what the caller may not do, such as "cancel a run", which the refusal names
	 * @throws UnauthorizedException if the caller is not in the Access and Compliance Team or an administrator, or calls
	 *                               with a run's access token
	 */
	static void checkACTOrAdmin(AuthorizationManager authorizationManager, UserInfo user, String action) {
		ValidateArgument.required(user, "user");
		// The registry decides which clients may act for users, and ACT oversees every run, neither of which a run's
		// access token may do
		if (TaskRunManager.isActingForClient(user)) {
			throw new UnauthorizedException("A run's access token cannot " + action + ".");
		}
		if (!authorizationManager.isACTTeamMemberOrAdmin(user)) {
			throw new UnauthorizedException("Only the Access and Compliance Team or an administrator may " + action + ".");
		}
	}

	static boolean isClientVerified(OAuthClientDao oauthClientDao, String clientId) {
		try {
			return oauthClientDao.isOauthClientVerified(clientId);
		} catch (NotFoundException e) {
			return false;
		}
	}

	/**
	 * A client puts the template in a link, so it must be an https URL; localhost is allowed where an executor's
	 * endpoint may be.
	 */
	private void validateTraceUrlTemplate(String template) {
		ValidateArgument.requirement(template.contains(TRACE_ID_VARIABLE) || template.contains(XRAY_TRACE_ID_VARIABLE),
				"traceUrlTemplate must contain " + TRACE_ID_VARIABLE + " or " + XRAY_TRACE_ID_VARIABLE + ".");
		// Braces are not allowed in a URI, so the variables are filled in before the template is parsed
		URI uri = URI.create(template.replace(TRACE_ID_VARIABLE, "0").replace(XRAY_TRACE_ID_VARIABLE, "0"));
		if ("http".equals(uri.getScheme()) && "localhost".equals(uri.getHost()) && stackConfiguration.isDevelopStack()) {
			return;
		}
		ValidateArgument.requirement("https".equals(uri.getScheme()) && uri.getHost() != null, "traceUrlTemplate must be an https URL.");
	}

	private void validateEndpoint(String url) {
		URI uri = URI.create(url);
		boolean noQueryOrFragment = uri.getQuery() == null && uri.getFragment() == null;
		// ponytail: http://localhost:<port> lets ITs receive invocations; develop stacks only, never staging or prod.
		if ("http".equals(uri.getScheme()) && "localhost".equals(uri.getHost()) && uri.getPort() != -1 && noQueryOrFragment
				&& stackConfiguration.isDevelopStack()) {
			return;
		}
		ValidateArgument.requirement("https".equals(uri.getScheme()) && uri.getPort() == -1 && noQueryOrFragment
				&& uri.getHost() != null && EXECUTOR_HOST.matcher(uri.getHost()).matches(),
				"The executor URL must be an https URL, with no port, query or fragment, of an API Gateway (*.execute-api.<region>.amazonaws.com) or Lambda function URL (*.lambda-url.<region>.on.aws) host.");
	}
}
