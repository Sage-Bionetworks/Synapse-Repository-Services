package org.sagebionetworks.repo.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;

public class CallersContextThreadLocalTest {

	private static final Long CALLER_ID = 123L;
	private static final Long OTHER_PRINCIPAL_ID = 456L;
	private static final CallersContext ORCID_CONTEXT = new CallersContext().setIdentityProvider(IdentityProviderName.ORCID);
	private static final CallersContext DELEGATED_CONTEXT = new CallersContext().setActorClientId("789").setTaskId(9L).setTaskRunId(10L);

	@AfterEach
	public void after() {
		CallersContextThreadLocal.clear();
	}

	@Test
	public void testGetWithNoBinding() {
		// call under test
		assertEquals(Optional.empty(), CallersContextThreadLocal.get(CALLER_ID));
	}

	@Test
	public void testGetWithBindingForPrincipal() {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		assertEquals(Optional.of(ORCID_CONTEXT), CallersContextThreadLocal.get(CALLER_ID));
	}

	@Test
	public void testGetWithBindingForOtherPrincipal() {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		assertEquals(Optional.empty(), CallersContextThreadLocal.get(OTHER_PRINCIPAL_ID));
	}

	@Test
	public void testGetWithNullPrincipalId() {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		assertEquals(Optional.empty(), CallersContextThreadLocal.get(null));
	}

	@Test
	public void testSetWithExistingBinding() {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		CallersContextThreadLocal.set(CALLER_ID, DELEGATED_CONTEXT);

		assertEquals(Optional.of(DELEGATED_CONTEXT), CallersContextThreadLocal.get(CALLER_ID));
	}

	@Test
	public void testClear() {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		CallersContextThreadLocal.clear();

		assertEquals(Optional.empty(), CallersContextThreadLocal.get(CALLER_ID));
	}

	@Test
	public void testGetWithBindingOnAnotherThread() throws Exception {
		CallersContextThreadLocal.set(CALLER_ID, ORCID_CONTEXT);

		// call under test
		Optional<CallersContext> onOtherThread = CompletableFuture
				.supplyAsync(() -> CallersContextThreadLocal.get(CALLER_ID)).get();

		assertEquals(Optional.empty(), onOtherThread);
	}
}
