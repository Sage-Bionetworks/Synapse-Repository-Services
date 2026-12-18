package org.sagebionetworks.auth.filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.StackConfiguration;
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

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)

public class DockerClientAuthFilterTest {
	
	@Mock
	private PrintWriter mockPrintWriter;
	@Mock
	private AuthenticationService mockAuthenticationService;
	@Mock
	private HttpServletRequest mockRequest;
	@Mock
	private HttpServletResponse mockResponse;
	@Mock
	private FilterChain mockFilterChain;
	@Mock
	private PrincipalAlias mockPrincipalAlias;
	
	@Mock 
	private OIDCTokenManager mockOidcTokenHelper;
	
	@Mock 
	private OpenIDConnectManager mockOidcManager;

	@Mock
	private StackConfiguration mockConfig;

	@Mock
	private Consumer mockConsumer;
	
	@InjectMocks
	private DockerClientAuthFilter filter;
	
	private String header;
	private static final String USERNAME = "username";
	private static final String PASSWORD = "password";
	private static final Long USERID = 123L;
	private static final String AUTHORIZATION_HEADER_NAME = "Authorization";
	private static final List<String> HEADER_NAMES = Collections.singletonList(AUTHORIZATION_HEADER_NAME);


	@BeforeEach
	public void before() {
		header = AuthorizationConstants.BASIC_PREFIX + Base64.getEncoder().encodeToString((USERNAME+":"+PASSWORD).getBytes());
		assertFalse(filter.credentialsRequired());
		assertTrue(filter.reportBadCredentialsMetric());
	}

	@Test
	public void testDoFilterWithoutBasicAuth() throws Exception {
		when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockRequest.getHeaders(AUTHORIZATION_HEADER_NAME)).thenReturn(Collections.emptyEnumeration());
				
		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockAuthenticationService, never()).login(any(LoginRequest.class), eq(null));
		verify(mockAuthenticationService, never()).lookupUserForAuthentication(anyString());
		verify(mockOidcManager, never()).validateAccessToken(anyString());
		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), eq(mockResponse));
		HttpServletRequest request = requestCaptor.getValue();
		assertNotNull(request);
		assertEquals(request.getParameter(AuthorizationConstants.USER_ID_PARAM),
				BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString());
	}

	@Test
	public void testDoFilterWithForgedInternalParameters() throws Exception {
		Map<String, String[]> requestParams = new HashMap<String, String[]>();
		// user is trying to 'sneak in' a validated userId, varying the case
		requestParams.put(AuthorizationConstants.USER_ID_PARAM.toUpperCase(), new String[] {"101010101"});
		requestParams.put(AuthorizationConstants.ANONYMOUS_PARAM, new String[] {"false"});
		requestParams.put("n", new String[] {"10"});
		when(mockRequest.getParameterMap()).thenReturn(requestParams);
		when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockRequest.getHeaders(AUTHORIZATION_HEADER_NAME)).thenReturn(Collections.emptyEnumeration());

		// call under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);

		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), eq(mockResponse));
		HttpServletRequest request = requestCaptor.getValue();
		String anonymousUserId = BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString();
		assertEquals(anonymousUserId, request.getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals(anonymousUserId, request.getParameter(AuthorizationConstants.USER_ID_PARAM.toUpperCase()));
		assertNull(request.getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
		assertEquals("10", request.getParameter("n"));
		assertEquals(2, request.getParameterMap().size());
	}

	@Test
	public void testDoFilterWithWrongUsernameAndPassword() throws Exception {
		when(mockResponse.getWriter()).thenReturn(mockPrintWriter);
		when(mockRequest.getHeader(AUTHORIZATION_HEADER_NAME)).thenReturn(header);
		when(mockOidcManager.validateAccessToken(PASSWORD)).thenThrow(new IllegalArgumentException()); // not an access token
		LoginRequest loginCred = new LoginRequest();
		loginCred.setUsername(USERNAME);
		loginCred.setPassword(PASSWORD);
		when(mockAuthenticationService.login(loginCred, null))
				.thenThrow(new UnauthenticatedException("Wrong credentials"));

		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(PASSWORD);
		verify(mockAuthenticationService).login(loginCred, null);
		verify(mockAuthenticationService, never()).lookupUserForAuthentication(anyString());
		verify(mockFilterChain, never()).doFilter(any(HttpServletRequest.class), eq(mockResponse));
		verify(mockPrintWriter).println("{\"concreteType\":\"org.sagebionetworks.repo.model.ErrorResponse\",\"reason\":\"Invalid credentials.\"}");
	}

	@Test
	public void testDoFilterWithNotFoundUsername() throws Exception {
		when(mockResponse.getWriter()).thenReturn(mockPrintWriter);
		when(mockRequest.getHeader(AUTHORIZATION_HEADER_NAME)).thenReturn(header);
		when(mockOidcManager.validateAccessToken(PASSWORD)).thenThrow(new IllegalArgumentException()); // not an access token
		LoginRequest loginCred = new LoginRequest();
		loginCred.setUsername(USERNAME);
		loginCred.setPassword(PASSWORD);
		when(mockAuthenticationService.lookupUserForAuthentication(USERNAME))
				.thenThrow(new NotFoundException(""));

		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(PASSWORD);
		verify(mockAuthenticationService).login(loginCred, null);
		verify(mockAuthenticationService).lookupUserForAuthentication(USERNAME);
		verify(mockFilterChain, never()).doFilter(any(HttpServletRequest.class), eq(mockResponse));
		verify(mockPrintWriter).println("{\"concreteType\":\"org.sagebionetworks.repo.model.ErrorResponse\",\"reason\":\"Invalid credentials.\"}");
	}

	@Test
	public void testDoFilterAuthenticateSuccess() throws Exception {
		when(mockRequest.getHeader(AUTHORIZATION_HEADER_NAME)).thenReturn(header);
		when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockRequest.getHeaders(AUTHORIZATION_HEADER_NAME)).thenReturn(Collections.enumeration(Collections.singleton(header)));
		when(mockOidcManager.validateAccessToken(PASSWORD)).thenThrow(new IllegalArgumentException()); // not an access token
		String token = "token";
		when(mockOidcTokenHelper.createInternalTotalAccessToken(USERID)).thenReturn(token);
		LoginRequest loginCred = new LoginRequest();
		loginCred.setUsername(USERNAME);
		loginCred.setPassword(PASSWORD);
		when(mockAuthenticationService.lookupUserForAuthentication(USERNAME))
				.thenReturn(mockPrincipalAlias);
		when(mockPrincipalAlias.getPrincipalId()).thenReturn(USERID);

		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(PASSWORD);
		verify(mockAuthenticationService).login(loginCred, null);
		verify(mockAuthenticationService).lookupUserForAuthentication(anyString());
		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), eq(mockResponse));
		HttpServletRequest request = requestCaptor.getValue();
		assertNotNull(request);
		assertEquals(request.getParameter(AuthorizationConstants.USER_ID_PARAM), USERID.toString());
		assertEquals("Bearer "+token, request.getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
	}
	
	@Test
	public void testDoFilterWithUsernameAndAccessToken() throws Exception {
		when(mockRequest.getHeader(AUTHORIZATION_HEADER_NAME)).thenReturn(header);
		when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockRequest.getHeaders(AUTHORIZATION_HEADER_NAME)).thenReturn(Collections.enumeration(Collections.singleton(header)));
		when(mockOidcManager.validateAccessToken(PASSWORD)).thenReturn(new ValidatedAccessToken(USERID.toString(), null));

		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockAuthenticationService, never()).login(any(), eq(null));
		verify(mockOidcManager).validateAccessToken(PASSWORD);
		
		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), eq(mockResponse));
		HttpServletRequest request = requestCaptor.getValue();
		assertNotNull(request);
		assertEquals(request.getParameter(AuthorizationConstants.USER_ID_PARAM), USERID.toString());
		assertEquals("Bearer "+PASSWORD, request.getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
		assertNull(request.getHeader(AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME));
	}
	
	@Test
	public void testDoFilterWithReadOnlyImpersonationToken() throws Exception {
		when(mockRequest.getHeader(AUTHORIZATION_HEADER_NAME)).thenReturn(header);
		when(mockRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockRequest.getHeaders(AUTHORIZATION_HEADER_NAME)).thenReturn(Collections.enumeration(Collections.singleton(header)));
		when(mockOidcManager.validateAccessToken(PASSWORD)).thenReturn(new ValidatedAccessToken(USERID.toString(), null, "456", null, null, null));

		// method under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);
		
		verify(mockAuthenticationService, never()).login(any(), eq(null));
		
		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), eq(mockResponse));
		HttpServletRequest request = requestCaptor.getValue();
		// the request is made as the target user, with the token unchanged, and the impersonator is passed on for the audit record
		assertEquals(USERID.toString(), request.getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals("Bearer "+PASSWORD, request.getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
		assertEquals("456", request.getHeader(AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME));
	}


}
