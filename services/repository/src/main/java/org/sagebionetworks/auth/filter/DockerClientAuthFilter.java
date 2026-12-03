package org.sagebionetworks.auth.filter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.auth.HttpAuthUtil;
import org.sagebionetworks.auth.UserNameAndPassword;
import org.sagebionetworks.authutil.ModHttpServletRequest;
import org.sagebionetworks.cloudwatch.Consumer;
import org.sagebionetworks.repo.manager.oauth.OIDCTokenManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.manager.oauth.ValidatedAccessToken;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.UnauthenticatedException;
import org.sagebionetworks.repo.model.auth.LoginRequest;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.service.auth.AuthenticationService;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component("dockerClientAuthFilter")
public class DockerClientAuthFilter extends BasicAuthenticationFilter {	
	private AuthenticationService authenticationService;
	
	private OIDCTokenManager oidcTokenManager;

	private OpenIDConnectManager oidcManager;
	
	@Autowired
	public DockerClientAuthFilter(
			StackConfiguration config, 
			Consumer consumer, 
			AuthenticationService authenticationService,
			OIDCTokenManager oidcTokenManager,
			OpenIDConnectManager oidcManager) {
		super(config, consumer);
		this.authenticationService = authenticationService;
		this.oidcTokenManager=oidcTokenManager;
		this.oidcManager=oidcManager;
	}

	// The anonymous user can come in
	@Override
	protected boolean credentialsRequired() {
		return false;
	}
	
	@Override
	protected boolean reportBadCredentialsMetric() {
		return true;
	}
	
	@Override
	protected void validateCredentialsAndDoFilterInternal(
			HttpServletRequest httpRequest, HttpServletResponse httpResponse, 
			FilterChain filterChain, Optional<UserNameAndPassword> credentials) throws IOException, ServletException {
		
		Optional<UserIdAndAccessToken> userIdAndAccessToken = Optional.empty();
		
		if (credentials.isPresent()) {
			userIdAndAccessToken = getUserIdAndAccessToken(credentials.get());
			if (!userIdAndAccessToken.isPresent()) {
				rejectRequest(httpResponse, getInvalidCredentialsMessage());
				return;
			}
		}

		doFilterInternal(httpRequest, httpResponse, filterChain, userIdAndAccessToken);
	}

	/*
	 * return the user id and access token for the given credentials or nothing if credentials are invalid
	 */
	private Optional<UserIdAndAccessToken> getUserIdAndAccessToken(UserNameAndPassword credentials) {
		try {
			// is the password actually an access token?
			ValidatedAccessToken validatedToken = oidcManager.validateAccessToken(credentials.getPassword());
			// A read-only impersonation token is accepted. Its scopes (view, download) are enforced when the registry
			// asks for permissions, so it can pull but not push, and the impersonator is recorded for the audit trail.
			return Optional.of(new UserIdAndAccessToken(validatedToken.userId(), credentials.getPassword(), validatedToken.impersonatingUserId()));
		} catch (IllegalArgumentException iae) {
			// the password is NOT a (valid) access token,
			// but maybe it's a password
			try {
				LoginRequest loginRequest = new LoginRequest();
				loginRequest.setUsername(credentials.getUserName());
				loginRequest.setPassword(credentials.getPassword());
				authenticationService.login(loginRequest, null);
			} catch (UnauthenticatedException e) {
				return Optional.empty();
			}
			PrincipalAlias alias = null;
			try {
				String username = credentials.getUserName();
				alias = authenticationService.lookupUserForAuthentication(username);
			} catch (NotFoundException e) {
				return Optional.empty();
			}
			Long userId = alias.getPrincipalId();
			String accessToken = oidcTokenManager.createInternalTotalAccessToken(userId);
			return Optional.of(new UserIdAndAccessToken(userId.toString(), accessToken));
		}
	}
	
	/*
	 * userIdAndAccessToken is empty for anonymous requests
	 */
	private void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain, Optional<UserIdAndAccessToken> userIdAndAccessToken) throws ServletException, IOException {
		
		// TODO The following will be a problem if, in the future, we allow anonymous operations
		// like 'docker pull' and a user makes a container image 'public' in a non-default realm
		// The 'docker pull' will fail for an unauthenticated request.  This is captured in PLFM-9437
		String userId = BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString();
		
		Map<String, String[]> modHeaders = HttpAuthUtil.filterAuthorizationHeaders(request);
		
		if (userIdAndAccessToken.isPresent()) {
			userId = userIdAndAccessToken.get().getUserId();
			String accessToken = userIdAndAccessToken.get().getAccessToken();
			HttpAuthUtil.setBearerTokenHeader(modHeaders, accessToken);
			HttpAuthUtil.setImpersonatingUserId(modHeaders, userIdAndAccessToken.get().getImpersonatingUserId());
		}
		
		Map<String, String[]> modParams = new HashMap<String, String[]>(request.getParameterMap());
		modParams.put(AuthorizationConstants.USER_ID_PARAM, new String[] { userId });
		HttpServletRequest modRqst = new ModHttpServletRequest(request, modHeaders, modParams);
		
		filterChain.doFilter(modRqst, response);
	}

}
