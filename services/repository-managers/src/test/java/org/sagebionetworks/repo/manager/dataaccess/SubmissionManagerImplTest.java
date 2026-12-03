package org.sagebionetworks.repo.manager.dataaccess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.json.JSONObject;
import org.sagebionetworks.schema.adapter.JSONObjectAdapter;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.EntityFactory;
import org.sagebionetworks.schema.adapter.org.json.JSONObjectAdapterImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.ACTAccessRequirement;
import org.sagebionetworks.repo.model.AccessApproval;
import org.sagebionetworks.repo.model.AccessApprovalDAO;
import org.sagebionetworks.repo.model.AccessRequirement;
import org.sagebionetworks.repo.model.AccessRequirementDAO;
import org.sagebionetworks.repo.model.ApprovalState;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.JsonSchemaAccessRequirement;
import org.sagebionetworks.repo.model.ManagedACTAccessRequirement;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.RestrictableObjectType;
import org.sagebionetworks.repo.model.SelfSignAccessRequirement;
import org.sagebionetworks.repo.model.TeamConstants;
import org.sagebionetworks.repo.model.TermsOfUseAccessRequirement;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.dao.subscription.SubscriptionDAO;
import org.sagebionetworks.repo.model.dataaccess.AccessRequirementStatus;
import org.sagebionetworks.repo.model.dataaccess.AccessType;
import org.sagebionetworks.repo.model.dataaccess.AccessorChange;
import org.sagebionetworks.repo.model.dataaccess.BasicAccessRequirementStatus;
import org.sagebionetworks.repo.model.dataaccess.CreateSubmissionRequest;
import org.sagebionetworks.repo.model.dataaccess.DataAccessSubmissionEvent;
import org.sagebionetworks.repo.model.dataaccess.ManagedACTAccessRequirementStatus;
import org.sagebionetworks.repo.model.dataaccess.OpenSubmission;
import org.sagebionetworks.repo.model.dataaccess.OpenSubmissionPage;
import org.sagebionetworks.repo.model.dataaccess.Renewal;
import org.sagebionetworks.repo.model.dataaccess.Request;
import org.sagebionetworks.repo.model.dataaccess.ResearchProject;
import org.sagebionetworks.repo.model.dataaccess.SortDirection;
import org.sagebionetworks.repo.model.dataaccess.Submission;
import org.sagebionetworks.repo.model.dataaccess.SubmissionInfo;
import org.sagebionetworks.repo.model.dataaccess.SubmissionInfoPage;
import org.sagebionetworks.repo.model.dataaccess.SubmissionInfoPageRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionOrder;
import org.sagebionetworks.repo.model.dataaccess.SubmissionPage;
import org.sagebionetworks.repo.model.dataaccess.SubmissionPageRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionReviewerFilterType;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchResponse;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchResult;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchSort;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSortField;
import org.sagebionetworks.repo.model.dataaccess.SubmissionState;
import org.sagebionetworks.repo.model.dataaccess.SubmissionStateChangeRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionStatus;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchRequest;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchResponse;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchResult;
import org.sagebionetworks.repo.model.dataaccess.schema.DataAccessRequestType;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplate;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateField;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateReference;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateStep;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfo;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfoPage;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfoPageRequest;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.ResearchProjectDAO;
import org.sagebionetworks.ids.IdGenerator;
import org.sagebionetworks.repo.model.UploadContentToS3DAO;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.SubmissionDAO;
import org.sagebionetworks.repo.model.dbo.dao.discussion.DiscussionThreadDAO;
import org.sagebionetworks.repo.model.dbo.dao.discussion.ForumDAO;
import org.sagebionetworks.repo.model.discussion.Forum;
import org.sagebionetworks.repo.model.discussion.ForumObjectType;
import org.sagebionetworks.repo.model.message.ChangeType;
import org.sagebionetworks.repo.model.message.MessageToSend;
import org.sagebionetworks.repo.model.message.TransactionalMessenger;
import org.sagebionetworks.repo.model.schema.JsonSchemaConstants;
import org.sagebionetworks.repo.model.subscription.SubscriptionObjectType;
import org.sagebionetworks.repo.web.NotFoundException;

import com.google.common.collect.Sets;

@ExtendWith(MockitoExtension.class)
public class SubmissionManagerImplTest {

	@Mock
	private ResearchProjectDAO mockResearchProjectDao;
	@Mock
	private AccessRequirementDAO mockAccessRequirementDao;
	@Mock
	private SubmissionDAO mockSubmissionDao;
	@Mock
	private AccessApprovalDAO mockAccessApprovalDao;
	@Mock
	private UserInfo mockUser;
	@Mock
	private ManagedACTAccessRequirement mockAccessRequirement;
	@Mock
	private ResearchProject mockResearchProject;
	@Mock
	private SubscriptionDAO mockSubscriptionDao;
	@Mock
	private SubmissionStatus mockSubmissionStatus;
	@Mock
	private TransactionalMessenger mockTransactionalMessenger;
	@Mock
	private AccessApprovalManager mockAccessAprovalManager;
	@Mock
	private RequestManager mockRequestManager;
	@Mock
	private DataAccessAuthorizationManager mockAuthManager;
	@Mock
	private ForumDAO mockForumDao;
	@Mock
	private DiscussionThreadDAO mockThreadDao;
	@Mock
	private UploadContentToS3DAO mockUploadDao;
	@Mock
	private IdGenerator mockIdGenerator;
	@Mock
	private SchemaDataValidator mockSchemaDataValidator;
	@Mock
	private FormTemplateManager mockFormTemplateManager;
	@InjectMocks
	private SubmissionManagerImpl manager;
	@Captor
	private ArgumentCaptor<DataAccessSubmissionEvent> eventCaptor;
	
	private Renewal request;
	private String userId;
	private Long userIdLong;
	private String requestId;
	private String researchProjectId;
	private String accessRequirementId;
	private Long accessRequirementVersion;
	private String ducFileHandleId;
	private String irbFileHandleId;
	private String attachmentId;
	private List<AccessorChange> accessors = new ArrayList<>();
	private HashSet<String> accessorIds;
	private String publication;
	private String summaryOfUse;
	private String submissionId;
	private String etag;
	private Submission submission;
	private AccessApproval accessApproval;
	private CreateSubmissionRequest csRequest;
	private String subjectId;
	
	private UserInfo actUser;
	private Forum mockForum;

	@BeforeEach
	public void before() {
		userId = "1";
		userIdLong = 1L;
		requestId = "2";
		researchProjectId = "3";
		accessRequirementId = "4";
		ducFileHandleId = "5";
		irbFileHandleId = "6";
		attachmentId = "7";
		publication = "publication";
		summaryOfUse = "summaryOfUse";
		submissionId = "8";
		etag = "etag";
		accessRequirementVersion = 9L;
		AccessorChange accesorChange = new AccessorChange();
		accesorChange.setUserId(userId);
		accesorChange.setType(AccessType.RENEW_ACCESS);
		accessors = Arrays.asList(accesorChange);

		accessorIds = Sets.newHashSet(userId);
		
		boolean isAdmin = false;
		actUser = new UserInfo(isAdmin, 5L, AuthorizationConstants.DEFAULT_REALM_ID, Sets.newHashSet(TeamConstants.ACT_TEAM_ID));

		request = new Renewal();
		request.setId(requestId);
		request.setResearchProjectId(researchProjectId);
		request.setAccessRequirementId(accessRequirementId);
		request.setDucFileHandleId(ducFileHandleId);
		request.setIrbFileHandleId(irbFileHandleId);
		request.setAttachments(Arrays.asList(attachmentId));
		request.setAccessorChanges(accessors);
		request.setPublication(publication);
		request.setSummaryOfUse(summaryOfUse);
		request.setEtag(etag);

		lenient().when(mockRequestManager.getRequestForSubmission(requestId)).thenReturn(request);
		lenient().when(mockUser.getId()).thenReturn(1L);
		lenient().when(mockResearchProjectDao.get(researchProjectId)).thenReturn(mockResearchProject);
		lenient().when(mockResearchProject.getId()).thenReturn(researchProjectId);
		lenient().when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(mockAccessRequirement);
		lenient().when(mockSubmissionDao.hasSubmissionWithState(
				userId, accessRequirementId, SubmissionState.SUBMITTED))
				.thenReturn(false);
		lenient().when(mockAccessRequirement.getIsDUCRequired()).thenReturn(true);
		lenient().when(mockAccessRequirement.getIsIRBApprovalRequired()).thenReturn(true);
		lenient().when(mockAccessRequirement.getAreOtherAttachmentsRequired()).thenReturn(true);
		lenient().when(mockAccessRequirement.getIsCertifiedUserRequired()).thenReturn(true);
		lenient().when(mockAccessRequirement.getIsValidatedProfileRequired()).thenReturn(true);
		lenient().when(mockAccessRequirement.getVersionNumber()).thenReturn(accessRequirementVersion);
		lenient().when(mockAccessRequirement.getIsIDUPublic()).thenReturn(true);

		lenient().when(mockSubmissionDao.createSubmission(any(Submission.class)))
				.thenReturn(mockSubmissionStatus);
		lenient().when(mockSubmissionStatus.getSubmissionId()).thenReturn(submissionId);
		lenient().when(mockAccessApprovalDao.hasApprovalsSubmittedBy(accessorIds, userId, accessRequirementId)).thenReturn(true);

		mockForum = new Forum();
		mockForum.setId("100");
		mockForum.setObjectId(accessRequirementId);
		mockForum.setObjectType(ForumObjectType.ACCESS_REQUIREMENT);

		submission = new Submission();
		submission.setRequestId(requestId);
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.SUBMITTED);
		submission.setAccessRequirementId(accessRequirementId);
		submission.setAccessorChanges(accessors);
		submission.setEtag(etag);
		submission.setId(submissionId);
		submission.setAccessRequirementVersion(accessRequirementVersion);
		submission.setResearchProjectSnapshot(mockResearchProject);
		lenient().when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);

		subjectId = "syn987";
		csRequest = new CreateSubmissionRequest();
		csRequest.setRequestId(requestId);
		csRequest.setRequestEtag(etag);
		csRequest.setSubjectId(subjectId);
		csRequest.setSubjectType(RestrictableObjectType.ENTITY);

		accessApproval = new AccessApproval();
		accessApproval.setId(1L);
		accessApproval.setRequirementId(Long.valueOf(accessRequirementId));
		accessApproval.setRequirementVersion(accessRequirementVersion);
		accessApproval.setEtag(etag);
		accessApproval.setSubmitterId(userId);
		accessApproval.setAccessorId(userId);
	}

	@Test
	public void testCreateWithNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
		manager.create(null, csRequest);
		});
	}

	@Test
	public void testCreateWithNullRequesto() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, null);
		});
	}

	@Test
	public void testCreateWithNullRequestID() {
		csRequest.setRequestId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNullEtag() {
		csRequest.setRequestEtag(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNullSubjectId() {
		csRequest.setSubjectId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNullSubjectType() {
		csRequest.setSubjectType(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithOutdatedEtag() {
		csRequest.setRequestEtag("outdated etag");
		when(mockRequestManager.getRequestForSubmission(requestId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNonExistRequest() {
		when(mockRequestManager.getRequestForSubmission(requestId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNotExistResearchProject() {
		when(mockResearchProjectDao.get(researchProjectId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNullAccessRequirementID() {
		request.setAccessRequirementId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithSubmittedSubmission() {
		when(mockSubmissionDao.hasSubmissionWithState(
				userId, accessRequirementId, SubmissionState.SUBMITTED))
				.thenReturn(true);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNotExistAccessRequirement() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNonACTAccessRequirement() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new TermsOfUseAccessRequirement());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithDUCRequired() {
		request.setDucFileHandleId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithIRBRequired() {
		request.setIrbFileHandleId(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithAttachmentsRequiredAndNullList() {
		request.setAttachments(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithAttachmentsRequiredAndEmptyList() {
		request.setAttachments(new LinkedList<String>());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithNullAccessors() {
		request.setAccessorChanges(null);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithEmptyAccessorList() {
		request.setAccessorChanges(new LinkedList<AccessorChange>());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithAccessorRequirementNotSatisfied() {
		doThrow(new IllegalArgumentException()).when(mockAccessAprovalManager).validateHasAccessorRequirement(mockAccessRequirement, accessorIds);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithSubmitterIsNotAccessor() {
		when(mockUser.getId()).thenReturn(2L);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateWithRenewAccessorUserDidNotSubmit() {
		when(mockAccessApprovalDao.hasApprovalsSubmittedBy(accessorIds, userId, accessRequirementId)).thenReturn(false);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreateListAccessorTwice() {
		AccessorChange accesorChange = new AccessorChange();
		accesorChange.setUserId(userId);
		accesorChange.setType(AccessType.GAIN_ACCESS);
		AccessorChange accesorChange2 = new AccessorChange();
		accesorChange2.setUserId(userId);
		accesorChange2.setType(AccessType.RENEW_ACCESS);
		accessors = Arrays.asList(accesorChange, accesorChange2);
		request.setAccessorChanges(accessors);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.create(mockUser, csRequest);
		});
	}

	@Test
	public void testCreate() {
		when(mockForumDao.getForumByObjectIdAndType(accessRequirementId, ForumObjectType.ACCESS_REQUIREMENT))
				.thenReturn(mockForum);
		manager.create(mockUser, csRequest);
		ArgumentCaptor<Submission> submissionCaptor = ArgumentCaptor.forClass(Submission.class);
		verify(mockSubmissionDao).createSubmission(submissionCaptor.capture());
		Submission captured = submissionCaptor.getValue();
		assertNotNull(captured);
		assertNotNull(captured.getSubmittedOn());
		assertEquals(userId, captured.getSubmittedBy());
		assertNotNull(captured.getModifiedOn());
		assertEquals(userId, captured.getModifiedBy());
		assertEquals(mockResearchProject, captured.getResearchProjectSnapshot());
		assertEquals(requestId, captured.getRequestId());
		assertEquals(accessRequirementId, captured.getAccessRequirementId());
		assertEquals(ducFileHandleId, captured.getDucFileHandleId());
		assertEquals(irbFileHandleId, captured.getIrbFileHandleId());
		assertEquals(Arrays.asList(attachmentId), captured.getAttachments());
		assertEquals(accessors, captured.getAccessorChanges());
		assertTrue(captured.getIsRenewalSubmission());
		assertEquals(publication, captured.getPublication());
		assertEquals(summaryOfUse, captured.getSummaryOfUse());
		assertEquals(SubmissionState.SUBMITTED, captured.getState());
		// A managed ACT requirement collects its answers as request level fields rather than as
		// schema data, so there is nothing to validate against a schema and no form template.
		assertNull(captured.getSchemaData());
		assertNull(captured.getFormTemplateRef());
		verifyNoInteractions(mockSchemaDataValidator);
		verify(mockSubscriptionDao).create(userId, submissionId, SubscriptionObjectType.DATA_ACCESS_SUBMISSION_STATUS);
		
		MessageToSend expectedMessage = new MessageToSend()
				.withUserId(userIdLong)
				.withObjectType(ObjectType.DATA_ACCESS_SUBMISSION)
				.withObjectId(submissionId)
				.withChangeType(ChangeType.CREATE);
		
		verify(mockTransactionalMessenger).sendMessageAfterCommit(expectedMessage);
		
		verify(mockAccessAprovalManager).validateHasAccessorRequirement(mockAccessRequirement, accessorIds);
		
		verify(mockTransactionalMessenger).publishMessageAfterCommit(eventCaptor.capture());
		DataAccessSubmissionEvent event = eventCaptor.getValue();
		assertNotNull(event);
		assertEquals(ObjectType.DATA_ACCESS_SUBMISSION_EVENT, event.getObjectType());
		assertEquals(submissionId, event.getObjectId());
		assertNotNull(event.getTimestamp());
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirement() {
		// the schema based requirement describes the IRB approval through its bound schema, so it is
		// not collected, while the attachments are the file handles that the schema's answers reference
		FormTemplateReference formTemplateRef = new FormTemplateReference().setTemplateId("123").setTemplateVersionNumber(2L);
		JsonSchemaAccessRequirement jsonSchemaAr = new JsonSchemaAccessRequirement()
			.setVersionNumber(accessRequirementVersion)
			.setIsDUCRequired(true)
			.setFormTemplateRef(formTemplateRef);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(jsonSchemaAr);
		when(mockForumDao.getForumByObjectIdAndType(accessRequirementId, ForumObjectType.ACCESS_REQUIREMENT))
				.thenReturn(mockForum);
		JSONObjectAdapter validatedAnswers = new JSONObjectAdapterImpl(new JSONObject().put("projectLead", "Dr. Lead")
				.put(JsonSchemaConstants.SUBMISSION_CONTEXT_PROPERTY,
						DataAccessRequestType.RENEWAL.name()));
		when(mockSchemaDataValidator.validate(jsonSchemaAr, request)).thenReturn(validatedAnswers);
		request.setAttachments(List.of("123"));

		// call under test
		manager.create(mockUser, csRequest);

		ArgumentCaptor<Submission> submissionCaptor = ArgumentCaptor.forClass(Submission.class);
		verify(mockSubmissionDao).createSubmission(submissionCaptor.capture());
		Submission captured = submissionCaptor.getValue();
		assertEquals(accessRequirementId, captured.getAccessRequirementId());
		assertEquals(accessRequirementVersion, captured.getAccessRequirementVersion());
		assertEquals(ducFileHandleId, captured.getDucFileHandleId());
		assertNull(captured.getIrbFileHandleId());
		// The file handles the client listed were access checked when the request was saved
		assertEquals(List.of("123"), captured.getAttachments());
		assertEquals(accessors, captured.getAccessorChanges());
		assertEquals(SubmissionState.SUBMITTED, captured.getState());
		// The answers are snapshotted as they were validated, so the submission is reviewed under
		// the terms it was submitted against, with the form template they were validated against.
		assertEquals(validatedAnswers, captured.getSchemaData());
		assertEquals(formTemplateRef, captured.getFormTemplateRef());

		verify(mockAccessAprovalManager).validateHasAccessorRequirement(jsonSchemaAr, accessorIds);
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirementAndValidationFailure() {
		JsonSchemaAccessRequirement jsonSchemaAr = new JsonSchemaAccessRequirement()
			.setVersionNumber(accessRequirementVersion)
			.setIsDUCRequired(true);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(jsonSchemaAr);
		when(mockSchemaDataValidator.validate(jsonSchemaAr, request))
				.thenThrow(new IllegalArgumentException("The request data is invalid: nope"));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.create(mockUser, csRequest);
		}).getMessage();

		assertEquals("The request data is invalid: nope", message);
		verify(mockSubmissionDao, never()).createSubmission(any());
	}

	@Test
	public void testCreateWithJsonSchemaAccessRequirementAndMissingDUC() {
		JsonSchemaAccessRequirement jsonSchemaAr = new JsonSchemaAccessRequirement()
			.setVersionNumber(accessRequirementVersion)
			.setIsDUCRequired(true);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(jsonSchemaAr);
		request.setDucFileHandleId(null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.create(mockUser, csRequest);
		}).getMessage();

		assertEquals("You must provide a Data Use Certification document.", message);
		verify(mockSubmissionDao, never()).createSubmission(any());
	}

	@Test
	public void testCreateWithNonRenewal() {
		Request request = new Request();
		request.setId(requestId);
		request.setResearchProjectId(researchProjectId);
		request.setAccessRequirementId(accessRequirementId);
		request.setDucFileHandleId(ducFileHandleId);
		request.setIrbFileHandleId(irbFileHandleId);
		request.setAttachments(Arrays.asList(attachmentId));
		request.setAccessorChanges(accessors);
		request.setEtag(etag);
		when(mockRequestManager.getRequestForSubmission(requestId)).thenReturn(request);
		when(mockForumDao.getForumByObjectIdAndType(accessRequirementId, ForumObjectType.ACCESS_REQUIREMENT))
				.thenReturn(mockForum);
		manager.create(mockUser, csRequest);
		ArgumentCaptor<Submission> submissionCaptor = ArgumentCaptor.forClass(Submission.class);
		verify(mockSubmissionDao).createSubmission(submissionCaptor.capture());
		Submission captured = submissionCaptor.getValue();
		assertNotNull(captured);
		assertNotNull(captured.getSubmittedOn());
		assertEquals(userId, captured.getSubmittedBy());
		assertEquals(mockResearchProject, captured.getResearchProjectSnapshot());
		assertEquals(requestId, captured.getRequestId());
		assertEquals(accessRequirementId, captured.getAccessRequirementId());
		assertEquals(ducFileHandleId, captured.getDucFileHandleId());
		assertEquals(irbFileHandleId, captured.getIrbFileHandleId());
		assertEquals(Arrays.asList(attachmentId), captured.getAttachments());
		assertEquals(accessors, captured.getAccessorChanges());
		assertFalse(captured.getIsRenewalSubmission());
		assertNull(captured.getPublication());
		assertNull(captured.getSummaryOfUse());
		assertEquals(SubmissionState.SUBMITTED, captured.getState());
		verify(mockSubscriptionDao).create(userId, submissionId, SubscriptionObjectType.DATA_ACCESS_SUBMISSION_STATUS);
		
		MessageToSend expectedMessage = new MessageToSend()
				.withUserId(userIdLong)
				.withObjectType(ObjectType.DATA_ACCESS_SUBMISSION)
				.withObjectId(submissionId)
				.withChangeType(ChangeType.CREATE);
		
		verify(mockTransactionalMessenger).sendMessageAfterCommit(expectedMessage);
	}

	@Test
	public void testCancelNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.cancel(null, submissionId);
		});
	}

	@Test
	public void testCancelNullSubmissionId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.cancel(mockUser, null);
		});
	}

	@Test
	public void testCancelWithNotFoundSubmission() {
		when(mockSubmissionDao.getForUpdate(submissionId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.cancel(mockUser, submissionId);
		});
	}

	@Test
	public void testCancelSubmissionUserHasNotSubmitted() {
		Submission submission = new Submission();
		submission.setSubmittedBy("111");
		submission.setState(SubmissionState.SUBMITTED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		assertThrows(UnauthorizedException.class, ()->{
			manager.cancel(mockUser, submissionId);
		});
	}

	@Test
	public void testCancelApprovedSubmission() {
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.APPROVED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.cancel(mockUser, submissionId);
		});
	}

	@Test
	public void testCancelRejectedSubmission() {
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.REJECTED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.cancel(mockUser, submissionId);
		});
	}

	@Test
	public void testCancelCanceledSubmission() {
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.CANCELLED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.cancel(mockUser, submissionId);
		});
	}

	@Test
	public void testCancel() {
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.SUBMITTED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockSubmissionDao.cancel(eq(submissionId), eq(userId), anyLong(), anyString()))
				.thenReturn(mockSubmissionStatus);
		assertEquals(mockSubmissionStatus, manager.cancel(mockUser, submissionId));
	}
	
	@Test
	public void testDeleteSumbission() {
		
		// method under test
		manager.deleteSubmission(actUser, submissionId);
		
		verify(mockSubmissionDao).delete((submissionId));
	}

	@Test
	public void testDeleteSumbissionUnauthorized() {
		
		// method under test
		assertThrows(UnauthorizedException.class, () -> {
			manager.deleteSubmission(mockUser, submissionId);
		});
		
		verify(mockSubmissionDao, never()).delete((submissionId));
	}

	@Test
	public void testUpdateStatusWithNullUserInfo() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(null, request);
		});
	}

	@Test
	public void testUpdateStatusWithRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(mockUser, null);
		});
	}

	@Test
	public void testUpdateStatusWithNullSubmissionId() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setNewState(SubmissionState.APPROVED);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(mockUser, request);
		});
	}

	@Test
	public void testUpdateStatusWithNullNewState() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(mockUser, request);
		});
	}

	@Test
	public void testUpdateStatusWithCancelledState() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.CANCELLED);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(mockUser, request);
		});
	}

	@Test
	public void testUpdateStatusWithSubmittedState() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.SUBMITTED);
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(mockUser, request);
		});
	}

	@Test
	public void testUpdateStatusUnauthorized() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.accessDenied("Nope"));
		
		assertThrows(UnauthorizedException.class, ()->{
			manager.updateStatus(mockUser, request);
		});
	}

	@Test
	public void testUpdateStatusSubmissionNotFound() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.updateStatus(actUser, request);
		});
	}

	@Test
	public void testUpdateStatusCancelledSubmission() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.CANCELLED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(actUser, request);
		});
	}

	@Test
	public void testUpdateStatusRejectedSubmission() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.REJECTED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(actUser, request);
		});
	}

	@Test
	public void testUpdateStatusApprovedSubmission() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.APPROVED);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		assertThrows(IllegalArgumentException.class, ()->{
			manager.updateStatus(actUser, request);
		});
	}

	@Test
	public void testUpdateStatusRejected() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.REJECTED);
		String reason = "rejectedReason";
		request.setRejectedReason(reason);
		Submission submission = new Submission();
		submission.setSubmittedBy(userId);
		submission.setState(SubmissionState.SUBMITTED);
		submission.setAccessRequirementId(accessRequirementId);
		submission.setAccessorChanges(accessors);
		submission.setEtag(etag);
		submission.setId(submissionId);
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockSubmissionDao.updateSubmissionStatus(eq(submissionId),
				eq(SubmissionState.REJECTED), eq(reason), eq(actUser.getId().toString()),
				anyLong())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		// call under test
		assertEquals(submission, manager.updateStatus(actUser, request));
		
		MessageToSend expectedMessage = new MessageToSend()
				.withUserId(actUser.getId())
				.withObjectType(ObjectType.DATA_ACCESS_SUBMISSION_STATUS)
				.withObjectId(submissionId)
				.withChangeType(ChangeType.UPDATE);
		
		verify(mockTransactionalMessenger).sendMessageAfterCommit(expectedMessage);
		verify(mockRequestManager, never()).updateApprovedRequest(anyString());
	}

	@Test
	public void testUpdateStatusApproved() {
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		AccessorChange accesorChange1 = new AccessorChange();
		accesorChange1.setUserId(userId);
		accesorChange1.setType(AccessType.RENEW_ACCESS);
		AccessorChange accesorChange2 = new AccessorChange();
		accesorChange2.setUserId("2");
		accesorChange2.setType(AccessType.REVOKE_ACCESS);
		AccessorChange accesorChange3 = new AccessorChange();
		accesorChange3.setUserId("3");
		accesorChange3.setType(AccessType.GAIN_ACCESS);
		accessors = Arrays.asList(accesorChange1, accesorChange2, accesorChange3);
		accessorIds = Sets.newHashSet(userId);
		String reason = "rejectedReason";
		request.setRejectedReason(reason);
		submission.setAccessorChanges(accessors);

		when(mockSubmissionDao.updateSubmissionStatus(eq(submissionId),
				eq(SubmissionState.APPROVED), eq(reason), eq(actUser.getId().toString()),
				anyLong())).thenReturn(submission);
		
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		
		// call under test
		assertEquals(submission, manager.updateStatus(actUser, request));
		
		verify(mockAccessAprovalManager).revokeGroupUnchecked(actUser, accessRequirementId, userId, Arrays.asList(userId, "2"));
		
		ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);
		
		verify(mockAccessApprovalDao).createOrUpdateBatch(captor.capture());
		List<AccessApproval> approvals = captor.getValue();
		assertEquals(2, approvals.size());
		AccessApproval approval1 = approvals.get(0);
		assertEquals(userId, approval1.getAccessorId());
		assertEquals(actUser.getId().toString(), approval1.getCreatedBy());
		assertNotNull(approval1.getCreatedOn());
		assertEquals(actUser.getId().toString(), approval1.getModifiedBy());
		assertNotNull(approval1.getModifiedOn());
		assertNull(approval1.getExpiredOn());
		assertEquals(approval1.getState(), ApprovalState.APPROVED);
		assertEquals(accessRequirementId, approval1.getRequirementId().toString());
		AccessApproval approval3 = approvals.get(1);
		assertEquals("3", approval3.getAccessorId());
		assertEquals(actUser.getId().toString(), approval3.getCreatedBy());
		assertNotNull(approval3.getCreatedOn());
		assertEquals(actUser.getId().toString(), approval3.getModifiedBy());
		assertNotNull(approval3.getModifiedOn());
		assertNull(approval3.getExpiredOn());
		assertEquals(approval3.getState(), ApprovalState.APPROVED);
		assertEquals(accessRequirementId, approval3.getRequirementId().toString());
		
		MessageToSend expectedMessage = new MessageToSend()
				.withUserId(actUser.getId())
				.withObjectType(ObjectType.DATA_ACCESS_SUBMISSION_STATUS)
				.withObjectId(submissionId)
				.withChangeType(ChangeType.UPDATE);

		verify(mockTransactionalMessenger).sendMessageAfterCommit(expectedMessage);
		verify(mockRequestManager).updateApprovedRequest(requestId);
	}

	@Test
	public void testUpdateStatusApprovedWithExpiration() {
		when(mockAccessRequirement.getExpirationPeriod()).thenReturn(30*24*60*60*1000L);
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		String reason = "rejectedReason";
		request.setRejectedReason(reason);
		submission.setAccessorChanges(accessors);
		
		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockSubmissionDao.updateSubmissionStatus(eq(submissionId),
				eq(SubmissionState.APPROVED), eq(reason), eq(actUser.getId().toString()),
				anyLong())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		
		// call under test
		assertEquals(submission, manager.updateStatus(actUser, request));

		verify(mockAccessAprovalManager).revokeGroupUnchecked(actUser, accessRequirementId, userId, Arrays.asList(userId));
		
		ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);

		verify(mockAccessApprovalDao).createOrUpdateBatch(captor.capture());
		List<AccessApproval> approvals = captor.getValue();
		assertEquals(1, approvals.size());
		AccessApproval approval = approvals.get(0);
		assertEquals(userId, approval.getAccessorId());
		assertEquals(actUser.getId().toString(), approval.getCreatedBy());
		assertNotNull(approval.getCreatedOn());
		assertEquals(actUser.getId().toString(), approval.getModifiedBy());
		assertNotNull(approval.getModifiedOn());
		assertNotNull(approval.getExpiredOn());
		assertEquals(approval.getState(), ApprovalState.APPROVED);
		assertEquals(accessRequirementId, approval.getRequirementId().toString());
		
		MessageToSend expectedMessage = new MessageToSend()
				.withUserId(actUser.getId())
				.withObjectType(ObjectType.DATA_ACCESS_SUBMISSION_STATUS)
				.withObjectId(submissionId)
				.withChangeType(ChangeType.UPDATE);

		verify(mockTransactionalMessenger).sendMessageAfterCommit(expectedMessage);
		verify(mockRequestManager).updateApprovedRequest(requestId);
	}

	@Test
	public void testUpdateStatusApprovedWithJsonSchemaAccessRequirement() {
		long expirationPeriod = 30*24*60*60*1000L;
		when(mockAccessRequirementDao.get(accessRequirementId))
			.thenReturn(new JsonSchemaAccessRequirement().setExpirationPeriod(expirationPeriod));
		SubmissionStateChangeRequest request = new SubmissionStateChangeRequest();
		request.setSubmissionId(submissionId);
		request.setNewState(SubmissionState.APPROVED);
		submission.setAccessorChanges(accessors);

		when(mockSubmissionDao.getForUpdate(submissionId)).thenReturn(submission);
		when(mockSubmissionDao.updateSubmissionStatus(eq(submissionId),
				eq(SubmissionState.APPROVED), eq(null), eq(actUser.getId().toString()),
				anyLong())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());

		// call under test
		assertEquals(submission, manager.updateStatus(actUser, request));

		ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);
		verify(mockAccessApprovalDao).createOrUpdateBatch(captor.capture());
		List<AccessApproval> approvals = captor.getValue();
		assertEquals(1, approvals.size());
		AccessApproval approval = approvals.get(0);
		assertEquals(ApprovalState.APPROVED, approval.getState());
		// the expiration period of the schema based requirement drives the approval expiration
		assertNotNull(approval.getExpiredOn());
		verify(mockRequestManager).updateApprovedRequest(requestId);
	}

	@Test
	public void testListSubmissionsWithNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.listSubmission(null, new SubmissionPageRequest());
		});
	}

	@Test
	public void testListSubmissionsWithNullRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.listSubmission(mockUser, null);
		});
	}

	@Test
	public void testListSubmissionsWithNullAccessRequirementId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.listSubmission(mockUser, new SubmissionPageRequest());
		});
	}

	@Test
	public void testListSubmissionsUnauthorized() {
		SubmissionPageRequest request = new SubmissionPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		assertThrows(UnauthorizedException.class, ()->{
			manager.listSubmission(mockUser, request);
		});
	}

	@Test
	public void testListSubmissionsAuthorized() {
		SubmissionPageRequest request = new SubmissionPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		request.setFilterBy(SubmissionState.SUBMITTED);
		request.setOrderBy(SubmissionOrder.CREATED_ON);
		request.setIsAscending(true);
		request.setAccessorId("123");
		List<Submission> list = new LinkedList<Submission>();
		when(mockSubmissionDao.getSubmissions(any(), any(), any(), any(), anyBoolean(), anyLong(), anyLong())).thenReturn(list);
		// call under test
		SubmissionPage page = manager.listSubmission(actUser, request);
		assertNotNull(page);
		assertEquals(page.getResults(), list);

		verify(mockSubmissionDao).getSubmissions(request.getAccessRequirementId(),
				request.getFilterBy(), request.getAccessorId(), request.getOrderBy(), request.getIsAscending(), NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET);
	}

	@Test
	public void testListResearchProjectsForApprovedSubmissionsWithNullRequest() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.listInfoForApprovedSubmissions(mockUser, null);
		});
	}

	@Test
	public void testListResearchProjectsForApprovedSubmissionsWithNullAccessRequirementId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.listInfoForApprovedSubmissions(mockUser, new SubmissionInfoPageRequest());
		});
	}
	
	@Test
	public void testListResearchProjectsForApprovedSubmissionsNotManaged() {
		AccessRequirement wrongARType = new ACTAccessRequirement();
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(wrongARType);
		SubmissionInfoPageRequest request = new SubmissionInfoPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		
		assertThrows(IllegalArgumentException.class, ()->{
			// method under test
			manager.listInfoForApprovedSubmissions(mockUser, request);
		});
		verify(mockSubmissionDao, never()).getSubmissions(any(), any(), any(), any(), any(), anyLong(), anyLong());
	}
	
	@Test
	public void testListResearchProjectsForApprovedSubmissionsNotPublic() {
		ManagedACTAccessRequirement privateAR = new ManagedACTAccessRequirement();
		privateAR.setIsIDUPublic(false);
		SubmissionInfoPageRequest request = new SubmissionInfoPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(privateAR);
		
		assertThrows(IllegalArgumentException.class, ()->{
			// method under test
			manager.listInfoForApprovedSubmissions(mockUser, request);
		});
		verify(mockSubmissionDao, never()).getSubmissions(any(), any(), any(), any(), any(), anyLong(), anyLong());
	}

	@Test
	public void testListResearchProjectsForApprovedSubmissionsAuthorizedNotACT() {
		SubmissionInfoPageRequest request = new SubmissionInfoPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		
		List<SubmissionInfo> expected = new ArrayList<SubmissionInfo>();
		expected.add(new SubmissionInfo());
		
		when(mockSubmissionDao.listInfoForApprovedSubmissions(accessRequirementId, 
				NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET, false)).thenReturn(expected);
		
		// call under test
		SubmissionInfoPage page = manager.listInfoForApprovedSubmissions(mockUser, request);
		
		assertNotNull(page);
		
		List<SubmissionInfo> actual = page.getResults();
		assertEquals(expected, actual);
		// in this test we've returned the last page, so the next page token will be null
		assertNull(page.getNextPageToken());

		verify(mockSubmissionDao).listInfoForApprovedSubmissions(accessRequirementId,
				NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET, false);
	}

	@Test
	public void testListResearchProjectsForApprovedSubmissionsAuthorizedIsACT() {
		SubmissionInfoPageRequest request = new SubmissionInfoPageRequest();
		request.setAccessRequirementId(accessRequirementId);
		
		List<SubmissionInfo> expected = new ArrayList<SubmissionInfo>();
		expected.add(new SubmissionInfo());
		
		
		when(mockSubmissionDao.listInfoForApprovedSubmissions(accessRequirementId, 
				NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET, true)).thenReturn(expected);
		
		// call under test
		SubmissionInfoPage page = manager.listInfoForApprovedSubmissions(actUser, request);
		
		assertNotNull(page);
		
		List<SubmissionInfo> actual = page.getResults();
		assertEquals(expected, actual);
		// in this test we've returned the last page, so the next page token will be null
		assertNull(page.getNextPageToken());

		verify(mockSubmissionDao).listInfoForApprovedSubmissions(accessRequirementId,
				NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET, true);
	}

	@Test
	public void testListInfoForApprovedSubmissionsWithJsonSchemaAccessRequirement() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new JsonSchemaAccessRequirement());
		SubmissionInfoPageRequest request = new SubmissionInfoPageRequest().setAccessRequirementId(accessRequirementId);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listInfoForApprovedSubmissions(mockUser, request);
		}).getMessage();

		assertEquals("Cannot list research projects for a JsonSchemaAccessRequirement,"
				+ " use POST /accessRequirement/{requirementId}/publicSubmissionInfo instead.", message);
		verifyNoInteractions(mockSubmissionDao);
	}

	@Test
	public void testListPublicSubmissionInfoWithNullRequest() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(null);
		});
		verifyNoInteractions(mockAccessRequirementDao, mockSubmissionDao);
	}

	@Test
	public void testListPublicSubmissionInfoWithNullAccessRequirementId() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(new PublicSubmissionInfoPageRequest());
		});
		verifyNoInteractions(mockAccessRequirementDao, mockSubmissionDao);
	}

	@Test
	public void testListPublicSubmissionInfoWithUnsupportedAccessRequirement() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new ACTAccessRequirement());

		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(publicInfoRequest(null));
		});
		verifyNoInteractions(mockSubmissionDao);
	}

	@Test
	public void testListPublicSubmissionInfoWithManagedACTAccessRequirementWithPrivateIDU() {
		when(mockAccessRequirementDao.get(accessRequirementId))
				.thenReturn(new ManagedACTAccessRequirement().setIsIDUPublic(false));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(publicInfoRequest(null));
		}).getMessage();

		assertEquals("Cannot list public submission info for an access requirement whose IDUs are not public.", message);
		verifyNoInteractions(mockSubmissionDao);
	}

	@Test
	public void testListPublicSubmissionInfoWithManagedACTAccessRequirement() {
		when(mockAccessRequirementDao.get(accessRequirementId))
				.thenReturn(new ManagedACTAccessRequirement().setIsIDUPublic(true));
		Submission first = approvedSubmission("11", 2L).setResearchProjectSnapshot(new ResearchProject()
				.setInstitution("Sage").setProjectLead("Dr. Lead").setIntendedDataUseStatement("Research"));
		Submission second = approvedSubmission("12", 1L).setResearchProjectSnapshot(new ResearchProject()
				.setInstitution("Other").setProjectLead("Dr. Other").setIntendedDataUseStatement("More research"));
		when(mockSubmissionDao.listLatestApprovedSubmissionPerRequest(accessRequirementId,
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET)).thenReturn(new ArrayList<>(List.of(first, second)));

		// call under test
		PublicSubmissionInfoPage page = manager.listPublicSubmissionInfo(publicInfoRequest(null));

		// The research project is disclosed and the accessors never are
		assertPageEquals(new PublicSubmissionInfoPage().setResults(List.of(
				publicInfo("11", 2L, null, "{\"institution\":\"Sage\",\"projectLead\":\"Dr. Lead\",\"intendedDataUseStatement\":\"Research\"}"),
				publicInfo("12", 1L, null, "{\"institution\":\"Other\",\"projectLead\":\"Dr. Other\",\"intendedDataUseStatement\":\"More research\"}"))),
				page);
		verifyNoInteractions(mockFormTemplateManager);
	}

	@Test
	public void testListPublicSubmissionInfoWithTemplateVersions() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(publicSchemaAR());
		FormTemplateReference v1 = new FormTemplateReference().setTemplateId("123").setTemplateVersionNumber(1L);
		FormTemplateReference v2 = new FormTemplateReference().setTemplateId("123").setTemplateVersionNumber(2L);
		// Version 2 makes the project lead private and the institution name public
		when(mockFormTemplateManager.getVersion("123", 1L)).thenReturn(
				template(publicField("/projectLead", true), publicField("/institution/name", false), publicField("/secret", null)));
		when(mockFormTemplateManager.getVersion("123", 2L)).thenReturn(
				template(publicField("/projectLead", false), publicField("/institution/name", true), publicField("/a~1b", true),
						publicField("/unanswered", true)));
		String answers = "{\"projectLead\":\"Dr. Lead\",\"institution\":{\"name\":\"Sage\",\"city\":\"Seattle\"},"
				+ "\"secret\":\"hidden\",\"a/b\":42}";
		Submission onV2 = approvedSubmission("11", 3L).setFormTemplateRef(v2).setSchemaData(json(answers));
		Submission onV1 = approvedSubmission("12", 2L).setFormTemplateRef(v1).setSchemaData(json(answers));
		Submission alsoOnV1 = approvedSubmission("13", 1L).setFormTemplateRef(v1)
				.setSchemaData(json("{\"projectLead\":\"Dr. Other\"}"));
		when(mockSubmissionDao.listLatestApprovedSubmissionPerRequest(accessRequirementId,
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET))
				.thenReturn(new ArrayList<>(List.of(onV2, onV1, alsoOnV1)));

		// call under test
		PublicSubmissionInfoPage page = manager.listPublicSubmissionInfo(publicInfoRequest(null));

		// Each submission discloses what its own template version marked public, in the shape it was answered in
		assertPageEquals(new PublicSubmissionInfoPage().setResults(List.of(
				publicInfo("11", 3L, v2, "{\"institution\":{\"name\":\"Sage\"},\"a/b\":42}"),
				publicInfo("12", 2L, v1, "{\"projectLead\":\"Dr. Lead\"}"),
				publicInfo("13", 1L, v1, "{\"projectLead\":\"Dr. Other\"}"))), page);
		// Each template version is read once per page
		verify(mockFormTemplateManager).getVersion("123", 1L);
		verify(mockFormTemplateManager).getVersion("123", 2L);
	}

	@Test
	public void testListPublicSubmissionInfoWithJsonSchemaAccessRequirementNotPublic() {
		when(mockAccessRequirementDao.get(accessRequirementId))
				.thenReturn(new JsonSchemaAccessRequirement().setAreApprovedSubmissionsPublic(false));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(publicInfoRequest(null));
		}).getMessage();

		assertEquals("Cannot list public submission info for an access requirement whose approved submissions are not public.",
				message);
		verifyNoInteractions(mockSubmissionDao, mockFormTemplateManager);
	}

	@Test
	public void testListPublicSubmissionInfoWithJsonSchemaAccessRequirementWithoutOptIn() {
		// An access requirement created before the setting existed has none, which keeps its approvals private
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(new JsonSchemaAccessRequirement());

		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			manager.listPublicSubmissionInfo(publicInfoRequest(null));
		});
		verifyNoInteractions(mockSubmissionDao, mockFormTemplateManager);
	}

	@Test
	public void testListPublicSubmissionInfoWithUnusualPropertyNames() {
		when(mockAccessRequirementDao.get(accessRequirementId)).thenReturn(publicSchemaAR());
		FormTemplateReference v1 = new FormTemplateReference().setTemplateId("123").setTemplateVersionNumber(1L);
		// The property named "" inside 'a', the property named p\"q, the property 'c~d' inside the property 'x/y',
		// and two properties of 'institution'
		when(mockFormTemplateManager.getVersion("123", 1L)).thenReturn(template(publicField("/a/", true),
				publicField("/p\\\"q", true), publicField("/x~1y/c~0d", true), publicField("/institution/name", true),
				publicField("/institution/city", true)));
		// Each public answer sits next to a private one that a differently parsed path would reach
		JSONObject answers = new JSONObject()
				.put("a", new JSONObject().put("", "public").put("secret", "PRIVATE"))
				.put("p\\\"q", "public").put("p\"q", "PRIVATE")
				.put("x/y", new JSONObject().put("c~d", 1).put("c/d", "PRIVATE"))
				.put("institution", new JSONObject().put("name", "Sage").put("city", "Seattle").put("country", "PRIVATE"));
		Submission submission = approvedSubmission("11", 1L).setFormTemplateRef(v1)
				.setSchemaData(new JSONObjectAdapterImpl(answers));
		when(mockSubmissionDao.listLatestApprovedSubmissionPerRequest(accessRequirementId,
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET)).thenReturn(new ArrayList<>(List.of(submission)));

		// call under test
		PublicSubmissionInfoPage page = manager.listPublicSubmissionInfo(publicInfoRequest(null));

		JSONObject expected = new JSONObject()
				.put("a", new JSONObject().put("", "public"))
				.put("p\\\"q", "public")
				.put("x/y", new JSONObject().put("c~d", 1))
				.put("institution", new JSONObject().put("name", "Sage").put("city", "Seattle"));
		assertPageEquals(new PublicSubmissionInfoPage().setResults(List.of(
				publicInfo("11", 1L, v1, "{}").setPublicValues(new JSONObjectAdapterImpl(expected)))), page);
	}

	@Test
	public void testListPublicSubmissionInfoWithNextPage() {
		when(mockAccessRequirementDao.get(accessRequirementId))
				.thenReturn(new ManagedACTAccessRequirement().setIsIDUPublic(true));
		when(mockSubmissionDao.listLatestApprovedSubmissionPerRequest(accessRequirementId, 2L, 1L)).thenReturn(
				new ArrayList<>(List.of(approvedSubmission("11", 2L), approvedSubmission("12", 1L))));

		// call under test
		PublicSubmissionInfoPage page = manager.listPublicSubmissionInfo(
				publicInfoRequest(new NextPageToken(1L, 1L).toToken()));

		assertPageEquals(new PublicSubmissionInfoPage().setResults(List.of(publicInfo("11", 2L, null, "{}")))
				.setNextPageToken(new NextPageToken(1L, 2L).toToken()), page);
	}

	private static JsonSchemaAccessRequirement publicSchemaAR() {
		return new JsonSchemaAccessRequirement().setAreApprovedSubmissionsPublic(true);
	}

	private PublicSubmissionInfoPageRequest publicInfoRequest(String nextPageToken) {
		return new PublicSubmissionInfoPageRequest().setAccessRequirementId(accessRequirementId)
				.setNextPageToken(nextPageToken);
	}

	/**
	 * An approved submission carrying the accessor changes that must never be disclosed.
	 */
	private static Submission approvedSubmission(String submittedBy, long modifiedOn) {
		return new Submission().setSubmittedBy(submittedBy).setModifiedOn(new Date(modifiedOn))
				.setState(SubmissionState.APPROVED).setAccessorChanges(
						List.of(new AccessorChange().setUserId(submittedBy).setType(AccessType.GAIN_ACCESS)));
	}

	private static PublicSubmissionInfo publicInfo(String submittedBy, long modifiedOn,
			FormTemplateReference templateRef, String publicValuesJson) {
		return new PublicSubmissionInfo().setSubmittedBy(submittedBy).setModifiedOn(new Date(modifiedOn))
				.setTemplateRef(templateRef).setPublicValues(json(publicValuesJson));
	}

	private static FormTemplate template(FormTemplateField... fields) {
		// The fields are split across steps, since a field is found in whichever step holds it
		return new FormTemplate().setSteps(List.of(
				new FormTemplateStep().setFields(List.of(fields).subList(0, 1)),
				new FormTemplateStep().setFields(List.of(fields).subList(1, fields.length))));
	}

	private static FormTemplateField publicField(String schemaPath, Boolean isPublic) {
		return new FormTemplateField().setSchemaPath(schemaPath).setIsPublic(isPublic);
	}

	private static JSONObjectAdapter json(String json) {
		return new JSONObjectAdapterImpl(new JSONObject(json));
	}

	/**
	 * The public values are free-form JSON, which compares by identity, so the pages are compared as
	 * the JSON a caller receives.
	 */
	private static void assertPageEquals(PublicSubmissionInfoPage expected, PublicSubmissionInfoPage actual) {
		try {
			JSONObject expectedJson = new JSONObject(EntityFactory.createJSONStringForEntity(expected));
			JSONObject actualJson = new JSONObject(EntityFactory.createJSONStringForEntity(actual));
			assertTrue(expectedJson.similar(actualJson), () -> "expected: " + expectedJson + " but was: " + actualJson);
		} catch (JSONObjectAdapterException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	public void testGetAccessRequirementStatusWithNullUser() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.getAccessRequirementStatus(null, accessRequirementId);
		});
	}

	@Test
	public void testGetAccessRequirementStatusWithNullAccessRequirementId() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.getAccessRequirementStatus(mockUser, null);
		});
	}

	@Test
	public void testGetAccessRequirementStatusWithNonExistingAccessRequirement() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenThrow(new NotFoundException(""));
		assertThrows(NotFoundException.class, ()->{
			manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		});
	}

	@Test
	public void testGetAccessRequirementStatusToUNotApproved() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(TermsOfUseAccessRequirement.class.getName());
		when(mockAccessApprovalDao.getActiveApprovalsForUser(
				accessRequirementId, userId))
			.thenReturn(new LinkedList<AccessApproval>());
		// call under test
		AccessRequirementStatus status = manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		assertNotNull(status);
		assertTrue(status instanceof BasicAccessRequirementStatus);
		BasicAccessRequirementStatus basicStatus = (BasicAccessRequirementStatus) status;
		assertEquals(accessRequirementId, basicStatus.getAccessRequirementId());
		assertFalse(basicStatus.getIsApproved());
		assertNull(basicStatus.getExpiredOn());
		verify(mockAccessRequirementDao).getConcreteType(accessRequirementId);
		verify(mockAccessApprovalDao).getActiveApprovalsForUser(
				accessRequirementId, userId);
	}

	@Test
	public void testGetAccessRequirementStatusToUApproved() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(TermsOfUseAccessRequirement.class.getName());
		AccessApproval approval = new AccessApproval();
		approval.setAccessorId(userId);
		approval.setRequirementId(Long.parseLong(accessRequirementId));
		approval.setExpiredOn(new Date());
		when(mockAccessApprovalDao.getActiveApprovalsForUser(
				accessRequirementId, userId))
			.thenReturn(Arrays.asList(approval));
		AccessRequirementStatus status = manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		assertNotNull(status);
		assertTrue(status instanceof BasicAccessRequirementStatus);
		BasicAccessRequirementStatus basicStatus = (BasicAccessRequirementStatus) status;
		assertEquals(accessRequirementId, basicStatus.getAccessRequirementId());
		assertTrue(basicStatus.getIsApproved());
		assertEquals(basicStatus.getExpiredOn(), approval.getExpiredOn());
		verify(mockAccessRequirementDao).getConcreteType(accessRequirementId);
		verify(mockAccessApprovalDao).getActiveApprovalsForUser(
				accessRequirementId, userId);
	}

	/*
	 * PLFM-4501
	 */
	@Test
	public void testGetAccessRequirementStatusSelfSignApproved() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(SelfSignAccessRequirement.class.getName());
		AccessApproval approval = new AccessApproval();
		approval.setAccessorId(userId);
		approval.setRequirementId(Long.parseLong(accessRequirementId));
		approval.setExpiredOn(new Date());
		when(mockAccessApprovalDao.getActiveApprovalsForUser(
				accessRequirementId, userId))
			.thenReturn(Arrays.asList(approval));
		AccessRequirementStatus status = manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		assertNotNull(status);
		assertTrue(status instanceof BasicAccessRequirementStatus);
		BasicAccessRequirementStatus basicStatus = (BasicAccessRequirementStatus) status;
		assertEquals(accessRequirementId, basicStatus.getAccessRequirementId());
		assertTrue(basicStatus.getIsApproved());
		assertEquals(basicStatus.getExpiredOn(), approval.getExpiredOn());
		verify(mockAccessRequirementDao).getConcreteType(accessRequirementId);
		verify(mockAccessApprovalDao).getActiveApprovalsForUser(
				accessRequirementId, userId);
	}

	@Test
	public void testGetAccessRequirementStatusACTApproved() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(ACTAccessRequirement.class.getName());
		AccessApproval approval = new AccessApproval();
		approval.setAccessorId(userId);
		approval.setRequirementId(Long.parseLong(accessRequirementId));
		approval.setExpiredOn(new Date());
		when(mockAccessApprovalDao.getActiveApprovalsForUser(
				accessRequirementId, userId))
			.thenReturn(Arrays.asList(approval));
		AccessRequirementStatus status = manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		assertNotNull(status);
		assertTrue(status instanceof BasicAccessRequirementStatus);
		BasicAccessRequirementStatus basicStatus = (BasicAccessRequirementStatus) status;
		assertEquals(accessRequirementId, basicStatus.getAccessRequirementId());
		assertTrue(basicStatus.getIsApproved());
		assertEquals(basicStatus.getExpiredOn(), approval.getExpiredOn());
		verify(mockAccessRequirementDao).getConcreteType(accessRequirementId);
		verify(mockAccessApprovalDao).getActiveApprovalsForUser(
				accessRequirementId, userId);
	}

	@Test
	public void testGetAccessRequirementStatusACT() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(ManagedACTAccessRequirement.class.getName());
		when(mockSubmissionDao.getStatusByRequirementIdAndPrincipalId(accessRequirementId, userId))
			.thenReturn(mockSubmissionStatus);
		AccessRequirementStatus arStatus = manager.getAccessRequirementStatus(mockUser, accessRequirementId);
		assertNotNull(arStatus);
		assertEquals(accessRequirementId, arStatus.getAccessRequirementId());
		assertFalse(arStatus.getIsApproved());
		assertTrue(arStatus instanceof ManagedACTAccessRequirementStatus);
		assertNull(arStatus.getExpiredOn());
		ManagedACTAccessRequirementStatus actARStatus = (ManagedACTAccessRequirementStatus) arStatus;
		assertEquals(mockSubmissionStatus, actARStatus.getCurrentSubmissionStatus());
		verify(mockAccessRequirementDao).getConcreteType(accessRequirementId);
		verify(mockSubmissionDao).getStatusByRequirementIdAndPrincipalId(accessRequirementId, userId);
	}

	@Test
	public void testGetAccessRequirementStatusWithJsonSchemaAR() {
		when(mockAccessRequirementDao.getConcreteType(accessRequirementId))
			.thenReturn(JsonSchemaAccessRequirement.class.getName());
		when(mockSubmissionDao.getStatusByRequirementIdAndPrincipalId(accessRequirementId, userId))
			.thenReturn(mockSubmissionStatus);

		// call under test
		AccessRequirementStatus arStatus = manager.getAccessRequirementStatus(mockUser, accessRequirementId);

		assertTrue(arStatus instanceof ManagedACTAccessRequirementStatus);
		assertEquals(accessRequirementId, arStatus.getAccessRequirementId());
		assertFalse(arStatus.getIsApproved());
		assertNull(arStatus.getExpiredOn());
		assertEquals(mockSubmissionStatus, ((ManagedACTAccessRequirementStatus) arStatus).getCurrentSubmissionStatus());
		verify(mockSubmissionDao).getStatusByRequirementIdAndPrincipalId(accessRequirementId, userId);
	}

	@Test
	public void testGetOpenSubmissionsWithNullUserInfo() {
		assertThrows(IllegalArgumentException.class, ()->{
			manager.getOpenSubmissions(null, null);
		});
	}

	@Test
	public void testGetOpenSubmissionsUnauthorized() {
		assertThrows(UnauthorizedException.class, ()->{
			manager.getOpenSubmissions(mockUser, null);
		});
	}

	@Test
	public void testGetOpenSubmissionsAuthorized() {
		List<OpenSubmission> list = new LinkedList<OpenSubmission>();
		when(mockSubmissionDao.getOpenSubmissions(NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET)).thenReturn(list );
		OpenSubmissionPage result = manager.getOpenSubmissions(actUser, null);
		assertNotNull(result);
		assertEquals(list, result.getOpenSubmissionList());
		verify(mockSubmissionDao).getOpenSubmissions(NextPageToken.DEFAULT_LIMIT+1, NextPageToken.DEFAULT_OFFSET);
	}

	@Test
	public void testGetLatestExpirationDateWithNullList() {
		assertThrows(IllegalArgumentException.class, ()->{
			SubmissionManagerImpl.getLatestExpirationDate(null);
		});
	}

	@Test
	public void testGetLatestExpirationDateWithEmptyList() {
		assertNull(SubmissionManagerImpl.getLatestExpirationDate(new LinkedList<AccessApproval>()));
	}

	@Test
	public void testGetLatestExpirationDateWithoutExpiration() {
		AccessApproval approval = new AccessApproval();
		assertNull(SubmissionManagerImpl.getLatestExpirationDate(Arrays.asList(approval)));
	}

	@Test
	public void testGetLatestExpirationDateWithOneExpiration() {
		AccessApproval approval = new AccessApproval();
		approval.setExpiredOn(new Date());
		assertEquals(approval.getExpiredOn(),
				SubmissionManagerImpl.getLatestExpirationDate(Arrays.asList(approval)));
	}

	@Test
	public void testGetLatestExpirationDateWithMultipleExpiration() {
		AccessApproval approval1 = new AccessApproval();
		approval1.setExpiredOn(new Date(1496703298000L) /* June 5th 2017 */);
		AccessApproval approval2 = new AccessApproval();
		approval2.setExpiredOn(new Date(1496357698000L) /* June 1st 2017 */);
		assertEquals(approval1.getExpiredOn(),
				SubmissionManagerImpl.getLatestExpirationDate(Arrays.asList(approval1, approval2)));
	}
	
	@Test
	public void testSearchSubmissionsWithAct() {
		
		List<Submission> submissionList = List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
			new Submission().setId("3")
				.setAccessRequirementId("31")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
		);
		
		when(mockSubmissionDao.searchAllSubmissions(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2",
			31L, "ar3"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = null;
		List<SubmissionSearchSort> sort = null;
		String accessRequirementId = null;
		String accessorId = null;
		String reviewerId = null;
		SubmissionState state = null;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
				new SubmissionSearchResult().setId("3")
					.setAccessRequirementId("31")
					.setAccessRequirementName("ar3")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(Collections.emptyList())
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
			));
		
		SubmissionSearchResponse result = manager.searchSubmissions(actUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchAllSubmissions(SubmissionReviewerFilterType.ALL, List.of(new SubmissionSearchSort().setField(SubmissionSortField.CREATED_ON)), accessorId, accessRequirementId, reviewerId, state, NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L, 31L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L, 31L));
	}
	
	@Test
	public void testSearchSubmissionsWithActAndFilters() {
		
		List<Submission> submissionList = List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
			new Submission().setId("3")
				.setAccessRequirementId("31")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
		);
		
		when(mockSubmissionDao.searchAllSubmissions(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2",
			31L, "ar3"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2"),
			31L, List.of("3", "4")
		));
		
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.ACT_ONLY;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
				new SubmissionSearchResult().setId("3")
					.setAccessRequirementId("31")
					.setAccessRequirementName("ar3")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("3", "4"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
			));
		
		SubmissionSearchResponse result = manager.searchSubmissions(actUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchAllSubmissions(filterType, sort, accessorId, accessRequirementId, reviewerId, state, NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L, 31L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L, 31L));
	}
	
	@Test
	public void testSearchSubmissionsWithActAndPagination() {
		
		List<Submission> submissionList = new ArrayList<>(List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
			new Submission().setId("3")
				.setAccessRequirementId("31")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
		));
		
		when(mockSubmissionDao.searchAllSubmissions(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.ACT_ONLY;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId)
			.setNextPageToken(new NextPageToken(2, 0).toToken());
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
			))
			.setNextPageToken(new NextPageToken(2, 2).toToken());
		
		SubmissionSearchResponse result = manager.searchSubmissions(actUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchAllSubmissions(filterType, sort, accessorId, accessRequirementId, reviewerId, state, 3, 0);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L));
	}
	
	@Test
	public void testSearchSubmissionsWithNonAct() {
		List<Submission> submissionList = List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
		);
		
		when(mockUser.getGroups()).thenReturn(Set.of(1L, 123L));
		when(mockSubmissionDao.searchSubmissionsReviewableByGroups(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = null;
		List<SubmissionSearchSort> sort = null;
		String accessRequirementId = null;
		String accessorId = null;
		String reviewerId = null;
		SubmissionState state = null;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
			));
		
		SubmissionSearchResponse result = manager.searchSubmissions(mockUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchSubmissionsReviewableByGroups(Set.of(1L, 123L), List.of(new SubmissionSearchSort().setField(SubmissionSortField.CREATED_ON)), accessorId, accessRequirementId, reviewerId, state, NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L));
		
	}
	
	@Test
	public void testSearchSubmissionsWithNonActAndFilters() {
		List<Submission> submissionList = List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
		);
		
		when(mockUser.getGroups()).thenReturn(Set.of(1L, 123L));
		when(mockSubmissionDao.searchSubmissionsReviewableByGroups(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.ALL;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
			));
		
		SubmissionSearchResponse result = manager.searchSubmissions(mockUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchSubmissionsReviewableByGroups(Set.of(1L, 123L), sort, accessorId, accessRequirementId, reviewerId, state, NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L));
		
	}
	
	@Test
	public void testSearchSubmissionsWithNonActAndDelegatedOnly() {
		List<Submission> submissionList = List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
		);
		
		when(mockUser.getGroups()).thenReturn(Set.of(1L, 123L));
		
		when(mockSubmissionDao.searchSubmissionsReviewableByGroups(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.DELEGATED_ONLY;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
			));
		
		SubmissionSearchResponse result = manager.searchSubmissions(mockUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchSubmissionsReviewableByGroups(Set.of(1L, 123L), sort, accessorId, accessRequirementId, reviewerId, state, NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L));
		
	}
	
	@Test
	public void testSearchSubmissionsWithNonActAndACTOnly() {
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.ACT_ONLY;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId);
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(Collections.emptyList());
		
		SubmissionSearchResponse result = manager.searchSubmissions(mockUser, request);
		
		assertEquals(expected, result);
		
		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAccessRequirementDao);
		verifyNoMoreInteractions(mockAuthManager);
		
	}
	
	@Test
	public void testSearchSubmissionsWithNonActAndPagination() {
		
		List<Submission> submissionList = new ArrayList<>(List.of(
			new Submission().setId("1")
				.setAccessRequirementId("11")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
			new Submission().setId("2")
				.setAccessRequirementId("21")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2"))),
			new Submission().setId("3")
				.setAccessRequirementId("31")
				.setAccessRequirementVersion(1L)
				.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("3")))
		));
		
		when(mockUser.getGroups()).thenReturn(Set.of(1L, 123L));
		when(mockSubmissionDao.searchSubmissionsReviewableByGroups(any(), any(), any(), any(), any(), any(), anyLong(), anyLong())).thenReturn(submissionList);
		
		when(mockAccessRequirementDao.getAccessRequirementNames(any())).thenReturn(Map.of(
			11L, "ar1",
			21L, "ar2"
		));
		
		when(mockAuthManager.getAccessRequirementReviewers(any())).thenReturn(Map.of(
			11L, List.of("1", "2"),
			21L, List.of("2")
		));
		
		SubmissionReviewerFilterType filterType = SubmissionReviewerFilterType.ALL;
		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.MODIFIED_ON));
		String accessRequirementId = "21";
		String accessorId = "2";
		String reviewerId = "2";
		SubmissionState state = SubmissionState.SUBMITTED;
		
		SubmissionSearchRequest request = new SubmissionSearchRequest()
			.setAccessorId(accessorId)
			.setAccessRequirementId(accessRequirementId)
			.setReviewerFilterType(filterType)
			.setSubmissionState(state)
			.setSort(sort)
			.setReviewerId(reviewerId)
			.setNextPageToken(new NextPageToken(2, 0).toToken());
		
		SubmissionSearchResponse expected = new SubmissionSearchResponse()
			.setResults(List.of(
				new SubmissionSearchResult().setId("1")
					.setAccessRequirementId("11")
					.setAccessRequirementName("ar1")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("1", "2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("1"))),
				new SubmissionSearchResult().setId("2")
					.setAccessRequirementId("21")
					.setAccessRequirementName("ar2")
					.setAccessRequirementVersion("1")
					.setAccessRequirementReviewerIds(List.of("2"))
					.setAccessorChanges(List.of(new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId("2")))
			))
			.setNextPageToken(new NextPageToken(2, 2).toToken());
		
		SubmissionSearchResponse result = manager.searchSubmissions(mockUser, request);
		
		assertEquals(expected, result);
		
		verify(mockSubmissionDao).searchSubmissionsReviewableByGroups(Set.of(1L, 123L), sort, accessorId, accessRequirementId, reviewerId, state, 3, 0);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(11L, 21L));
		verify(mockAuthManager).getAccessRequirementReviewers(Set.of(11L, 21L));
	}
	
	@Test
	public void testGetSubmissionByACT() {

		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());

		// Call under test
		Submission result = manager.getSubmission(actUser, submissionId);
		assertEquals(submission, result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verify(mockAuthManager).canReviewAccessRequirementSubmissions(actUser, accessRequirementId);
	}

	@Test
	public void testGetSubmissionByAccessor() {

		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);

		// Call under test.
		Submission result = manager.getSubmission(mockUser, submissionId);
		assertNotNull(result);
		assertEquals(result, submission);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verifyNoMoreInteractions(mockAuthManager);
	}

	@Test
	public void testGetSubmissionByNonACTByNonAccessorByValidatedUser() {
		lenient().when(mockUser.getId()).thenReturn(2L);
		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());

		// Call under test
		Submission result = manager.getSubmission(mockUser, submissionId);
		assertEquals(submission, result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verify(mockAuthManager).canReviewAccessRequirementSubmissions(mockUser, accessRequirementId);
	}
	
	@Test
	public void testGetSubmissionByUnauthorizedAndByNonAccessor() {
		//user is nighter  an accessor nor authorized
		lenient().when(mockUser.getId()).thenReturn(2L);

		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.accessDenied("nope"));

		String result = assertThrows(UnauthorizedException.class, () -> {
			// Call under test.
			manager.getSubmission(mockUser, submissionId);
		}).getMessage();

		assertEquals("nope", result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verify(mockAuthManager).canReviewAccessRequirementSubmissions(mockUser, accessRequirementId);
	}
	
	@Test
	public void testGetSubmissionWithNoUser() {
		
		String result = assertThrows(IllegalArgumentException.class, () -> {			
			// Call under test
			manager.getSubmission(null, submissionId);
		}).getMessage();
		
		assertEquals("userInfo is required.", result);
		
		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAuthManager);
	}
	
	@Test
	public void testGetSubmissionWithNoSubmissionId() {
		
		String result = assertThrows(IllegalArgumentException.class, () -> {			
			// Call under test
			manager.getSubmission(mockUser, null);
		}).getMessage();
		
		assertEquals("submissionId is required.", result);
		
		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAuthManager);
	}

	@Test
	public void testGetUserAccessApprovalWithNoSubmissionId() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			manager.getUserAccessApproval(mockUser, null);
		}).getMessage();

		assertEquals("submissionId is required.", result);

		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAccessApprovalDao);
	}

	@Test
	public void testGetUserAccessApprovalWithNoUser() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			manager.getUserAccessApproval(null, submissionId);
		}).getMessage();

		assertEquals("userInfo is required.", result);

		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAccessApprovalDao);
	}

	@Test
	public void testGetUserAccessApprovalByNonAccessorUser() {

		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);

		String result = assertThrows(UnauthorizedException.class, () -> {
			// Call under test
			manager.getUserAccessApproval(actUser, submissionId);
		}).getMessage();

		assertEquals("The user is not an accessor to the submission.", result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verifyNoMoreInteractions(mockAccessApprovalDao);
	}

	@Test
	public void testGetUserAccessApprovalWithUserHavingNoApproval() {

		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		when(mockAccessApprovalDao.getByPrimaryKey(any(), any(), any(), any())).thenReturn(null);

		// Call under test
		AccessApproval result = manager.getUserAccessApproval(mockUser, submissionId);
		assertNull(result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verify(mockAccessApprovalDao).getByPrimaryKey(Long.parseLong(submission.getAccessRequirementId()), submission.getAccessRequirementVersion(),
				submission.getSubmittedBy(), userId);
	}

	@Test
	public void testGetUserAccessApproval() {
		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		when(mockAccessApprovalDao.getByPrimaryKey(any(), any(), any(), any())).thenReturn(accessApproval);

		// Call under test
		AccessApproval result = manager.getUserAccessApproval(mockUser, submissionId);
		assertEquals(accessApproval, result);

		verify(mockSubmissionDao).getSubmission(submissionId);
		verify(mockAccessApprovalDao).getByPrimaryKey(Long.parseLong(submission.getAccessRequirementId()), submission.getAccessRequirementVersion(),
				submission.getSubmittedBy(), userId);
	}

	@Test
	public void testIsUserAnAccessorWithoutSubmission() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			manager.isUserAnAccessor(mockUser, null);
		}).getMessage();

		assertEquals("submission is required.", result);
	}

	@Test
	public void testIsUserAnAccessorWithNullAccessorChanges() {
		submission.setAccessorChanges(null);

		// Call under test
		boolean isAccessor = manager.isUserAnAccessor(mockUser, submission);
		assertFalse(isAccessor);
	}

	@Test
	public void testIsUserAnAccessorWithOutAccessorChanges() {
		submission.setAccessorChanges(Collections.emptyList());

		// Call under test
		boolean isAccessor = manager.isUserAnAccessor(mockUser, submission);
		assertFalse(isAccessor);
	}

	@Test
	public void testIsUserAnAccessor() {

		// Call under test
		boolean isAccessor = manager.isUserAnAccessor(mockUser, submission);
		assertTrue(isAccessor);
	}

	@Test
	public void testlistUserSubmissionSearchResultWithoutRequest() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			manager.searchUserSubmissions(mockUser, null);
		}).getMessage();

		assertEquals("request is required.", result);

		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAccessApprovalDao);
		verifyNoMoreInteractions(mockAccessRequirementDao);
	}

	@Test
	public void testlistUserSubmissionSearchResultWithoutUser() {

		String result = assertThrows(IllegalArgumentException.class, () -> {
			// Call under test
			manager.searchUserSubmissions(null, new UserSubmissionSearchRequest());
		}).getMessage();

		assertEquals("userInfo is required.", result);

		verifyNoMoreInteractions(mockSubmissionDao);
		verifyNoMoreInteractions(mockAccessApprovalDao);
		verifyNoMoreInteractions(mockAccessRequirementDao);
	}

	@Test
	public void listUserSubmissionSearchResult() {
		List<Submission> submissionList = List.of(submission);

		when(mockSubmissionDao.searchAllSubmissions(any(), anyList(), any(), any(), any(), any(), anyLong(), anyLong()))
				.thenReturn(submissionList);
		when(mockAccessApprovalDao.searchAccessApprovalsForSubmission(anySet(), any()))
				.thenReturn(Map.of(Long.parseLong(submission.getId()), accessApproval));
		when(mockAccessRequirementDao.getAccessRequirementNames(anySet())).thenReturn(Map.of(
				Long.parseLong(accessRequirementId), "ar1"
		));

		UserSubmissionSearchRequest request = new UserSubmissionSearchRequest();

		UserSubmissionSearchResult res = new UserSubmissionSearchResult();
		res.setId(submissionId);
		res.setAccessRequirementId(accessRequirementId);
		res.setAccessRequirementVersion(accessRequirementVersion.toString());
		res.setAccessRequirementName("ar1");
		res.setSubmitterId(userId);
		res.setCreatedOn(submission.getSubmittedOn());
		res.setModifiedOn(submission.getModifiedOn());
		res.setState(submission.getState());
		res.setUserAccessApproval(accessApproval);

		UserSubmissionSearchResponse expected = new UserSubmissionSearchResponse();
		expected.setResults(List.of(res));

		// Call under test
		UserSubmissionSearchResponse response = manager.searchUserSubmissions(mockUser, request);
		assertNotNull(response);
		assertEquals(expected, response);

		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.CREATED_ON)
				.setDirection(SortDirection.DESC));

		verify(mockSubmissionDao).searchAllSubmissions(SubmissionReviewerFilterType.ALL, sort, "1",
				request.getAccessRequirementId(), null, request.getSubmissionState(),
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);

		verify(mockAccessApprovalDao).searchAccessApprovalsForSubmission(Set.of(Long.parseLong(submission.getId())), userId);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(Long.parseLong(accessRequirementId)));
	}

	@Test
	public void listUserSubmissionSearchResultWithNoSubmission() {
		when(mockSubmissionDao.searchAllSubmissions(any(), anyList(), any(), any(), any(), any(), anyLong(), anyLong()))
				.thenReturn(Collections.emptyList());

		UserSubmissionSearchRequest request = new UserSubmissionSearchRequest();

		UserSubmissionSearchResponse expected = new UserSubmissionSearchResponse();
		expected.setResults(Collections.emptyList());

		// Call under test
		UserSubmissionSearchResponse response = manager.searchUserSubmissions(mockUser, request);
		assertNotNull(response);
		assertEquals(expected, response);

		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.CREATED_ON)
				.setDirection(SortDirection.DESC));

		verify(mockSubmissionDao).searchAllSubmissions(SubmissionReviewerFilterType.ALL, sort, "1",
				request.getAccessRequirementId(), null, request.getSubmissionState(),
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);

		verifyNoMoreInteractions(mockAccessApprovalDao);
		verifyNoMoreInteractions(mockAccessRequirementDao);
	}

	@Test
	public void listUserSubmissionSearchResultWithNoAccessApproval() {
		List<Submission> submissionList = List.of(submission);

		when(mockSubmissionDao.searchAllSubmissions(any(), anyList(), any(), any(), any(), any(), anyLong(), anyLong()))
				.thenReturn(submissionList);
		when(mockAccessApprovalDao.searchAccessApprovalsForSubmission(anySet(), any()))
				.thenReturn(Collections.emptyMap());
		when(mockAccessRequirementDao.getAccessRequirementNames(anySet())).thenReturn(Map.of(
				Long.parseLong(accessRequirementId), "ar1"
		));

		UserSubmissionSearchRequest request = new UserSubmissionSearchRequest();

		UserSubmissionSearchResult res = new UserSubmissionSearchResult();
		res.setId(submissionId);
		res.setAccessRequirementId(accessRequirementId);
		res.setAccessRequirementVersion(accessRequirementVersion.toString());
		res.setAccessRequirementName("ar1");
		res.setSubmitterId(userId);
		res.setCreatedOn(submission.getSubmittedOn());
		res.setModifiedOn(submission.getModifiedOn());
		res.setState(submission.getState());
		res.setUserAccessApproval(null);

		UserSubmissionSearchResponse expected = new UserSubmissionSearchResponse();
		expected.setResults(List.of(res));

		// Call under test
		UserSubmissionSearchResponse response = manager.searchUserSubmissions(mockUser, request);
		assertNotNull(response);
		assertEquals(expected, response);

		List<SubmissionSearchSort> sort = List.of(new SubmissionSearchSort().setField(SubmissionSortField.CREATED_ON)
				.setDirection(SortDirection.DESC));

		verify(mockSubmissionDao).searchAllSubmissions(SubmissionReviewerFilterType.ALL, sort, "1",
				request.getAccessRequirementId(), null, request.getSubmissionState(),
				NextPageToken.DEFAULT_LIMIT + 1, NextPageToken.DEFAULT_OFFSET);

		verify(mockAccessApprovalDao).searchAccessApprovalsForSubmission(Set.of(Long.parseLong(submission.getId())), userId);
		verify(mockAccessRequirementDao).getAccessRequirementNames(Set.of(Long.parseLong(accessRequirementId)));
	}

	@Test
	public void testGetSubmissionForThreadAuthorized() {
		String threadId = "555";
		submission.setAccessorChanges(Collections.emptyList());
		when(mockThreadDao.getSubmissionIdForThread(threadId)).thenReturn(Optional.of(submissionId));
		when(mockAuthManager.canReviewAccessRequirementSubmissions(any(), any())).thenReturn(AuthorizationStatus.authorized());
		when(mockSubmissionDao.getSubmission(any())).thenReturn(submission);
		// call under test
		Submission result = manager.getSubmissionForThread(mockUser, threadId);
		assertNotNull(result);
		assertEquals(submission, result);
		verify(mockAuthManager).canReviewAccessRequirementSubmissions(mockUser, accessRequirementId);
	}

	@Test
	public void testGetSubmissionForThreadNotFound() {
		String threadId = "555";
		when(mockThreadDao.getSubmissionIdForThread(threadId)).thenReturn(Optional.empty());
		// call under test
		assertThrows(NotFoundException.class, () -> {
			manager.getSubmissionForThread(mockUser, threadId);
		});
	}
}
