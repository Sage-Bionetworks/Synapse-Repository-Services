package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.client.SynapseAdminClient;
import org.sagebionetworks.client.SynapseClient;
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseNotFoundException;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.metadata.FileBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.curation.metadata.RecordBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthScope;

/**
 * Registers the executors that run curation tasks, and reads, updates and deletes their registrations.
 */
@ExtendWith(ITTestExtension.class)
public class ITCurationTaskRunTest {

	private static final List<OAuthScope> EXECUTOR_SCOPES = List.of(OAuthScope.view, OAuthScope.modify, OAuthScope.download);

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient dataManager;

	private final List<String> executorsToDelete = new ArrayList<>();
	private final List<String> clientsToDelete = new ArrayList<>();

	public ITCurationTaskRunTest(SynapseAdminClient adminSynapse, SynapseClient dataManager) {
		this.adminSynapse = adminSynapse;
		this.dataManager = dataManager;
	}

	@AfterEach
	public void after() throws Exception {
		for (String executorId : executorsToDelete) {
			try {
				adminSynapse.deleteTaskExecutor(executorId);
			} catch (SynapseException e) {
				// already deleted
			}
		}
		for (String clientId : clientsToDelete) {
			try {
				dataManager.deleteOAuthClient(clientId);
			} catch (SynapseException e) {
				// best effort
			}
		}
	}

	private OAuthClient createVerifiedClient(String name) throws SynapseException {
		OAuthClient client = dataManager.createOAuthClient(new OAuthClient().setClient_name(name)
				.setRedirect_uris(List.of("https://executor.example.org/callback")));
		clientsToDelete.add(client.getClient_id());
		return adminSynapse.updateOAuthClientVerifiedStatus(client.getClient_id(), client.getEtag(), true);
	}

	@Test
	public void testCRUDWithTaskExecutor() throws Exception {
		OAuthClient intakeClient = createVerifiedClient("intake executor");
		OAuthClient cirroClient = createVerifiedClient("cirro executor");

		String intakeId = "it-intake-" + UUID.randomUUID();
		String cirroId = "it-cirro-" + UUID.randomUUID();
		executorsToDelete.add(intakeId);
		executorsToDelete.add(cirroId);

		// call under test - register both executors
		TaskExecutorRegistration intake = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(intakeId)
				.setOauthClientId(intakeClient.getClient_id())
				.setEndpointUrl("https://abc123.execute-api.us-east-1.amazonaws.com/invoke")
				.setScopes(EXECUTOR_SCOPES)
				.setSupportedTaskProperties(List.of(FileBasedMetadataTaskProperties.class.getName()))
				.setDescription("Registers a contributor's batch"));
		TaskExecutorRegistration cirro = adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(cirroId)
				.setOauthClientId(cirroClient.getClient_id())
				.setLaunch(new CirroLaunch().setLaunchUrl("https://xyz789.lambda-url.us-east-1.on.aws/launch").setPipelineId("qc-pipeline"))
				.setScopes(EXECUTOR_SCOPES)
				.setSupportedTaskProperties(List.of(RecordBasedMetadataTaskProperties.class.getName())));
		assertEquals(adminSynapse.getMyProfile().getOwnerId(), intake.getCreatedBy());

		// call under test - any authenticated user reads a registration
		assertEquals(cirro, dataManager.getTaskExecutor(cirroId));

		// call under test - update
		TaskExecutorRegistration updatedIntake = adminSynapse.updateTaskExecutor(intake.setDescription("Registers a batch and writes its report"));
		assertEquals("Registers a batch and writes its report", updatedIntake.getDescription());
		assertEquals(updatedIntake, dataManager.getTaskExecutor(intakeId));

		// call under test - delete
		adminSynapse.deleteTaskExecutor(intakeId);
		adminSynapse.deleteTaskExecutor(cirroId);
		assertThrows(SynapseNotFoundException.class, () -> dataManager.getTaskExecutor(intakeId));
	}
}
