package org.sagebionetworks.repo.model.dbo.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import org.sagebionetworks.repo.model.UserGroup;
import org.sagebionetworks.repo.model.UserGroupDAO;
import org.sagebionetworks.repo.model.auth.OAuthClientDao;
import org.sagebionetworks.repo.model.auth.SectorIdentifier;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:jdomodels-test-context.xml" })
class TaskExecutorDaoAutowireTest {

	@Autowired
	private TaskExecutorDao dao;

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
		// Deleting a client cascades to its registration
		clientIds.forEach(oauthClientDao::deleteOAuthClient);
		oauthClientDao.deleteSectorIdentifer(sectorIdentifierUri);
		userGroupDao.delete(userId.toString());
	}

	private String createClient() {
		OAuthClient client = new OAuthClient()
				.setClient_name("executor client " + UUID.randomUUID())
				.setCreatedBy(userId.toString())
				.setSector_identifier(sectorIdentifierUri)
				.setSector_identifier_uri("https://client.uri.com/path/to/json/file")
				.setVerified(true)
				.setEtag(UUID.randomUUID().toString());
		String clientId = oauthClientDao.createOAuthClient(client).getClient_id();
		clientIds.add(clientId);
		return clientId;
	}

	private static TaskExecutorRegistration newRegistration(String clientId) {
		return new TaskExecutorRegistration()
				.setExecutorId("executor-" + UUID.randomUUID())
				.setOauthClientId(clientId)
				.setEndpointUrl("https://abc123.execute-api.us-east-1.amazonaws.com/invoke")
				.setScopes(List.of(OAuthScope.view, OAuthScope.download, OAuthScope.modify))
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()))
				.setDescription("Registers a contributor's batch");
	}

	@Test
	void testCreateWithEndpointUrl() {
		TaskExecutorRegistration registration = newRegistration(clientOne);

		// call under test
		TaskExecutorRegistration created = dao.create(userId, registration);

		assertNotNull(created.getCreatedOn());
		assertEquals(created.getCreatedOn(), created.getModifiedOn());
		TaskExecutorRegistration expected = newRegistration(clientOne)
				.setExecutorId(registration.getExecutorId())
				.setCreatedBy(userId.toString())
				.setCreatedOn(created.getCreatedOn())
				.setModifiedOn(created.getModifiedOn());
		assertEquals(expected, created);
		assertEquals(Optional.of(created), dao.get(registration.getExecutorId()));
	}

	@Test
	void testCreateWithDuplicateExecutorId() {
		TaskExecutorRegistration existing = dao.create(userId, newRegistration(clientOne));
		TaskExecutorRegistration duplicate = newRegistration(clientTwo).setExecutorId(existing.getExecutorId());

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			dao.create(userId, duplicate);
		}).getMessage();

		assertEquals("An executor with ID '" + existing.getExecutorId() + "' already exists.", message);
		assertEquals(Optional.of(existing), dao.get(existing.getExecutorId()));
	}

	@Test
	void testCreateWithDuplicateClient() {
		TaskExecutorRegistration existing = dao.create(userId, newRegistration(clientOne));
		TaskExecutorRegistration duplicate = newRegistration(clientOne);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			dao.create(userId, duplicate);
		}).getMessage();

		assertEquals("The OAuth client " + clientOne + " is already registered as an executor.", message);
		assertEquals(Optional.empty(), dao.get(duplicate.getExecutorId()));
		assertEquals(Optional.of(existing), dao.get(existing.getExecutorId()));
	}

	@Test
	void testGetWithNonExistentExecutorId() {
		// call under test
		assertEquals(Optional.empty(), dao.get("executor-" + UUID.randomUUID()));
	}

	@Test
	void testListWithPageBoundary() {
		// A shared random prefix keeps these registrations next to each other among any others in the table
		String prefix = "executor-" + UUID.randomUUID();
		TaskExecutorRegistration second = dao.create(userId, newRegistration(clientOne).setExecutorId(prefix + "-b"));
		TaskExecutorRegistration third = dao.create(userId, newRegistration(clientTwo).setExecutorId(prefix + "-c")
				.setDescription("Runs a pipeline on Cirro"));
		TaskExecutorRegistration first = dao.create(userId, newRegistration(createClient()).setExecutorId(prefix + "-a")
				.setScopes(List.of(OAuthScope.view)));
		long offset = dao.list(1000, 0).indexOf(first);

		// call under test
		List<TaskExecutorRegistration> firstPage = dao.list(2, offset);
		List<TaskExecutorRegistration> secondPage = dao.list(2, offset + 2);

		assertEquals(List.of(first, second), firstPage);
		assertEquals(third, secondPage.get(0));
	}

	@Test
	void testIsExecutorClientWithRegisteredAndUnregisteredClients() {
		dao.create(userId, newRegistration(clientOne));

		// call under test
		assertTrue(dao.isExecutorClient(clientOne));
		assertFalse(dao.isExecutorClient(clientTwo));
	}

	@Transactional("txManager")
	@Test
	void testGetExecutorIdForShareWithRegisteredAndUnregisteredClients() {
		TaskExecutorRegistration created = dao.create(userId, newRegistration(clientOne));

		// call under test
		assertEquals(Optional.of(created.getExecutorId()), dao.getExecutorIdForShare(clientOne));
		assertEquals(Optional.empty(), dao.getExecutorIdForShare(clientTwo));
	}

	@Test
	void testGetExecutorIdForShareWithoutTransaction() {
		dao.create(userId, newRegistration(clientOne));

		assertThrows(IllegalTransactionStateException.class, () -> {
			// call under test
			dao.getExecutorIdForShare(clientOne);
		});
	}

	@Test
	void testUpdateWithImmutableFieldsChanged() {
		TaskExecutorRegistration created = dao.create(userId, newRegistration(clientOne));
		CirroLaunch launch = new CirroLaunch()
				.setCirroClientId("cirro-client")
				.setLoginUrl("https://cirro.bio/login")
				.setRedirectUri("https://cirro.bio/callback")
				.setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch")
				.setProjectId("cirro-project")
				.setPipelineId("cirro-pipeline");
		TaskExecutorRegistration toUpdate = new TaskExecutorRegistration()
				.setExecutorId(created.getExecutorId())
				.setOauthClientId(clientTwo)
				.setLaunch(launch)
				.setScopes(List.of(OAuthScope.view))
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName(), ExternalExecutionTaskProperties.class.getName()))
				.setDescription("Runs a pipeline on Cirro")
				.setCreatedBy("123")
				.setCreatedOn(new Date(0));

		// call under test
		TaskExecutorRegistration updated = dao.update(toUpdate);

		assertFalse(updated.getModifiedOn().before(created.getModifiedOn()));
		TaskExecutorRegistration expected = new TaskExecutorRegistration()
				.setExecutorId(created.getExecutorId())
				.setOauthClientId(clientOne)
				.setLaunch(launch)
				.setScopes(List.of(OAuthScope.view))
				.setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName(), ExternalExecutionTaskProperties.class.getName()))
				.setDescription("Runs a pipeline on Cirro")
				.setCreatedBy(userId.toString())
				.setCreatedOn(created.getCreatedOn())
				.setModifiedOn(updated.getModifiedOn());
		assertEquals(expected, updated);
		assertEquals(Optional.of(updated), dao.get(created.getExecutorId()));
	}

	@Test
	void testUpdateWithNonExistentExecutor() {
		TaskExecutorRegistration toUpdate = newRegistration(clientOne);

		assertThrows(NotFoundException.class, () -> {
			// call under test
			dao.update(toUpdate);
		});

		assertEquals(Optional.empty(), dao.get(toUpdate.getExecutorId()));
	}

	@Test
	void testDeleteWithExistingExecutor() {
		TaskExecutorRegistration created = dao.create(userId, newRegistration(clientOne));
		TaskExecutorRegistration other = dao.create(userId, newRegistration(clientTwo));

		// call under test
		dao.delete(created.getExecutorId());

		assertEquals(Optional.empty(), dao.get(created.getExecutorId()));
		assertEquals(Optional.of(other), dao.get(other.getExecutorId()));
	}

	@Test
	void testDeleteOAuthClientWithExecutor() {
		TaskExecutorRegistration created = dao.create(userId, newRegistration(clientOne));
		TaskExecutorRegistration other = dao.create(userId, newRegistration(clientTwo));

		// call under test
		oauthClientDao.deleteOAuthClient(clientOne);

		assertEquals(Optional.empty(), dao.get(created.getExecutorId()));
		assertEquals(Optional.of(other), dao.get(other.getExecutorId()));
	}

}
