package org.sagebionetworks.repo.manager.dataaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import org.json.JSONArray;
import org.json.JSONObject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.docusign.DocuSignClient;
import org.sagebionetworks.docusign.EnvelopeStatusResult;
import org.sagebionetworks.repo.manager.file.FileHandleAuthorizationManager;
import org.sagebionetworks.repo.model.AccessRequirementDAO;
import org.sagebionetworks.repo.model.educ.EDucSignatureStatus;
import org.sagebionetworks.repo.model.educ.EDucStatusEnum;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.JsonSchemaAccessRequirement;
import org.sagebionetworks.repo.model.ManagedACTAccessRequirement;
import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.TermsOfUseAccessRequirement;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.dataaccess.AccessType;
import org.sagebionetworks.repo.model.dataaccess.AccessorChange;
import org.sagebionetworks.repo.model.dataaccess.PrincipalInvestigator;
import org.sagebionetworks.repo.model.dataaccess.Renewal;
import org.sagebionetworks.repo.model.dataaccess.Request;
import org.sagebionetworks.repo.model.dataaccess.RequestInterface;
import org.sagebionetworks.repo.model.dataaccess.SigningOfficial;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestList;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestListRequest;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestStatusEnum;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestSummary;
import org.sagebionetworks.repo.model.dataaccess.SubmissionState;
import org.sagebionetworks.repo.model.dataaccess.schema.DataAccessRequestType;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestUserInfo;
import org.sagebionetworks.repo.model.schema.JsonSchemaConstants;

import com.docusign.esign.model.Envelope;
import com.docusign.esign.model.Recipients;
import com.docusign.esign.model.Signer;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestDAO;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.SubmissionDAO;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.schema.adapter.JSONObjectAdapter;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.JSONObjectAdapterImpl;

@ExtendWith(MockitoExtension.class)
public class RequestManagerImplTest {

	@Mock
	private AccessRequirementDAO mockAccessRequirementDao;
	@Mock
	private RequestDAO mockRequestDao;
	@Mock
	private SubmissionDAO mockSubmissionDao;
	@Mock
	private FileHandleAuthorizationManager mockFileHandleAuthorizationManager;
	@Mock
	private DocuSignClient mockDocuSignClient;
	@Mock
	private UserInfo mockUser;
	@Mock
	private ManagedACTAccessRequirement mockAccessRequirement;
	
	@InjectMocks
	private RequestManagerImpl manager;
	
	private String accessRequirementId;
	private String userId;
	private String researchProjectId;
	private String requestId;
	private Date createdOn;
	private Date modifiedOn;
	private String etag;
	private Request request;
	private Renewal renewal;
	private JSONObjectAdapter schemaData;


	@BeforeEach
	public void before() {
		userId = "1";
		accessRequirementId = "2";
		researchProjectId = "3";
		requestId = "4";
		createdOn = new Date();
		modifiedOn = new Date();
		etag = "etag";
		schemaData = adapter("{\"projectLead\":\"Dr. Lead\",\"institution\":{\"name\":\"Sage\"}}");
		request = createNewRequest();
		renewal = manager.createRenewalFromApprovedRequest(request);

	}

	private Request createNewRequest() {
		Request dto = new Request();
		dto.setId(requestId);
		dto.setCreatedBy(userId);
		dto.setCreatedOn(createdOn);
		dto.setModifiedBy(userId);
		dto.setModifiedOn(modifiedOn);
		dto.setEtag(etag);
		dto.setAccessRequirementId(accessRequirementId);
		dto.setResearchProjectId(researchProjectId);
		dto.setAccessorChanges(new LinkedList<AccessorChange>());
		return dto;
	}

	/**
	 * The request as stored once ACT approved its submission, which is how a request becomes a renewal
	 */
	private Renewal storedRenewal() {
		Renewal stored = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		stored.setEDucSignatureEnvelopeId(request.getEDucSignatureEnvelopeId());
		stored.setAccessRequirementVersionNumber(request.getAccessRequirementVersionNumber());
		return stored;
	}

	@Test
	public void testCreateWithNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(null, createNewRequest());
		});
	}

	@Test
	public void testCreateWithNullRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, null);
		});
	}

	@Test
	public void testCreateWithNullAccessRequirementId() {
		Request toCreate = createNewRequest();
		toCreate.setAccessRequirementId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, toCreate);
		});

	}

	@Test
	public void testCreateWithNullResearchProjectId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		Request toCreate = createNewRequest();
		toCreate.setResearchProjectId(null);

		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			manager.create(mockUser, toCreate);
		}).getMessage();

		assertEquals("Request.researchProjectId is required.", message);
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirementAndResearchProjectId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new JsonSchemaAccessRequirement());

		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			manager.create(mockUser, createNewRequest());
		}).getMessage();

		assertEquals("A research project cannot be associated with a request for a JsonSchemaAccessRequirement.",
				message);
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testCreateWithNotACTAccessRequirementId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new TermsOfUseAccessRequirement());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, createNewRequest());
		});
	}

	@Test
	public void testCreateWithMoreThanMaxAccessorChanges() {
		request = createNewRequest();
		List<AccessorChange> mockAccessorChanges = Mockito.mock(List.class);
		when(mockAccessorChanges.isEmpty()).thenReturn(false);
		when(mockAccessorChanges.size()).thenReturn(RequestManagerImpl.MAX_ACCESSORS+1);
		request.setAccessorChanges(mockAccessorChanges );
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, request);
		});
	}

	@Test
	public void testCreate() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.create(any(Request.class))).thenReturn(request);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(5L);
		Request toCreate = createNewRequest();

		assertEquals(request, manager.create(mockUser, toCreate));
		ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
		verify(mockRequestDao).create(captor.capture());
		Request created = captor.getValue();
		assertEquals(requestId, created.getId());
		assertEquals(userId, created.getCreatedBy());
		assertEquals(userId, created.getModifiedBy());
		// The requirement version answering started on is stamped by the server
		assertEquals(5L, created.getAccessRequirementVersionNumber().longValue());
	}

	@Test
	public void testCreateWithIdentityProviderRequirementAndAcceptedProvider() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		ManagedACTAccessRequirement accessRequirement = new ManagedACTAccessRequirement().setVersionNumber(3L)
				.setIdentityProviders(List.of(IdentityProviderName.SYNAPSE, IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getAuthenticatingIdentityProvider())
				.thenReturn(Optional.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.create(any(Request.class))).thenReturn(request);

		// call under test
		assertEquals(request, manager.create(mockUser, createNewRequest()));

		verify(mockRequestDao).create(any(Request.class));
	}

	@Test
	public void testCreateWithIdentityProviderRequirementAndOtherProvider() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		ManagedACTAccessRequirement accessRequirement = new ManagedACTAccessRequirement().setVersionNumber(3L)
				.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getAuthenticatingIdentityProvider()).thenReturn(Optional.of(IdentityProviderName.SYNAPSE));

		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			manager.create(mockUser, createNewRequest());
		}).getMessage();

		assertEquals(AuthorizationConstants.ERR_MSG_REQUEST_IDENTITY_PROVIDER_NOT_ACCEPTED, message);
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testCreateWithIdentityProviderRequirementAndNoProvider() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		ManagedACTAccessRequirement accessRequirement = new ManagedACTAccessRequirement().setVersionNumber(3L)
				.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getAuthenticatingIdentityProvider()).thenReturn(Optional.empty());

		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			manager.create(mockUser, createNewRequest());
		}).getMessage();

		assertEquals(AuthorizationConstants.ERR_MSG_REQUEST_IDENTITY_PROVIDER_NOT_ACCEPTED, message);
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testCreateWithEmptyIdentityProviderRequirement() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		ManagedACTAccessRequirement accessRequirement = new ManagedACTAccessRequirement().setVersionNumber(3L)
				.setIdentityProviders(List.of());
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.create(any(Request.class))).thenReturn(request);

		// call under test
		assertEquals(request, manager.create(mockUser, createNewRequest()));

		// An empty list places no requirement on how the caller authenticated
		verify(mockUser, never()).getAuthenticatingIdentityProvider();
	}

	@Test
	public void testCreateWithDelegatedClientRequirementAndNoActor() {
		// A request is how the user gets approved, which they do directly; only the download needs a delegated client
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		ManagedACTAccessRequirement accessRequirement = new ManagedACTAccessRequirement().setVersionNumber(3L)
				.setDelegatedClientIds(List.of("1001"));
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.create(any(Request.class))).thenReturn(request);

		// call under test
		assertEquals(request, manager.create(mockUser, createNewRequest()));

		verify(mockRequestDao).create(any(Request.class));
		verify(mockUser, never()).getActorClientId();
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirementAndOtherIdentityProvider() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		JsonSchemaAccessRequirement accessRequirement = new JsonSchemaAccessRequirement().setVersionNumber(2L)
				.setIdentityProviders(List.of(IdentityProviderName.NIH_RESEARCHER_AUTH_SERVICE));
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);
		when(mockUser.getAuthenticatingIdentityProvider()).thenReturn(Optional.of(IdentityProviderName.ORCID));
		Request toCreate = createNewRequest();
		toCreate.setResearchProjectId(null);

		String message = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			manager.create(mockUser, toCreate);
		}).getMessage();

		assertEquals(AuthorizationConstants.ERR_MSG_REQUEST_IDENTITY_PROVIDER_NOT_ACCEPTED, message);
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirement() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		JsonSchemaAccessRequirement accessRequirement = new JsonSchemaAccessRequirement();
		accessRequirement.setVersionNumber(2L);

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.create(any(Request.class))).thenReturn(request);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(accessRequirement);

		Request toCreate = createNewRequest();
		// A schema based request answers the bound schema instead of a research project
		toCreate.setResearchProjectId(null);
		toCreate.setSchemaData(schemaData);
		// A client supplied stamp must be ignored in favour of the requirement's current version
		toCreate.setAccessRequirementVersionNumber(99L);

		// call under test
		assertEquals(request, manager.create(mockUser, toCreate));

		ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
		verify(mockRequestDao).create(captor.capture());
		Request created = captor.getValue();
		assertEquals(schemaData, created.getSchemaData());
		assertEquals(2L, created.getAccessRequirementVersionNumber().longValue());
		assertNull(created.getResearchProjectId());
	}

	@Test
	public void testCreateWithSchemaDataThatIsNotAnObject() {
		for (Object notAnObject : List.of("{\"a\":1}", new JSONArray("[1]"), new JSONObject("{\"a\":1}"))) {
			Request toCreate = createNewRequest();
			toCreate.setSchemaData(notAnObject);

			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				manager.create(mockUser, toCreate);
			}).getMessage();

			assertEquals("schemaData must be a JSON object.", message);
		}
		verify(mockRequestDao, never()).create(any());
		verifyNoInteractions(mockAccessRequirementDao);
	}

	@Test
	public void testPrepareUpdateFields() {
		String modifiedBy = "111";
		Request prepared = (Request) manager.prepareUpdateFields(request, modifiedBy);
		assertEquals(modifiedBy, prepared.getModifiedBy());
	}

	@Test
	public void testPrepareCreationFields() {
		String createdBy = "222";
		Request prepared = (Request) manager.prepareCreationFields(request, createdBy);
		assertEquals(createdBy, prepared.getModifiedBy());
		assertEquals(createdBy, prepared.getCreatedBy());
		assertEquals(requestId, prepared.getId());
	}

	@Test
	public void testGetRequestForUpdateWithNullUserInfo() {

		assertThrows(IllegalArgumentException.class, ()->{
			manager.getRequestForUpdate(null, accessRequirementId);
		});
	}

	@Test
	public void testGetRequestForUpdateWithNullAccessRequirementId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.getRequestForUpdate(mockUser, null);
		});
	}

	@Test
	public void testGetRequestForUpdate() {
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserOwnCurrentRequest(accessRequirementId, userId)).thenReturn(request);
	
		assertEquals(request, manager.getRequestForUpdate(mockUser, accessRequirementId));
		verify(mockRequestDao).getUserOwnCurrentRequest(accessRequirementId, userId);
	}

	@Test
	public void testGetForUpdateNotFound() {
		when(mockRequestDao.getUserOwnCurrentRequest(any(), any())).thenThrow(new NotFoundException(""));
		request = (Request) manager.getRequestForUpdate(mockUser, accessRequirementId);
		assertNotNull(request);
		assertEquals(accessRequirementId, request.getAccessRequirementId());
		assertEquals(Request.class.getName(), request.getConcreteType());
	}

	@Test
	public void testGetRequestForUpdateWithNonExistentAccessRequirement() {
		// A nonexistent access requirement must be a 404, not a blank new-request stub.
		when(mockAccessRequirementDao.get(accessRequirementId)).thenThrow(new NotFoundException(""));

		assertThrows(NotFoundException.class, () -> {
			manager.getRequestForUpdate(mockUser, accessRequirementId);
		});

		verifyNoInteractions(mockRequestDao);
	}

	/**
	 * For this case the current request is a request (not a renewal).
	 */
	@Test
	public void testUpdateApprovedRequestCurrentRequest() {
		request.setSchemaData(schemaData);
		request.setAccessRequirementVersionNumber(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);
		// call under test
		manager.updateApprovedRequest(requestId);
		verify(mockRequestDao).getForUpdate(requestId);
		ArgumentCaptor<RequestInterface> updateCapture = ArgumentCaptor.forClass(RequestInterface.class);
		verify(mockRequestDao).update(updateCapture.capture());
		
		RequestInterface requesInt = updateCapture.getValue();
		assertNotNull(requesInt);
		assertTrue(requesInt instanceof Renewal);
		Renewal renewal = (Renewal) requesInt;
		assertEquals(requestId, renewal.getId());
		assertEquals(userId, renewal.getCreatedBy());
		assertEquals(createdOn, renewal.getCreatedOn());
		assertEquals(userId, renewal.getModifiedBy());
		// modified on should not be changed.
		assertEquals(modifiedOn, renewal.getModifiedOn());
		assertEquals(etag, renewal.getEtag());
		assertEquals(accessRequirementId, renewal.getAccessRequirementId());
		assertEquals(researchProjectId, renewal.getResearchProjectId());
		assertEquals(request.getDucFileHandleId(), renewal.getDucFileHandleId());
		assertEquals(request.getIrbFileHandleId(), renewal.getIrbFileHandleId());
		assertEquals(request.getAttachments(), renewal.getAttachments());
		// The answers already given are carried forward as the starting point for the renewal
		assertSameJson(schemaData, renewal.getSchemaData());
		// Answering starts over, so the stamp moves onto the requirement's current version
		assertEquals(7L, renewal.getAccessRequirementVersionNumber().longValue());
		assertNull(renewal.getSummaryOfUse());
		assertNull(renewal.getPublication());
	}

	@Test
	public void testCreateRenewalFromApprovedRequestWithSubmissionContext() {
		request.setSchemaData(adapter("{\"projectLead\":\"Dr. Lead\",\""
				+ JsonSchemaConstants.SUBMISSION_CONTEXT_PROPERTY + "\":\"" + DataAccessRequestType.REQUEST.name() + "\"}"));

		// call under test
		Renewal renewal = RequestManagerImpl.createRenewalFromApprovedRequest(request);

		// The context the first request carried would contradict the renewal it became
		assertSameJson(adapter("{\"projectLead\":\"Dr. Lead\"}"), renewal.getSchemaData());
	}

	/**
	 * For this case the current request is a renewal.
	 */
	@Test
	public void testUpdateApprovedRequestCurrentRenewal() {
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(renewal);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);
		// call under test
		manager.updateApprovedRequest(requestId);
		verify(mockRequestDao).getForUpdate(requestId);
		ArgumentCaptor<RequestInterface> updateCapture = ArgumentCaptor.forClass(RequestInterface.class);
		verify(mockRequestDao).update(updateCapture.capture());
		
		RequestInterface requesInt = updateCapture.getValue();
		assertNotNull(requesInt);
		assertTrue(requesInt instanceof Renewal);
	}

	@Test
	public void testGetForUpdateAlreadyHasRenewal() {
		when(mockRequestDao.getUserOwnCurrentRequest(any(), any())).thenReturn(renewal);
		assertEquals(renewal, manager.getRequestForUpdate(mockUser, accessRequirementId));
		verifyNoMoreInteractions(mockAccessRequirement);
	}

	@Test
	public void testUpdateWithNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(null, createNewRequest());
		});
	}

	@Test
	public void testUpdatWeithNullRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, null);
		});
	}

	@Test
	public void testUpdateWithNullAccessRequirementId() {
		Request toUpdate = createNewRequest();
		toUpdate.setAccessRequirementId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateWithNullResearchProjectId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);

		Request toUpdate = createNewRequest();
		// Clearing the research project is as much an edit of it as changing it
		toUpdate.setResearchProjectId(null);

		String message = assertThrows(IllegalArgumentException.class, ()->{
			// call under test
			manager.update(mockUser, toUpdate);
		}).getMessage();

		assertEquals("researchProjectId, accessRequirementId, createdOn and createdBy fields cannot be edited.",
				message);
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateNotFound() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		Request toUpdate = createNewRequest();
		when(mockRequestDao.getForUpdate(anyString())).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateResearchProjectId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		toUpdate.setResearchProjectId("222");
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateCreatedBy() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		toUpdate.setCreatedBy("333");
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateCreatedOn() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		toUpdate.setCreatedOn(new Date(0L));
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateAccessRequirementId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		toUpdate.setAccessRequirementId("444");
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateWithRequestChangedToRenewal() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(createNewRequest());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> manager.update(mockUser, toUpdate));

		assertEquals("The concreteType of a request cannot be edited.", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateWithRenewalChangedToRequest() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockRequestDao.getForUpdate(requestId))
				.thenReturn(RequestManagerImpl.createRenewalFromApprovedRequest(request));
		Request toUpdate = createNewRequest();

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> manager.update(mockUser, toUpdate));

		assertEquals("The concreteType of a request cannot be edited.", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateWithOutdatedEtag() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		toUpdate.setEtag("oldEtag");
		assertThrows(ConflictingUpdateException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateUnauthorized() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		
		Request toUpdate = createNewRequest();
		when(mockUser.getId()).thenReturn(555L);
		assertThrows(UnauthorizedException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdateWithSubmittedSubmission() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);

		when(mockSubmissionDao.hasSubmissionWithState(userId, accessRequirementId, SubmissionState.SUBMITTED)).thenReturn(true);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, request);
		});
	}

	@Test
	public void testUpdateWithMoreThanMaxAccessorChanges() {
		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		List<AccessorChange> mockAccessorChanges = Mockito.mock(List.class);
		when(mockAccessorChanges.isEmpty()).thenReturn(false);
		when(mockAccessorChanges.size()).thenReturn(RequestManagerImpl.MAX_ACCESSORS+1);
		toUpdate.setAccessorChanges(mockAccessorChanges );
		assertThrows(IllegalArgumentException.class, ()->{
			manager.update(mockUser, toUpdate);
		});
	}

	@Test
	public void testUpdate() {

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockRequestDao.update(any())).thenReturn(request);
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("777"))).thenReturn(AuthorizationStatus.authorized());

		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);
		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		toUpdate.setDucFileHandleId("777");
		// call under test.
		assertEquals(request, manager.update(mockUser, toUpdate));
		ArgumentCaptor<Renewal> captor = ArgumentCaptor.forClass(Renewal.class);
		verify(mockRequestDao).update(captor.capture());
		Renewal updated = captor.getValue();
		assertEquals(requestId, updated.getId());
		assertEquals(userId, updated.getCreatedBy());
		assertEquals(userId, updated.getModifiedBy());
		assertEquals("777", updated.getDucFileHandleId());
		assertEquals(7L, updated.getAccessRequirementVersionNumber().longValue());
	}

	@Test
	public void testUpdatePreservesEDucSignatureEnvelopeId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		// The persisted (original) request has an envelope id set by the server.
		request.setEDucSignatureEnvelopeId("server-managed-envelope");

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockRequestDao.update(any())).thenReturn(request);
		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		// A stale client copy tries to send a different envelope id.
		toUpdate.setEDucSignatureEnvelopeId("stale-envelope");

		// call under test
		manager.update(mockUser, toUpdate);

		ArgumentCaptor<Renewal> captor = ArgumentCaptor.forClass(Renewal.class);
		verify(mockRequestDao).update(captor.capture());
		// The server-managed value from the original is preserved, not the client's stale value.
		assertEquals("server-managed-envelope", captor.getValue().getEDucSignatureEnvelopeId());
	}

	@Test
	public void testUpdateValidatesEnvelopeCompletionAgainstServerEnvelopeId() {
		// The persisted request has an in-flight (not completed) eDUC envelope.
		request.setEDucSignatureEnvelopeId("server-managed-envelope");
		EDucSignatureStatus status = new EDucSignatureStatus();
		status.setDucStatus(EDucStatusEnum.sent);
		when(mockDocuSignClient.getEnvelopeStatus("server-managed-envelope"))
				.thenReturn(new EnvelopeStatusResult(status, List.of()));

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("777"))).thenReturn(AuthorizationStatus.authorized());
		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		// A stale client omits the envelope id and tries to attach a signed DUC document. The
		// completion check must run against the server's (in-flight) envelope, not the client's
		// null, so the update is rejected.
		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		toUpdate.setEDucSignatureEnvelopeId(null);
		toUpdate.setDucFileHandleId("777");

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> manager.update(mockUser, toUpdate));

		assertEquals("Cannot set ducFileHandleId: the eDUC envelope has not been completed.", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateDoesNotResurrectClearedEDucSignatureEnvelopeId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		// The persisted (original) request has no envelope id (e.g. signature was cancelled).
		request.setEDucSignatureEnvelopeId(null);

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockRequestDao.update(any())).thenReturn(request);
		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		// A stale client copy still carries the old envelope id.
		toUpdate.setEDucSignatureEnvelopeId("stale-envelope");

		// call under test
		manager.update(mockUser, toUpdate);

		ArgumentCaptor<Renewal> captor = ArgumentCaptor.forClass(Renewal.class);
		verify(mockRequestDao).update(captor.capture());
		// The cleared value is not resurrected from the stale client copy.
		assertNull(captor.getValue().getEDucSignatureEnvelopeId());
	}

	@Test
	public void testUpdateWithClientSuppliedAccessRequirementVersionNumber() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		// The saved answers were last written against version one, and the requirement has since
		// moved on to version seven.
		request.setAccessRequirementVersionNumber(1L);

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockRequestDao.update(any())).thenReturn(request);
		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		toUpdate.setAccessRequirementVersionNumber(9L);

		// call under test
		manager.update(mockUser, toUpdate);

		ArgumentCaptor<Renewal> captor = ArgumentCaptor.forClass(Renewal.class);
		verify(mockRequestDao).update(captor.capture());
		// The client's own value is ignored in favour of the requirement's current version, which
		// is what lets a client stop warning about drift once this save lands.
		assertEquals(7L, captor.getValue().getAccessRequirementVersionNumber().longValue());
	}

	@Test
	public void testUpdateWithPartialSchemaData() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(storedRenewal());
		when(mockRequestDao.update(any())).thenReturn(request);
		when(mockSubmissionDao.hasSubmissionWithState(any(), any(), any())).thenReturn(false);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		// Saving progress must accept data that the bound schema would reject, since answers are
		// only validated when the request is submitted.
		JSONObjectAdapter partialSchemaData = adapter("{\"institution\":{},\"notASchemaProperty\":42}");
		Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		toUpdate.setSchemaData(partialSchemaData);

		// call under test
		manager.update(mockUser, toUpdate);

		ArgumentCaptor<Renewal> captor = ArgumentCaptor.forClass(Renewal.class);
		verify(mockRequestDao).update(captor.capture());
		assertEquals(partialSchemaData, captor.getValue().getSchemaData());
	}

	@Test
	public void testUpdateWithSchemaDataThatIsNotAnObject() {
		for (Object notAnObject : List.of("{\"a\":1}", new JSONArray("[1]"), new JSONObject("{\"a\":1}"))) {
			Renewal toUpdate = RequestManagerImpl.createRenewalFromApprovedRequest(request);
			toUpdate.setSchemaData(notAnObject);

			String message = assertThrows(IllegalArgumentException.class, () -> {
				// call under test
				manager.update(mockUser, toUpdate);
			}).getMessage();

			assertEquals("schemaData must be a JSON object.", message);
		}
		verify(mockRequestDao, never()).getForUpdate(any());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testCreateRenewalFromApprovedRequest() {
		Request request = createNewRequest();
		AccessorChange change1 = new AccessorChange();
		change1.setUserId("1");
		change1.setType(AccessType.GAIN_ACCESS);
		AccessorChange change2 = new AccessorChange();
		change2.setUserId("2");
		change2.setType(AccessType.RENEW_ACCESS);
		AccessorChange change3 = new AccessorChange();
		change3.setUserId("3");
		change3.setType(AccessType.REVOKE_ACCESS);
		request.setAccessorChanges(Arrays.asList(change1, change2, change3));
		request.setDucFileHandleId("ducFileHandleId");
		request.setSchemaData(schemaData);
		Renewal renewal = RequestManagerImpl.createRenewalFromApprovedRequest(request);
		assertEquals(requestId, renewal.getId());
		assertEquals(userId, renewal.getCreatedBy());
		assertEquals(createdOn, renewal.getCreatedOn());
		assertEquals(userId, renewal.getModifiedBy());
		assertEquals(modifiedOn, renewal.getModifiedOn());
		assertEquals(etag, renewal.getEtag());
		assertEquals(accessRequirementId, renewal.getAccessRequirementId());
		assertEquals(researchProjectId, renewal.getResearchProjectId());
		assertEquals(request.getDucFileHandleId(), renewal.getDucFileHandleId());
		assertEquals(request.getIrbFileHandleId(), renewal.getIrbFileHandleId());
		assertEquals(request.getAttachments(), renewal.getAttachments());
		assertSameJson(schemaData, renewal.getSchemaData());
		assertNull(renewal.getSummaryOfUse());
		assertNull(renewal.getPublication());
		change1.setType(AccessType.RENEW_ACCESS);
		assertEquals(renewal.getAccessorChanges(), Arrays.asList(change1, change2));
	}

	@Test
	public void testCreateOrUpdateWithNullRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.createOrUpdate(mockUser, null);
		});
	}

	@Test
	public void testCreateOrUpdateWithRenewalNullId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.createOrUpdate(mockUser, new Renewal());
		});
	}

	@Test
	public void testCreateOrUpdateWithNullId() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of())).thenReturn(AuthorizationStatus.authorized());
		
		when(mockUser.getId()).thenReturn(1L);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		Request daoRequest = createNewRequest();
		when(mockRequestDao.create(any())).thenReturn(daoRequest);
		
		request = createNewRequest();
		request.setId(null);
		assertEquals(daoRequest, manager.createOrUpdate(mockUser, request));
		ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
		verify(mockRequestDao).create(captor.capture());
		Request toCreate = captor.getValue();
		assertEquals(userId, toCreate.getCreatedBy());
		assertEquals(userId, toCreate.getModifiedBy());
	}

	@Test
	public void testCreateOrUpdateWithId() {

		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getForUpdate(requestId)).thenReturn(request);
		when(mockRequestDao.update(any(RequestInterface.class))).thenReturn(request);
		when(mockSubmissionDao.hasSubmissionWithState(userId, accessRequirementId, SubmissionState.SUBMITTED)).thenReturn(false);
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("777"))).thenReturn(AuthorizationStatus.authorized());
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		when(mockAccessRequirement.getVersionNumber()).thenReturn(7L);

		Request toUpdate = createNewRequest();
		toUpdate.setDucFileHandleId("777");
		assertEquals(request, manager.createOrUpdate(mockUser, toUpdate));
		ArgumentCaptor<Request> captor = ArgumentCaptor.forClass(Request.class);
		verify(mockRequestDao).update(captor.capture());
		Request updated = captor.getValue();
		assertEquals(requestId, updated.getId());
		assertEquals(userId, updated.getCreatedBy());
		assertEquals(userId, updated.getModifiedBy());
		assertEquals("777", updated.getDucFileHandleId());
	}

	@Test
	public void testValidateRequestWithInvalidPIEmail() {
		Request toValidate = createNewRequest();
		PrincipalInvestigator pi = new PrincipalInvestigator();
		pi.setInstitutionalEmail("not-an-email");
		toValidate.setPrincipalInvestigator(pi);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.validateRequest(toValidate));
	}

	@Test
	public void testValidateRequestWithInvalidSOEmail() {
		Request toValidate = createNewRequest();
		SigningOfficial so = new SigningOfficial();
		so.setInstitutionalEmail("also not valid");
		toValidate.setSigningOfficial(so);

		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.validateRequest(toValidate));
	}

	@Test
	public void testValidateRequestWithValidEmails() {
		Request toValidate = createNewRequest();
		PrincipalInvestigator pi = new PrincipalInvestigator();
		pi.setInstitutionalEmail("pi@university.edu");
		toValidate.setPrincipalInvestigator(pi);
		SigningOfficial so = new SigningOfficial();
		so.setInstitutionalEmail("so@institution.org");
		toValidate.setSigningOfficial(so);

		// call under test — should not throw
		manager.validateRequest(toValidate);
	}

	@Test
	public void testValidateRequestWithNullEmails() {
		Request toValidate = createNewRequest();
		PrincipalInvestigator pi = new PrincipalInvestigator();
		pi.setInstitutionalEmail(null);
		toValidate.setPrincipalInvestigator(pi);
		SigningOfficial so = new SigningOfficial();
		so.setInstitutionalEmail(null);
		toValidate.setSigningOfficial(so);

		// call under test — null emails should be allowed
		manager.validateRequest(toValidate);
	}

	@Test
	public void testCreateWithUnauthorizedDucFileHandle() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-duc")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		Request toCreate = createNewRequest();
		toCreate.setId(null);
		toCreate.setDucFileHandleId("fh-duc");

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> manager.createOrUpdate(mockUser, toCreate));

		assertEquals("Not the owner", ex.getMessage());
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testUpdateWithUnauthorizedIrbFileHandle() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-irb")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		Request toUpdate = createNewRequest();
		toUpdate.setIrbFileHandleId("fh-irb");

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> manager.update(mockUser, toUpdate));

		assertEquals("Not the owner", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testCreateWithUnauthorizedAttachment() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-ok", "fh-other")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		Request toCreate = createNewRequest();
		toCreate.setId(null);
		toCreate.setAttachments(Arrays.asList("fh-ok", "fh-other"));

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> manager.createOrUpdate(mockUser, toCreate));

		assertEquals("Not the owner", ex.getMessage());
		verify(mockRequestDao, never()).create(any());
	}

	@Test
	public void testUpdateWithUnauthorizedAttachment() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-other")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		Request toUpdate = createNewRequest();
		toUpdate.setAttachments(Arrays.asList("fh-other"));

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> manager.update(mockUser, toUpdate));

		assertEquals("Not the owner", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateRenewalWithUnauthorizedAttachment() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-other")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		renewal.setAttachments(Arrays.asList("fh-other"));

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> manager.update(mockUser, renewal));

		assertEquals("Not the owner", ex.getMessage());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testValidateFileHandleAccessWithAccessibleAttachments() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-duc", "fh-irb", "fh-1", "fh-2")))
				.thenReturn(AuthorizationStatus.authorized());
		Request toValidate = createNewRequest();
		toValidate.setDucFileHandleId("fh-duc");
		toValidate.setIrbFileHandleId("fh-irb");
		toValidate.setAttachments(Arrays.asList("fh-1", "fh-2"));

		// call under test
		manager.validateFileHandleAccess(mockUser, toValidate);

		verify(mockFileHandleAuthorizationManager).canAccessRawFileHandlesByIds(mockUser, List.of("fh-duc", "fh-irb", "fh-1", "fh-2"));
	}

	@Test
	public void testValidateFileHandleAccessWithOneDeniedFileHandle() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of("fh-duc", "fh-irb", "fh-1")))
				.thenReturn(AuthorizationStatus.accessDenied("Not the owner"));
		Request toValidate = createNewRequest();
		toValidate.setDucFileHandleId("fh-duc");
		toValidate.setIrbFileHandleId("fh-irb");
		toValidate.setAttachments(Arrays.asList("fh-1"));

		UnauthorizedException ex = assertThrows(UnauthorizedException.class, () -> {
			// call under test
			manager.validateFileHandleAccess(mockUser, toValidate);
		});

		assertEquals("Not the owner", ex.getMessage());
		verifyNoInteractions(mockRequestDao);
	}

	@Test
	public void testValidateFileHandleAccessWithNullAttachments() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of()))
				.thenReturn(AuthorizationStatus.authorized());
		Request toValidate = createNewRequest();
		toValidate.setAttachments(null);

		// call under test
		manager.validateFileHandleAccess(mockUser, toValidate);

		verify(mockFileHandleAuthorizationManager).canAccessRawFileHandlesByIds(mockUser, List.of());
	}

	@Test
	public void testValidateFileHandleAccessWithEmptyAttachments() {
		when(mockFileHandleAuthorizationManager.canAccessRawFileHandlesByIds(mockUser, List.of()))
				.thenReturn(AuthorizationStatus.authorized());
		Request toValidate = createNewRequest();
		toValidate.setAttachments(new LinkedList<>());

		// call under test
		manager.validateFileHandleAccess(mockUser, toValidate);

		verify(mockFileHandleAuthorizationManager).canAccessRawFileHandlesByIds(mockUser, List.of());
	}

	@Test
	public void testValidateEnvelopeCompletionWithCompletedEnvelope() {
		Request request = createNewRequest();
		request.setDucFileHandleId("fh-duc");
		request.setEDucSignatureEnvelopeId("env-1");
		EDucSignatureStatus status = new EDucSignatureStatus();
		status.setDucStatus(EDucStatusEnum.completed);
		when(mockDocuSignClient.getEnvelopeStatus("env-1"))
				.thenReturn(new EnvelopeStatusResult(status, List.of()));

		// call under test — should not throw
		manager.validateEnvelopeCompletion(request);
	}

	@Test
	public void testValidateEnvelopeCompletionWithIncompleteEnvelope() {
		Request request = createNewRequest();
		request.setDucFileHandleId("fh-duc");
		request.setEDucSignatureEnvelopeId("env-1");
		EDucSignatureStatus status = new EDucSignatureStatus();
		status.setDucStatus(EDucStatusEnum.sent);
		when(mockDocuSignClient.getEnvelopeStatus("env-1"))
				.thenReturn(new EnvelopeStatusResult(status, List.of()));

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> manager.validateEnvelopeCompletion(request));

		assertEquals("Cannot set ducFileHandleId: the eDUC envelope has not been completed.", ex.getMessage());
	}

	@Test
	public void testValidateEnvelopeCompletionWithNoDucFileHandle() {
		Request request = createNewRequest();
		request.setDucFileHandleId(null);
		request.setEDucSignatureEnvelopeId("env-1");

		// call under test — should not throw, no ducFileHandleId means nothing to validate
		manager.validateEnvelopeCompletion(request);
	}

	@Test
	public void testValidateEnvelopeCompletionWithNoEnvelope() {
		Request request = createNewRequest();
		request.setDucFileHandleId("fh-duc");
		request.setEDucSignatureEnvelopeId(null);

		// call under test — should not throw, traditional (non-eDUC) flow
		manager.validateEnvelopeCompletion(request);
	}

	@Test
	public void testGetRequestForSubmission() {
		when(mockRequestDao.get(requestId)).thenReturn(request);

		// call under test
		RequestInterface result = manager.getRequestForSubmission(requestId);

		assertEquals(request, result);
		verify(mockRequestDao).get(requestId);
	}

	@Test
	public void testGetRequestForSubmissionWithNullId() {
		// call under test
		assertThrows(IllegalArgumentException.class, () -> manager.getRequestForSubmission(null));
	}

	@Test
	public void testToAccessRequestStatus() {
		assertEquals(AccessRequestStatusEnum.submitted, RequestManagerImpl.toAccessRequestStatus(SubmissionState.SUBMITTED));
		assertEquals(AccessRequestStatusEnum.approved, RequestManagerImpl.toAccessRequestStatus(SubmissionState.APPROVED));
		assertEquals(AccessRequestStatusEnum.rejected, RequestManagerImpl.toAccessRequestStatus(SubmissionState.REJECTED));
		assertEquals(AccessRequestStatusEnum.cancelled, RequestManagerImpl.toAccessRequestStatus(SubmissionState.CANCELLED));
	}

	@Test
	public void testToAccessRequestStatusFromEnvelope() {
		// An envelope that has been built but not routed leaves the request no further along than 'created'.
		assertEquals(AccessRequestStatusEnum.created, RequestManagerImpl.toAccessRequestStatusFromEnvelope("created"));
		assertEquals(AccessRequestStatusEnum.sent, RequestManagerImpl.toAccessRequestStatusFromEnvelope("sent"));
		assertEquals(AccessRequestStatusEnum.delivered, RequestManagerImpl.toAccessRequestStatusFromEnvelope("delivered"));
		assertEquals(AccessRequestStatusEnum.completed, RequestManagerImpl.toAccessRequestStatusFromEnvelope("completed"));
		assertEquals(AccessRequestStatusEnum.completed, RequestManagerImpl.toAccessRequestStatusFromEnvelope("signed"));
		assertEquals(AccessRequestStatusEnum.declined, RequestManagerImpl.toAccessRequestStatusFromEnvelope("declined"));
		assertEquals(AccessRequestStatusEnum.voided, RequestManagerImpl.toAccessRequestStatusFromEnvelope("voided"));
		assertEquals(AccessRequestStatusEnum.correct, RequestManagerImpl.toAccessRequestStatusFromEnvelope("correct"));
	}

	@Test
	public void testToAccessRequestStatusFromEnvelopeWithUnexpectedValue() {
		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> RequestManagerImpl.toAccessRequestStatusFromEnvelope("bogus"));

		assertEquals("Unexpected status bogus", ex.getMessage());
	}

	@Test
	public void testToAccessRequestStatusFromEnvelopeWithNull() {
		// call under test — toEDucStatusEnum(null) returns null, valueOf(null) throws NPE
		assertThrows(NullPointerException.class,
				() -> RequestManagerImpl.toAccessRequestStatusFromEnvelope(null));
	}

	@Test
	public void testListUserRequestsWithNoRequests() {
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserRequests(1L, null, null, 51L, 0L, null, null)).thenReturn(List.of());

		AccessRequestListRequest listRequest = new AccessRequestListRequest();

		// call under test
		AccessRequestList result = manager.listUserRequests(mockUser, listRequest);

		assertNotNull(result);
		assertEquals(0, result.getResults().size());
		assertNull(result.getNextPageToken());
	}

	@Test
	public void testListUserRequestsWithSubmittedRequest() {
		when(mockUser.getId()).thenReturn(1L);

		RequestUserInfo info = new RequestUserInfo();
		info.setRequestId("100");
		info.setAccessRequirementId("55");
		info.setAccessRequirementName("AR Name");
		info.setSubmissionStatus(SubmissionState.APPROVED);
		info.setEnvelopeId(null);
		info.setSubmittedOn(new Date(1000L));
		info.setModifiedOn(new Date(2000L));

		when(mockRequestDao.getUserRequests(1L, null, null, 51L, 0L, null, null)).thenReturn(List.of(info));

		AccessRequestListRequest listRequest = new AccessRequestListRequest();

		// call under test
		AccessRequestList result = manager.listUserRequests(mockUser, listRequest);

		assertEquals(1, result.getResults().size());
		AccessRequestSummary summary = result.getResults().get(0);
		assertEquals("100", summary.getRequestId());
		assertEquals("55", summary.getAccessRequirementId());
		assertEquals("AR Name", summary.getAccessRequirementName());
		assertEquals(AccessRequestStatusEnum.approved, summary.getStatus());
		assertEquals(false, summary.getIsEDuc());
		assertNull(summary.getSignaturesRequested());
		assertNull(summary.getSignaturesAcquired());
		assertEquals(new Date(1000L), summary.getSubmittedOn());
		assertEquals(new Date(2000L), summary.getModifiedOn());
	}

	@Test
	public void testListUserRequestsWithEDucEnvelope() {
		when(mockUser.getId()).thenReturn(1L);

		RequestUserInfo info = new RequestUserInfo();
		info.setRequestId("200");
		info.setAccessRequirementName("AR2");
		info.setSubmissionStatus(null);
		info.setEnvelopeId("env-abc");

		when(mockRequestDao.getUserRequests(1L, null, null, 51L, 0L, null, null)).thenReturn(List.of(info));

		Signer signer1 = new Signer();
		signer1.setStatus("completed");
		Signer signer2 = new Signer();
		signer2.setStatus("sent");
		Signer signer3 = new Signer();
		signer3.setStatus("signed");

		Recipients recipients = new Recipients();
		recipients.setSigners(List.of(signer1, signer2, signer3));

		Envelope envelope = new Envelope();
		envelope.setEnvelopeId("env-abc");
		envelope.setStatus("sent");
		envelope.setRecipients(recipients);

		when(mockDocuSignClient.listEnvelopeStatuses(List.of("env-abc"))).thenReturn(List.of(envelope));

		AccessRequestListRequest listRequest = new AccessRequestListRequest();

		// call under test
		AccessRequestList result = manager.listUserRequests(mockUser, listRequest);

		assertEquals(1, result.getResults().size());
		AccessRequestSummary summary = result.getResults().get(0);
		assertEquals("200", summary.getRequestId());
		assertEquals(AccessRequestStatusEnum.sent, summary.getStatus());
		assertEquals(true, summary.getIsEDuc());
		assertEquals(Long.valueOf(3), summary.getSignaturesRequested());
		assertEquals(Long.valueOf(2), summary.getSignaturesAcquired());
	}

	@Test
	public void testListUserRequestsWithEnvelopeMissingRecipients() {
		// An envelope read that does not carry recipients yields a status but no signature counts. This
		// is what a caller sees if the bulk read ever stops asking DocuSign to include recipients.
		when(mockUser.getId()).thenReturn(1L);

		RequestUserInfo info = new RequestUserInfo();
		info.setRequestId("200");
		info.setEnvelopeId("env-abc");
		info.setSubmissionStatus(null);

		when(mockRequestDao.getUserRequests(1L, null, null, 51L, 0L, null, null)).thenReturn(List.of(info));

		Envelope envelope = new Envelope();
		envelope.setEnvelopeId("env-abc");
		envelope.setStatus("completed");
		envelope.setRecipients(null);

		when(mockDocuSignClient.listEnvelopeStatuses(List.of("env-abc"))).thenReturn(List.of(envelope));

		// call under test
		AccessRequestList result = manager.listUserRequests(mockUser, new AccessRequestListRequest());

		AccessRequestSummary summary = result.getResults().get(0);
		assertEquals(AccessRequestStatusEnum.completed, summary.getStatus());
		assertEquals(true, summary.getIsEDuc());
		assertNull(summary.getSignaturesRequested());
		assertNull(summary.getSignaturesAcquired());
	}

	@Test
	public void testListUserRequestsWithNoSubmissionAndNoEnvelope() {
		when(mockUser.getId()).thenReturn(1L);

		RequestUserInfo info = new RequestUserInfo();
		info.setRequestId("300");
		info.setAccessRequirementName("AR3");
		info.setSubmissionStatus(null);
		info.setEnvelopeId(null);

		when(mockRequestDao.getUserRequests(1L, null, null, 51L, 0L, null, null)).thenReturn(List.of(info));

		AccessRequestListRequest listRequest = new AccessRequestListRequest();

		// call under test
		AccessRequestList result = manager.listUserRequests(mockUser, listRequest);

		assertEquals(1, result.getResults().size());
		AccessRequestSummary summary = result.getResults().get(0);
		assertEquals("300", summary.getRequestId());
		assertEquals(AccessRequestStatusEnum.created, summary.getStatus());
		assertEquals(false, summary.getIsEDuc());
		assertNull(summary.getSignaturesRequested());
		assertNull(summary.getSignaturesAcquired());
	}

	@Test
	public void testListUserRequestsWithIsEDucTrue() {
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserRequests(1L, true, null, 51L, 0L, null, null)).thenReturn(List.of());

		AccessRequestListRequest listRequest = new AccessRequestListRequest();
		listRequest.setIsEDuc(true);

		// call under test
		manager.listUserRequests(mockUser, listRequest);

		verify(mockRequestDao).getUserRequests(1L, true, null, 51L, 0L, null, null);
	}

	@Test
	public void testListUserRequestsWithIsEDucFalse() {
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserRequests(1L, false, null, 51L, 0L, null, null)).thenReturn(List.of());

		AccessRequestListRequest listRequest = new AccessRequestListRequest();
		listRequest.setIsEDuc(false);

		// call under test
		manager.listUserRequests(mockUser, listRequest);

		// false must reach the DAO as a filter rather than being treated as "no filter"
		verify(mockRequestDao).getUserRequests(1L, false, null, 51L, 0L, null, null);
	}

	@Test
	public void testListUserRequestsWithAccessRequirementId() {
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserRequests(1L, null, 55L, 51L, 0L, null, null)).thenReturn(List.of());

		AccessRequestListRequest listRequest = new AccessRequestListRequest();
		listRequest.setAccessRequirementId("55");

		// call under test
		manager.listUserRequests(mockUser, listRequest);

		verify(mockRequestDao).getUserRequests(1L, null, 55L, 51L, 0L, null, null);
	}

	@Test
	public void testListUserRequestsWithBothFilters() {
		// the two filters are independent and may be combined
		when(mockUser.getId()).thenReturn(1L);
		when(mockRequestDao.getUserRequests(1L, true, 55L, 51L, 0L, null, null)).thenReturn(List.of());

		AccessRequestListRequest listRequest = new AccessRequestListRequest();
		listRequest.setIsEDuc(true);
		listRequest.setAccessRequirementId("55");

		// call under test
		manager.listUserRequests(mockUser, listRequest);

		verify(mockRequestDao).getUserRequests(1L, true, 55L, 51L, 0L, null, null);
	}

	@Test
	public void testListUserRequestsWithNonNumericAccessRequirementId() {
		AccessRequestListRequest listRequest = new AccessRequestListRequest();
		listRequest.setAccessRequirementId("not-a-number");

		// call under test — NumberFormatException extends IllegalArgumentException, so this is a 400
		assertThrows(NumberFormatException.class,
				() -> manager.listUserRequests(mockUser, listRequest));

		verifyNoInteractions(mockRequestDao);
	}

	@Test
	public void testListUserRequestsWithNullUserInfo() {
		// call under test
		assertThrows(IllegalArgumentException.class,
				() -> manager.listUserRequests(null, new AccessRequestListRequest()));
	}

	@Test
	public void testListUserRequestsWithNullRequest() {
		// call under test
		assertThrows(IllegalArgumentException.class,
				() -> manager.listUserRequests(mockUser, null));
	}

	private static JSONObjectAdapter adapter(String json) {
		try {
			return new JSONObjectAdapterImpl(json);
		} catch (JSONObjectAdapterException e) {
			throw new IllegalArgumentException(e);
		}
	}

	private static void assertSameJson(JSONObjectAdapter expected, Object actual) {
		JSONObject expectedJson = new JSONObject(expected.toJSONString());
		JSONObject actualJson = new JSONObject(((JSONObjectAdapter) actual).toJSONString());
		assertTrue(expectedJson.similar(actualJson), () -> "expected " + expectedJson + " but was " + actualJson);
	}
}
