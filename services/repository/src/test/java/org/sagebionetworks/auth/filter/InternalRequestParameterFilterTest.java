package org.sagebionetworks.auth.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.AuthorizationConstants;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@ExtendWith(MockitoExtension.class)
public class InternalRequestParameterFilterTest {

	@Mock
	private HttpServletRequest mockRequest;

	@Mock
	private HttpServletResponse mockResponse;

	@Mock
	private FilterChain mockFilterChain;

	private InternalRequestParameterFilter filter;

	private Map<String, String[]> requestParams;

	@BeforeEach
	public void before() {
		filter = new InternalRequestParameterFilter();
		requestParams = new HashMap<String, String[]>();
		requestParams.put("limit", new String[] {"10"});
		requestParams.put("offset", new String[] {"20"});
	}

	@Test
	public void testDoFilterWithForgedInternalParameters() throws Exception {
		// user is trying to 'sneak in' a validated userId and anonymous flag, varying the case
		requestParams.put(AuthorizationConstants.USER_ID_PARAM, new String[] {"101010101"});
		requestParams.put(AuthorizationConstants.USER_ID_PARAM.toUpperCase(), new String[] {"202020202"});
		requestParams.put("Anonymous", new String[] {"true"});
		when(mockRequest.getParameterMap()).thenReturn(requestParams);

		// call under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);

		ArgumentCaptor<HttpServletRequest> requestCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), any(ServletResponse.class));
		HttpServletRequest modRequest = requestCaptor.getValue();
		assertNull(modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM));
		assertNull(modRequest.getParameter(AuthorizationConstants.USER_ID_PARAM.toUpperCase()));
		assertNull(modRequest.getParameter(AuthorizationConstants.ANONYMOUS_PARAM));
		assertEquals("10", modRequest.getParameter("limit"));
		assertEquals("20", modRequest.getParameter("offset"));
		assertEquals(2, modRequest.getParameterMap().size());
	}

	@Test
	public void testDoFilterWithNoInternalParameters() throws Exception {
		when(mockRequest.getParameterMap()).thenReturn(requestParams);

		// call under test
		filter.doFilter(mockRequest, mockResponse, mockFilterChain);

		// the request passes through unwrapped
		ArgumentCaptor<ServletRequest> requestCaptor = ArgumentCaptor.forClass(ServletRequest.class);
		verify(mockFilterChain).doFilter(requestCaptor.capture(), any(ServletResponse.class));
		assertSame(mockRequest, requestCaptor.getValue());
		verify(mockRequest, never()).getParameter(any(String.class));
	}
}
