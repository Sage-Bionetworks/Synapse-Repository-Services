package org.sagebionetworks.docusign;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.sagebionetworks.repo.model.educ.EDucSignatureStatus;
import org.sagebionetworks.repo.model.educ.EDucSignerStatus;
import org.sagebionetworks.repo.model.educ.EDucSignerStatusEnum;
import org.sagebionetworks.repo.model.educ.EDucStatusEnum;
import org.sagebionetworks.repo.model.educ.EDucTemplate;
import org.sagebionetworks.repo.model.educ.EDucTemplatePage;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

import com.docusign.esign.model.CarbonCopy;
import com.docusign.esign.model.CompositeTemplate;
import com.docusign.esign.model.Document;
import com.docusign.esign.model.Envelope;
import com.docusign.esign.model.EnvelopeDefinition;
import com.docusign.esign.model.EnvelopeDocument;
import com.docusign.esign.model.EnvelopeSummary;
import com.docusign.esign.model.EnvelopeTemplate;
import com.docusign.esign.model.EnvelopeTemplateResults;
import com.docusign.esign.model.EnvelopesInformation;
import com.docusign.esign.model.InlineTemplate;
import com.docusign.esign.model.Recipients;
import com.docusign.esign.model.ServerTemplate;
import com.docusign.esign.model.Signer;
import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.TemplateInformation;
import com.docusign.esign.model.TemplateRole;
import com.docusign.esign.model.TemplateSummary;
import com.docusign.esign.model.Text;

import io.jsonwebtoken.lang.Collections;

/**
 * Client for the DocuSign REST API. Authenticates headlessly via the JWT Bearer
 * Grant: a JWT assertion signed with the configured RSA private key is
 * exchanged for an access token, which is cached until just before its expiry.
 */
@Service
public class DocuSignClient {

	private final DocuSignTemplatesApi templatesApi;
	private final DocuSignEnvelopesApi envelopesApi;

	DocuSignClient(DocuSignTemplatesApi templatesApi, DocuSignEnvelopesApi envelopesApi) {
		this.templatesApi = templatesApi;
		this.envelopesApi = envelopesApi;
	}

	/**
	 * List a page of templates from the configured DocuSign account.
	 *
	 * @param startPosition 0-based offset into the DocuSign template set
	 * @param count page size to request from DocuSign
	 * @return a page of templates; the {@code nextPageToken} field is left null
	 *         (callers are responsible for assembling the Synapse-style token)
	 */
	public EDucTemplatePage listTemplates(int startPosition, int count) {
		EnvelopeTemplateResults results = templatesApi.listTemplates(
				String.valueOf(startPosition), String.valueOf(count));
		return toEDucTemplatePage(results);
	}

	/**
	 * Validates that the given template has the required signer roles and tabs.
	 * Throws IllegalArgumentException if the template does not meet requirements.
	 */
	public void validateTemplate(String templateId) {
		ValidateArgument.required(templateId, "templateId");
		loadValidatedTemplate(templateId);
	}

	// A template together with it's "layout" which is the type of tab used for each field
	private record ValidatedTemplate(EnvelopeTemplate template, EDucTemplateLayout layout) {}

	private ValidatedTemplate loadValidatedTemplate(String templateId) {
		EnvelopeTemplate template = templatesApi.getTemplate(templateId);
		EDucTemplateLayout layout = DocuSignTemplateValidator.validate(template,
				templateDocumentTabs(templateId, template));
		return new ValidatedTemplate(template, layout);
	}

	/**
	 * The document-level tabs of each of a template's documents. A sender field belongs to a document
	 * rather than to a recipient, so it appears nowhere among the template's recipients and has to be
	 * read a document at a time.
	 */
	private List<Tabs> templateDocumentTabs(String templateId, EnvelopeTemplate template) {
		if (template.getDocuments() == null) {
			return List.of();
		}
		List<Tabs> documentTabs = new ArrayList<>();
		for (Document document : template.getDocuments()) {
			documentTabs.add(templatesApi.getDocumentTabs(templateId, document.getDocumentId()));
		}
		return documentTabs;
	}

	/**
	 * Creates a draft envelope from the specified template without sending it.
	 *
	 * @param templateId the DocuSign template ID
	 * @param recipients map from role name to the signer's email and name (both are required for
	 *        every role before the envelope can be sent)
	 * @param tabValues map from (roleName, tabLabel) to the text value to pre-fill
	 * @return the envelope ID of the created draft envelope
	 */
	public String createEnvelope(String templateId, Map<String, RecipientInfo> recipients,
			Map<RoleLabelKey, String> tabValues) {
		ValidateArgument.required(templateId, "templateId");
		ValidateArgument.required(recipients, "recipients");
		ValidateArgument.required(tabValues, "tabValues");

		EDucTemplateLayout layout = loadValidatedTemplate(templateId).layout();

		List<TemplateRole> templateRoles = buildTemplateRoles(recipients, tabValues, layout);
		EnvelopeDefinition envelopeDefinition = new EnvelopeDefinition();
		envelopeDefinition.setTemplateId(templateId);
		envelopeDefinition.setTemplateRoles(templateRoles);
		envelopeDefinition.setStatus("created");

		EnvelopeSummary summary = envelopesApi.createEnvelope(envelopeDefinition);
		String envelopeId = summary.getEnvelopeId();
		applySenderFields(envelopeId, tabValues, layout);
		return envelopeId;
	}

	/**
	 * Writes the values of an envelope's sender fields, leaving alone any that already hold the value
	 * wanted.
	 * <p>
	 * A sender field belongs to no recipient, so unlike every other value it cannot travel in the
	 * envelope's template roles; it is set on the envelope's own documents once the envelope exists. Only
	 * the sender can set one, and DocuSign will not accept a change once a recipient has acted on the
	 * envelope, which is why nothing is written unless the value actually differs: a correction that
	 * leaves the sender fields alone then costs no request that could be refused.
	 */
	private void applySenderFields(String envelopeId, Map<RoleLabelKey, String> tabValues,
			EDucTemplateLayout layout) {
		Map<String, Map<String, String>> valuesByDocument = senderFieldValuesByDocument(tabValues, layout);
		for (Map.Entry<String, Map<String, String>> documentEntry : valuesByDocument.entrySet()) {
			String documentId = documentEntry.getKey();
			Map<String, String> valuesByLabel = documentEntry.getValue();

			// An envelope created from a template is expected to inherit the template's sender fields, in
			// which case setting a value is an update that leaves the inherited placement alone. If a field
			// is not defined in the DAR, it is created from the template's own definition, which carries the
			// placement a tab needs in order to appear on the document at all.
			Tabs envelopeTabs = envelopesApi.getDocumentTabs(envelopeId, documentId);
			List<Text> toUpdate = new ArrayList<>();
			List<Text> toCreate = new ArrayList<>();
			for (Map.Entry<String, String> valueEntry : valuesByLabel.entrySet()) {
				String tabLabel = valueEntry.getKey();
				String value = valueEntry.getValue();
				Text inherited = findSenderField(envelopeTabs, tabLabel);
				if (inherited == null) {
					toCreate.add(copyOfSenderFieldDefinition(layout, tabLabel, value));
				} else if (!Strings.CS.equals(value, inherited.getValue())) {
					inherited.setValue(value);
					toUpdate.add(inherited);
				}
			}
			if (!toUpdate.isEmpty()) {
				envelopesApi.updateDocumentTabs(envelopeId, documentId, TabType.senderFieldTabs(toUpdate));
			}
			if (!toCreate.isEmpty()) {
				envelopesApi.createDocumentTabs(envelopeId, documentId, TabType.senderFieldTabs(toCreate));
			}
		}
	}

	/**
	 * The sender field values to write, grouped by the document that declares each field. A template may
	 * spread its sender fields over more than one document, and they are written a document at a time.
	 */
	private static Map<String, Map<String, String>> senderFieldValuesByDocument(
			Map<RoleLabelKey, String> tabValues, EDucTemplateLayout layout) {
		Map<String, Map<String, String>> valuesByDocument = new LinkedHashMap<>();
		for (Map.Entry<RoleLabelKey, String> tabEntry : tabValues.entrySet()) {
			String roleName = tabEntry.getKey().roleName();
			String tabLabel = tabEntry.getKey().tabLabel();
			if (!layout.isSenderField(roleName, tabLabel)) {
				continue;
			}
			Text definition = findSenderFieldDefinition(layout, tabLabel);
			valuesByDocument
					.computeIfAbsent(definition.getDocumentId(), documentId -> new LinkedHashMap<>())
					.put(tabLabel, tabEntry.getValue());
		}
		return valuesByDocument;
	}

	private static Text findSenderFieldDefinition(EDucTemplateLayout layout, String tabLabel) {
		for (Text definition : layout.senderFieldDefinitions()) {
			if (Strings.CS.equals(tabLabel, definition.getTabLabel())) {
				return definition;
			}
		}
		// Validation resolved this label to a sender field, so the definition it was resolved against is
		// always present.
		throw new IllegalStateException("The template has no sender field labeled '" + tabLabel + "'.");
	}

	private static Text findSenderField(Tabs tabs, String tabLabel) {
		for (Text tab : TabType.prefillTextTabs(tabs)) {
			if (Strings.CS.equals(tabLabel, tab.getTabLabel())) {
				return tab;
			}
		}
		return null;
	}

	// The template's definition, carrying its placement, with the tab ID it had in the template cleared
	// because DocuSign assigns the envelope's own.
	private static Text copyOfSenderFieldDefinition(EDucTemplateLayout layout, String tabLabel, String value) {
		Text definition = findSenderFieldDefinition(layout, tabLabel);
		Text copy = new Text();
		copy.setTabLabel(definition.getTabLabel());
		copy.setDocumentId(definition.getDocumentId());
		copy.setPageNumber(definition.getPageNumber());
		copy.setXPosition(definition.getXPosition());
		copy.setYPosition(definition.getYPosition());
		copy.setWidth(definition.getWidth());
		copy.setHeight(definition.getHeight());
		copy.setFont(definition.getFont());
		copy.setFontSize(definition.getFontSize());
		copy.setValue(value);
		return copy;
	}

	/**
	 * Prepares and sends an existing draft envelope. Any unused collaborator recipients that the
	 * template defined but the request did not fill (they have no email) are removed first, since
	 * DocuSign rejects sending an envelope that has an unresolved recipient.
	 *
	 * @param envelopeId the ID of the draft envelope to send
	 */
	public void sendEnvelope(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		removeUnusedCollaboratorRecipients(envelopeId);
		Envelope envelope = new Envelope();
		envelope.setStatus("sent");
		envelopesApi.updateEnvelope(envelopeId, envelope);
	}

	// A DocuSign signer whose status is one of these has already finished and must not be modified.
	private static final Set<String> COMPLETED_SIGNER_STATUSES = Set.of("completed", "signed");

	/**
	 * The signers currently on the given envelope, in the order DocuSign reports them. Callers use
	 * this to work out which template role each person already occupies before deciding how to
	 * correct the envelope.
	 */
	public List<EnvelopeRecipient> getRecipients(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		Envelope envelope = envelopesApi.getEnvelope(envelopeId);
		if (envelope.getRecipients() == null || envelope.getRecipients().getSigners() == null) {
			return List.of();
		}
		List<EnvelopeRecipient> recipients = new ArrayList<>();
		for (Signer signer : envelope.getRecipients().getSigners()) {
			recipients.add(new EnvelopeRecipient(signer.getRoleName(), signer.getEmail(), isCompleted(signer)));
		}
		return recipients;
	}

	/**
	 * Applies new signer emails and tab values to an in-flight (sent or delivered) envelope by adding,
	 * updating and removing its recipients to match the desired content. Recipients who have already
	 * signed are left untouched, and those added or updated are notified.
	 * <p>
	 * The envelope is not moved into DocuSign's "correct" state to do this. That state belongs to the
	 * web console's correction session and can only be entered by the owner of an edit lock, so setting
	 * it here is refused with {@code EDIT_LOCK_NOT_LOCK_OWNER}; the recipient endpoints modify a sent
	 * envelope directly and need no lock.
	 *
	 * @param envelopeId the ID of the envelope to correct
	 * @param recipients map from role name to the signer's desired email and name (both are
	 *        required for every role, as they are when creating an envelope)
	 * @param tabValues map from (roleName, tabLabel) to the desired text value to pre-fill
	 */
	public void correctEnvelope(String envelopeId, Map<String, RecipientInfo> recipients,
			Map<RoleLabelKey, String> tabValues) {
		ValidateArgument.required(envelopeId, "envelopeId");
		ValidateArgument.required(recipients, "recipients");
		ValidateArgument.required(tabValues, "tabValues");

		// Fetch the current recipients to obtain their recipientIds and per-signer status.
		Envelope existing = envelopesApi.getEnvelope(envelopeId);
		List<Signer> existingSigners = existing.getRecipients() == null ? List.of()
				: existing.getRecipients().getSigners();
		if (existingSigners == null) {
			existingSigners = List.of();
		}

		// The template is the only record of which type each of its tabs was given, and DocuSign matches a
		// supplied tab to the template by type as well as by label, so a value written under the wrong type
		// is silently dropped. The template is therefore read for every correction, not only for those that 
		// have to add a recipient back.
		ValidatedTemplate validated = loadValidatedTemplate(templateIdOf(envelopeId));
		EDucTemplateLayout layout = validated.layout();

		// Every change is computed before the envelope is touched, so that a failure to build one
		// leaves the envelope as it was rather than partially corrected.

		Recipients toDelete = buildRemovedRecipients(existingSigners, recipients);
		Recipients toUpdate = buildUpdatedRecipients(existingSigners, recipients, tabValues, layout);

		// Now handle new recipients, not already in the envelope
		// In contrast to sending a new envelope, here we don't just add tab values,
		// but we add the entire recipient (a Signer object), including the tab definition (including where
		// it's placed in the document)
		Recipients toCreate = buildNewRecipients(existingSigners, signersByRole(validated.template()),
				recipients, tabValues, layout);

		// Each call resends to the recipients it touches, so no envelope-level re-send is needed.
		if (hasSigners(toDelete)) {
			envelopesApi.deleteRecipients(envelopeId, toDelete);
		}
		if (hasSigners(toUpdate)) {
			envelopesApi.updateRecipients(envelopeId, toUpdate, true);
		}
		if (hasSigners(toCreate)) {
			envelopesApi.createRecipients(envelopeId, toCreate, true);
			// Adding a recipient ignores the tabs nested in it — it arrives with none — so each one's
			// tabs are created in a second request. They are left on the signers above as the record of
			// what belongs to whom.
			for (Signer created : toCreate.getSigners()) {
				if (created.getTabs() != null) {
					envelopesApi.createTabs(envelopeId, created.getRecipientId(), created.getTabs());
				}
			}
		}

		// Sender fields belong to the documents rather than to any recipient, so they are corrected
		// separately. Only those whose value actually changed are written.
		applySenderFields(envelopeId, tabValues, layout);
	}

	// Existing (not-yet-signed) signers whose role is no longer desired are removed.
	static Recipients buildRemovedRecipients(List<Signer> existingSigners,
			Map<String, RecipientInfo> recipients) {
		List<Signer> removed = new ArrayList<>();
		for (Signer existing : existingSigners) {
			if (isCompleted(existing)) {
				continue;
			}
			if (!recipients.containsKey(existing.getRoleName())) {
				Signer signer = new Signer();
				signer.setRecipientId(existing.getRecipientId());
				signer.setRoleName(existing.getRoleName());
				removed.add(signer);
			}
		}
		return toRecipients(removed);
	}

	// Existing (not-yet-signed) signers whose role is still desired get their email and tabs re-applied.
	static Recipients buildUpdatedRecipients(List<Signer> existingSigners,
			Map<String, RecipientInfo> recipients, Map<RoleLabelKey, String> tabValues,
			EDucTemplateLayout layout) {
		List<Signer> updated = new ArrayList<>();
		for (Signer existing : existingSigners) {
			if (isCompleted(existing)) {
				continue;
			}
			String roleName = existing.getRoleName();
			if (!recipients.containsKey(roleName)) {
				continue;
			}
			RecipientInfo recipient = requireRecipient(recipients, roleName);
			Signer signer = new Signer();
			signer.setRecipientId(existing.getRecipientId());
			signer.setRoleName(roleName);
			signer.setEmail(recipient.email());
			signer.setName(recipient.name());
			Tabs tabs = new Tabs();
			signer.setTabs(tabs);
			fillTabsForRole(roleName, tabs, tabValues, layout);
			updated.add(signer);
		}
		return toRecipients(updated);
	}

	// Used when a template role carries no routing order of its own. Only collaborators are ever
	// added (the principal investigator and signing official are always present), and a template
	// routes the collaborators together with the principal investigator and ahead of the signing
	// official, so the earliest possible order preserves that intent.
	private static final String EARLIEST_ROUTING_ORDER = "1";

	/**
	 * The signer roles of a template, by role name. Deleting a recipient from an envelope removes its tabs
	 * and routing order along with it, so for a recipient that has to be added back the template is the
	 * only remaining source of those definitions.
	 */
	private static Map<String, Signer> signersByRole(EnvelopeTemplate template) {
		Map<String, Signer> signersByRole = new HashMap<>();
		for (Signer signer : template.getRecipients().getSigners()) {
			signersByRole.put(signer.getRoleName(), signer);
		}
		return signersByRole;
	}

	/**
	 * Builds the desired roles that are not present on the envelope as new recipients, taking their
	 * tab definitions and routing order from the template role of the same name. In contrast to
	 * sending a new envelope, this does not just supply tab values: it adds the whole recipient,
	 * including each tab's definition and where it is placed in the document.
	 *
	 * @param templateSignersByRole the signer roles of the template the envelope was created from
	 */
	static Recipients buildNewRecipients(List<Signer> existingSigners,
			Map<String, Signer> templateSignersByRole, Map<String, RecipientInfo> recipients,
			Map<RoleLabelKey, String> tabValues, EDucTemplateLayout layout) {
		int maxRecipientId = 0;
		for (Signer existing : existingSigners) {
			maxRecipientId = Math.max(maxRecipientId, parseRecipientId(existing.getRecipientId()));
		}

		List<Signer> created = new ArrayList<>();
		int nextRecipientId = maxRecipientId;
		for (String roleName : rolesToAdd(existingSigners, recipients)) {
			Signer templateSigner = templateSignersByRole.get(roleName);
			if (templateSigner == null) {
				throw new IllegalArgumentException("The template does not define the role '" + roleName + "'.");
			}
			RecipientInfo recipient = requireRecipient(recipients, roleName);
			// The recipient ID only has to be unique within the envelope. The routing order is a
			// separate concept and comes from the template, so it is not derived from it.
			nextRecipientId++;
			String recipientId = Integer.toString(nextRecipientId);
			Signer signer = new Signer();
			signer.setRecipientId(recipientId);
			signer.setRoutingOrder(routingOrderOf(templateSigner));
			signer.setRoleName(roleName);
			signer.setEmail(recipient.email());
			signer.setName(recipient.name());
			signer.setTabs(buildTabsFromTemplate(roleName, recipientId, templateSigner, tabValues, layout));
			created.add(signer);
		}
		return toRecipients(created);
	}

	/**
	 * @param envelopeId the ID of an envelope created from an eDUC template
	 * @return the ID of the template the envelope was created from, which an access requirement may since have
	 *         replaced with another
	 * @throws IllegalStateException if the envelope does not report exactly one template
	 */
	public String getTemplateId(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		return templateIdOf(envelopeId);
	}

	/**
	 * The ID of the single template the given envelope was created from. An envelope does not carry
	 * its template's ID as a field, so DocuSign is asked which templates were applied to it.
	 * <p>
	 * Asking the envelope rather than taking an ID from the caller is deliberate: a template cloned and
	 * repointed since the envelope was routed must not be read in place of the one the envelope's existing
	 * recipients and tabs were actually placed from.
	 *
	 * @throws IllegalStateException if the envelope does not report exactly one template, rather than
	 *         risk placing a recipient's tabs from a template the envelope was not built from
	 */
	private String templateIdOf(String envelopeId) {
		TemplateInformation templateInformation = envelopesApi.listTemplates(envelopeId);
		List<TemplateSummary> templates = templateInformation == null ? null
				: templateInformation.getTemplates();
		if (templates == null || templates.size() != 1) {
			throw new IllegalStateException("Expected envelope " + envelopeId
					+ " to have been created from exactly one template but found "
					+ (templates == null ? 0 : templates.size()) + ".");
		}
		return templates.get(0).getTemplateId();
	}

	// The desired roles that the envelope does not currently have. Iterates in the order the given
	// recipients map does, so that recipient IDs are assigned deterministically.
	private static Set<String> rolesToAdd(List<Signer> existingSigners,
			Map<String, RecipientInfo> recipients) {
		Set<String> existingRoles = new HashSet<>();
		for (Signer existing : existingSigners) {
			existingRoles.add(existing.getRoleName());
		}
		Set<String> toAdd = new LinkedHashSet<>(recipients.keySet());
		toAdd.removeAll(existingRoles);
		return toAdd;
	}

	private static String routingOrderOf(Signer templateSigner) {
		String routingOrder = templateSigner.getRoutingOrder();
		return StringUtils.isBlank(routingOrder) ? EARLIEST_ROUTING_ORDER : routingOrder;
	}

	/**
	 * Builds the tabs of a recipient being added to an in-flight envelope from the template role's
	 * tab definitions, pointed at the given recipient of that envelope and with the desired values
	 * applied to them.
	 */
	private static Tabs buildTabsFromTemplate(String roleName, String recipientId, Signer templateSigner,
			Map<RoleLabelKey, String> tabValues, EDucTemplateLayout layout) {
		// A tab only appears on the document if it carries a placement (a document, a page and
		// coordinates or an anchor), which a tab built from a label and a value alone does not have.
		// Reusing the template's definitions brings across every tab of the role, not only those this
		// code supplies values for: the signature and date tabs, which never carry a value, and any
		// tab of a type the template author chose that this code knows nothing about. The template is
		// read afresh for each correction, so its definitions can be modified in place.
		Tabs tabs = templateSigner.getTabs();
		if (tabs == null) {
			return new Tabs();
		}
		TabIdentifiers.assignToRecipient(tabs, recipientId);
		for (Map.Entry<RoleLabelKey, String> tabEntry : tabValues.entrySet()) {
			if (!tabEntry.getKey().roleName().equals(roleName)) {
				continue;
			}
			String tabLabel = tabEntry.getKey().tabLabel();
			TabType type = layout.typeOf(roleName, tabLabel);
			// A sender field is not among the role's tabs; it belongs to the document and is written there.
			if (TabType.PREFILL_TEXT == type) {
				continue;
			}
			type.applyValueToTabWithLabel(tabs, tabLabel, tabEntry.getValue());
		}
		return tabs;
	}

	/**
	 * The recipient desired for the given role. DocuSign requires every recipient to have both an
	 * email and a name before an envelope can be sent, so an incomplete role is rejected here, while
	 * the changes are still being assembled, rather than by DocuSign once some have been applied.
	 */
	private static RecipientInfo requireRecipient(Map<String, RecipientInfo> recipients, String roleName) {
		RecipientInfo recipient = recipients.get(roleName);
		String email = recipient == null ? null : recipient.email();
		String name = recipient == null ? null : recipient.name();
		ValidateArgument.requiredNotBlank(email, "email for role '" + roleName + "'");
		ValidateArgument.requiredNotBlank(name, "name for role '" + roleName + "'");
		return recipient;
	}

	private static boolean isCompleted(Signer signer) {
		return signer.getStatus() != null
				&& COMPLETED_SIGNER_STATUSES.contains(signer.getStatus().toLowerCase());
	}

	private static int parseRecipientId(String recipientId) {
		try {
			return Integer.parseInt(recipientId);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static Recipients toRecipients(List<Signer> signers) {
		Recipients recipients = new Recipients();
		recipients.setSigners(signers);
		return recipients;
	}

	private static boolean hasSigners(Recipients recipients) {
		return recipients.getSigners() != null && !recipients.getSigners().isEmpty();
	}

	/**
	 * Removes collaborator recipients that were instantiated from the template but never filled in
	 * (i.e. have no email). Required roles (principal investigator, signing official) are never
	 * removed — if one of those is unresolved, the send is left to fail so the problem surfaces
	 * rather than being silently masked.
	 */
	private void removeUnusedCollaboratorRecipients(String envelopeId) {
		removeUnboundRecipients(envelopeId, true);
	}

	/**
	 * Removes the signers instantiated from the template that were never given an address.
	 *
	 * @param collaboratorsOnly whether to leave unbound principal investigator and signing official roles in place
	 */
	private void removeUnboundRecipients(String envelopeId, boolean collaboratorsOnly) {
		Envelope envelope = envelopesApi.getEnvelope(envelopeId);
		if (envelope.getRecipients() == null || envelope.getRecipients().getSigners() == null) {
			return;
		}
		List<Signer> unused = new ArrayList<>();
		for (Signer signer : envelope.getRecipients().getSigners()) {
			boolean isRemovable = !collaboratorsOnly || EDucTemplateRoles.isCollaborator(signer.getRoleName());
			boolean hasNoEmail = signer.getEmail() == null || signer.getEmail().isBlank();
			if (isRemovable && hasNoEmail) {
				Signer toRemove = new Signer();
				toRemove.setRecipientId(signer.getRecipientId());
				toRemove.setRoleName(signer.getRoleName());
				unused.add(toRemove);
			}
		}
		if (!unused.isEmpty()) {
			Recipients recipients = new Recipients();
			recipients.setSigners(unused);
			envelopesApi.deleteRecipients(envelopeId, recipients);
		}
	}

	/*
	 * This is used when populating a new envelope with recipients, including their tab
	 * values.  Docusign uses the TemplateRole list to match these recipients against the
	 * template and to fill in the relevant information.
	 */
	static List<TemplateRole> buildTemplateRoles(Map<String, RecipientInfo> recipients,
			Map<RoleLabelKey, String> tabValues, EDucTemplateLayout layout) {
		List<TemplateRole> roles = new ArrayList<>();
		for (String roleName : recipients.keySet()) {
			RecipientInfo recipient = requireRecipient(recipients, roleName);

			TemplateRole role = new TemplateRole();
			role.setRoleName(roleName);
			role.setEmail(recipient.email());
			role.setName(recipient.name());

			Tabs tabs = new Tabs();
			role.setTabs(tabs);
			// here we create the tab values which will be matched against the tabs in the template
			fillTabsForRole(roleName, tabs, tabValues, layout);

			roles.add(role);
		}
		return roles;
	}

	/**
	 * Populates the given {@code tabs} with the values for the given role. Any tab-level
	 * constraints (e.g. which tabs are locked/read-only for the signer) are defined on the
	 * template and carried forward by DocuSign, so they are not set here.
	 * <p>
	 * The type of each tab comes from the layout the template was validated against rather than from the
	 * label alone: DocuSign matches a supplied tab to the template by type as well as by label, so a tab
	 * given the wrong type is not rejected but silently left unfilled.
	 */
	private static void fillTabsForRole(String roleName, Tabs tabs, Map<RoleLabelKey, String> tabValues,
			EDucTemplateLayout layout) {
		for (Map.Entry<RoleLabelKey, String> tabEntry : tabValues.entrySet()) {
			if (!tabEntry.getKey().roleName().equals(roleName)) {
				continue;
			}
			String tabLabel = tabEntry.getKey().tabLabel();
			TabType type = layout.typeOf(roleName, tabLabel);
			// A sender field belongs to the document rather than to this role, and is written separately.
			if (TabType.PREFILL_TEXT == type) {
				continue;
			}
			type.addTabWithLabel(tabs, tabLabel, tabEntry.getValue());
		}
	}

	/**
	 * The collaborator roles defined by the template the given envelope was created from, in collaborator order. These
	 * are the slots a collaborator can be given on the envelope's document, whether or not the envelope uses them.
	 */
	public List<String> getTemplateCollaboratorRoles(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		EnvelopeTemplate template = templatesApi.getTemplate(templateIdOf(envelopeId));
		List<String> roles = new ArrayList<>();
		for (Signer signer : template.getRecipients().getSigners()) {
			if (EDucTemplateRoles.isCollaborator(signer.getRoleName())) {
				roles.add(signer.getRoleName());
			}
		}
		roles.sort((first, second) -> Integer.compare(EDucTemplateRoles.collaboratorIndex(first),
				EDucTemplateRoles.collaboratorIndex(second)));
		return roles;
	}

	/**
	 * Creates, as a draft, an amendment of a completed envelope: a new envelope whose document is the completed one's
	 * signed document, with the fields of the given roles struck through, routed to the given signers only.
	 * <p>
	 * The envelope is still created from the completed envelope's template, with its document replaced, so that an
	 * added signer's tabs are placed where the template places that role's, and so that the new envelope reports the
	 * template it came from as any other does. The template's other roles are instantiated unbound;
	 * {@link #sendAmendment(String)} removes them.
	 * <p>
	 * An amendment that adds nobody has no one to sign it, and goes to a carbon copy recipient instead, which DocuSign
	 * completes as soon as it is sent.
	 *
	 * @param baseEnvelopeId the completed envelope being amended
	 * @param addedSigners   map from role name to the signer added in that role; empty when nobody is added
	 * @param tabValues      map from (roleName, tabLabel) to the text value to pre-fill for the added signers
	 * @param struckRoles    the roles, already signed on the base envelope's document, whose fields are struck through
	 * @param carbonCopy     the recipient of an amendment that adds nobody; null when signers are added
	 * @return the ID of the draft
	 * @throws IllegalStateException if the completed envelope does not have exactly one document
	 */
	public String createAmendment(String baseEnvelopeId, Map<String, RecipientInfo> addedSigners,
			Map<RoleLabelKey, String> tabValues, Set<String> struckRoles, RecipientInfo carbonCopy) {
		ValidateArgument.required(baseEnvelopeId, "baseEnvelopeId");
		ValidateArgument.required(addedSigners, "addedSigners");
		ValidateArgument.required(tabValues, "tabValues");
		ValidateArgument.required(struckRoles, "struckRoles");
		ValidateArgument.requirement(addedSigners.isEmpty() == (carbonCopy != null),
				"An amendment goes to either the added signers or a carbon copy recipient.");

		String templateId = templateIdOf(baseEnvelopeId);
		ValidatedTemplate validated = loadValidatedTemplate(templateId);
		EDucTemplateLayout layout = validated.layout();
		EnvelopeDocument signed = singleContentDocument(baseEnvelopeId);
		String documentId = signed.getDocumentId();

		byte[] pdf = PdfStrikeThrough.strikeThrough(envelopesApi.getDocument(baseEnvelopeId, documentId),
				struckPlacements(validated, struckRoles, documentId));

		// Keeping the base document's ID is what lets the template's placements land on its replacement.
		Document replacement = new Document();
		replacement.setDocumentId(documentId);
		replacement.setName(signed.getName());
		replacement.setFileExtension("pdf");
		replacement.setDocumentBase64(Base64.getEncoder().encodeToString(pdf));

		ServerTemplate serverTemplate = new ServerTemplate();
		serverTemplate.setSequence("1");
		serverTemplate.setTemplateId(templateId);
		InlineTemplate inlineTemplate = new InlineTemplate();
		inlineTemplate.setSequence("2");
		inlineTemplate.setRecipients(amendmentRecipients(addedSigners, tabValues, layout, carbonCopy));
		CompositeTemplate composite = new CompositeTemplate();
		composite.setServerTemplates(List.of(serverTemplate));
		composite.setInlineTemplates(List.of(inlineTemplate));
		composite.setDocument(replacement);

		EnvelopeDefinition definition = new EnvelopeDefinition();
		definition.setCompositeTemplates(List.of(composite));
		definition.setEmailSubject(validated.template().getEmailSubject());
		definition.setStatus("created");

		String envelopeId = envelopesApi.createEnvelope(definition).getEnvelopeId();
		applySenderFields(envelopeId, addedSignerValues(tabValues, addedSigners.keySet()), layout);
		return envelopeId;
	}

	/**
	 * Sends an amendment created by {@link #createAmendment}. Every role it left unbound is removed first, the principal
	 * investigator and signing official included: an amendment is routed to its added signers alone.
	 */
	public void sendAmendment(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		removeUnboundRecipients(envelopeId, false);
		Envelope envelope = new Envelope();
		envelope.setStatus("sent");
		envelopesApi.updateEnvelope(envelopeId, envelope);
	}

	/**
	 * Where {@link #createAmendment} would strike through the given roles' fields on the completed envelope's document,
	 * and how each field's bounds were found, without creating anything. For diagnosing an amendment's marks.
	 */
	List<PdfStrikeThrough.Strike> planStrikeThrough(String baseEnvelopeId, Set<String> struckRoles) {
		ValidatedTemplate validated = loadValidatedTemplate(templateIdOf(baseEnvelopeId));
		String documentId = singleContentDocument(baseEnvelopeId).getDocumentId();
		return PdfStrikeThrough.plan(envelopesApi.getDocument(baseEnvelopeId, documentId),
				struckPlacements(validated, struckRoles, documentId));
	}

	// An envelope also lists the documents DocuSign adds itself, such as the certificate of completion.
	private EnvelopeDocument singleContentDocument(String envelopeId) {
		List<EnvelopeDocument> content = new ArrayList<>();
		for (EnvelopeDocument document : envelopesApi.listDocuments(envelopeId)) {
			if ("content".equalsIgnoreCase(document.getType())) {
				content.add(document);
			}
		}
		if (content.size() != 1) {
			throw new IllegalStateException("Expected envelope " + envelopeId + " to have exactly one document but found "
					+ content.size() + ".");
		}
		return content.get(0);
	}

	/**
	 * Where the fields of the given roles sit on the document: the template's placement of each role's own tabs, and
	 * of any of its fields the template authored as sender fields, which belong to the document instead.
	 */
	private static List<TabPlacement> struckPlacements(ValidatedTemplate validated, Set<String> struckRoles,
			String documentId) {
		Map<String, Signer> templateSigners = signersByRole(validated.template());
		List<TabPlacement> placements = new ArrayList<>();
		for (String roleName : struckRoles) {
			Signer templateSigner = templateSigners.get(roleName);
			if (templateSigner == null) {
				throw new IllegalArgumentException("The template does not define the role '" + roleName + "'.");
			}
			placements.addAll(TabPlacement.onDocument(templateSigner.getTabs(), documentId));
			for (Text senderField : validated.layout().senderFieldDefinitions()) {
				if (documentId.equals(senderField.getDocumentId()) && belongsToRole(senderField.getTabLabel(), roleName)) {
					TabPlacement.of(senderField).ifPresent(placements::add);
				}
			}
		}
		return placements;
	}

	// Every field label of a role begins with the role's name; the separator keeps collaborator_1 from matching collaborator_10.
	private static boolean belongsToRole(String tabLabel, String roleName) {
		return tabLabel != null && tabLabel.startsWith(roleName + "_");
	}

	private static Recipients amendmentRecipients(Map<String, RecipientInfo> addedSigners,
			Map<RoleLabelKey, String> tabValues, EDucTemplateLayout layout, RecipientInfo carbonCopy) {
		Recipients recipients = new Recipients();
		int recipientId = 0;
		for (String roleName : addedSigners.keySet()) {
			RecipientInfo recipient = requireRecipient(addedSigners, roleName);
			Signer signer = new Signer();
			signer.setRecipientId(Integer.toString(++recipientId));
			signer.setRoleName(roleName);
			signer.setEmail(recipient.email());
			signer.setName(recipient.name());
			Tabs tabs = new Tabs();
			fillTabsForRole(roleName, tabs, tabValues, layout);
			signer.setTabs(tabs);
			recipients.addSignersItem(signer);
		}
		if (carbonCopy != null) {
			ValidateArgument.requiredNotBlank(carbonCopy.email(), "carbonCopy.email");
			ValidateArgument.requiredNotBlank(carbonCopy.name(), "carbonCopy.name");
			CarbonCopy copy = new CarbonCopy();
			copy.setRecipientId(Integer.toString(++recipientId));
			copy.setEmail(carbonCopy.email());
			copy.setName(carbonCopy.name());
			recipients.addCarbonCopiesItem(copy);
		}
		return recipients;
	}

	// Only the added signers' values are written: everyone else's are already in the signed document.
	private static Map<RoleLabelKey, String> addedSignerValues(Map<RoleLabelKey, String> tabValues,
			Set<String> addedRoles) {
		Map<RoleLabelKey, String> values = new LinkedHashMap<>();
		for (Map.Entry<RoleLabelKey, String> entry : tabValues.entrySet()) {
			if (addedRoles.contains(entry.getKey().roleName())) {
				values.put(entry.getKey(), entry.getValue());
			}
		}
		return values;
	}

	public void voidEnvelope(String envelopeId, String reason) {
		ValidateArgument.required(envelopeId, "envelopeId");
		ValidateArgument.required(reason, "reason");
		envelopesApi.voidEnvelope(envelopeId, reason);
	}

	/**
	 * Throws an envelope away, leaving no record of it for recipients or for a later read.
	 * <p>
	 * Intended for an envelope that was only ever created in order to render its document, and never sent.
	 * A sent envelope should be voided instead, so that it keeps its audit trail.
	 */
	public void discardEnvelope(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		envelopesApi.discardEnvelope(envelopeId);
	}

	/*
	 * Return the status for the given envelope.
	 * Note, email addresses are omitted from the EDucSignatureStatus DTO though
	 * they are needed by the caller to determine which (if any) Synapse
	 * user the signer is, so this method returns the list of email
	 * addresses alongside the EDucSignatureStatus object.
	 */
	public EnvelopeStatusResult getEnvelopeStatus(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		Envelope envelope = envelopesApi.getEnvelope(envelopeId);

		EDucSignatureStatus status = new EDucSignatureStatus();
		status.setCreatedOn(parseDate(envelope.getCreatedDateTime()));
		status.setModifiedOn(parseDate(envelope.getLastModifiedDateTime()));
		status.setDucStatus(toEDucStatusEnum(envelope.getStatus()));

		List<EDucSignerStatus> signerStatuses = new ArrayList<>();
		List<String> signerEmails = new ArrayList<>();
		if (envelope.getRecipients() != null && envelope.getRecipients().getSigners() != null) {
			for (Signer signer : envelope.getRecipients().getSigners()) {
				EDucSignerStatus signerStatus = new EDucSignerStatus();
				signerStatus.setName(signer.getName());
				signerStatus.setStatus(toEDucSignerStatusEnum(signer.getStatus()));
				signerStatus.setDeclinedReason(signer.getDeclinedReason());
				signerStatus.setDeclinedOn(parseDate(signer.getDeclinedDateTime()));
				signerStatuses.add(signerStatus);
				signerEmails.add(signer.getEmail());
			}
		}
		status.setSignerStatus(signerStatuses);

		return new EnvelopeStatusResult(status, signerEmails);
	}

	/**
	 * The status of each of the given envelopes, with recipients populated so that the callers can
	 * count how many signatures an envelope has requested and acquired.
	 */
	public List<Envelope> listEnvelopeStatuses(List<String> envelopeIds) {
		if (Collections.isEmpty(envelopeIds)) {
			return List.of();
		}
		return envelopesApi.listStatusChanges(envelopeIds);
	}

	/**
	 * The signing service's names for the states an envelope can no longer move out of.
	 */
	static final List<String> TERMINAL_STATUSES = List.of("completed", "declined", "voided");

	static final int STATUS_CHANGES_PAGE_SIZE = 100;

	/*
	 * How far back to start the next window when the signing service does not report its own time for a
	 * query, to allow for its clock disagreeing with ours.
	 */
	static final Duration QUERIED_ON_FALLBACK_OVERLAP = Duration.ofMinutes(5);

	/**
	 * Every envelope in the account whose status changed to a terminal one on or after the given time,
	 * read across as many pages as there are.
	 */
	public EnvelopeStatusChanges listEnvelopesReachingTerminalStatus(Instant since) {
		ValidateArgument.required(since, "since");
		Instant requestedAt = Instant.now();
		List<Envelope> envelopes = new ArrayList<>();
		Instant queriedOn = null;
		int startPosition = 0;
		while (true) {
			EnvelopesInformation page = envelopesApi.listStatusChangesSince(since, TERMINAL_STATUSES,
					startPosition, STATUS_CHANGES_PAGE_SIZE);
			// The first page's time is the earliest, so a change made while later pages were read is
			// picked up again by the next window rather than missed
			if (queriedOn == null) {
				queriedOn = parseQueriedOn(page.getLastQueriedDateTime(), requestedAt);
			}
			List<Envelope> pageEnvelopes = page.getEnvelopes() == null ? List.of() : page.getEnvelopes();
			envelopes.addAll(pageEnvelopes);
			if (pageEnvelopes.isEmpty() || !hasMorePages(page)) {
				break;
			}
			startPosition += pageEnvelopes.size();
		}
		return new EnvelopeStatusChanges(envelopes, queriedOn);
	}

	static Instant parseQueriedOn(String lastQueriedDateTime, Instant requestedAt) {
		if (StringUtils.isBlank(lastQueriedDateTime)) {
			return requestedAt.minus(QUERIED_ON_FALLBACK_OVERLAP);
		}
		return Instant.parse(lastQueriedDateTime);
	}

	static boolean hasMorePages(EnvelopesInformation page) {
		if (StringUtils.isBlank(page.getEndPosition()) || StringUtils.isBlank(page.getTotalSetSize())) {
			return false;
		}
		return Long.parseLong(page.getEndPosition()) + 1 < Long.parseLong(page.getTotalSetSize());
	}

	public byte[] getDocument(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		return envelopesApi.getDocument(envelopeId, "combined");
	}
	
	public byte[] getSignedDocument(String envelopeId) {
		ValidateArgument.required(envelopeId, "envelopeId");
		Envelope envelope = envelopesApi.getEnvelope(envelopeId);
		String status = envelope.getStatus();
		if (!"completed".equalsIgnoreCase(status)) {
			throw new IllegalArgumentException("Cannot retrieve signed document: envelope status is " + status + ".");
		}
		return envelopesApi.getDocument(envelopeId, "combined");
	}

	public static EDucStatusEnum toEDucStatusEnum(String docuSignStatus) {
		if (docuSignStatus == null) {
			return null;
		}
		switch (docuSignStatus.toLowerCase()) {
			case "created":
				return EDucStatusEnum.draft;
			case "sent":
				return EDucStatusEnum.sent;
			case "delivered":
				return EDucStatusEnum.delivered;
			case "completed":
			case "signed":
				return EDucStatusEnum.completed;
			case "declined":
				return EDucStatusEnum.declined;
			case "voided":
				return EDucStatusEnum.voided;
			case "correct":
				return EDucStatusEnum.correct;
			default:
				throw new IllegalArgumentException("Unexpected status " + docuSignStatus);
		}
	}

	static EDucSignerStatusEnum toEDucSignerStatusEnum(String docuSignStatus) {
		if (docuSignStatus == null) {
			return EDucSignerStatusEnum.pending;
		}
		switch (docuSignStatus.toLowerCase()) {
			case "sent":
			case "delivered":
			case "created":
			case "faxpending":
				return EDucSignerStatusEnum.pending;
			case "completed":
			case "signed":
				return EDucSignerStatusEnum.done;
			case "declined":
				return EDucSignerStatusEnum.declined;
			case "autoresponded":
				return EDucSignerStatusEnum.bounced;
			default:
				throw new IllegalArgumentException("Unexpected status " + docuSignStatus);
		}
	}

	static EDucTemplatePage toEDucTemplatePage(EnvelopeTemplateResults results) {
		EDucTemplatePage page = new EDucTemplatePage();
		List<EnvelopeTemplate> templates = results == null ? null : results.getEnvelopeTemplates();
		if (templates == null) {
			page.setResults(java.util.Collections.emptyList());
			return page;
		}
		java.util.List<EDucTemplate> mapped = new java.util.ArrayList<>(templates.size());
		for (EnvelopeTemplate t : templates) {
			mapped.add(toEDucTemplate(t));
		}
		page.setResults(mapped);
		return page;
	}

	static EDucTemplate toEDucTemplate(EnvelopeTemplate t) {
		EDucTemplate out = new EDucTemplate();
		out.setTemplateId(t.getTemplateId());
		out.setName(t.getName());
		out.setDescription(t.getDescription());
		out.setCreatedOn(parseDate(t.getCreated()));
		out.setModifiedOn(parseDate(t.getLastModified()));
		return out;
	}

	public static Date parseDate(String iso8601) {
		if (iso8601 == null || iso8601.isEmpty()) {
			return null;
		}
		return Date.from(Instant.parse(iso8601));
	}

}
