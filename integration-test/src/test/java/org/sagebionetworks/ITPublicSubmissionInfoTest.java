package org.sagebionetworks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.client.AsynchJobType;
import org.sagebionetworks.client.SynapseAdminClient;
import org.sagebionetworks.client.SynapseClient;
import org.sagebionetworks.client.SynapseClientImpl;
import org.sagebionetworks.client.exceptions.SynapseBadRequestException;
import org.sagebionetworks.client.exceptions.SynapseException;
import org.sagebionetworks.client.exceptions.SynapseNotFoundException;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.JsonSchemaAccessRequirement;
import org.sagebionetworks.repo.model.ManagedACTAccessRequirement;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.RestrictableObjectDescriptor;
import org.sagebionetworks.repo.model.RestrictableObjectType;
import org.sagebionetworks.repo.model.dataaccess.AccessType;
import org.sagebionetworks.repo.model.dataaccess.AccessorChange;
import org.sagebionetworks.repo.model.dataaccess.CreateSubmissionRequest;
import org.sagebionetworks.repo.model.dataaccess.Request;
import org.sagebionetworks.repo.model.dataaccess.RequestInterface;
import org.sagebionetworks.repo.model.dataaccess.ResearchProject;
import org.sagebionetworks.repo.model.dataaccess.Submission;
import org.sagebionetworks.repo.model.dataaccess.SubmissionState;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplate;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateField;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateReference;
import org.sagebionetworks.repo.model.dataaccess.schema.FormTemplateStep;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfo;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfoPage;
import org.sagebionetworks.repo.model.dataaccess.schema.SubmissionContext;
import org.sagebionetworks.repo.model.schema.CreateOrganizationRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaRequest;
import org.sagebionetworks.repo.model.schema.CreateSchemaResponse;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.JsonSchemaConstants;
import org.sagebionetworks.repo.model.schema.Type;
import org.sagebionetworks.schema.adapter.JSONEntity;
import org.sagebionetworks.schema.adapter.JSONObjectAdapter;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;
import org.sagebionetworks.schema.adapter.org.json.EntityFactory;
import org.sagebionetworks.schema.adapter.org.json.JSONObjectAdapterImpl;

/**
 * Covers listing the public answers of the approved submissions to a {@link JsonSchemaAccessRequirement} and a
 * {@link ManagedACTAccessRequirement}.
 */
@ExtendWith(ITTestExtension.class)
public class ITPublicSubmissionInfoTest {

	private static final long MAX_WAIT_MS = 1000 * 30;
	private static final String ORGANIZATION_NAME = "test.public.submission.info.organization";
	private static final String SCHEMA_NAME = "integration.test.PublicSubmissionInfoSchema";
	private static final String SCHEMA_ID = ORGANIZATION_NAME + "-" + SCHEMA_NAME + "-1.0.0";

	private final SynapseAdminClient adminSynapse;
	private final SynapseClient synapse;

	private Project project;
	private FormTemplate template;
	private JsonSchemaAccessRequirement accessRequirement;
	private List<String> submissionIds;

	private SynapseClient otherSynapse;
	private Long otherUserId;

	public ITPublicSubmissionInfoTest(SynapseAdminClient adminSynapse, SynapseClient synapse) {
		this.adminSynapse = adminSynapse;
		this.synapse = synapse;
	}

	@BeforeEach
	public void before() throws SynapseException, JSONObjectAdapterException {
		submissionIds = new ArrayList<>();
		deleteSchemaAndOrganization();

		synapse.createOrganization(new CreateOrganizationRequest().setOrganizationName(ORGANIZATION_NAME));
		AsyncJobHelper.assertAysncJobResult(synapse, AsynchJobType.CreateJsonSchema,
				new CreateSchemaRequest().setSchema(newJsonSchema()),
				(CreateSchemaResponse response) -> assertNotNull(response.getNewVersionInfo()), MAX_WAIT_MS);

		project = synapse.createEntity(new Project());
		// Templates cannot be deleted and their names are unique, so each run names its own
		template = adminSynapse.createFormTemplate(newTemplate(UUID.randomUUID().toString(),
				field("/projectLead", true), field("/institution/name", false)));
		accessRequirement = adminSynapse.createAccessRequirement(new JsonSchemaAccessRequirement()
				.setAccessType(ACCESS_TYPE.DOWNLOAD).setName("AR " + UUID.randomUUID())
				.setSubjectIds(List.of(new RestrictableObjectDescriptor().setId(project.getId())
						.setType(RestrictableObjectType.ENTITY)))
				.setFormTemplateRef(reference(template.getId(), 1L)).setAreApprovedSubmissionsPublic(true));

		otherSynapse = new SynapseClientImpl();
		// A validated test user cannot be deleted afterwards, and the request services do not need one
		otherUserId = SynapseClientHelper.createUser(adminSynapse, otherSynapse, true, false);
	}

	@AfterEach
	public void after() throws SynapseException {
		for (String submissionId : submissionIds) {
			adminSynapse.deleteDataAccessSubmission(submissionId);
		}
		adminSynapse.deleteEntity(project);
		deleteSchemaAndOrganization();
		// The access requirements are left behind on purpose: a saved request references them
		if (otherUserId != null) {
			adminSynapse.deleteUser(otherUserId);
			otherUserId = null;
		}
	}

	@Test
	public void testListPublicSubmissionInfoWithTwoTemplateVersions() throws Exception {
		List<Submission> approved = approveOnTwoTemplateVersions();

		// call under test
		PublicSubmissionInfoPage page = synapse.listPublicSubmissionInfo(accessRequirementId(), null);

		assertNull(page.getNextPageToken());
		assertEquals(2, page.getResults().size());
		// Version 2 made the project lead private and the institution name public, which leaves the
		// submission made against version 1 as it was
		assertPublicInfo(approved.get(1), reference(template.getId(), 2L),
				"{\"institution\":{\"name\":\"Other\"},\"intendedDataUse\":\"Research\"}", page.getResults().get(0));
		assertPublicInfo(approved.get(0), reference(template.getId(), 1L), "{\"projectLead\":\"Dr. One\"}",
				page.getResults().get(1));
	}

	@Test
	public void testListPublicSubmissionInfoWithPagination() throws Exception {
		approveOnTwoTemplateVersions();
		PublicSubmissionInfoPage all = synapse.listPublicSubmissionInfo(accessRequirementId(), null);

		// call under test
		PublicSubmissionInfoPage first = synapse.listPublicSubmissionInfo(accessRequirementId(),
				new NextPageToken(1L, 0L).toToken());

		assertEquals(new NextPageToken(1L, 1L).toToken(), first.getNextPageToken());
		assertEquals(toJson(all.getResults().get(0)), toJson(first.getResults().get(0)));

		// call under test
		PublicSubmissionInfoPage second = synapse.listPublicSubmissionInfo(accessRequirementId(),
				first.getNextPageToken());

		assertNull(second.getNextPageToken());
		assertEquals(toJson(all.getResults().get(1)), toJson(second.getResults().get(0)));
	}

	@Test
	public void testListPublicSubmissionInfoWithCallerTypes() throws Exception {
		approveOnTwoTemplateVersions();
		SynapseClient anonymous = new SynapseClientImpl();
		SynapseClientHelper.setEndpoints(anonymous);

		// call under test
		PublicSubmissionInfoPage anonymousPage = anonymous.listPublicSubmissionInfo(accessRequirementId(), null);
		String asAnonymous = toJson(anonymousPage);
		// call under test
		String asRequester = toJson(synapse.listPublicSubmissionInfo(accessRequirementId(), null));
		// call under test
		String asAdmin = toJson(adminSynapse.listPublicSubmissionInfo(accessRequirementId(), null));

		// Three empty pages would also be identical
		assertEquals(2, anonymousPage.getResults().size());
		assertEquals(asAnonymous, asRequester);
		assertEquals(asAnonymous, asAdmin);
	}

	@Test
	public void testListPublicSubmissionInfoWithApprovedSubmissionsNotPublic() throws Exception {
		approveOnTwoTemplateVersions();
		accessRequirement = adminSynapse.updateAccessRequirement(accessRequirement.setAreApprovedSubmissionsPublic(false));

		String message = assertThrows(SynapseBadRequestException.class, () -> {
			// call under test
			synapse.listPublicSubmissionInfo(accessRequirementId(), null);
		}).getMessage();

		// Who was approved stays private, even though both template versions mark answers public
		assertTrue(message.contains("approved submissions are not public"), message);
	}

	@Test
	public void testListPublicSubmissionInfoWithManagedACTAccessRequirement() throws Exception {
		ManagedACTAccessRequirement managedAR = adminSynapse.createAccessRequirement(new ManagedACTAccessRequirement()
				.setAccessType(ACCESS_TYPE.DOWNLOAD).setIsIDUPublic(true)
				.setSubjectIds(List.of(new RestrictableObjectDescriptor().setId(project.getId())
						.setType(RestrictableObjectType.ENTITY))));
		ResearchProject researchProject = synapse.createOrUpdateResearchProject(
				synapse.getResearchProjectForUpdate(managedAR.getId().toString()).setInstitution("Sage")
						.setProjectLead("Lead").setIntendedDataUseStatement("Research")
						.setAccessRequirementId(managedAR.getId().toString()));
		RequestInterface request = synapse.createOrUpdateRequest(new Request()
				.setAccessRequirementId(managedAR.getId().toString()).setResearchProjectId(researchProject.getId())
				.setAccessorChanges(List.of(accessor(synapse))));
		Submission approved = submitAndApprove(synapse, request);

		// call under test
		PublicSubmissionInfoPage page = synapse.listPublicSubmissionInfo(managedAR.getId().toString(), null);

		// A managed ACT submission has no schemaData, so its research project is disclosed instead
		assertNull(approved.getSchemaData());
		assertEquals(1, page.getResults().size());
		assertPublicInfo(approved, null,
				"{\"institution\":\"Sage\",\"projectLead\":\"Lead\",\"intendedDataUseStatement\":\"Research\"}",
				page.getResults().get(0));
	}

	@Test
	public void testListApprovedSubmissionInfoWithJsonSchemaAccessRequirement() {
		String message = assertThrows(SynapseBadRequestException.class, () -> {
			// call under test
			synapse.listApprovedSubmissionInfo(accessRequirementId(), null);
		}).getMessage();

		assertTrue(message.contains("/publicSubmissionInfo"), message);
	}

	/**
	 * Approves a submission by the test user against version 1 of the template, then moves the
	 * requirement to version 2 and approves a submission by the other user against it.
	 *
	 * @return The approved submissions, in the order they were approved.
	 */
	private List<Submission> approveOnTwoTemplateVersions() throws Exception {
		Submission onFirstVersion = submitAndApprove(synapse,
				saveRequest(synapse, "{\"projectLead\":\"Dr. One\",\"institution\":{\"name\":\"Sage\"}}"));

		FormTemplate secondVersion = adminSynapse.createFormTemplateVersion(newTemplate(template.getName(),
				field("/projectLead", false), field("/institution/name", true), field("/intendedDataUse", true))
				.setId(template.getId()).setEtag(template.getEtag()));
		accessRequirement = adminSynapse.updateAccessRequirement(accessRequirement
				.setFormTemplateRef(reference(template.getId(), secondVersion.getVersionNumber())));

		Submission onSecondVersion = submitAndApprove(otherSynapse, saveRequest(otherSynapse,
				"{\"projectLead\":\"Dr. Two\",\"institution\":{\"name\":\"Other\"},\"intendedDataUse\":\"Research\"}"));
		return List.of(onFirstVersion, onSecondVersion);
	}

	private RequestInterface saveRequest(SynapseClient requester, String answers) throws Exception {
		return requester.createOrUpdateRequest(new Request().setAccessRequirementId(accessRequirementId())
				.setSchemaData(new JSONObjectAdapterImpl(answers)).setAccessorChanges(List.of(accessor(requester))));
	}

	private Submission submitAndApprove(SynapseClient requester, RequestInterface request) throws SynapseException {
		String submissionId = requester.submitRequest(new CreateSubmissionRequest().setRequestId(request.getId())
				.setRequestEtag(request.getEtag()).setSubjectId(project.getId())
				.setSubjectType(RestrictableObjectType.ENTITY)).getSubmissionId();
		submissionIds.add(submissionId);
		return adminSynapse.updateSubmissionState(submissionId, SubmissionState.APPROVED, null);
	}

	private static AccessorChange accessor(SynapseClient requester) throws SynapseException {
		return new AccessorChange().setType(AccessType.GAIN_ACCESS).setUserId(requester.getMyProfile().getOwnerId());
	}

	private static void assertPublicInfo(Submission submission, FormTemplateReference templateRef,
			String expectedPublicValues, PublicSubmissionInfo actual) throws JSONObjectAdapterException {
		assertEquals(templateRef, actual.getTemplateRef());
		assertEquals(submission.getSubmittedBy(), actual.getSubmittedBy());
		assertEquals(submission.getModifiedOn(), actual.getModifiedOn());
		// The public values are free-form JSON whose keys come back in an unspecified order
		JSONObject expected = new JSONObject(expectedPublicValues);
		JSONObject publicValues = new JSONObject(((JSONObjectAdapter) actual.getPublicValues()).toJSONString());
		assertTrue(expected.similar(publicValues), () -> "expected: " + expected + " but was: " + publicValues);
	}

	private static String toJson(JSONEntity entity) throws JSONObjectAdapterException {
		return EntityFactory.createJSONStringForEntity(entity);
	}

	private String accessRequirementId() {
		return accessRequirement.getId().toString();
	}

	private static FormTemplateReference reference(String templateId, Long templateVersionNumber) {
		return new FormTemplateReference().setTemplateId(templateId).setTemplateVersionNumber(templateVersionNumber);
	}

	private void deleteSchemaAndOrganization() throws SynapseException {
		try {
			adminSynapse.deleteSchema(ORGANIZATION_NAME, SCHEMA_NAME);
		} catch (SynapseNotFoundException e) {
			// nothing to clean up
		}
		try {
			adminSynapse.deleteOrganization(synapse.getOrganizationByName(ORGANIZATION_NAME).getId());
		} catch (SynapseNotFoundException e) {
			// nothing to clean up
		}
	}

	private static JsonSchema newJsonSchema() {
		Map<String, JsonSchema> properties = new LinkedHashMap<>();
		properties.put("projectLead", new JsonSchema().setType(Type.string));
		properties.put("intendedDataUse", new JsonSchema().setType(Type.string));
		properties.put("institution", new JsonSchema().setType(Type.object)
				.setProperties(Map.of("name", new JsonSchema().setType(Type.string))));
		// Every schema an access requirement binds must extend the bootstrapped base schema
		return new JsonSchema().set$id(SCHEMA_ID).setType(Type.object)
				.setAllOf(List.of(new JsonSchema().set$ref(JsonSchemaConstants.ACCESS_REQUIREMENT_BASE_SCHEMA_ID)))
				.setProperties(properties).setRequired(List.of("projectLead"));
	}

	private static FormTemplate newTemplate(String name, FormTemplateField... fields) {
		return new FormTemplate().setName(name).setSchema$id(SCHEMA_ID).setDeprecated(false)
				.setSteps(List.of(new FormTemplateStep().setTitle("The project").setFields(List.of(fields))));
	}

	private static FormTemplateField field(String schemaPath, boolean isPublic) throws JSONObjectAdapterException {
		return new FormTemplateField().setSchemaPath(schemaPath).setSubmissionContext(SubmissionContext.ALWAYS)
				.setIsPublic(isPublic).setUiDefinition(new JSONObjectAdapterImpl("{\"ui:autofocus\":true}"));
	}
}
