package org.sagebionetworks.repo.model.dbo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.UserGroup;
import org.sagebionetworks.repo.model.UserGroupDAO;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.SectorIdentifier;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:jdomodels-test-context.xml" })
class OAuthClientTokenExchangePolicyDaoAutowireTest {

	@Autowired
	private OAuthClientTokenExchangePolicyDao dao;

	@Autowired
	private OAuthClientDao oauthClientDao;

	@Autowired
	private UserGroupDAO userGroupDao;

	private Long userId;
	private String sectorIdentifierUri;
	private List<String> clientIds;
	private String clientOne;
	private String clientTwo;

	@BeforeEach
	void before() {
		UserGroup user = new UserGroup();
		user.setIsIndividual(true);
		user.setCreationDate(new Date());
		user.setRealmId(AuthorizationConstants.DEFAULT_REALM_ID);
		userId = userGroupDao.create(user);

		sectorIdentifierUri = "https://" + UUID.randomUUID() + ".org";
		SectorIdentifier sectorIdentifier = new SectorIdentifier();
		sectorIdentifier.setSectorIdentifierUri(sectorIdentifierUri);
		sectorIdentifier.setSecret(UUID.randomUUID().toString());
		sectorIdentifier.setCreatedBy(userId);
		sectorIdentifier.setCreatedOn(new Date().getTime());
		oauthClientDao.createSectorIdentifier(sectorIdentifier);

		clientIds = new ArrayList<>();
		clientOne = createClient();
		clientTwo = createClient();
	}

	@AfterEach
	void after() {
		// Deleting a client cascades to its policy
		clientIds.forEach(oauthClientDao::deleteOAuthClient);
		oauthClientDao.deleteSectorIdentifer(sectorIdentifierUri);
		userGroupDao.delete(userId.toString());
	}

	private String createClient() {
		OAuthClient client = new OAuthClient()
				.setClient_name("exchange policy client " + UUID.randomUUID())
				.setCreatedBy(userId.toString())
				.setSector_identifier(sectorIdentifierUri)
				.setSector_identifier_uri("https://client.uri.com/path/to/json/file")
				.setVerified(true)
				.setEtag(UUID.randomUUID().toString());
		String clientId = oauthClientDao.createOAuthClient(client).getClient_id();
		clientIds.add(clientId);
		return clientId;
	}

	private static OAuthClientTokenExchangePolicy newPolicy(String clientId) {
		return new OAuthClientTokenExchangePolicy()
				.setClientId(clientId)
				.setMaxScopes(List.of(OAuthScope.view, OAuthScope.download))
				.setSubjectTokenLifetimeSeconds(3600L)
				.setAccessTokenLifetimeSeconds(3600L)
				.setAllowRefresh(true)
				.setMaxDelegationLifetimeSeconds(1_209_600L)
				.setAllowExecutionConsent(true);
	}

	private static OAuthClientTokenExchangePolicy replacement(String clientId) {
		return new OAuthClientTokenExchangePolicy()
				.setClientId(clientId)
				.setMaxScopes(List.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify))
				.setSubjectTokenLifetimeSeconds(300L)
				.setAccessTokenLifetimeSeconds(600L)
				.setAllowRefresh(false)
				.setMaxDelegationLifetimeSeconds(600L)
				.setAllowExecutionConsent(false);
	}

	@Test
	void testPutWithNewPolicy() {
		// call under test
		OAuthClientTokenExchangePolicy created = dao.put(userId, newPolicy(clientOne));

		assertNotNull(created.getEtag());
		assertNotNull(created.getModifiedOn());
		OAuthClientTokenExchangePolicy expected = newPolicy(clientOne)
				.setEtag(created.getEtag())
				.setModifiedOn(created.getModifiedOn())
				.setModifiedBy(userId.toString());
		assertEquals(expected, created);
		assertEquals(Optional.of(created), dao.get(clientOne));
		assertEquals(Optional.empty(), dao.get(clientTwo));
	}

	@Test
	void testPutWithExistingPolicy() {
		OAuthClientTokenExchangePolicy created = dao.put(userId, newPolicy(clientOne));
		OAuthClientTokenExchangePolicy other = dao.put(userId, newPolicy(clientTwo));
		OAuthClientTokenExchangePolicy replacement = replacement(clientOne).setEtag(created.getEtag());

		// call under test
		OAuthClientTokenExchangePolicy replaced = dao.put(userId, replacement);

		assertNotEquals(created.getEtag(), replaced.getEtag());
		assertFalse(replaced.getModifiedOn().before(created.getModifiedOn()));
		OAuthClientTokenExchangePolicy expected = replacement(clientOne)
				.setEtag(replaced.getEtag())
				.setModifiedOn(replaced.getModifiedOn())
				.setModifiedBy(userId.toString());
		assertEquals(expected, replaced);
		assertEquals(Optional.of(replaced), dao.get(clientOne));
		assertEquals(Optional.of(other), dao.get(clientTwo));
	}

	@Test
	void testPutWithStaleEtag() {
		OAuthClientTokenExchangePolicy created = dao.put(userId, newPolicy(clientOne));
		dao.put(userId, replacement(clientOne).setEtag(created.getEtag()));
		OAuthClientTokenExchangePolicy current = dao.get(clientOne).get();

		String message = assertThrows(ConflictingUpdateException.class, () -> {
			// call under test
			dao.put(userId, newPolicy(clientOne).setEtag(created.getEtag()));
		}).getMessage();

		assertEquals("The exchange policy of the OAuth client " + clientOne
				+ " was changed or deleted since you last fetched it; fetch it again and reapply your changes.", message);
		assertEquals(Optional.of(current), dao.get(clientOne));
	}

	@Test
	void testPutWithNoEtagAndExistingPolicy() {
		OAuthClientTokenExchangePolicy created = dao.put(userId, newPolicy(clientOne));

		String message = assertThrows(ConflictingUpdateException.class, () -> {
			// call under test
			dao.put(userId, replacement(clientOne));
		}).getMessage();

		assertEquals("The OAuth client " + clientOne + " already has an exchange policy; replace it with its current etag.", message);
		assertEquals(Optional.of(created), dao.get(clientOne));
	}

	@Test
	void testPutWithEtagAndNoPolicy() {
		assertThrows(ConflictingUpdateException.class, () -> {
			// call under test
			dao.put(userId, newPolicy(clientOne).setEtag(UUID.randomUUID().toString()));
		});

		assertEquals(Optional.empty(), dao.get(clientOne));
	}

	@Transactional("txManager")
	@Test
	void testGetForShareWithPolicyAndNoPolicy() {
		OAuthClientTokenExchangePolicy created = dao.put(userId, newPolicy(clientOne));

		// call under test
		assertEquals(Optional.of(created), dao.getForShare(clientOne));
		assertEquals(Optional.empty(), dao.getForShare(clientTwo));
	}

	@Test
	void testGetForShareWithoutTransaction() {
		dao.put(userId, newPolicy(clientOne));

		assertThrows(IllegalTransactionStateException.class, () -> {
			// call under test
			dao.getForShare(clientOne);
		});
	}

	@Test
	void testDeleteWithTwoPolicies() {
		dao.put(userId, newPolicy(clientOne));
		OAuthClientTokenExchangePolicy other = dao.put(userId, newPolicy(clientTwo));

		// call under test
		dao.delete(clientOne);

		assertEquals(Optional.empty(), dao.get(clientOne));
		assertEquals(Optional.of(other), dao.get(clientTwo));
	}

	@Test
	void testDeleteWithNoPolicy() {
		// call under test
		dao.delete(clientOne);

		assertEquals(Optional.empty(), dao.get(clientOne));
	}

	@Test
	void testDeleteOAuthClientWithPolicy() {
		dao.put(userId, newPolicy(clientOne));
		OAuthClientTokenExchangePolicy other = dao.put(userId, newPolicy(clientTwo));

		// call under test
		oauthClientDao.deleteOAuthClient(clientOne);

		assertEquals(Optional.empty(), dao.get(clientOne));
		assertEquals(Optional.of(other), dao.get(clientTwo));
	}

}
