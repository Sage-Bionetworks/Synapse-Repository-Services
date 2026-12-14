package org.sagebionetworks.docusign;

import java.time.Instant;
import java.util.List;

import com.docusign.esign.model.Envelope;
import com.docusign.esign.model.EnvelopeDefinition;
import com.docusign.esign.model.EnvelopeDocument;
import com.docusign.esign.model.EnvelopeSummary;
import com.docusign.esign.model.EnvelopesInformation;
import com.docusign.esign.model.Recipients;
import com.docusign.esign.model.Tabs;
import com.docusign.esign.model.TemplateInformation;

interface DocuSignEnvelopesApi {

	EnvelopeSummary createEnvelope(EnvelopeDefinition envelopeDefinition);

	void voidEnvelope(String envelopeId, String reason);

	/**
	 * Throw an envelope away.
	 * <p>
	 * Not the same as voiding one. DocuSign has no endpoint that deletes an envelope; it models deletion
	 * as a move into the account's "Deleted" folder, which only <em>voids</em> the envelope when it is
	 * already in process. A draft moved there is simply gone, which is what this is for — voiding a draft
	 * is refused, since an envelope has to have been sent before it can be voided.
	 */
	void discardEnvelope(String envelopeId);

	void updateEnvelope(String envelopeId, Envelope envelope);

	Envelope getEnvelope(String envelopeId);

	/**
	 * The given envelopes, each with its recipients populated.
	 * <p>
	 * This deliberately uses DocuSign's envelope listing rather than its status endpoint. The status
	 * endpoint returns a status-only projection: it has no way to ask for recipients, so every
	 * envelope it returns has a null recipient list and a signature count cannot be derived from it.
	 */
	List<Envelope> listStatusChanges(List<String> envelopeIds);

	/**
	 * One page of the envelopes whose status changed on or after the given time and that are now in one of
	 * the given statuses. Recipients are not included.
	 *
	 * @param statuses      the signing service's status names to match
	 * @param startPosition the zero-based position of the first envelope to return
	 * @param count         the most envelopes to return
	 */
	EnvelopesInformation listStatusChangesSince(Instant fromDate, List<String> statuses, int startPosition,
			int count);

	/**
	 * The templates that were applied to an envelope. An envelope created from a template does not
	 * carry the template's ID as a field, so this is how the envelope's origin is established.
	 */
	TemplateInformation listTemplates(String envelopeId);

	byte[] getDocument(String envelopeId, String documentId);

	/**
	 * The documents of an envelope as DocuSign lists them, including any it adds itself such as the
	 * certificate of completion; each one's type says which.
	 */
	List<EnvelopeDocument> listDocuments(String envelopeId);

	/**
	 * Update existing recipients (and their tabs) on an envelope.
	 *
	 * @param resend when true, DocuSign re-notifies the affected recipients
	 */
	void updateRecipients(String envelopeId, Recipients recipients, boolean resend);

	/**
	 * Add new recipients (and their tabs) to an envelope.
	 *
	 * @param resend when true, DocuSign notifies the newly added recipients
	 */
	void createRecipients(String envelopeId, Recipients recipients, boolean resend);

	/**
	 * Remove the given recipients from an envelope.
	 */
	void deleteRecipients(String envelopeId, Recipients recipients);

	/**
	 * Add tabs to a recipient already on an envelope. Adding a recipient does not create the tabs
	 * nested in it, so they have to be created in their own request.
	 */
	void createTabs(String envelopeId, String recipientId, Tabs tabs);

	/**
	 * The tabs belonging to one of an envelope's documents rather than to a recipient, which is where an
	 * envelope keeps its sender fields.
	 */
	Tabs getDocumentTabs(String envelopeId, String documentId);

	/**
	 * Set the values of sender fields already on an envelope's document, leaving their placement alone.
	 */
	void updateDocumentTabs(String envelopeId, String documentId, Tabs tabs);

	/**
	 * Add tabs to an envelope's document. Needed only when an envelope created from a template did not
	 * inherit the template's sender fields, in which case they are placed from the template's own
	 * definitions.
	 */
	void createDocumentTabs(String envelopeId, String documentId, Tabs tabs);
}
