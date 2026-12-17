package org.sagebionetworks.auth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Base64.Decoder;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.sagebionetworks.repo.model.AuthenticationMethod;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.ErrorResponse;
import org.sagebionetworks.repo.model.OAuthErrorResponse;
import org.sagebionetworks.repo.web.OAuthErrorCode;
import org.sagebionetworks.schema.adapter.JSONEntity;
import org.sagebionetworks.schema.adapter.JSONObjectAdapter;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.JSONObjectAdapterImpl;
import org.springframework.http.HttpStatus;

import io.netty.util.internal.StringUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class HttpAuthUtil {
	private static final Decoder BASE64_DECODER = Base64.getDecoder();
	private static final String INVALID_AUTH_MSG_FORMAT = "Invalid Authorization header for basic authentication (%s)"; 

	public static String getAuthenticationMethod(HttpServletRequest httpRequest) {
		String authType = httpRequest.getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME);
		return authType;
	}

	public static boolean usesBasicAuthentication(HttpServletRequest httpRequest) {
		String header = httpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME);
		if (StringUtils.isBlank(header)) {
			return false;
		}

		return header.startsWith(AuthorizationConstants.BASIC_PREFIX);
	}

	/**
	 * Extracts the credentials from the Authorization header following the basic authentication scheme
	 * 
	 * @param httpRequest The http request
	 * @return An optional that contains the credentials if present in the Authorization header
	 * @throws IllegalArgumentException If the authorization header does not follow the basic authentication scheme and/or it's invalid
	 */
	public static Optional<UserNameAndPassword> getBasicAuthenticationCredentials(HttpServletRequest httpRequest) throws IllegalArgumentException {
		String header = httpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME);

		if (StringUtils.isBlank(header)) {
			return Optional.empty();
		}

		if (!header.startsWith(AuthorizationConstants.BASIC_PREFIX)) {
			throw new IllegalArgumentException(String.format(INVALID_AUTH_MSG_FORMAT,
					"Missing \"" + AuthorizationConstants.BASIC_PREFIX + "\" prefix"));
		}

		String base64EncodedCredentials = header.substring(AuthorizationConstants.BASIC_PREFIX.length()).trim();
		String basicCredentials = null;

		try {
			basicCredentials = new String(BASE64_DECODER.decode(base64EncodedCredentials), StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(
					String.format(INVALID_AUTH_MSG_FORMAT, "Malformed Base64 encoding: " + e.getMessage()), e);
		}

		int colon = basicCredentials.indexOf(":");

		if (colon > 0 && colon < basicCredentials.length() - 1) {
			String name = basicCredentials.substring(0, colon);
			String password = basicCredentials.substring(colon + 1);
			return Optional.of(new UserNameAndPassword(name, password));
		}

		throw new IllegalArgumentException(
				String.format(INVALID_AUTH_MSG_FORMAT, "Decoded credentials should be colon separated"));
	}

	public static String getBearerTokenFromStandardAuthorizationHeader(HttpServletRequest httpRequest) {
		String header = httpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME);
		return getBearerTokenFromAuthorizationHeader(header);
	}

	public static String getBearerTokenFromAuthorizationHeader(String header) {
		if (StringUtils.isBlank(header) || !header.startsWith(AuthorizationConstants.BEARER_TOKEN_HEADER)) return null;
		return header.substring(AuthorizationConstants.BEARER_TOKEN_HEADER.length()).trim();
	}
	
	/*
	 * Set the given bearerToken as an Authorization header, using the standard *internal* 
	 * Synapse authorization header name
	 */
	public static void setBearerTokenHeader(Map<String, String[]> headers, String bearerToken) {
		headers.put(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME, 
				new String[] {AuthorizationConstants.BEARER_TOKEN_HEADER+bearerToken});
	}

	public static void setAuthenticationMethod(Map<String, String[]> headers, AuthenticationMethod authMethod) {
		if (authMethod != null) {
			headers.put(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME,
					new String[] {authMethod.name()});
		}
	}


	public static void setImpersonatingUserId(Map<String, String[]> headers, String impersonatingUserId) {
		if (impersonatingUserId != null) {
			headers.put(AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME, new String[] {impersonatingUserId});
		}
	}

	/**
	 * Sets the given service name as the value of the special synapse header service name
	 * 
	 * @param headers
	 * @param serviceName
	 */
	public static void setServiceNameHeader(Map<String, String[]> headers, String serviceName) {
		headers.put(AuthorizationConstants.SYNAPSE_HEADER_SERVICE_NAME, new String[] { serviceName } );
	}

	/**
	 * The headers Synapse uses internally to carry a caller's authenticated identity, lower cased. A
	 * caller may not supply any of these: {@link #filterAuthorizationHeaders} discards every one of them
	 * so that the values the services see can only have been set by a filter.
	 */
	public static final List<String> AUTHORIZATION_HEADERS_LOWER_CASE = List.of(
			AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME.toLowerCase(),
			AuthorizationConstants.SESSION_TOKEN_PARAM.toLowerCase(),
			AuthorizationConstants.OAUTH_VERIFIED_CLIENT_ID_HEADER.toLowerCase(),
			AuthorizationConstants.SYNAPSE_HEADER_SERVICE_NAME.toLowerCase(),
			AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME.toLowerCase(),
			AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME.toLowerCase());
	
	/*
	 * Get all the request headers *except* the authorization headers used by Synapse
	 */
	public static Map<String, String[]> filterAuthorizationHeaders(HttpServletRequest request) {
		Map<String, String[]> result = new HashMap<String, String[]> ();
		for (Enumeration<String> e = request.getHeaderNames(); e.hasMoreElements();) {
			String headerName = e.nextElement();
			if (AUTHORIZATION_HEADERS_LOWER_CASE.contains(headerName.toLowerCase())) {
				continue;
			}
			List<String> headerValues = new ArrayList<String>();
			for (Enumeration<String> n = request.getHeaders(headerName); n.hasMoreElements();) {
				String headerValue = n.nextElement();
				headerValues.add(headerValue);
			}
			result.put(headerName, headerValues.toArray(new String[headerValues.size()]));
		}
		return result;
	}

	/**
	 * The request parameters Synapse uses internally to carry a caller's authenticated identity, lower
	 * cased. A caller may not supply any of these: {@link #filterInternalRequestParameters} discards every
	 * one of them so that the values the controllers see can only have been set by a filter.
	 */
	public static final List<String> INTERNAL_REQUEST_PARAMETERS_LOWER_CASE = List.of(
			AuthorizationConstants.USER_ID_PARAM.toLowerCase(),
			AuthorizationConstants.ANONYMOUS_PARAM.toLowerCase());

	/**
	 * Get all the request parameters *except* the internal parameters used by Synapse. The comparison is
	 * case insensitive, since {@link org.sagebionetworks.authutil.ModHttpServletRequest} looks parameters
	 * up case insensitively, so a caller's "USERID" would otherwise collide with the filter's "userId".
	 */
	public static Map<String, String[]> filterInternalRequestParameters(HttpServletRequest request) {
		Map<String, String[]> result = new HashMap<String, String[]>();
		for (Map.Entry<String, String[]> entry : request.getParameterMap().entrySet()) {
			if (INTERNAL_REQUEST_PARAMETERS_LOWER_CASE.contains(entry.getKey().toLowerCase())) {
				continue;
			}
			result.put(entry.getKey(), entry.getValue());
		}
		return result;
	}

	public static void reject(HttpServletResponse resp, String reason) throws IOException {
		rejectWithErrorResponse(resp, reason, HttpStatus.UNAUTHORIZED);
	}

	public static void reject(HttpServletResponse resp, JSONEntity responseBody, HttpStatus status) throws IOException {
		resp.setStatus(status.value());

		// This header is required according to RFC-2612
		// See: http://www.w3.org/Protocols/rfc2616/rfc2616-sec10.html#sec10.4.2
		//      http://www.w3.org/Protocols/rfc2616/rfc2616-sec14.html#sec14.47
		//      http://www.ietf.org/rfc/rfc2617.txt
		resp.setContentType("application/json");
		if (status.equals(HttpStatus.UNAUTHORIZED)) {
			resp.setHeader("WWW-Authenticate", "Bearer realm=\"Synapse Repository Services\"");
		}
		JSONObjectAdapter joa = new JSONObjectAdapterImpl();
		try {
			responseBody.writeToJSONObject(joa);
			resp.getWriter().println(joa.toJSONString());
		} catch (JSONObjectAdapterException e) {
			// give up here, use old method, so we at least send something back
			resp.getWriter().println(responseBody.toString());
		}
		resp.getWriter().flush();
	}
	
	public static void rejectWithErrorResponse(HttpServletResponse resp, String reason, HttpStatus status) throws IOException {
		ErrorResponse er = new ErrorResponse();
		er.setReason(reason);
		reject(resp, er, status);
	}

	/**
	 * OAuth errors don't have the same JSON format as our regular error, so this method may be used for
	 * sending error responses caused by OAuth services
	 */
	public static void rejectWithOAuthError(HttpServletResponse resp, OAuthErrorCode errorCode, String description, HttpStatus status) throws IOException {
		OAuthErrorResponse er = new OAuthErrorResponse();
		er.setError(errorCode.name());
		er.setError_description(description);
		if (description != null) {
			er.setReason(errorCode.name() + ". " + description);
		} else {
			er.setReason(errorCode.name());
		}
		reject(resp, er, status);
	}
	
	public static boolean isAnonymous(HttpServletRequest httpRequest) {
		String param = httpRequest.getParameter(AuthorizationConstants.ANONYMOUS_PARAM);
		if (StringUtil.isNullOrEmpty(param)) {
			return true;
		}
		return Boolean.parseBoolean(param);
	}

}
