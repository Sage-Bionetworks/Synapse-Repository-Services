package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.client.AsynchJobType;
import org.sagebionetworks.client.SynapseAdminClient;
import org.sagebionetworks.client.SynapseClient;
import org.sagebionetworks.client.SynapseClientImpl;
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseForbiddenException;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AccessApproval;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.Folder;
import org.sagebionetworks.repo.model.ManagedACTAccessRequirement;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.RestrictableObjectDescriptor;
import org.sagebionetworks.repo.model.RestrictableObjectType;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.execution.CirroLaunch;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.download.ActionRequiredCount;
import org.sagebionetworks.repo.model.download.ActionRequiredRequest;
import org.sagebionetworks.repo.model.download.ActionRequiredResponse;
import org.sagebionetworks.repo.model.download.AddBatchOfFilesToDownloadListRequest;
import org.sagebionetworks.repo.model.download.DownloadListItem;
import org.sagebionetworks.repo.model.download.DownloadListQueryRequest;
import org.sagebionetworks.repo.model.download.DownloadListQueryResponse;
import org.sagebionetworks.repo.model.download.DownloadViaDelegatedClient;
import org.sagebionetworks.repo.model.entity.IdAndVersion;
import org.sagebionetworks.repo.model.file.CloudProviderFileHandleInterface;
import org.sagebionetworks.repo.model.file.FileHandleAssociateType;
import org.sagebionetworks.repo.model.file.FileHandleAssociation;
import org.sagebionetworks.repo.model.file.UploadType;
import org.sagebionetworks.repo.model.oauth.OAuthClient;
import org.sagebionetworks.repo.model.oauth.OAuthClientIdAndSecret;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.model.oauth.OIDCTokenResponse;
import org.sagebionetworks.repo.model.project.S3StorageLocationSetting;

import com.sun.net.httpserver.HttpServer;

/**
 * A delegated client access requirement lets its data be downloaded only by a run of one of the listed executors,
 * acting for an approved user, never by the user directly.
 */
@ExtendWith(ITTestExtension.class)
public class ITDelegatedClientAccessRequirementTest {

	private static final long MAX_WAIT_MS = 60_000L;

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient dataManager;

	private HttpServer executorServer;
	private BlockingQueue<String> launches;
	private Project project;
	private Long accessRequirementId;
	private String fileHandleId;
	private final List<String> executorsToDelete = new ArrayList<>();
	private final List<String> clientsToDelete = new ArrayList<>();

	public ITDelegatedClientAccessRequirementTest(SynapseAdminClient adminSynapse, SynapseClient dataManager) {
		this.adminSynapse = adminSynapse;
		this.dataManager = dataManager;
	}

	@BeforeEach
	public void before() throws Exception {
		launches = new LinkedBlockingQueue<>();
		executorServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		executorServer.createContext("/launch", exchange -> {
			launches.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			exchange.sendResponseHeaders(202, -1);
			exchange.close();
		});
		executorServer.start();
	}

	@AfterEach
	public void after() {
		executorServer.stop(0);
		try {
			if (project != null) {
				dataManager.deleteEntity(project, true);
			}
			if (fileHandleId != null) {
				dataManager.deleteFileHandle(fileHandleId);
			}
			if (accessRequirementId != null) {
				adminSynapse.deleteAccessRequirement(accessRequirementId);
			}
		} catch (SynapseException e) {
			// best effort
		}
		for (String executorId : executorsToDelete) {
			try {
				adminSynapse.deleteTaskExecutor(executorId);
			} catch (SynapseException e) {
				// best effort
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

	@Test
	public void testDownloadWithDelegatedClientAccessRequirement() throws Exception {
		Long dataManagerId = Long.valueOf(dataManager.getMyProfile().getOwnerId());

		OAuthClient cirroClient = dataManager.createOAuthClient(new OAuthClient().setClient_name("cirro executor")
				.setRedirect_uris(List.of("https://executor.example.org/callback")));
		clientsToDelete.add(cirroClient.getClient_id());
		cirroClient = adminSynapse.updateOAuthClientVerifiedStatus(cirroClient.getClient_id(), cirroClient.getEtag(), true);
		OAuthClientIdAndSecret cirroSecret = dataManager.createOAuthClientSecret(cirroClient.getClient_id());
		// The client's exchange policy holds its scopes, and registering it as an executor needs the policy
		adminSynapse.putOAuthClientTokenExchangePolicy(cirroClient.getClient_id(), new OAuthClientTokenExchangePolicy()
				.setMaxScopes(List.of(OAuthScope.view, OAuthScope.modify, OAuthScope.download))
				.setSubjectTokenLifetimeSeconds(900L)
				.setAccessTokenLifetimeSeconds(1800L)
				.setAllowRefresh(false)
				.setMaxDelegationLifetimeSeconds(1800L)
				.setAllowExecutionConsent(true));
		String cirroId = "it-cirro-" + UUID.randomUUID();
		executorsToDelete.add(cirroId);
		adminSynapse.createTaskExecutor(new TaskExecutorRegistration()
				.setExecutorId(cirroId)
				.setOauthClientId(cirroClient.getClient_id())
				.setLaunch(new CirroLaunch().setLaunchUrl("http://localhost:" + executorServer.getAddress().getPort() + "/launch")
						.setPipelineId("qc-pipeline"))
				.setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName())));

		// The data manager owns the project and created the file, in storage that serves its files only through an entity
		project = dataManager.createEntity(new Project().setName("ITDelegatedClientAccessRequirementTest" + UUID.randomUUID()));
		Folder data = dataManager.createEntity(new Folder().setName("data").setParentId(project.getId()));
		S3StorageLocationSetting storage = new S3StorageLocationSetting();
		storage.setUploadType(UploadType.S3);
		storage.setRequireEntityAuthorization(true);
		storage = dataManager.createStorageLocationSetting(storage);
		byte[] content = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);
		CloudProviderFileHandleInterface fileHandle = dataManager.multipartUpload(new ByteArrayInputStream(content),
				(long) content.length, "data.csv", "text/csv", storage.getStorageLocationId(), false, false);
		fileHandleId = fileHandle.getId();
		FileEntity file = dataManager.createEntity(new FileEntity().setName("data.csv").setParentId(data.getId())
				.setDataFileHandleId(fileHandleId));
		FileHandleAssociation association = new FileHandleAssociation().setFileHandleId(fileHandleId)
				.setAssociateObjectId(IdAndVersion.parse(file.getId()).getId().toString())
				.setAssociateObjectType(FileHandleAssociateType.FileEntity);

		// call under test - ACT sets the delegated clients with the ordinary access requirement API
		ManagedACTAccessRequirement accessRequirement = adminSynapse.createAccessRequirement(new ManagedACTAccessRequirement()
				.setAccessType(ACCESS_TYPE.DOWNLOAD)
				.setDelegatedClientIds(List.of(cirroClient.getClient_id()))
				.setSubjectIds(List.of(new RestrictableObjectDescriptor().setId(data.getId()).setType(RestrictableObjectType.ENTITY))));
		accessRequirementId = accessRequirement.getId();
		assertEquals(List.of(cirroClient.getClient_id()), accessRequirement.getDelegatedClientIds());
		adminSynapse.createAccessApproval(new AccessApproval().setRequirementId(accessRequirementId)
				.setAccessorId(dataManagerId.toString()));

		// call under test - the approved data manager's own session is refused, through the entity and by the file handle
		String message = assertThrows(SynapseForbiddenException.class, () -> dataManager.getFileURL(association)).getMessage();
		assertEquals(AuthorizationConstants.ERR_MSG_DELEGATED_CLIENT_NOT_ACCEPTED, message);
		assertThrows(SynapseForbiddenException.class, () -> dataManager.getFileHandleTemporaryUrl(fileHandleId));
		// call under test - nor can the data manager make the file the data file of an entity outside the requirement
		assertThrows(SynapseForbiddenException.class, () -> dataManager.createEntity(new FileEntity().setName("elsewhere.csv")
				.setParentId(project.getId()).setDataFileHandleId(fileHandleId)));

		// call under test - the download list tells the data manager to download through an accepted client
		dataManager.addFilesToDownloadList(new AddBatchOfFilesToDownloadListRequest()
				.setBatchToAdd(List.of(new DownloadListItem().setFileEntityId(file.getId()))));
		Long expectedAccessRequirementId = accessRequirementId;
		String expectedClientId = cirroClient.getClient_id();
		AsyncJobHelper.assertAysncJobResult(dataManager, AsynchJobType.QueryDownloadList,
				new DownloadListQueryRequest().setRequestDetails(new ActionRequiredRequest()),
				(DownloadListQueryResponse response) -> {
					assertEquals(new ActionRequiredResponse().setPage(List.of(new ActionRequiredCount().setCount(1L)
							.setAction(new DownloadViaDelegatedClient().setAccessRequirementId(expectedAccessRequirementId)
									.setDelegatedClientIds(List.of(expectedClientId))))),
							response.getResponseDetails());
				}, MAX_WAIT_MS);

		// A run of the Cirro executor acts for the data manager
		Long taskId = dataManager.createCurationTask(new CurationTask()
				.setProjectId(project.getId())
				.setDataType("manual:qc")
				.setTaskProperties(new ExternalExecutionTaskProperties().setExecutorId(cirroId).setRunAsPrincipalId(dataManagerId)))
				.getTaskId();
		dataManager.startTaskRun(taskId);
		String launch = launches.poll(MAX_WAIT_MS, TimeUnit.MILLISECONDS);
		assertNotNull(launch, "The executor was not launched within " + MAX_WAIT_MS + " ms");
		SynapseClient cirroExecutor = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(cirroExecutor);
		cirroExecutor.setBasicAuthorizationCredentials(cirroSecret.getClient_id(), cirroSecret.getClient_secret());
		OIDCTokenResponse runTokens = cirroExecutor.getTokenResponseWithTokenExchange(new JSONObject(launch).getString("subjectToken"));
		cirroExecutor.removeAuthorizationHeader();
		cirroExecutor.setBearerAuthorizationToken(runTokens.getAccess_token());

		// call under test - the run's delegated access token gets the file
		assertNotNull(cirroExecutor.getFileURL(association));
	}
}
