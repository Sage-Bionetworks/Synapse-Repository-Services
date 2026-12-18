package org.sagebionetworks.repo.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.sagebionetworks.repo.model.auth.CallersContext;

/**
 * Provides both binding and retrieval of what the access token of the current thread's request says about the
 * principal it authenticated: the identity provider that authenticated them, and the client, if any, acting for them.
 *
 * The context is read from the access token at the start of a web service request and bound to the thread local
 * under the id of the principal the token authenticated, from where {@link UserInfo} picks it up as it is
 * constructed. A request may build a UserInfo for principals other than its caller, and since nothing authenticated
 * those principals in this request, they have no context. It is likewise absent for a request that nothing
 * authenticated, and for work that does not arise from a request at all.
 */
public class CallersContextThreadLocal {

	// Each thread starts with no bindings.
	private static final ThreadLocal<Map<Long, CallersContext>> callersContextThreadLocal = ThreadLocal.withInitial(HashMap::new);

	/**
	 * The context that the access token of the current thread's request gives the given principal.
	 *
	 * @return {@link Optional#empty()} if nothing authenticated the given principal in this thread's request.
	 */
	public static Optional<CallersContext> get(Long principalId) {
		return Optional.ofNullable(callersContextThreadLocal.get().get(principalId));
	}

	/**
	 * Bind the context of the principal an access token authenticated to the calling thread.
	 */
	public static void set(Long principalId, CallersContext context) {
		callersContextThreadLocal.get().put(principalId, context);
	}

	/**
	 * Clear every context bound to the calling thread.
	 */
	public static void clear() {
		callersContextThreadLocal.remove();
	}

}
