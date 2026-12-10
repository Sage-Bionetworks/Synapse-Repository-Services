package org.sagebionetworks.docusign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.docusign.PdfTestHelper.Line;

import com.docusign.esign.model.CarbonCopy;
import com.docusign.esign.model.CompositeTemplate;
import com.docusign.esign.model.Envelope;
import com.docusign.esign.model.EnvelopeDefinition;
import com.docusign.esign.model.EnvelopeDocument;
import com.docusign.esign.model.EnvelopeSummary;
import com.docusign.esign.model.EnvelopeTemplate;
import com.docusign.esign.model.FullName;
import com.docusign.esign.model.Recipients;
import com.docusign.esign.model.SignHere;
import com.docusign.esign.model.Signer;
import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.TemplateInformation;
import com.docusign.esign.model.TemplateSummary;
import com.docusign.esign.model.Text;

@ExtendWith(MockitoExtension.class)
public class DocuSignClientAmendmentTest {

	private static final String BASE_ENVELOPE_ID = "env-base";
	private static final String AMENDMENT_ID = "env-amendment";
	private static final String TEMPLATE_ID = "tpl-1";
	private static final String DOCUMENT_ID = TestTemplateHelper.DOCUMENT_ID;

	@Mock
	private DocuSignTemplatesApi mockTemplatesApi;
	@Mock
	private DocuSignEnvelopesApi mockEnvelopesApi;

	@InjectMocks
	private DocuSignClient client;

	private void stubEnvelopeTemplate(String envelopeId, String templateId) {
		TemplateSummary summary = new TemplateSummary();
		summary.setTemplateId(templateId);
		TemplateInformation information = new TemplateInformation();
		information.setTemplates(List.of(summary));
		when(mockEnvelopesApi.listTemplates(envelopeId)).thenReturn(information);
	}

	private static EnvelopeDocument document(String documentId, String type) {
		EnvelopeDocument document = new EnvelopeDocument();
		document.setDocumentId(documentId);
		document.setName("DUC.pdf");
		document.setType(type);
		return document;
	}

	/**
	 * A three-collaborator template whose collaborator_1 name and signature are placed on page 1 of the document; the
	 * signature, as templates typically leave it, has no size.
	 */
	private static EnvelopeTemplate templateWithPlacedCollaborator() {
		EnvelopeTemplate template = TestTemplateHelper.buildValidTemplate(3);
		template.setEmailSubject("Please sign your eDUC");
		Tabs tabs = TestTemplateHelper.findSigner(template, "collaborator_1").getTabs();
		FullName name = tabs.getFullNameTabs().get(0);
		name.setDocumentId(DOCUMENT_ID);
		name.setPageNumber("1");
		name.setXPosition("100");
		name.setYPosition("200");
		name.setWidth("150");
		name.setHeight("20");
		SignHere signature = tabs.getSignHereTabs().get(0);
		signature.setDocumentId(DOCUMENT_ID);
		signature.setPageNumber("1");
		signature.setXPosition("300");
		signature.setYPosition("200");
		return template;
	}

	// The completed envelope, its template and its signed document, with the certificate DocuSign lists alongside it
	private void stubBaseEnvelope(EnvelopeTemplate template) {
		stubEnvelopeTemplate(BASE_ENVELOPE_ID, TEMPLATE_ID);
		when(mockTemplatesApi.getTemplate(TEMPLATE_ID)).thenReturn(template);
		when(mockEnvelopesApi.listDocuments(BASE_ENVELOPE_ID))
				.thenReturn(List.of(document(DOCUMENT_ID, "content"), document("certificate", "summary")));
		when(mockEnvelopesApi.getDocument(BASE_ENVELOPE_ID, DOCUMENT_ID)).thenReturn(PdfTestHelper.blankPdf(1));
		EnvelopeSummary summary = new EnvelopeSummary();
		summary.setEnvelopeId(AMENDMENT_ID);
		when(mockEnvelopesApi.createEnvelope(any())).thenReturn(summary);
	}

	private EnvelopeDefinition capturedDefinition() {
		ArgumentCaptor<EnvelopeDefinition> captor = ArgumentCaptor.forClass(EnvelopeDefinition.class);
		verify(mockEnvelopesApi).createEnvelope(captor.capture());
		return captor.getValue();
	}

	private static byte[] uploadedPdf(CompositeTemplate composite) {
		return Base64.getDecoder().decode(composite.getDocument().getDocumentBase64());
	}

	@Test
	public void testCreateAmendmentWithAddedSignerAndStruckSigner() {
		stubBaseEnvelope(templateWithPlacedCollaborator());
		Map<String, RecipientInfo> added = Map.of("collaborator_2", new RecipientInfo("new@example.com", "New Collab"));
		Map<RoleLabelKey, String> tabValues = new LinkedHashMap<>();
		tabValues.put(new RoleLabelKey("collaborator_2", "collaborator_2_name"), "New Collab");
		tabValues.put(new RoleLabelKey("collaborator_2", "collaborator_2_user_name"), "newcollab");

		// call under test
		String amendmentId = client.createAmendment(BASE_ENVELOPE_ID, added, tabValues, Set.of("collaborator_1"), null);

		assertEquals(AMENDMENT_ID, amendmentId);
		EnvelopeDefinition definition = capturedDefinition();
		assertEquals("created", definition.getStatus());
		assertEquals("Please sign your eDUC", definition.getEmailSubject());
		assertNull(definition.getTemplateId());
		CompositeTemplate composite = definition.getCompositeTemplates().get(0);
		assertEquals(1, definition.getCompositeTemplates().size());
		assertEquals(TEMPLATE_ID, composite.getServerTemplates().get(0).getTemplateId());
		assertEquals("1", composite.getServerTemplates().get(0).getSequence());
		assertEquals("2", composite.getInlineTemplates().get(0).getSequence());
		assertEquals(DOCUMENT_ID, composite.getDocument().getDocumentId());
		assertEquals("pdf", composite.getDocument().getFileExtension());

		Recipients recipients = composite.getInlineTemplates().get(0).getRecipients();
		assertNull(recipients.getCarbonCopies());
		assertEquals(1, recipients.getSigners().size());
		Signer signer = recipients.getSigners().get(0);
		assertEquals("collaborator_2", signer.getRoleName());
		assertEquals("1", signer.getRecipientId());
		assertEquals("new@example.com", signer.getEmail());
		assertEquals("New Collab", signer.getName());
		// the tabs carry the values under the types the template gave them
		assertEquals("New Collab", signer.getTabs().getFullNameTabs().get(0).getValue());
		assertEquals("collaborator_2_user_name", signer.getTabs().getTextTabs().get(0).getTabLabel());
		assertEquals("newcollab", signer.getTabs().getTextTabs().get(0).getValue());

		// collaborator_1's name (150 x 20 at 100, 200) and its unsized signature (at 300, 200) are struck through; the
		// blank document has nothing drawn in them, so the tabs' own sizes are used
		float signatureMiddle = 792 - 200 - (float) TabPlacement.NOMINAL_GRAPHIC_HEIGHT / 2;
		assertEquals(List.of(new Line(1, 100, 582, 250, 582),
				new Line(1, 300, signatureMiddle, 300 + (float) TabPlacement.NOMINAL_WIDTH, signatureMiddle)),
				sortedByX(PdfTestHelper.strokedLines(uploadedPdf(composite))));
		// no sender fields, so nothing is written to the document's tabs
		verify(mockEnvelopesApi, never()).getDocumentTabs(anyString(), anyString());
	}

	@Test
	public void testCreateAmendmentWithCarbonCopyOnly() {
		stubBaseEnvelope(templateWithPlacedCollaborator());

		// call under test
		String amendmentId = client.createAmendment(BASE_ENVELOPE_ID, Map.of(), Map.of(), Set.of("collaborator_1"),
				new RecipientInfo("requester@example.com", "The Requester"));

		assertEquals(AMENDMENT_ID, amendmentId);
		CompositeTemplate composite = capturedDefinition().getCompositeTemplates().get(0);
		Recipients recipients = composite.getInlineTemplates().get(0).getRecipients();
		assertNull(recipients.getSigners());
		List<CarbonCopy> copies = recipients.getCarbonCopies();
		assertEquals(1, copies.size());
		assertEquals("1", copies.get(0).getRecipientId());
		assertEquals("requester@example.com", copies.get(0).getEmail());
		assertEquals("The Requester", copies.get(0).getName());
		assertEquals(2, PdfTestHelper.strokedLines(uploadedPdf(composite)).size());
	}

	// A removed collaborator whose name the template authored as a sender field is struck through at the field's placement
	@Test
	public void testCreateAmendmentWithStruckSenderField() {
		EnvelopeTemplate template = TestTemplateHelper.buildValidTemplate(2);
		Tabs documentTabs = TestTemplateHelper.emptyDocumentTabs();
		TestTemplateHelper.useSenderField(template, "collaborator_1", "collaborator_1_name", documentTabs);
		stubBaseEnvelope(template);
		when(mockTemplatesApi.getDocumentTabs(TEMPLATE_ID, DOCUMENT_ID)).thenReturn(documentTabs);

		// call under test
		client.createAmendment(BASE_ENVELOPE_ID, Map.of(), Map.of(), Set.of("collaborator_1"),
				new RecipientInfo("requester@example.com", "The Requester"));

		// the helper places sender fields at (100, 200) with no size
		float middle = 792 - 200 - (float) TabPlacement.NOMINAL_HEIGHT / 2;
		assertEquals(List.of(new Line(1, 100, middle, 100 + (float) TabPlacement.NOMINAL_WIDTH, middle)),
				PdfTestHelper.strokedLines(uploadedPdf(capturedDefinition().getCompositeTemplates().get(0))));
	}

	// An added collaborator whose name is a sender field has it written to the amendment's document
	@Test
	public void testCreateAmendmentWithAddedSenderField() {
		EnvelopeTemplate template = TestTemplateHelper.buildValidTemplate(2);
		Tabs documentTabs = TestTemplateHelper.emptyDocumentTabs();
		TestTemplateHelper.useSenderField(template, "collaborator_2", "collaborator_2_name", documentTabs);
		stubBaseEnvelope(template);
		when(mockTemplatesApi.getDocumentTabs(TEMPLATE_ID, DOCUMENT_ID)).thenReturn(documentTabs);
		// the amendment inherited the field from the template, still without a value
		Tabs inherited = TestTemplateHelper.emptyDocumentTabs();
		Text inheritedField = new Text();
		inheritedField.setTabLabel("collaborator_2_name");
		inheritedField.setTabId("envelope-tab");
		inherited.getPrefillTabs().addTextTabsItem(inheritedField);
		when(mockEnvelopesApi.getDocumentTabs(AMENDMENT_ID, DOCUMENT_ID)).thenReturn(inherited);

		// call under test
		client.createAmendment(BASE_ENVELOPE_ID,
				Map.of("collaborator_2", new RecipientInfo("new@example.com", "New Collab")),
				Map.of(new RoleLabelKey("collaborator_2", "collaborator_2_name"), "New Collab"), Set.of(), null);

		ArgumentCaptor<Tabs> captor = ArgumentCaptor.forClass(Tabs.class);
		verify(mockEnvelopesApi).updateDocumentTabs(eq(AMENDMENT_ID), eq(DOCUMENT_ID), captor.capture());
		Text written = captor.getValue().getPrefillTabs().getTextTabs().get(0);
		assertEquals("envelope-tab", written.getTabId());
		assertEquals("New Collab", written.getValue());
		// the sender field is not repeated among the signer's own tabs
		Signer signer = capturedDefinition().getCompositeTemplates().get(0).getInlineTemplates().get(0).getRecipients()
				.getSigners().get(0);
		assertNull(signer.getTabs().getFullNameTabs());
		assertNull(signer.getTabs().getTextTabs());
	}

	@Test
	public void testCreateAmendmentWithSignersAndCarbonCopy() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			client.createAmendment(BASE_ENVELOPE_ID,
					Map.of("collaborator_2", new RecipientInfo("new@example.com", "New Collab")), Map.of(), Set.of(),
					new RecipientInfo("requester@example.com", "The Requester"));
		}).getMessage();

		assertEquals("An amendment goes to either the added signers or a carbon copy recipient.", message);
		verifyNoInteractions(mockEnvelopesApi, mockTemplatesApi);
	}

	@Test
	public void testCreateAmendmentWithNobody() {
		assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			client.createAmendment(BASE_ENVELOPE_ID, Map.of(), Map.of(), Set.of("collaborator_1"), null);
		});

		verifyNoInteractions(mockEnvelopesApi, mockTemplatesApi);
	}

	@Test
	public void testCreateAmendmentWithSeveralDocuments() {
		stubEnvelopeTemplate(BASE_ENVELOPE_ID, TEMPLATE_ID);
		when(mockTemplatesApi.getTemplate(TEMPLATE_ID)).thenReturn(TestTemplateHelper.buildValidTemplate(2));
		when(mockEnvelopesApi.listDocuments(BASE_ENVELOPE_ID))
				.thenReturn(List.of(document("1", "content"), document("2", "content")));

		String message = assertThrows(IllegalStateException.class, () -> {
			// call under test
			client.createAmendment(BASE_ENVELOPE_ID, Map.of(), Map.of(), Set.of(),
					new RecipientInfo("requester@example.com", "The Requester"));
		}).getMessage();

		assertEquals("Expected envelope env-base to have exactly one document but found 2.", message);
		verify(mockEnvelopesApi, never()).getDocument(any(), any());
		verify(mockEnvelopesApi, never()).createEnvelope(any());
	}

	@Test
	public void testCreateAmendmentWithStruckRoleNotInTemplate() {
		stubEnvelopeTemplate(BASE_ENVELOPE_ID, TEMPLATE_ID);
		when(mockTemplatesApi.getTemplate(TEMPLATE_ID)).thenReturn(TestTemplateHelper.buildValidTemplate(1));
		when(mockEnvelopesApi.listDocuments(BASE_ENVELOPE_ID)).thenReturn(List.of(document("1", "content")));

		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			client.createAmendment(BASE_ENVELOPE_ID, Map.of(), Map.of(), Set.of("collaborator_9"),
					new RecipientInfo("requester@example.com", "The Requester"));
		}).getMessage();

		assertEquals("The template does not define the role 'collaborator_9'.", message);
		verify(mockEnvelopesApi, never()).createEnvelope(any());
	}

	@Test
	public void testPlanStrikeThrough() {
		stubEnvelopeTemplate(BASE_ENVELOPE_ID, TEMPLATE_ID);
		when(mockTemplatesApi.getTemplate(TEMPLATE_ID)).thenReturn(templateWithPlacedCollaborator());
		when(mockEnvelopesApi.listDocuments(BASE_ENVELOPE_ID)).thenReturn(List.of(document(DOCUMENT_ID, "content")));
		when(mockEnvelopesApi.getDocument(BASE_ENVELOPE_ID, DOCUMENT_ID)).thenReturn(PdfTestHelper.blankPdf(1));

		// call under test
		List<PdfStrikeThrough.Strike> strikes = client.planStrikeThrough(BASE_ENVELOPE_ID, Set.of("collaborator_1"));

		// the name and the signature, which a blank document shows nothing for
		assertEquals(2, strikes.size());
		assertEquals(Set.of(TabPlacement.Kind.TEXT, TabPlacement.Kind.GRAPHIC),
				Set.copyOf(strikes.stream().map(strike -> strike.placement().kind()).toList()));
		strikes.forEach(strike -> assertEquals(PdfFieldLocator.Source.ESTIMATE, strike.located().source()));
		verify(mockEnvelopesApi, never()).createEnvelope(any());
	}

	private static Signer signer(String recipientId, String roleName, String email) {
		Signer signer = new Signer();
		signer.setRecipientId(recipientId);
		signer.setRoleName(roleName);
		signer.setEmail(email);
		return signer;
	}

	@Test
	public void testSendAmendment() {
		Recipients recipients = new Recipients();
		recipients.setSigners(List.of(signer("1", "collaborator_2", "new@example.com"),
				signer("2", "collaborator_1", null), signer("3", "principal_investigator", ""),
				signer("4", "signing_official", null)));
		Envelope draft = new Envelope();
		draft.setRecipients(recipients);
		when(mockEnvelopesApi.getEnvelope(AMENDMENT_ID)).thenReturn(draft);

		// call under test
		client.sendAmendment(AMENDMENT_ID);

		InOrder order = inOrder(mockEnvelopesApi);
		ArgumentCaptor<Recipients> deleted = ArgumentCaptor.forClass(Recipients.class);
		order.verify(mockEnvelopesApi).deleteRecipients(eq(AMENDMENT_ID), deleted.capture());
		// every unbound role goes, the principal investigator and signing official included
		assertEquals(List.of("2", "3", "4"),
				deleted.getValue().getSigners().stream().map(Signer::getRecipientId).toList());
		ArgumentCaptor<Envelope> sent = ArgumentCaptor.forClass(Envelope.class);
		order.verify(mockEnvelopesApi).updateEnvelope(eq(AMENDMENT_ID), sent.capture());
		assertEquals("sent", sent.getValue().getStatus());
	}

	@Test
	public void testSendAmendmentWithNothingUnbound() {
		Recipients recipients = new Recipients();
		recipients.setSigners(List.of(signer("1", "collaborator_2", "new@example.com")));
		Envelope draft = new Envelope();
		draft.setRecipients(recipients);
		when(mockEnvelopesApi.getEnvelope(AMENDMENT_ID)).thenReturn(draft);

		// call under test
		client.sendAmendment(AMENDMENT_ID);

		verify(mockEnvelopesApi, never()).deleteRecipients(any(), any());
		verify(mockEnvelopesApi).updateEnvelope(eq(AMENDMENT_ID), any());
	}

	// Sending an ordinary envelope still prunes only unbound collaborators
	@Test
	public void testSendEnvelopeLeavesUnboundPrincipalInvestigator() {
		Recipients recipients = new Recipients();
		recipients.setSigners(List.of(signer("1", "collaborator_1", null), signer("2", "principal_investigator", null)));
		Envelope draft = new Envelope();
		draft.setRecipients(recipients);
		when(mockEnvelopesApi.getEnvelope("env-1")).thenReturn(draft);

		// call under test
		client.sendEnvelope("env-1");

		ArgumentCaptor<Recipients> deleted = ArgumentCaptor.forClass(Recipients.class);
		verify(mockEnvelopesApi).deleteRecipients(eq("env-1"), deleted.capture());
		assertEquals(List.of("1"), deleted.getValue().getSigners().stream().map(Signer::getRecipientId).toList());
	}

	@Test
	public void testGetTemplateCollaboratorRoles() {
		EnvelopeTemplate template = TestTemplateHelper.buildValidTemplate(10);
		// authored out of order, so that numeric rather than textual order is shown
		List<Signer> shuffled = new ArrayList<>(template.getRecipients().getSigners());
		Collections.reverse(shuffled);
		template.getRecipients().setSigners(shuffled);
		stubEnvelopeTemplate(BASE_ENVELOPE_ID, TEMPLATE_ID);
		when(mockTemplatesApi.getTemplate(TEMPLATE_ID)).thenReturn(template);

		// call under test
		List<String> roles = client.getTemplateCollaboratorRoles(BASE_ENVELOPE_ID);

		List<String> expected = new ArrayList<>();
		for (int i = 1; i <= 10; i++) {
			expected.add("collaborator_" + i);
		}
		assertEquals(expected, roles);
	}

	private static List<Line> sortedByX(List<Line> lines) {
		List<Line> sorted = new ArrayList<>(lines);
		sorted.sort((a, b) -> Float.compare(a.x1(), b.x1()));
		return sorted;
	}
}
