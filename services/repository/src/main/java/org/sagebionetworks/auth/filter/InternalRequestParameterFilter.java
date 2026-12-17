package org.sagebionetworks.auth.filter;

import java.io.IOException;
import java.util.Map;

import org.sagebionetworks.auth.HttpAuthUtil;
import org.sagebionetworks.authutil.ModHttpServletRequest;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Discards, from every request, the request parameters Synapse uses internally to carry a caller's
 * authenticated identity (see {@link HttpAuthUtil#INTERNAL_REQUEST_PARAMETERS_LOWER_CASE}). Running ahead
 * of the authentication filters on all paths guarantees that any internal parameter seen downstream was set
 * by a filter, including on paths no authentication filter covers.
 */
public class InternalRequestParameterFilter implements Filter {

	@Override
	public void init(FilterConfig filterConfig) throws ServletException {
		// nothing to do
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		HttpServletRequest httpRequest = (HttpServletRequest) request;
		Map<String, String[]> filteredParams = HttpAuthUtil.filterInternalRequestParameters(httpRequest);
		// Only wrap when something was discarded: ModHttpServletRequest lower cases parameter names, which
		// requests carrying no internal parameter should not be subjected to.
		if (filteredParams.size() == httpRequest.getParameterMap().size()) {
			chain.doFilter(request, response);
			return;
		}
		// null headers keeps the request's own headers
		chain.doFilter(new ModHttpServletRequest(httpRequest, null, filteredParams), response);
	}

	@Override
	public void destroy() {
		// nothing to do
	}
}
