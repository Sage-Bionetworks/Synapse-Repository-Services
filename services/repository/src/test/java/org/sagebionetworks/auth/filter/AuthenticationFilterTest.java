package org.sagebionetworks.auth.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.auth.HttpAuthUtil;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.manager.oauth.ValidatedAccessToken;
import org.sagebionetworks.repo.model.AuthenticationMethod;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.CallersContextThreadLocal;
import org.sagebionetworks.repo.model.RealmDao;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.web.OAuthErrorCode;
import org.sagebionetworks.repo.web.OAuthUnauthenticatedException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.impl.DefaultClaims;

@ExtendWith({MockitoExtension.class})
public class AuthenticationFilterTest {
	
	@Mock
	private HttpServletRequest mockHttpRequest;
	
	@Mock
	private HttpServletResponse mockHttpResponse;
	
	@Mock
	private PrintWriter mockPrintWriter;
	
	@Mock
	private FilterChain mockFilterChain;
	
	@Mock
	private OpenIDConnectManager mockOidcManager;
	
	@Mock
	private RealmDao mockRealmDao;
	
	@Captor
	private ArgumentCaptor<HttpServletRequest> requestCaptor;
	
	@InjectMocks
	private AuthenticationFilter filter;

	private static final Long userId = 123456789L;
	private static final String BEARER_TOKEN;
	private static final String BEARER_TOKEN_HEADER;
	private static final List<String> HEADER_NAMES = Collections.singletonList("Authorization");
	private static final String FORGED_HEADER_VALUE = "forged-by-the-caller";
	private PrincipalAlias pa;
	
	static {
		Claims claims = new DefaultClaims();
		claims.setSubject("userId");
		BEARER_TOKEN = Jwts.builder().setClaims(claims).
				setHeaderParam(Header.TYPE, Header.JWT_TYPE).compact() + "signature";
		BEARER_TOKEN_HEADER = "Bearer "+BEARER_TOKEN;
	}
	
	
	@BeforeEach
	public void setupFilter() throws Exception {
		pa = new PrincipalAlias();
		pa.setPrincipalId(userId);

		filter.init(new FilterConfig() {
			public String getFilterName() { 
				return ""; 
			}
			
			public String getInitParameter(String name) {
				return null;
			}
			
			public Enumeration<String> getInitParameterNames() {
				return Collections.emptyEnumeration();
			}
			
			public ServletContext getServletContext() {
				return null;
			}
		});
	}
	
	@Test
	public void testAnonymous() throws Exception {
		// A request with no information provided
		MockHttpServletRequest request = new MockHttpServletRequest();
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain filterChain = new MockFilterChain();
		
		filter.doFilter(request, response, filterChain);
		
		// Should default to anonymous
		HttpServletRequest modRequest = (HttpServletRequest) filterChain.getRequest();
		assertNotNull(modRequest);
		String anonymous = modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM);
		assertEquals(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString(), anonymous);
		assertNull(modRequest.getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
		assertEquals("true", modRequest.getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
	}
	
	/**
	 * Test that we treat an empty session token the same an a null session token.
	 * @throws Exception
	 */
	@Test
	public void testPLFM_2422() throws Exception {
		// A request with no information provided
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader(AuthorizationConstants.SESSION_TOKEN_PARAM, "");
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain filterChain = new MockFilterChain();

		filter.doFilter(request, response, filterChain);
		
		// Should default to anonymous
		HttpServletRequest modRequest = (HttpServletRequest) filterChain.getRequest();
		assertNotNull(modRequest);
		String anonymous = modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM);
		assertTrue(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString().equals(anonymous));
		assertNull(modRequest.getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
	}
	
	
	@Test
	public void testSessionToken_isNull() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addParameter(AuthorizationConstants.SESSION_TOKEN_PARAM, (String) null);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain filterChain = new MockFilterChain();
		
		filter.doFilter(request, response, filterChain);

		// Session token should not be recognized
		HttpServletRequest modRequest = (HttpServletRequest) filterChain.getRequest();
		assertNotNull(modRequest);
		String sessionUsername = modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM);
		assertEquals(BOOTSTRAP_PRINCIPAL.ANONYMOUS_USER.getPrincipalId().toString(), sessionUsername);
		assertNull(modRequest.getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
	}
	
	@Test
	public void testFilter_validCredentials() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, IdentityProviderName.ORCID));
		// by default the mocked oidcTokenHelper.validateJWT(bearerToken) won't throw any exception, so the token is deemed valid
		
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty()); // userId is not anonymous

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(BEARER_TOKEN);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		
		assertEquals(""+userId, requestCaptor.getValue().getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals("false", requestCaptor.getValue().getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
		assertEquals("Bearer "+BEARER_TOKEN, requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
		assertEquals(AuthenticationMethod.BEARERTOKEN.name(), requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
	}

	@Test
	public void testFilterWithImpersonatingUserId() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, null, "999", null, null, null));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty());

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		
		// the request is made as the target user, and carries the impersonating user
		assertEquals(""+userId, requestCaptor.getValue().getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals("999", requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME));
	}

	@Test
	public void testFilterWithoutImpersonatingUserId() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, null));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty());

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		assertNull(requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_IMPERSONATING_USER_ID_HEADER_NAME));
	}

	@Test
	public void testFilterWithCallersContextBoundForCaller() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString()))
				.thenReturn(new ValidatedAccessToken(""+userId, IdentityProviderName.ORCID, null, "789", 9L, 10L));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty());

		AtomicReference<Optional<CallersContext>> callersDuringRequest = new AtomicReference<>();
		AtomicReference<Optional<CallersContext>> otherPrincipalsDuringRequest = new AtomicReference<>();
		doAnswer(invocation -> {
			callersDuringRequest.set(CallersContextThreadLocal.get(userId));
			otherPrincipalsDuringRequest.set(CallersContextThreadLocal.get(userId + 1));
			return null;
		}).when(mockFilterChain).doFilter(any(), any());

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);

		// Only the principal the token authenticated is bound, and only while the request is served
		assertEquals(Optional.of(new CallersContext().setIdentityProvider(IdentityProviderName.ORCID).setActorClientId("789").setTaskId(9L).setTaskRunId(10L)),
				callersDuringRequest.get());
		assertEquals(Optional.empty(), otherPrincipalsDuringRequest.get());
		assertEquals(Optional.empty(), CallersContextThreadLocal.get(userId));
	}

	@Test
	public void testFilter_AccessTokenPassedAsSessionToken() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(BEARER_TOKEN);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(Collections.singletonList("sessionToken")));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, IdentityProviderName.ORCID));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty()); // userId is not anonymous
		
		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(BEARER_TOKEN);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		
		assertEquals(""+userId, requestCaptor.getValue().getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals("Bearer "+BEARER_TOKEN, requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
		assertEquals(AuthenticationMethod.SESSIONTOKEN.name(), requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
	}

	/**
	 * No header Synapse uses to carry an authenticated identity may be supplied by the caller. Driven from
	 * the real list, so a header added to it is covered here without touching this test.
	 */
	@ParameterizedTest
	@MethodSource("authorizationHeaders")
	public void noExternalAuthorizationHeader(String headerName) throws Exception {
		// A real request, so that the forged header genuinely carries a value the filter could pass on.
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME, BEARER_TOKEN_HEADER);
		// user is trying to 'sneak in' an authenticated identity
		request.addHeader(headerName, FORGED_HEADER_VALUE);
		// the token itself names no identity provider
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, null));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty());

		// method under test
		filter.doFilter(request, mockHttpResponse, mockFilterChain);

		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());

		// Discarded rather than passed to the controllers. Headers the filter goes on to set itself hold the
		// value it derived, never the one the caller sent, so what the caller sent can never be read back.
		assertNotEquals(FORGED_HEADER_VALUE, requestCaptor.getValue().getHeader(headerName));
	}

	private static List<String> authorizationHeaders() {
		return HttpAuthUtil.AUTHORIZATION_HEADERS_LOWER_CASE;
	}

	@Test
	public void noExternalUserIdParameter() throws Exception {
		Map<String, String[]> requestParams = new HashMap<String, String[]>();
		 // user is trying to 'sneak in' a validated userId
		requestParams.put(AuthorizationConstants.USER_ID_PARAM, new String[] {"101010101"});
		when(mockHttpRequest.getParameterMap()).thenReturn(requestParams);
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, IdentityProviderName.ORCID));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty()); // userId is not anonymous

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
	
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		
		// Make sure the userId param has been removed
		assertEquals(""+userId, requestCaptor.getValue().getParameter(AuthorizationConstants.USER_ID_PARAM));
		
		
		
	}

	@Test
	public void testDoFilterWithForgedInternalParametersInOtherCase() throws Exception {
		Map<String, String[]> requestParams = new HashMap<String, String[]>();
		// user is trying to 'sneak in' a validated userId and anonymous flag, varying the case
		requestParams.put(AuthorizationConstants.USER_ID_PARAM.toUpperCase(), new String[] {"101010101"});
		requestParams.put(AuthorizationConstants.ANONYMOUS_PARAM.toUpperCase(), new String[] {"true"});
		requestParams.put("limit", new String[] {"10"});
		when(mockHttpRequest.getParameterMap()).thenReturn(requestParams);
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.enumeration(Collections.singletonList(BEARER_TOKEN_HEADER)));
		when(mockOidcManager.validateAccessToken(anyString())).thenReturn(new ValidatedAccessToken(""+userId, IdentityProviderName.ORCID));
		when(mockRealmDao.getRealmForAnonymousPrincipal(""+userId)).thenReturn(Optional.empty()); // userId is not anonymous

		// call under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);

		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());

		HttpServletRequest modRequest = (HttpServletRequest) requestCaptor.getValue();
		// lookups in either case see only the values set by the filter
		assertEquals(""+userId, modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals(""+userId, modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM.toUpperCase()));
		assertEquals("false", modRequest.getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
		assertEquals("false", modRequest.getParameter(AuthorizationConstants.ANONYMOUS_PARAM.toUpperCase()));
		// other parameters pass through untouched
		assertEquals("10", modRequest.getParameter("limit"));
		assertEquals(3, modRequest.getParameterMap().size());
	}

	@Test
	public void testFilter_invalid_AccessToken() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(BEARER_TOKEN_HEADER);
		when(mockHttpResponse.getWriter()).thenReturn(mockPrintWriter);

		OAuthErrorCode code = OAuthErrorCode.invalid_token;
		String description = "The token is invalid.";
		doThrow(new OAuthUnauthenticatedException(code, description)).when(mockOidcManager).validateAccessToken(BEARER_TOKEN);

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockOidcManager).validateAccessToken(BEARER_TOKEN);
		verify(mockFilterChain, never()).doFilter((ServletRequest)any(), (ServletResponse)any());
		verify(mockHttpResponse).setStatus(401);
		verify(mockHttpResponse).setContentType("application/json");
		verify(mockPrintWriter).println("{\"concreteType\":\"org.sagebionetworks.repo.model.ErrorResponse\",\"reason\":\"" + code.name() + ". " + description + "\",\"error\":\"" + code.name() + "\",\"error_description\":\"" + description + "\"}");
	}

	@Test
	public void testFilter_no_Credentials() throws Exception {
		when(mockHttpRequest.getHeader(AuthorizationConstants.SESSION_TOKEN_PARAM)).thenReturn(null);
		when(mockHttpRequest.getHeader(AuthorizationConstants.AUTHORIZATION_HEADER_NAME)).thenReturn(null);
		when(mockHttpRequest.getHeaderNames()).thenReturn(Collections.enumeration(HEADER_NAMES));
		when(mockHttpRequest.getHeaders("Authorization")).thenReturn(Collections.emptyEnumeration());

		// method under test
		filter.doFilter(mockHttpRequest, mockHttpResponse, mockFilterChain);
		
		verify(mockFilterChain).doFilter(requestCaptor.capture(), (ServletResponse)any());
		verify(mockOidcManager, never()).validateAccessToken(BEARER_TOKEN);
		
		assertEquals("273950", requestCaptor.getValue().getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertEquals("true", requestCaptor.getValue().getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
		assertNull(requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHORIZATION_HEADER_NAME));
		assertNull(requestCaptor.getValue().getHeader(AuthorizationConstants.SYNAPSE_AUTHENTICATION_METHOD_HEADER_NAME));
	}


}
