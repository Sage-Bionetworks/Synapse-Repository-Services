package org.sagebionetworks.repo.model;

import java.util.Optional;

/**
 * Provides both binding and retrieval of the W3C traceparent of the current thread's web service request.
 *
 * The traceparent is taken from the request's traceparent header at the start of the request and bound to the thread
 * local, from where {@link UserInfo} picks it up as it is constructed, as it does the session ID.
 */
public class TraceParentThreadLocal {

	// The default initial value will be null for each thread.
	private static final ThreadLocal<String> traceParentThreadLocal = new ThreadLocal<String>();

	/**
	 * Get the traceparent bound to the current thread.
	 *
	 * @return {@link Optional#empty()} if the thread does not have a traceparent.
	 */
	public static Optional<String> getThreadsTraceParent() {
		return Optional.ofNullable(traceParentThreadLocal.get());
	}

	/**
	 * Bind the traceparent of the current thread's request to the thread.
	 */
	public static void setThreadsTraceParent(String traceparent) {
		traceParentThreadLocal.set(traceparent);
	}

	/**
	 * Clear the traceparent for the calling thread.
	 */
	public static void clearThreadsTraceParent() {
		traceParentThreadLocal.remove();
	}

}
