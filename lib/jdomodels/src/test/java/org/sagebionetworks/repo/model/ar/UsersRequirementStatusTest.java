package org.sagebionetworks.repo.model.ar;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;

public class UsersRequirementStatusTest {

	@Test
	public void testIsIdentityProviderRequirementMetWithNoRestriction() {
		UsersRequirementStatus status = new UsersRequirementStatus().withIdentityProviders(null);

		// call under test
		assertTrue(status.isIdentityProviderRequirementMet(null));
		assertTrue(status.isIdentityProviderRequirementMet(IdentityProviderName.ORCID));
	}

	@Test
	public void testIsIdentityProviderRequirementMetWithMatchingProvider() {
		UsersRequirementStatus status = new UsersRequirementStatus()
				.withIdentityProviders(List.of(IdentityProviderName.SYNAPSE, IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		// call under test
		assertTrue(status.isIdentityProviderRequirementMet(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
	}

	@Test
	public void testIsIdentityProviderRequirementMetWithOtherProvider() {
		UsersRequirementStatus status = new UsersRequirementStatus()
				.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		// call under test
		assertFalse(status.isIdentityProviderRequirementMet(IdentityProviderName.ORCID));
	}

	@Test
	public void testIsIdentityProviderRequirementMetWithNoCallersProvider() {
		UsersRequirementStatus status = new UsersRequirementStatus()
				.withIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));

		// call under test
		assertFalse(status.isIdentityProviderRequirementMet(null));
	}

	@Test
	public void testIsDelegatedClientRequirementMetWithNoRestriction() {
		UsersRequirementStatus status = new UsersRequirementStatus().withDelegatedClientIds(null);

		assertFalse(status.hasDelegatedClientRequirement());
		// call under test
		assertTrue(status.isDelegatedClientRequirementMet(null));
		assertTrue(status.isDelegatedClientRequirementMet("1001"));
	}

	@Test
	public void testIsDelegatedClientRequirementMetWithEmptyList() {
		UsersRequirementStatus status = new UsersRequirementStatus().withDelegatedClientIds(List.of());

		assertFalse(status.hasDelegatedClientRequirement());
		// call under test
		assertTrue(status.isDelegatedClientRequirementMet(null));
	}

	@Test
	public void testIsDelegatedClientRequirementMetWithListedClient() {
		UsersRequirementStatus status = new UsersRequirementStatus().withDelegatedClientIds(List.of("1001", "1002"));

		assertTrue(status.hasDelegatedClientRequirement());
		// call under test
		assertTrue(status.isDelegatedClientRequirementMet("1002"));
	}

	@Test
	public void testIsDelegatedClientRequirementMetWithOtherClient() {
		UsersRequirementStatus status = new UsersRequirementStatus().withDelegatedClientIds(List.of("1001"));

		// call under test
		assertFalse(status.isDelegatedClientRequirementMet("1003"));
	}

	@Test
	public void testIsDelegatedClientRequirementMetWithNoActor() {
		// An immutable list throws when asked whether it contains null
		UsersRequirementStatus status = new UsersRequirementStatus().withDelegatedClientIds(List.of("1001"));

		// call under test
		assertFalse(status.isDelegatedClientRequirementMet(null));
	}
}
