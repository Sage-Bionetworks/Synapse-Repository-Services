package org.sagebionetworks.repo.manager.docusign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.model.AuthorizationConstants.DEFAULT_REALM_ID;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.docusign.DocuSignClient;
import org.sagebionetworks.docusign.EnvelopeRecipient;
import org.sagebionetworks.docusign.EnvelopeStatusResult;
import org.sagebionetworks.docusign.RecipientInfo;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.model.educ.EDucFileHandleId;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.docusign.RoleLabelKey;
import org.sagebionetworks.repo.model.educ.EDucSignatureStatus;
import org.sagebionetworks.repo.model.educ.EDucSignerStatus;
import org.sagebionetworks.repo.model.educ.EDucSignerStatusEnum;
import org.sagebionetworks.repo.model.educ.EDucStatusEnum;
import org.sagebionetworks.repo.model.educ.EDucTemplateValidationResult;
import org.sagebionetworks.repo.model.AccessRequirementDAO;
import org.sagebionetworks.repo.model.JsonSchemaAccessRequirement;
import org.sagebionetworks.repo.model.ManagedACTAccessRequirement;
import org.sagebionetworks.repo.model.TeamConstants;
import org.sagebionetworks.repo.model.TermsOfUseAccessRequirement;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.UserProfile;
import org.sagebionetworks.repo.model.UserProfileDAO;
import org.sagebionetworks.repo.model.dao.NotificationEmailDAO;
import org.sagebionetworks.repo.model.dataaccess.AccessType;
import org.sagebionetworks.repo.model.dataaccess.AccessorChange;
import org.sagebionetworks.repo.model.dataaccess.PrincipalInvestigator;
import org.sagebionetworks.repo.model.dataaccess.Request;
import org.sagebionetworks.repo.model.dataaccess.SigningOfficial;
import org.sagebionetworks.repo.model.dataaccess.internal.EDucAmendment;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.EDucQuotaDao;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestDAO;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestUtils;
import org.sagebionetworks.repo.model.educ.EDucTemplate;
import org.sagebionetworks.repo.model.educ.EDucTemplateListRequest;
import org.sagebionetworks.repo.model.educ.EDucTemplatePage;
import org.sagebionetworks.repo.model.educ.EDucSignatureQuota;
import org.sagebionetworks.repo.model.principal.AliasType;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.model.principal.PrincipalAliasDAO;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.Clock;


@ExtendWith(MockitoExtension.class)
public class EDucManagerTest {

	@Mock
	private DocuSignClient mockDocuSignClient;
	@Mock
	private RequestDAO mockRequestDao;
	@Mock
	private AccessRequirementDAO mockAccessRequirementDao;
	@Mock
	private PrincipalAliasDAO mockPrincipalAliasDao;
	@Mock
	private NotificationEmailDAO mockNotificationEmailDao;
	@Mock
	private UserProfileDAO mockUserProfileDao;
	@Mock
	private EDucQuotaDao mockEDucQuotaDao;
	@Mock
	private Clock mockClock;
	@Mock
	private FileHandleManager mockFileHandleManager;

	private EDucManager eDucManager;

	private UserInfo adminUser;
	private UserInfo actUser;
	private UserInfo regularUser;

	// Mid-July 2026 in epoch ms
	private static final long JULY_15_2026_MS = 1784188800000L;


	// A mutable stack of envelope ids, oldest first, as a request read from the database carries
	private static List<String> envelopes(String... envelopeIds) {
		return new ArrayList<>(List.of(envelopeIds));
	}

	@BeforeEach
	public void before() {
		eDucManager = new EDucManager(mockDocuSignClient, mockRequestDao, mockAccessRequirementDao,
				mockPrincipalAliasDao, mockNotificationEmailDao, mockUserProfileDao,
				mockEDucQuotaDao, mockClock, mockFileHandleManager);

		adminUser = new UserInfo(true, 1L, DEFAULT_REALM_ID);

		actUser = new UserInfo(false, 2L, DEFAULT_REALM_ID, new HashSet<>(Collections.singleton(TeamConstants.ACT_TEAM_ID)));

		regularUser = new UserInfo(false, 3L, DEFAULT_REALM_ID, new HashSet<>());
	}

	private EDucTemplate template(String id) {
		EDucTemplate t = new EDucTemplate();
		t.setTemplateId(id);
		t.setName("template-" + id);
		return t;
	}

	// --- listTemplates tests ---

	@Test
	public void testListTemplatesWithNullUserInfo() {
		// call under test
		assertThrows(IllegalArgumentException.class,
				() -> eDucManager.listTemplates(null, new EDucTemplateListRequest()));
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testListTemplatesWithNullRequest() {
		// call under test
		assertThrows(IllegalArgumentException.class,
				() -> eDucManager.listTemplates(adminUser, null));
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testListTemplatesWithUnauthorizedUser() {
		// call under test
		assertThrows(UnauthorizedException.class,
				() -> eDucManager.listTemplates(regularUser, new EDucTemplateListRequest()));
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testListTemplatesAsAdminFirstPageWithNoNextPage() throws Exception {
		EDucTemplatePage clientPage = new EDucTemplatePage();
		clientPage.setResults(new ArrayList<>(Arrays.asList(template("a"), template("b"))));
		when(mockDocuSignClient.listTemplates(0, 51)).thenReturn(clientPage);

		// call under test
		EDucTemplatePage page = eDucManager.listTemplates(adminUser, new EDucTemplateListRequest());

		assertNotNull(page);
		assertEquals(2, page.getResults().size());
		assertNull(page.getNextPageToken());
		verify(mockDocuSignClient).listTemplates(0, 51);
	}

	@Test
	public void testListTemplatesAsACTFirstPageWithNextPage() throws Exception {
		List<EDucTemplate> results = new ArrayList<>();
		for (int i = 0; i < 51; i++) {
			results.add(template(String.valueOf(i)));
		}
		EDucTemplatePage clientPage = new EDucTemplatePage();
		clientPage.setResults(results);
		when(mockDocuSignClient.listTemplates(0, 51)).thenReturn(clientPage);

		// call under test
		EDucTemplatePage page = eDucManager.listTemplates(actUser, new EDucTemplateListRequest());

		assertNotNull(page);
		assertEquals(50, page.getResults().size());
		assertNotNull(page.getNextPageToken());
	}

	@Test
	public void testListTemplatesHonorsIncomingNextPageToken() throws Exception {
		EDucTemplatePage clientPage = new EDucTemplatePage();
		clientPage.setResults(new ArrayList<>(Arrays.asList(template("x"))));
		when(mockDocuSignClient.listTemplates(50, 51)).thenReturn(clientPage);

		EDucTemplateListRequest request = new EDucTemplateListRequest();
		request.setNextPageToken("50a50");

		// call under test
		EDucTemplatePage page = eDucManager.listTemplates(adminUser, request);

		assertEquals(1, page.getResults().size());
		assertNull(page.getNextPageToken());
		verify(mockDocuSignClient).listTemplates(50, 51);
	}

	@Test
	public void testListTemplatesWithEmptyClientResponse() throws Exception {
		EDucTemplatePage clientPage = new EDucTemplatePage();
		clientPage.setResults(new ArrayList<>());
		when(mockDocuSignClient.listTemplates(anyInt(), anyInt())).thenReturn(clientPage);

		// call under test
		EDucTemplatePage page = eDucManager.listTemplates(adminUser, new EDucTemplateListRequest());

		assertEquals(0, page.getResults().size());
		assertNull(page.getNextPageToken());
	}

	// --- routeForSignature tests ---

	private Request buildValidRequest() {
		PrincipalInvestigator pi = new PrincipalInvestigator();
		pi.setUserId("200");
		pi.setName("Dr. Jones");
		pi.setInstitutionalEmail("pi@university.edu");

		SigningOfficial so = new SigningOfficial();
		so.setName("Jane Admin");
		so.setInstitutionalEmail("so@university.edu");

		AccessorChange collab1 = new AccessorChange();
		collab1.setUserId("301");
		collab1.setType(AccessType.GAIN_ACCESS);

		AccessorChange collab2 = new AccessorChange();
		collab2.setUserId("302");
		collab2.setType(AccessType.RENEW_ACCESS);

		AccessorChange revoked = new AccessorChange();
		revoked.setUserId("303");
		revoked.setType(AccessType.REVOKE_ACCESS);

		Request request = new Request();
		request.setId("req-1");
		request.setCreatedBy("100");
		request.setAccessRequirementId("456");
		request.setInstitution("MIT");
		request.setPrincipalInvestigator(pi);
		request.setSigningOfficial(so);
		request.setAccessorChanges(List.of(collab1, collab2, revoked));
		return request;
	}

	private ManagedACTAccessRequirement buildValidAccessRequirement() {
		ManagedACTAccessRequirement ar = new ManagedACTAccessRequirement();
		ar.setId(1L);
		ar.setIsDUCRequired(true);
		ar.setEDucTemplateId("tpl-abc");
		return ar;
	}

	@Test
	public void testRouteForSignatureSuccess() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");
		when(mockPrincipalAliasDao.getUserName(100L)).thenReturn("creatoruser");
		when(mockPrincipalAliasDao.getUserName(301L)).thenReturn("collab1user");
		when(mockPrincipalAliasDao.getUserName(302L)).thenReturn("collab2user");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(100L)).thenReturn("creator@example.com");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(301L)).thenReturn("c1@example.com");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(302L)).thenReturn("c2@example.com");
		UserProfile creatorProfile = new UserProfile();
		creatorProfile.setFirstName("Creator");
		creatorProfile.setLastName("User");
		when(mockUserProfileDao.get("100")).thenReturn(creatorProfile);
		UserProfile profile1 = new UserProfile();
		profile1.setFirstName("Alice");
		profile1.setLastName("Smith");
		when(mockUserProfileDao.get("301")).thenReturn(profile1);
		UserProfile profile2 = new UserProfile();
		profile2.setFirstName("Bob");
		profile2.setLastName("Brown");
		when(mockUserProfileDao.get("302")).thenReturn(profile2);
		when(mockDocuSignClient.createEnvelope(eq("tpl-abc"), any(), any())).thenReturn("env-xyz");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(9), result.getRemaining());

		verify(mockEDucQuotaDao).create(eq(100L), anyLong(), eq("env-xyz"));
		verify(mockRequestDao).setEDucContentHashes("req-1", EDucManager.computeEDucContentHash(request), EDucManager.computeNonCollaboratorHash(request));

		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, RecipientInfo>> recipientsCaptor = ArgumentCaptor.forClass(Map.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<RoleLabelKey, String>> tabsCaptor = ArgumentCaptor.forClass(Map.class);
		verify(mockDocuSignClient).createEnvelope(eq("tpl-abc"), recipientsCaptor.capture(), tabsCaptor.capture());

		// Collaborators: createdBy=100 first, then 301, 302 from accessorChanges (PI 200 excluded).
		// The PI and SO are addressed at the institutional emails from the request, while
		// collaborator emails come from the notification email DAO. Names are PI/SO from the
		// request and collaborators from their user profile full names.
		Map<String, RecipientInfo> recipients = recipientsCaptor.getValue();
		assertEquals(new RecipientInfo("pi@university.edu", "Dr. Jones"), recipients.get("principal_investigator"));
		assertEquals(new RecipientInfo("so@university.edu", "Jane Admin"), recipients.get("signing_official"));
		assertEquals(new RecipientInfo("creator@example.com", "Creator User"), recipients.get("collaborator_1"));
		assertEquals(new RecipientInfo("c1@example.com", "Alice Smith"), recipients.get("collaborator_2"));
		assertEquals(new RecipientInfo("c2@example.com", "Bob Brown"), recipients.get("collaborator_3"));
		assertEquals(5, recipients.size());

		Map<RoleLabelKey, String> tabValues = tabsCaptor.getValue();
		assertEquals("Dr. Jones", tabValues.get(new RoleLabelKey("principal_investigator", "principal_investigator_name")));
		assertEquals("pi@university.edu", tabValues.get(new RoleLabelKey("principal_investigator", "principal_investigator_email")));
		assertEquals("drjones", tabValues.get(new RoleLabelKey("principal_investigator", "principal_investigator_user_name")));
		assertEquals("Jane Admin", tabValues.get(new RoleLabelKey("signing_official", "signing_official_name")));
		assertEquals("so@university.edu", tabValues.get(new RoleLabelKey("signing_official", "signing_official_email")));
		assertEquals("MIT", tabValues.get(new RoleLabelKey("signing_official", "signing_official_institution")));
		assertEquals("creatoruser", tabValues.get(new RoleLabelKey("collaborator_1", "collaborator_1_user_name")));
		assertEquals("Creator User", tabValues.get(new RoleLabelKey("collaborator_1", "collaborator_1_name")));
		assertEquals("collab1user", tabValues.get(new RoleLabelKey("collaborator_2", "collaborator_2_user_name")));
		assertEquals("Alice Smith", tabValues.get(new RoleLabelKey("collaborator_2", "collaborator_2_name")));
		assertEquals("collab2user", tabValues.get(new RoleLabelKey("collaborator_3", "collaborator_3_user_name")));
		assertEquals("Bob Brown", tabValues.get(new RoleLabelKey("collaborator_3", "collaborator_3_name")));

		verify(mockNotificationEmailDao, never()).getNotificationEmailForPrincipal(200L);
	}

	@Test
	public void testRouteForSignatureWithJsonSchemaAccessRequirement() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		// The creator is the only collaborator, so the envelope is kept minimal
		request.setAccessorChanges(List.of());

		JsonSchemaAccessRequirement ar = new JsonSchemaAccessRequirement();
		ar.setId(1L);
		ar.setIsDUCRequired(true);
		ar.setEDucTemplateId("tpl-abc");

		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(ar);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");
		when(mockPrincipalAliasDao.getUserName(100L)).thenReturn("creatoruser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(100L)).thenReturn("creator@example.com");
		UserProfile creatorProfile = new UserProfile();
		creatorProfile.setFirstName("Creator");
		creatorProfile.setLastName("User");
		when(mockUserProfileDao.get("100")).thenReturn(creatorProfile);
		when(mockDocuSignClient.createEnvelope(eq("tpl-abc"), any(), any())).thenReturn("env-xyz");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(9), result.getRemaining());

		verify(mockDocuSignClient).createEnvelope(eq("tpl-abc"), any(), any());
		verify(mockDocuSignClient).sendEnvelope("env-xyz");
		verify(mockEDucQuotaDao).create(eq(100L), anyLong(), eq("env-xyz"));
	}

	@Test
	public void testRouteForSignatureWithUnauthorizedUser() {
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.routeForSignature(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can route for signature.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithAdminUser() {
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(1L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(any(Long.class))).thenReturn("someuser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(any(Long.class))).thenReturn("x@y.com");
		UserProfile profile = new UserProfile();
		profile.setFirstName("A");
		profile.setLastName("B");
		when(mockUserProfileDao.get(any(String.class))).thenReturn(profile);
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-1");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(adminUser, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(9), result.getRemaining());
	}

	// An envelope is recorded before it is sent, so a failed send leaves one behind. It was never sent and
	// its content is whatever the request said at the time, so routing replaces it rather than sending it.
	@Test
	public void testRouteForSignatureWithPersistedDraft() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("stale-env"));
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		// a draft envelope has not gone out for signature, so routing is still allowed to proceed
		stubEnvelopeStatus("stale-env", EDucStatusEnum.draft);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubContentBuildingDaos();
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("fresh-env");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(user, "req-1");

		verify(mockDocuSignClient).sendEnvelope("fresh-env");
		verify(mockDocuSignClient, never()).sendEnvelope("stale-env");
		assertEquals("fresh-env", RequestUtils.currentEnvelopeId(request));
		verify(mockEDucQuotaDao).create(100L, 456L, "fresh-env");
		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(9), result.getRemaining());
	}

	@Test
	public void testRouteForSignatureWithAlreadySentEnvelope() {
		// Routing a second time would re-send the envelope without rebuilding the request's content,
		// so any accessor added or removed since it was routed would silently not be included.
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("This eDUC has already been routed for signature."
				+ " Update the routed eDUC to apply changes to it.", ex.getMessage());
		verify(mockDocuSignClient, never()).sendEnvelope(any());
		// the refusal costs the caller nothing: no quota is consumed and the envelope is left alone
		verifyNoInteractions(mockEDucQuotaDao);
		verify(mockClock, never()).currentTimeMillis();
		// and the request is not recorded as having been applied to the envelope
		verify(mockRequestDao, never()).setEDucContentHashes(any(), any(), any());
	}

	@Test
	public void testRouteForSignatureWithDeliveredEnvelope() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.delivered);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("This eDUC has already been routed for signature."
				+ " Update the routed eDUC to apply changes to it.", ex.getMessage());
		verify(mockDocuSignClient, never()).sendEnvelope(any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testRouteForSignatureWithCompletedEnvelope() {
		// A completed envelope can be amended, so the caller is pointed at the update
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.completed);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("This eDUC has already been routed for signature."
				+ " Update the routed eDUC to apply changes to it.", ex.getMessage());
		verify(mockDocuSignClient, never()).sendEnvelope(any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testRouteForSignatureWithVoidedEnvelope() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.voided);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("This eDUC has already been routed for signature."
				+ " The eDUC cannot be updated because it has been cancelled.", ex.getMessage());
		verify(mockDocuSignClient, never()).sendEnvelope(any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testRouteForSignatureWithAlreadySentEnvelopeAndAdminUser() {
		// An administrator routes on the creator's behalf and is held to the same rule
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		UserInfo admin = new UserInfo(true, 999L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(admin, "req-1"));

		assertEquals("This eDUC has already been routed for signature."
				+ " Update the routed eDUC to apply changes to it.", ex.getMessage());
		verify(mockDocuSignClient, never()).sendEnvelope(any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testRouteForSignatureWithRequirementNotSupportingDUC() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(new TermsOfUseAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("The access requirement does not support a Data Use Certificate.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithDUCNotRequired() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		ManagedACTAccessRequirement ar = buildValidAccessRequirement();
		ar.setIsDUCRequired(false);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(ar);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("The access requirement does not require a DUC.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoTemplateId() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		ManagedACTAccessRequirement ar = buildValidAccessRequirement();
		ar.setEDucTemplateId(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(ar);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("The access requirement does not have an eDUC template ID configured.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoPrincipalInvestigator() {
		Request request = buildValidRequest();
		request.setPrincipalInvestigator(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("principalInvestigator is required.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoPIUserId() {
		Request request = buildValidRequest();
		request.getPrincipalInvestigator().setUserId(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("principalInvestigator.userId is required.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoSigningOfficial() {
		Request request = buildValidRequest();
		request.setSigningOfficial(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("signingOfficial is required.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoSOEmail() {
		Request request = buildValidRequest();
		request.getSigningOfficial().setInstitutionalEmail(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("signingOfficial.institutionalEmail is required.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoPIName() {
		Request request = buildValidRequest();
		request.getPrincipalInvestigator().setName(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("principalInvestigator.name is required and must not be the empty string.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoPIInstitutionalEmail() {
		Request request = buildValidRequest();
		request.getPrincipalInvestigator().setInstitutionalEmail(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("principalInvestigator.institutionalEmail is required and must not be the empty string.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithNoSOName() {
		Request request = buildValidRequest();
		request.getSigningOfficial().setName(null);
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("signingOfficial.name is required and must not be the empty string.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureCollaboratorNameFallsBackToUserName() {
		// A collaborator whose user profile has no name should have its name default to the
		// Synapse user name.
		Request request = buildValidRequest();
		// keep only the creator as collaborator to simplify the assertions
		request.setAccessorChanges(Collections.emptyList());
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");
		when(mockPrincipalAliasDao.getUserName(100L)).thenReturn("creatoruser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(100L)).thenReturn("creator@example.com");
		// the creator's profile has no first/last name
		when(mockUserProfileDao.get("100")).thenReturn(new UserProfile());
		when(mockDocuSignClient.createEnvelope(eq("tpl-abc"), any(), any())).thenReturn("env-fallback");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		eDucManager.routeForSignature(user, "req-1");

		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, RecipientInfo>> recipientsCaptor = ArgumentCaptor.forClass(Map.class);
		verify(mockDocuSignClient).createEnvelope(eq("tpl-abc"), recipientsCaptor.capture(), any());
		// name falls back to the Synapse user name when the profile has no first/last name
		assertEquals("creatoruser", recipientsCaptor.getValue().get("collaborator_1").name());
	}

	@Test
	public void testRouteForSignatureWithNoAccessorChanges() {
		Request request = buildValidRequest();
		request.setAccessorChanges(Collections.emptyList());
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");
		when(mockPrincipalAliasDao.getUserName(100L)).thenReturn("creatoruser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(100L)).thenReturn("creator@example.com");
		UserProfile creatorProfile = new UserProfile();
		creatorProfile.setFirstName("Creator");
		creatorProfile.setLastName("User");
		when(mockUserProfileDao.get("100")).thenReturn(creatorProfile);
		when(mockDocuSignClient.createEnvelope(eq("tpl-abc"), any(), any())).thenReturn("env-no-collabs");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(9), result.getRemaining());

		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, RecipientInfo>> recipientsCaptor = ArgumentCaptor.forClass(Map.class);
		verify(mockDocuSignClient).createEnvelope(eq("tpl-abc"), recipientsCaptor.capture(), any());
		// PI + SO + createdBy as collaborator_1
		assertEquals(3, recipientsCaptor.getValue().size());
		assertEquals("pi@university.edu", recipientsCaptor.getValue().get("principal_investigator").email());
		assertEquals("creator@example.com", recipientsCaptor.getValue().get("collaborator_1").email());
	}

	@Test
	public void testRouteForSignatureWithQuotaExceeded() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(10L);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("User has exceeded their eDUC routing quota for the requested access requirement.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithGlobalLimitExceeded() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(0L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(100L);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.routeForSignature(user, "req-1"));

		assertEquals("The global daily eDUC routing limit has been reached. Please try again later.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testRouteForSignatureWithQuotaReturnsCorrectRemaining() {
		Request request = buildValidRequest();
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), anyLong(), anyLong(), anyLong())).thenReturn(5L);
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
		when(mockPrincipalAliasDao.getUserName(any(Long.class))).thenReturn("someuser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(any(Long.class))).thenReturn("x@y.com");
		UserProfile profile = new UserProfile();
		profile.setFirstName("A");
		profile.setLastName("B");
		when(mockUserProfileDao.get(any(String.class))).thenReturn(profile);
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-partial");
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		EDucSignatureQuota result = eDucManager.routeForSignature(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(4), result.getRemaining());
		verify(mockEDucQuotaDao).create(eq(100L), anyLong(), eq("env-partial"));
	}

	@Test
	public void testBuildCollaboratorUserIdsWithPIExcluded() {
		Request request = buildValidRequest();
		// Add PI (userId=200) as an accessor — should be excluded
		AccessorChange piChange = new AccessorChange();
		piChange.setUserId("200");
		piChange.setType(AccessType.GAIN_ACCESS);
		request.setAccessorChanges(List.of(piChange));

		// call under test
		List<String> result = eDucManager.buildCollaboratorUserIds(request);

		// createdBy=100 is included, PI=200 is excluded
		assertEquals(List.of("100"), result);
	}

	@Test
	public void testBuildCollaboratorUserIdsWithCreatedByInAccessorChanges() {
		Request request = buildValidRequest();
		// createdBy=100 also appears in accessorChanges — should not be duplicated
		AccessorChange creatorChange = new AccessorChange();
		creatorChange.setUserId("100");
		creatorChange.setType(AccessType.GAIN_ACCESS);
		AccessorChange otherChange = new AccessorChange();
		otherChange.setUserId("301");
		otherChange.setType(AccessType.GAIN_ACCESS);
		request.setAccessorChanges(List.of(creatorChange, otherChange));

		// call under test
		List<String> result = eDucManager.buildCollaboratorUserIds(request);

		// 100 appears only once (from createdBy, deduplicated), then 301
		assertEquals(List.of("100", "301"), result);
	}

	@Test
	public void testBuildCollaboratorUserIdsWithDuplicateAccessors() {
		Request request = buildValidRequest();
		AccessorChange change1 = new AccessorChange();
		change1.setUserId("301");
		change1.setType(AccessType.GAIN_ACCESS);
		AccessorChange change2 = new AccessorChange();
		change2.setUserId("301");
		change2.setType(AccessType.RENEW_ACCESS);
		request.setAccessorChanges(List.of(change1, change2));

		// call under test
		List<String> result = eDucManager.buildCollaboratorUserIds(request);

		// createdBy=100, then 301 (deduplicated)
		assertEquals(List.of("100", "301"), result);
	}

	@Test
	public void testGetSignatureQuotaWithCreatorUser() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), eq(456L), anyLong(), anyLong())).thenReturn(3L);

		// call under test
		EDucSignatureQuota result = eDucManager.getSignatureQuota(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(7), result.getRemaining());
	}

	@Test
	public void testGetSignatureQuotaClampsRemainingAtZero() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), eq(456L), anyLong(), anyLong())).thenReturn(10L);

		// call under test
		EDucSignatureQuota result = eDucManager.getSignatureQuota(user, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(0), result.getRemaining());
	}

	@Test
	public void testGetSignatureQuotaWithAdminUser() {
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		// the quota is looked up for the request creator (100), not the calling admin (1)
		when(mockEDucQuotaDao.getCount(eq(100L), eq(456L), anyLong(), anyLong())).thenReturn(3L);

		// call under test
		EDucSignatureQuota result = eDucManager.getSignatureQuota(adminUser, "req-1");

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(7), result.getRemaining());
		verify(mockEDucQuotaDao).getCount(eq(100L), eq(456L), anyLong(), anyLong());
		verify(mockEDucQuotaDao, never()).getCount(eq(adminUser.getId()), anyLong(), anyLong(), anyLong());
	}

	@Test
	public void testGetSignatureQuotaWithUnauthorizedUser() {
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.getSignatureQuota(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can view the signature quota.", ex.getMessage());
		verifyNoInteractions(mockEDucQuotaDao);
	}


	@Test
	public void testResetQuotaWithAdminUser() {
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		// call under test
		EDucSignatureQuota result = eDucManager.resetQuota(adminUser, "456", 100L);

		assertEquals(Long.valueOf(10), result.getQuota());
		assertEquals(Long.valueOf(10), result.getRemaining());
		verify(mockEDucQuotaDao).deleteByUserAndAccessRequirement(100L, 456L);
	}

	@Test
	public void testResetQuotaWithNonExistentAccessRequirement() {
		when(mockAccessRequirementDao.get("456")).thenThrow(new NotFoundException("does not exist"));

		// call under test
		assertThrows(NotFoundException.class, () -> eDucManager.resetQuota(adminUser, "456", 100L));

		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testResetQuotaWithNonAdminUser() {
		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.resetQuota(regularUser, "456", 100L));

		assertEquals("Only an administrator can reset an eDUC quota.", ex.getMessage());
		verifyNoInteractions(mockEDucQuotaDao, mockAccessRequirementDao);
	}

	// --- getSignatureStatus tests ---

	@Test
	public void testGetSignatureStatusSuccess() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		EDucSignerStatus signer1Status = new EDucSignerStatus();
		signer1Status.setName("Dr. Jones");
		signer1Status.setStatus(EDucSignerStatusEnum.done);
		EDucSignerStatus signer2Status = new EDucSignerStatus();
		signer2Status.setName("Jane Admin");
		signer2Status.setStatus(EDucSignerStatusEnum.pending);

		EDucSignatureStatus envelopeStatus = new EDucSignatureStatus();
		envelopeStatus.setDucStatus(EDucStatusEnum.sent);
		envelopeStatus.setCreatedOn(new java.util.Date());
		envelopeStatus.setModifiedOn(new java.util.Date());
		envelopeStatus.setSignerStatus(List.of(signer1Status, signer2Status));

		EnvelopeStatusResult envelopeResult = new EnvelopeStatusResult(envelopeStatus,
				List.of("pi@university.edu", "so@university.edu"));
		when(mockDocuSignClient.getEnvelopeStatus("env-123")).thenReturn(envelopeResult);

		when(mockPrincipalAliasDao.findPrincipalWithAlias("so@university.edu", AliasType.USER_EMAIL)).thenReturn(null);
		// the stored hash matches the current request content -> changes are applied
		when(mockRequestDao.getEDucContentHash("req-1")).thenReturn(EDucManager.computeEDucContentHash(request));

		// call under test
		EDucSignatureStatus result = eDucManager.getSignatureStatus(user, "req-1");

		assertEquals("req-1", result.getDataAccessRequestId());
		assertEquals(EDucStatusEnum.sent, result.getDucStatus());
		assertNotNull(result.getCreatedOn());
		assertNotNull(result.getModifiedOn());
		assertEquals(Boolean.TRUE, result.getIncludesRequestChanges());
		assertEquals(2, result.getSignerStatus().size());
		assertEquals("Dr. Jones", result.getSignerStatus().get(0).getName());
		assertEquals(EDucSignerStatusEnum.done, result.getSignerStatus().get(0).getStatus());
		// the PI is matched by their institutional email, so their user ID comes from the request
		assertEquals("200", result.getSignerStatus().get(0).getUserId());
		assertEquals("Jane Admin", result.getSignerStatus().get(1).getName());
		assertEquals(EDucSignerStatusEnum.pending, result.getSignerStatus().get(1).getStatus());
		assertNull(result.getSignerStatus().get(1).getUserId());

		verify(mockPrincipalAliasDao, never()).findPrincipalWithAlias("pi@university.edu", AliasType.USER_EMAIL);
	}

	@Test
	public void testGetSignatureStatusWithPIEmailDifferentCase() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		EDucSignerStatus signerStatus = new EDucSignerStatus();
		signerStatus.setName("Dr. Jones");
		signerStatus.setStatus(EDucSignerStatusEnum.done);

		EDucSignatureStatus envelopeStatus = new EDucSignatureStatus();
		envelopeStatus.setDucStatus(EDucStatusEnum.sent);
		envelopeStatus.setSignerStatus(List.of(signerStatus));

		// DocuSign may echo the recipient email back with different capitalization
		EnvelopeStatusResult envelopeResult = new EnvelopeStatusResult(envelopeStatus,
				List.of("PI@University.EDU"));
		when(mockDocuSignClient.getEnvelopeStatus("env-123")).thenReturn(envelopeResult);

		// call under test
		EDucSignatureStatus result = eDucManager.getSignatureStatus(user, "req-1");

		assertEquals("200", result.getSignerStatus().get(0).getUserId());
		verify(mockPrincipalAliasDao, never()).findPrincipalWithAlias("PI@University.EDU", AliasType.USER_EMAIL);
	}

	@Test
	public void testGetSignatureStatusWithUnappliedChanges() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		EDucSignatureStatus envelopeStatus = new EDucSignatureStatus();
		envelopeStatus.setDucStatus(EDucStatusEnum.sent);
		envelopeStatus.setSignerStatus(List.of());
		EnvelopeStatusResult envelopeResult = new EnvelopeStatusResult(envelopeStatus, List.of());
		when(mockDocuSignClient.getEnvelopeStatus("env-123")).thenReturn(envelopeResult);
		// the stored hash reflects older content -> the request has unapplied changes
		when(mockRequestDao.getEDucContentHash("req-1")).thenReturn("stale-hash");

		// call under test
		EDucSignatureStatus result = eDucManager.getSignatureStatus(user, "req-1");

		assertEquals(Boolean.FALSE, result.getIncludesRequestChanges());
	}

	@Test
	public void testGetSignatureStatusWithNoStoredHash() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		EDucSignatureStatus envelopeStatus = new EDucSignatureStatus();
		envelopeStatus.setDucStatus(EDucStatusEnum.sent);
		envelopeStatus.setSignerStatus(List.of());
		EnvelopeStatusResult envelopeResult = new EnvelopeStatusResult(envelopeStatus, List.of());
		when(mockDocuSignClient.getEnvelopeStatus("env-123")).thenReturn(envelopeResult);
		// no hash recorded (e.g. routed before this feature) -> treated as not-applied
		when(mockRequestDao.getEDucContentHash("req-1")).thenReturn(null);

		// call under test
		EDucSignatureStatus result = eDucManager.getSignatureStatus(user, "req-1");

		assertEquals(Boolean.FALSE, result.getIncludesRequestChanges());
	}

	@Test
	public void testGetSignatureStatusWithUnauthorizedUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.getSignatureStatus(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can view signature status.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testGetSignatureStatusWithNoEnvelope() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.getSignatureStatus(user, "req-1"));

		assertEquals("This request does not have a routed DUC.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	// --- updateRoutedEnvelope / precheck tests ---

	private void stubEnvelopeStatus(String envelopeId, EDucStatusEnum ducStatus) {
		EDucSignatureStatus envelopeStatus = new EDucSignatureStatus();
		envelopeStatus.setDucStatus(ducStatus);
		envelopeStatus.setSignerStatus(List.of());
		when(mockDocuSignClient.getEnvelopeStatus(envelopeId))
				.thenReturn(new EnvelopeStatusResult(envelopeStatus, List.of()));
	}

	private void stubContentBuildingDaos() {
		when(mockPrincipalAliasDao.getUserName(any(Long.class))).thenReturn("someuser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(any(Long.class))).thenReturn("x@y.com");
		UserProfile profile = new UserProfile();
		profile.setFirstName("A");
		profile.setLastName("B");
		when(mockUserProfileDao.get(any(String.class))).thenReturn(profile);
	}

	private static AccessorChange accessorChange(String userId, AccessType type) {
		AccessorChange change = new AccessorChange();
		change.setUserId(userId);
		change.setType(type);
		return change;
	}

	private void stubCollaborator(long userId, String email) {
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(userId)).thenReturn(email);
		when(mockPrincipalAliasDao.getUserName(userId)).thenReturn("user" + userId);
		UserProfile profile = new UserProfile();
		profile.setFirstName("First" + userId);
		profile.setLastName("Last" + userId);
		when(mockUserProfileDao.get(Long.toString(userId))).thenReturn(profile);
	}

	// The reverse lookup used to work out which user occupies an existing envelope role.
	private void stubEmailResolvesToUser(String email, long userId) {
		PrincipalAlias alias = new PrincipalAlias();
		alias.setPrincipalId(userId);
		when(mockPrincipalAliasDao.findPrincipalWithAlias(email, AliasType.USER_EMAIL)).thenReturn(alias);
	}

	private Map<String, RecipientInfo> captureCorrectedRecipients() {
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, RecipientInfo>> captor = ArgumentCaptor.forClass(Map.class);
		verify(mockDocuSignClient).correctEnvelope(eq("env-123"), captor.capture(), any());
		return captor.getValue();
	}

	@Test
	public void testUpdateRoutedEnvelopeKeepsRolesWhenAnEarlierAccessorIsRemoved() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		// 301 is no longer an accessor; the creator (100) and 302 remain
		request.setAccessorChanges(List.of(accessorChange("302", AccessType.RENEW_ACCESS)));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		// the envelope was routed with 100, 301 and 302 as collaborator_1, _2 and _3; collaborators
		// route first, so they have already signed
		when(mockDocuSignClient.getRecipients("env-123")).thenReturn(List.of(
				new EnvelopeRecipient("principal_investigator", "pi@university.edu", false),
				new EnvelopeRecipient("signing_official", "so@university.edu", false),
				new EnvelopeRecipient("collaborator_1", "creator@example.com", true),
				new EnvelopeRecipient("collaborator_2", "c301@example.com", true),
				new EnvelopeRecipient("collaborator_3", "c302@example.com", true)));
		stubEmailResolvesToUser("creator@example.com", 100L);
		stubEmailResolvesToUser("c301@example.com", 301L);
		stubEmailResolvesToUser("c302@example.com", 302L);
		stubCollaborator(100L, "creator@example.com");
		stubCollaborator(302L, "c302@example.com");
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		Map<String, RecipientInfo> corrected = captureCorrectedRecipients();
		// 302 keeps collaborator_3 instead of shifting down into the role 301 vacated, so 302's
		// signature is not reattributed and collaborator_2 is simply left to be removed
		assertEquals("creator@example.com", corrected.get("collaborator_1").email());
		assertEquals("c302@example.com", corrected.get("collaborator_3").email());
		assertFalse(corrected.containsKey("collaborator_2"));
	}

	@Test
	public void testUpdateRoutedEnvelopeRetiresRoleOfCompletedSignerWhoIsNoLongerAnAccessor() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		// 301 is dropped and 304 is added
		request.setAccessorChanges(List.of(accessorChange("302", AccessType.RENEW_ACCESS),
				accessorChange("304", AccessType.GAIN_ACCESS)));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		when(mockDocuSignClient.getRecipients("env-123")).thenReturn(List.of(
				new EnvelopeRecipient("collaborator_1", "creator@example.com", true),
				new EnvelopeRecipient("collaborator_2", "c301@example.com", true),
				new EnvelopeRecipient("collaborator_3", "c302@example.com", true)));
		stubEmailResolvesToUser("creator@example.com", 100L);
		stubEmailResolvesToUser("c301@example.com", 301L);
		stubEmailResolvesToUser("c302@example.com", 302L);
		stubCollaborator(100L, "creator@example.com");
		stubCollaborator(302L, "c302@example.com");
		stubCollaborator(304L, "c304@example.com");
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		Map<String, RecipientInfo> corrected = captureCorrectedRecipients();
		// 301 signed and is no longer an accessor, so collaborator_2 is retired: the new accessor
		// takes the next free role rather than inheriting 301's signature
		assertFalse(corrected.containsKey("collaborator_2"));
		assertEquals("c304@example.com", corrected.get("collaborator_4").email());
		assertEquals("creator@example.com", corrected.get("collaborator_1").email());
		assertEquals("c302@example.com", corrected.get("collaborator_3").email());
	}

	@Test
	public void testUpdateRoutedEnvelopeNamesAddedCollaboratorWithNoProfileName() {
		// DocuSign requires a name for every recipient, so a collaborator whose profile has neither a
		// first nor a last name falls back to their Synapse user name, as they do when first routed
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		request.setAccessorChanges(List.of(accessorChange("302", AccessType.GAIN_ACCESS)));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		when(mockDocuSignClient.getRecipients("env-123")).thenReturn(List.of(
				new EnvelopeRecipient("collaborator_1", "creator@example.com", true)));
		stubEmailResolvesToUser("creator@example.com", 100L);
		stubCollaborator(100L, "creator@example.com");
		// 302 has no first or last name on their profile
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(302L)).thenReturn("c302@example.com");
		when(mockPrincipalAliasDao.getUserName(302L)).thenReturn("user302");
		when(mockUserProfileDao.get("302")).thenReturn(new UserProfile());
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		assertEquals(new RecipientInfo("c302@example.com", "user302"),
				captureCorrectedRecipients().get("collaborator_2"));
	}

	@Test
	public void testUpdateRoutedEnvelopeReusesRoleOfUnrecognizedPendingRecipient() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		request.setAccessorChanges(List.of(accessorChange("302", AccessType.RENEW_ACCESS)));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		// collaborator_2's address belongs to no Synapse user, and it has not been signed
		when(mockDocuSignClient.getRecipients("env-123")).thenReturn(List.of(
				new EnvelopeRecipient("collaborator_1", "creator@example.com", false),
				new EnvelopeRecipient("collaborator_2", "unknown@example.com", false)));
		stubEmailResolvesToUser("creator@example.com", 100L);
		when(mockPrincipalAliasDao.findPrincipalWithAlias("unknown@example.com", AliasType.USER_EMAIL))
				.thenReturn(null);
		stubCollaborator(100L, "creator@example.com");
		stubCollaborator(302L, "c302@example.com");
		when(mockPrincipalAliasDao.getUserName(200L)).thenReturn("drjones");

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		// nothing is known to be attributed to collaborator_2, so it is free to be reused
		assertEquals("c302@example.com", captureCorrectedRecipients().get("collaborator_2").email());
	}

	@Test
	public void testUpdateRoutedEnvelopeSuccess() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);
		stubContentBuildingDaos();

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		Map<String, RecipientInfo> corrected = captureCorrectedRecipients();
		assertEquals(new RecipientInfo("pi@university.edu", "Dr. Jones"),
				corrected.get("principal_investigator"));
		assertEquals(new RecipientInfo("so@university.edu", "Jane Admin"),
				corrected.get("signing_official"));

		verify(mockRequestDao).setEDucContentHashes("req-1", EDucManager.computeEDucContentHash(request), EDucManager.computeNonCollaboratorHash(request));
		// no new envelope is created, so there is no quota impact
		verify(mockEDucQuotaDao, never()).create(anyLong(), anyLong(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithDelivered() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.delivered);
		stubContentBuildingDaos();

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		verify(mockDocuSignClient).correctEnvelope(eq("env-123"), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithAdminUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);
		stubContentBuildingDaos();

		// call under test
		eDucManager.updateRoutedEnvelope(adminUser, "req-1");

		verify(mockDocuSignClient).correctEnvelope(eq("env-123"), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithUnauthorizedUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.updateRoutedEnvelope(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can update the signature.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testUpdateRoutedEnvelopeWithNoEnvelope() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.updateRoutedEnvelope(user, "req-1"));

		assertEquals("This request has not been routed for signature.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testUpdateRoutedEnvelopeWithDraftStatus() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.draft);

		// call under test — an envelope that was only drafted (e.g. from preview) was never routed
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.updateRoutedEnvelope(user, "req-1"));

		assertEquals("This request has not been routed for signature.", ex.getMessage());
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
		verify(mockRequestDao, never()).setEDucContentHashes(any(), any(), any());
	}

	// --- amending a completed eDUC ---
	// The request built by buildValidRequest() has the collaborators 100 (its creator), 301 and 302.

	/**
	 * A request whose eDUC is completed: the last of the given envelopes is completed, the request's content apart
	 * from its collaborators is what it was routed with, and its access requirement supports an eDUC.
	 */
	private Request stubCompletedEDuc(String... envelopeIds) {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes(envelopeIds));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus(envelopeIds[envelopeIds.length - 1], EDucStatusEnum.completed);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1"))
				.thenReturn(EDucManager.computeNonCollaboratorHash(request));
		return request;
	}

	private static EnvelopeRecipient signed(String roleName, String email) {
		return new EnvelopeRecipient(roleName, email, true);
	}

	private void stubSigners(String envelopeId, EnvelopeRecipient... signers) {
		when(mockDocuSignClient.getRecipients(envelopeId)).thenReturn(List.of(signers));
	}

	private void stubTemplateCollaboratorRoles(String envelopeId, int count) {
		List<String> roles = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			roles.add("collaborator_" + i);
		}
		when(mockDocuSignClient.getTemplateCollaboratorRoles(envelopeId)).thenReturn(roles);
	}

	private void stubQuota(long monthlyCount) {
		when(mockClock.currentTimeMillis()).thenReturn(JULY_15_2026_MS);
		when(mockEDucQuotaDao.getCount(eq(100L), eq(456L), anyLong(), anyLong())).thenReturn(monthlyCount);
	}

	private void stubGlobalQuota() {
		when(mockEDucQuotaDao.getGlobalCount(anyLong(), anyLong())).thenReturn(0L);
	}

	// The values filled in for a collaborator stubbed by stubCollaborator(userId, ...), in the given role
	private static Map<RoleLabelKey, String> collaboratorValues(String role, long userId) {
		return Map.of(new RoleLabelKey(role, role + "_user_name"), "user" + userId,
				new RoleLabelKey(role, role + "_name"), "First" + userId + " Last" + userId);
	}

	private static EDucAmendment amendment(String envelopeId, String... struckRoles) {
		return new EDucAmendment().setEnvelopeId(envelopeId).setStruckCollaboratorRoles(List.of(struckRoles));
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCollaboratorAdded() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(3L);
		stubGlobalQuota();
		stubCollaborator(302L, "c302@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend");
		stubEnvelopeStatus("env-amend", EDucStatusEnum.sent);
		when(mockRequestDao.getEDucContentHash("req-1")).thenReturn("hash-of-completed");

		// call under test
		EDucSignatureStatus status = eDucManager.updateRoutedEnvelope(user, "req-1");

		assertEquals(EDucStatusEnum.sent, status.getDucStatus());
		// 302 takes the first collaborator role not used on the completed document, and is the only signer
		verify(mockDocuSignClient).createAmendment("env-base",
				Map.of("collaborator_3", new RecipientInfo("c302@x.org", "First302 Last302")),
				collaboratorValues("collaborator_3", 302L), Set.of(), null);
		// recorded before it is sent, so that a sent amendment is never one Synapse has forgotten
		InOrder order = inOrder(mockRequestDao, mockDocuSignClient, mockEDucQuotaDao);
		order.verify(mockRequestDao).update(request);
		// the completed envelope's hash is kept, so that cancelling the amendment can restore it
		order.verify(mockRequestDao).setEDucAmendments("req-1",
				List.of(amendment("env-amend").setReplacedContentHash("hash-of-completed")));
		order.verify(mockDocuSignClient).sendAmendment("env-amend");
		order.verify(mockEDucQuotaDao).create(100L, 456L, "env-amend");
		order.verify(mockRequestDao).setEDucContentHashes("req-1", EDucManager.computeEDucContentHash(request),
				EDucManager.computeNonCollaboratorHash(request));
		assertEquals(List.of("env-base", "env-amend"), request.getEDucSignatureEnvelopeIds());
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
		verify(mockDocuSignClient, never()).discardEnvelope(any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCollaboratorRemovedAndAdded() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"),
				signed("collaborator_3", "c399@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c399@x.org", 399L);
		// An amendment since cancelled: its strike-through is not on the completed document, so collaborator_2 stands
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of(amendment("env-cancelled", "collaborator_2")));
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(302L, "c302@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend");
		stubEnvelopeStatus("env-amend", EDucStatusEnum.sent);

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		// 399 is no longer a collaborator, and the role they signed in is not given to 302
		verify(mockDocuSignClient).createAmendment("env-base",
				Map.of("collaborator_4", new RecipientInfo("c302@x.org", "First302 Last302")),
				collaboratorValues("collaborator_4", 302L), Set.of("collaborator_3"), null);
		// the cancelled amendment's record is dropped
		verify(mockRequestDao).setEDucAmendments("req-1", List.of(amendment("env-amend", "collaborator_3")));
		assertEquals(List.of("env-base", "env-amend"), request.getEDucSignatureEnvelopeIds());
	}

	// Nobody is added, so there is no one to sign: the requester is copied, which completes the amendment at once
	@Test
	public void testUpdateRoutedEnvelopeWithCollaboratorRemovedOnly() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"),
				signed("collaborator_3", "c302@x.org"), signed("collaborator_4", "c399@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c302@x.org", 302L);
		stubEmailResolvesToUser("c399@x.org", 399L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(100L, "requester@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend");
		stubEnvelopeStatus("env-amend", EDucStatusEnum.completed);

		// call under test
		EDucSignatureStatus status = eDucManager.updateRoutedEnvelope(user, "req-1");

		assertEquals(EDucStatusEnum.completed, status.getDucStatus());
		verify(mockDocuSignClient).createAmendment("env-base", Map.of(), Map.of(), Set.of("collaborator_4"),
				new RecipientInfo("requester@x.org", "First100 Last100"));
		verify(mockDocuSignClient).sendAmendment("env-amend");
		verify(mockEDucQuotaDao).create(100L, 456L, "env-amend");
		assertEquals(List.of("env-base", "env-amend"), request.getEDucSignatureEnvelopeIds());
	}

	// A signer whose address no longer belongs to any user cannot be shown to still be a collaborator
	@Test
	public void testUpdateRoutedEnvelopeWithUnresolvableSigner() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "old-address@x.org"),
				signed("collaborator_3", "c302@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c302@x.org", 302L);
		when(mockPrincipalAliasDao.findPrincipalWithAlias("old-address@x.org", AliasType.USER_EMAIL)).thenReturn(null);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(301L, "c301@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend");
		stubEnvelopeStatus("env-amend", EDucStatusEnum.sent);

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		// struck through, and 301 asked to sign again under their current address
		verify(mockDocuSignClient).createAmendment("env-base",
				Map.of("collaborator_4", new RecipientInfo("c301@x.org", "First301 Last301")),
				collaboratorValues("collaborator_4", 301L), Set.of("collaborator_2"), null);
	}

	// The eDUC shows the person rather than the kind of access they asked for
	@Test
	public void testUpdateRoutedEnvelopeWithOnlyAccessTypeChanged() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		request.setAccessorChanges(List.of(accessorChange("301", AccessType.RENEW_ACCESS),
				accessorChange("302", AccessType.GAIN_ACCESS)));
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"),
				signed("collaborator_3", "c302@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c302@x.org", 302L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals(EDucManager.NOTHING_TO_AMEND, message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
		verify(mockRequestDao, never()).update(any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	// A collaborator struck through by an earlier amendment is not struck through again
	@Test
	public void testUpdateRoutedEnvelopeWithEarlierAmendmentAndNothingChanged() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base", "env-amend-1");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"),
				signed("collaborator_3", "c399@x.org"));
		stubSigners("env-amend-1", signed("collaborator_4", "c302@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c399@x.org", 399L);
		stubEmailResolvesToUser("c302@x.org", 302L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of(amendment("env-amend-1", "collaborator_3")));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals(EDucManager.NOTHING_TO_AMEND, message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
	}

	// Each amendment goes on top of the last, and the roles used on any of them stay taken
	@Test
	public void testUpdateRoutedEnvelopeWithEarlierAmendment() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base", "env-amend-1");
		// 302 was added by the first amendment, and is now removed again; 301 was struck through by it and returns
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubSigners("env-amend-1", signed("collaborator_3", "c302@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c302@x.org", 302L);
		request.setAccessorChanges(List.of(accessorChange("301", AccessType.GAIN_ACCESS)));
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1"))
				.thenReturn(EDucManager.computeNonCollaboratorHash(request));
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of(amendment("env-amend-1", "collaborator_2")));
		stubTemplateCollaboratorRoles("env-amend-1", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(301L, "c301@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend-2");
		stubEnvelopeStatus("env-amend-2", EDucStatusEnum.sent);

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		verify(mockDocuSignClient).createAmendment("env-amend-1",
				Map.of("collaborator_4", new RecipientInfo("c301@x.org", "First301 Last301")),
				collaboratorValues("collaborator_4", 301L), Set.of("collaborator_3"), null);
		verify(mockRequestDao).setEDucAmendments("req-1",
				List.of(amendment("env-amend-1", "collaborator_2"), amendment("env-amend-2", "collaborator_3")));
		assertEquals(List.of("env-base", "env-amend-1", "env-amend-2"), request.getEDucSignatureEnvelopeIds());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCompletedAndMoreThanCollaboratorsChanged() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		request.setInstitution("A different institution");

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals(EDucManager.MORE_THAN_COLLABORATORS_CHANGED, message);
		verify(mockDocuSignClient, never()).getRecipients(any());
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCompletedAndNoNonCollaboratorHash() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1")).thenReturn(null);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals(EDucManager.NOT_AMENDABLE, message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCompletedAndInvalidRequest() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base"));
		request.setSigningOfficial(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-base", EDucStatusEnum.completed);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals("signingOfficial is required.", message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithTooFewFreeCollaboratorRoles() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 2);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals("The eDUC has room for 0 more collaborator(s), but 1 have been added.", message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testUpdateRoutedEnvelopeWithAmendmentAndQuotaExceeded() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(EDucManager.MAX_ENVELOPES_PER_MONTH);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals("User has exceeded their eDUC routing quota for the requested access requirement.", message);
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
		verify(mockEDucQuotaDao, never()).create(any(), any(), any());
	}

	// An amendment's strike-throughs are drawn into its document, which correcting its recipients could not redraw
	@Test
	public void testUpdateRoutedEnvelopeWithAmendmentOutForSignature() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base", "env-amend"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-amend", EDucStatusEnum.delivered);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.updateRoutedEnvelope(user, "req-1");
		}).getMessage();

		assertEquals(EDucManager.AMENDMENT_IN_FLIGHT, message);
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
	}

	// An amendment whose send failed is left in draft on top, and is replaced by the next update
	@Test
	public void testUpdateRoutedEnvelopeWithUnsentAmendment() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base", "env-draft"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-draft", EDucStatusEnum.draft);
		stubEnvelopeStatus("env-base", EDucStatusEnum.completed);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1"))
				.thenReturn(EDucManager.computeNonCollaboratorHash(request));
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of(amendment("env-draft")));
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(302L, "c302@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-amend");
		stubEnvelopeStatus("env-amend", EDucStatusEnum.sent);

		// call under test
		eDucManager.updateRoutedEnvelope(user, "req-1");

		verify(mockDocuSignClient).discardEnvelope("env-draft");
		verify(mockDocuSignClient).createAmendment(eq("env-base"), any(), any(), eq(Set.of()), eq(null));
		verify(mockRequestDao).setEDucAmendments("req-1", List.of(amendment("env-amend")));
		assertEquals(List.of("env-base", "env-amend"), request.getEDucSignatureEnvelopeIds());
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithAmendableEDuc() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(0L);
		stubGlobalQuota();
		stubCollaborator(302L, "c302@x.org");

		// call under test
		assertTrue(eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));

		verify(mockDocuSignClient, never()).createAmendment(any(), any(), any(), any(), any());
		verify(mockRequestDao, never()).update(any());
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithCompletedAndMoreThanCollaboratorsChanged() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		request.getSigningOfficial().setName("Someone Else");

		// call under test
		assertFalse(eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithAmendmentAndQuotaExceeded() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubQuota(EDucManager.MAX_ENVELOPES_PER_MONTH);

		// call under test
		assertFalse(eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	// A preview of an amendment renders it and throws it away, costing no quota
	@Test
	public void testPreviewEDucWithAmendableEDuc() throws Exception {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = stubCompletedEDuc("env-base");
		stubSigners("env-base", signed("collaborator_1", "c100@x.org"), signed("collaborator_2", "c301@x.org"),
				signed("collaborator_3", "c399@x.org"));
		stubEmailResolvesToUser("c100@x.org", 100L);
		stubEmailResolvesToUser("c301@x.org", 301L);
		stubEmailResolvesToUser("c399@x.org", 399L);
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());
		stubTemplateCollaboratorRoles("env-base", 4);
		stubCollaborator(302L, "c302@x.org");
		when(mockDocuSignClient.createAmendment(any(), any(), any(), any(), any())).thenReturn("env-preview");
		when(mockDocuSignClient.getDocument("env-preview")).thenReturn(new byte[] { 7, 8 });
		S3FileHandle fileHandle = new S3FileHandle();
		fileHandle.setId("fh-preview");
		when(mockFileHandleManager.createFileFromByteArray(any(), any(), any(), any(), any(), any()))
				.thenReturn(fileHandle);

		// call under test
		EDucFileHandleId result = eDucManager.previewEDuc(user, "req-1");

		assertEquals("fh-preview", result.getFileHandleId());
		verify(mockDocuSignClient).createAmendment("env-base",
				Map.of("collaborator_4", new RecipientInfo("c302@x.org", "First302 Last302")),
				collaboratorValues("collaborator_4", 302L), Set.of("collaborator_3"), null);
		verify(mockDocuSignClient).discardEnvelope("env-preview");
		verify(mockDocuSignClient, never()).createEnvelope(any(), any(), any());
		verify(mockDocuSignClient, never()).sendAmendment(any());
		verify(mockRequestDao, never()).update(any());
		verify(mockRequestDao, never()).setEDucAmendments(any(), any());
		verifyNoInteractions(mockEDucQuotaDao);
		assertEquals(List.of("env-base"), request.getEDucSignatureEnvelopeIds());
	}

	// Cancelling an amendment reverts to the completed eDUC it amended
	@Test
	public void testCancelSignatureWithAmendment() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base", "env-amend"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1")).thenReturn("non-collaborator-hash");
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of(
				amendment("env-other").setReplacedContentHash("hash-of-other"),
				amendment("env-amend").setReplacedContentHash("hash-of-completed")));

		// call under test
		eDucManager.cancelSignature(user, "req-1");

		InOrder order = inOrder(mockRequestDao, mockDocuSignClient);
		order.verify(mockRequestDao).update(request);
		// the completed eDUC's own hash comes back, so whether it includes the request's changes is reported truly
		order.verify(mockRequestDao).setEDucContentHashes("req-1", "hash-of-completed", "non-collaborator-hash");
		order.verify(mockDocuSignClient).voidEnvelope("env-amend", "Cancelled by user.");
		assertEquals(List.of("env-base"), request.getEDucSignatureEnvelopeIds());
		verify(mockDocuSignClient, never()).voidEnvelope(eq("env-base"), any());
	}

	// Without a record of the amendment, the completed eDUC is not claimed to match the request
	@Test
	public void testCancelSignatureWithUnrecordedAmendment() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base", "env-amend"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockRequestDao.getEDucNonCollaboratorHash("req-1")).thenReturn("non-collaborator-hash");
		when(mockRequestDao.getEDucAmendments("req-1")).thenReturn(List.of());

		// call under test
		eDucManager.cancelSignature(user, "req-1");

		verify(mockRequestDao).setEDucContentHashes("req-1", null, "non-collaborator-hash");
		verify(mockDocuSignClient).voidEnvelope("env-amend", "Cancelled by user.");
		assertEquals(List.of("env-base"), request.getEDucSignatureEnvelopeIds());
	}

	// An amendment left unsent is not something routing replaces: the eDUC beneath it has been routed
	@Test
	public void testRouteForSignatureWithUnsentAmendment() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-base", "env-draft"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-draft", EDucStatusEnum.draft);

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			eDucManager.routeForSignature(user, "req-1");
		}).getMessage();

		assertEquals("This eDUC has already been routed for signature. Update the routed eDUC to apply changes to it.",
				message);
		verify(mockDocuSignClient, never()).createEnvelope(any(), any(), any());
		verifyNoInteractions(mockEDucQuotaDao);
	}

	@Test
	public void testComputeNonCollaboratorHash() {
		Request request = buildValidRequest();
		String hash = EDucManager.computeNonCollaboratorHash(request);

		// collaborators are not part of it
		request.setAccessorChanges(List.of(accessorChange("999", AccessType.GAIN_ACCESS)));
		assertEquals(hash, EDucManager.computeNonCollaboratorHash(request));
		assertEquals(64, hash.length());

		// everything else the eDUC shows is
		request.getPrincipalInvestigator().setInstitutionalEmail("pi@elsewhere.edu");
		assertNotEquals(hash, EDucManager.computeNonCollaboratorHash(request));
		assertNotEquals(EDucManager.computeEDucContentHash(request), EDucManager.computeNonCollaboratorHash(request));
	}

	@Test
	public void testUpdateRoutedEnvelopeWithDeclinedStatus() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.declined);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.updateRoutedEnvelope(user, "req-1"));

		assertEquals("The eDUC cannot be updated because a signer declined to sign.", ex.getMessage());
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithVoidedStatus() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.voided);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.updateRoutedEnvelope(user, "req-1"));

		assertEquals("The eDUC cannot be updated because it has been cancelled.", ex.getMessage());
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
	}

	@Test
	public void testUpdateRoutedEnvelopeWithCorrectStatus() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.correct);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.updateRoutedEnvelope(user, "req-1"));

		assertEquals("The eDUC cannot be updated because it is currently being corrected.", ex.getMessage());
		verify(mockDocuSignClient, never()).correctEnvelope(any(), any(), any());
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithSent() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.sent);

		// call under test
		assertEquals(true, eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithDelivered() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.delivered);

		// call under test
		assertEquals(true, eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithNoEnvelope() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		assertEquals(false, eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithDraft() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.draft);

		// call under test
		assertEquals(false, eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithCompleted() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		stubEnvelopeStatus("env-123", EDucStatusEnum.completed);

		// call under test
		assertEquals(false, eDucManager.canUpdateRoutedEnvelopePrecheck(user, "req-1"));
	}

	@Test
	public void testCanUpdateRoutedEnvelopePrecheckWithUnauthorizedUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-123"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.canUpdateRoutedEnvelopePrecheck(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can check update status.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testComputeEDucContentHashIsDeterministic() {
		Request request = buildValidRequest();

		String hash1 = EDucManager.computeEDucContentHash(request);
		String hash2 = EDucManager.computeEDucContentHash(buildValidRequest());

		assertEquals(hash1, hash2);
	}

	@Test
	public void testComputeEDucContentHashChangesWithContent() {
		Request request = buildValidRequest();
		String original = EDucManager.computeEDucContentHash(request);

		// change the signing official's email
		request.getSigningOfficial().setInstitutionalEmail("changed@university.edu");
		assertNotEquals(original, EDucManager.computeEDucContentHash(request));

		// adding a collaborator also changes the hash
		Request withCollaborator = buildValidRequest();
		AccessorChange added = new AccessorChange();
		added.setUserId("999");
		added.setType(AccessType.GAIN_ACCESS);
		List<AccessorChange> changes = new ArrayList<>(withCollaborator.getAccessorChanges());
		changes.add(added);
		withCollaborator.setAccessorChanges(changes);
		assertNotEquals(original, EDucManager.computeEDucContentHash(withCollaborator));
	}

	// --- cancelSignature tests ---

	@Test
	public void testCancelSignatureSuccess() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-cancel"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));

		// call under test
		eDucManager.cancelSignature(user, "req-1");

		verify(mockDocuSignClient).voidEnvelope("env-cancel", "Cancelled by user.");
		verify(mockRequestDao).update(request);
		assertNull(RequestUtils.currentEnvelopeId(request));
		// Releasing the request comes first, so that a refusal or an outage at DocuSign cannot leave the
		// requester unable to abandon the envelope.
		InOrder order = inOrder(mockRequestDao, mockDocuSignClient);
		order.verify(mockRequestDao).update(request);
		order.verify(mockDocuSignClient).voidEnvelope("env-cancel", "Cancelled by user.");
	}

	// The reported bug: DocuSign accepts a void only for an envelope still out for signature, so one already
	// voided, declined, completed, or never sent is refused with a 400 that used to surface as a 500 and left
	// the requester unable to start over.
	@Test
	public void testCancelSignatureWithEnvelopeThatCannotBeVoided() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-cancel"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockRequestDao.update(any())).thenAnswer(i -> i.getArgument(0));
		doThrow(new IllegalStateException(
				"DocuSign API error 400. {\"errorCode\":\"ENVELOPE_CANNOT_VOID_INVALID_STATE\"}"))
				.when(mockDocuSignClient).voidEnvelope("env-cancel", "Cancelled by user.");

		// call under test — the refusal must not reach the caller
		eDucManager.cancelSignature(user, "req-1");

		// The request is released either way, which is what lets it be routed again or fall back to a DUC
		// attached by hand.
		verify(mockRequestDao).update(request);
		assertNull(RequestUtils.currentEnvelopeId(request));
	}

	@Test
	public void testCancelSignatureWithUnauthorizedUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-cancel"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.cancelSignature(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can cancel a signature.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testCancelSignatureWithNoEnvelope() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.cancelSignature(user, "req-1"));

		assertEquals("This request does not have a routed DUC.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	// --- getSignedDocumentFileHandle tests ---

	@Test
	public void testGetSignedDocumentFileHandleSuccess() throws Exception {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-signed"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockDocuSignClient.getSignedDocument("env-signed")).thenReturn(new byte[]{1, 2, 3});
		S3FileHandle fileHandle = new S3FileHandle();
		fileHandle.setId("fh-999");
		when(mockFileHandleManager.createFileFromByteArray(any(), any(), any(), any(), any(), any()))
				.thenReturn(fileHandle);

		// call under test
		EDucFileHandleId result = eDucManager.getSignedDocumentFileHandle(user, "req-1");

		assertEquals("fh-999", result.getFileHandleId());
		verify(mockDocuSignClient).getSignedDocument("env-signed");
	}

	@Test
	public void testGetSignedDocumentFileHandleWithUnauthorizedUser() {
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-signed"));
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.getSignedDocumentFileHandle(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can retrieve the signed document.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testGetSignedDocumentFileHandleWithNoEnvelope() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(null);
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> eDucManager.getSignedDocumentFileHandle(user, "req-1"));

		assertEquals("This request does not have a routed DUC.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	@Test
	public void testBuildFullName() {
		assertEquals("Alice Smith", EDucManager.buildFullName("Alice", "Smith"));
		assertEquals("Alice", EDucManager.buildFullName("Alice", null));
		assertEquals("Smith", EDucManager.buildFullName(null, "Smith"));
		assertNull(EDucManager.buildFullName(null, null));
	}

	// --- previewEDuc tests ---

	@Test
	public void testPreviewEDucSuccess() throws Exception {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		when(mockPrincipalAliasDao.getUserName(any(Long.class))).thenReturn("someuser");
		when(mockNotificationEmailDao.getNotificationEmailForPrincipal(any(Long.class))).thenReturn("x@y.com");
		UserProfile profile = new UserProfile();
		profile.setFirstName("A");
		profile.setLastName("B");
		when(mockUserProfileDao.get(any(String.class))).thenReturn(profile);
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-draft");
		when(mockDocuSignClient.getDocument("env-draft")).thenReturn(new byte[]{1, 2, 3});
		S3FileHandle fileHandle = new S3FileHandle();
		fileHandle.setId("fh-preview");
		when(mockFileHandleManager.createFileFromByteArray(any(), any(), any(), any(), any(), any()))
				.thenReturn(fileHandle);

		// call under test
		EDucFileHandleId result = eDucManager.previewEDuc(user, "req-1");

		assertEquals("fh-preview", result.getFileHandleId());
		verify(mockDocuSignClient).getDocument("env-draft");
		// The envelope exists only to be rendered: it is thrown away, and nothing about it is recorded, so
		// that it cannot later be routed carrying the content the request had at preview time.
		verify(mockDocuSignClient).discardEnvelope("env-draft");
		verify(mockRequestDao, never()).update(any());
		assertNull(RequestUtils.currentEnvelopeId(request));
	}

	@Test
	public void testPreviewEDucWithRoutedEnvelope() throws Exception {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		request.setEDucSignatureEnvelopeIds(envelopes("env-routed"));
		when(mockRequestDao.get("req-1")).thenReturn(request);
		// out for signature, so an update would correct it rather than amend it
		stubEnvelopeStatus("env-routed", EDucStatusEnum.sent);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubContentBuildingDaos();
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-preview");
		when(mockDocuSignClient.getDocument("env-preview")).thenReturn(new byte[]{4, 5});
		S3FileHandle fileHandle = new S3FileHandle();
		fileHandle.setId("fh-preview");
		when(mockFileHandleManager.createFileFromByteArray(any(), any(), any(), any(), any(), any()))
				.thenReturn(fileHandle);

		// call under test
		EDucFileHandleId result = eDucManager.previewEDuc(user, "req-1");

		assertEquals("fh-preview", result.getFileHandleId());
		// A preview of an eDUC that is not to be amended shows the request as it stands now, so an envelope
		// already routed is neither read nor disturbed.
		verify(mockDocuSignClient).getDocument("env-preview");
		verify(mockDocuSignClient).discardEnvelope("env-preview");
		verify(mockDocuSignClient, never()).getDocument("env-routed");
		verify(mockDocuSignClient, never()).discardEnvelope("env-routed");
		assertEquals("env-routed", RequestUtils.currentEnvelopeId(request));
	}

	@Test
	public void testPreviewEDucWithFailureRenderingDocument() {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubContentBuildingDaos();
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-draft");
		when(mockDocuSignClient.getDocument("env-draft")).thenThrow(new IllegalStateException("DocuSign is down."));

		// call under test
		assertThrows(IllegalStateException.class, () -> eDucManager.previewEDuc(user, "req-1"));

		// The envelope is still thrown away, so a failed preview does not leave one behind.
		verify(mockDocuSignClient).discardEnvelope("env-draft");
	}

	@Test
	public void testPreviewEDucWithFailureDiscardingEnvelope() throws Exception {
		UserInfo user = new UserInfo(false, 100L, DEFAULT_REALM_ID);
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);
		when(mockAccessRequirementDao.get("456")).thenReturn(buildValidAccessRequirement());
		stubContentBuildingDaos();
		when(mockDocuSignClient.createEnvelope(any(), any(), any())).thenReturn("env-draft");
		when(mockDocuSignClient.getDocument("env-draft")).thenReturn(new byte[]{1, 2, 3});
		doThrow(new IllegalStateException("DocuSign refused the delete."))
				.when(mockDocuSignClient).discardEnvelope("env-draft");
		S3FileHandle fileHandle = new S3FileHandle();
		fileHandle.setId("fh-preview");
		when(mockFileHandleManager.createFileFromByteArray(any(), any(), any(), any(), any(), any()))
				.thenReturn(fileHandle);

		// call under test
		EDucFileHandleId result = eDucManager.previewEDuc(user, "req-1");

		// The document was already rendered, so failing to tidy up costs an abandoned draft rather than the
		// caller's preview.
		assertEquals("fh-preview", result.getFileHandleId());
	}

	@Test
	public void testPreviewEDucWithUnauthorizedUser() {
		Request request = buildValidRequest();
		when(mockRequestDao.get("req-1")).thenReturn(request);

		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.previewEDuc(regularUser, "req-1"));

		assertEquals("Only the request creator or an administrator can preview the eDUC.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}

	// --- validateTemplate tests ---

	@Test
	public void testValidateTemplateWithValidTemplate() {
		// call under test
		EDucTemplateValidationResult result = eDucManager.validateTemplate(actUser, "tpl-1");

		assertEquals(true, result.getIsValid());
		assertNull(result.getReason());
		verify(mockDocuSignClient).validateTemplate("tpl-1");
	}

	@Test
	public void testValidateTemplateWithInvalidTemplate() {
		doThrow(new IllegalArgumentException("Template is missing required role: signing_official"))
				.when(mockDocuSignClient).validateTemplate("tpl-bad");

		// call under test
		EDucTemplateValidationResult result = eDucManager.validateTemplate(actUser, "tpl-bad");

		assertEquals(false, result.getIsValid());
		assertEquals("Template is missing required role: signing_official", result.getReason());
	}

	@Test
	public void testValidateTemplateWithUnauthorizedUser() {
		// call under test
		UnauthorizedException ex = assertThrows(UnauthorizedException.class,
				() -> eDucManager.validateTemplate(regularUser, "tpl-1"));

		assertEquals("Only ACT member can perform this action.", ex.getMessage());
		verifyNoInteractions(mockDocuSignClient);
	}
}
