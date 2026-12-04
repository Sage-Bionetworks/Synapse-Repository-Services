package org.sagebionetworks.repo.manager.docusign;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.http.entity.ContentType;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.sagebionetworks.docusign.DocuSignClient;
import org.sagebionetworks.docusign.EDucTemplateRoles;
import org.sagebionetworks.docusign.EnvelopeRecipient;
import org.sagebionetworks.docusign.EnvelopeStatusResult;
import org.sagebionetworks.docusign.RecipientInfo;
import org.sagebionetworks.docusign.RoleLabelKey;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.model.AccessRequirement;
import org.sagebionetworks.repo.model.AccessRequirementDAO;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.HasDataUseCertificate;
import org.sagebionetworks.repo.model.NextPageToken;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.UserProfile;
import org.sagebionetworks.repo.model.UserProfileDAO;
import org.sagebionetworks.repo.model.dao.NotificationEmailDAO;
import org.sagebionetworks.repo.model.dataaccess.AccessType;
import org.sagebionetworks.repo.model.dataaccess.AccessorChange;
import org.sagebionetworks.repo.model.dataaccess.PrincipalInvestigator;
import org.sagebionetworks.repo.model.dataaccess.RequestInterface;
import org.sagebionetworks.repo.model.dataaccess.SigningOfficial;
import org.sagebionetworks.repo.model.dataaccess.internal.EDucAmendment;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.EDucQuotaDao;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestDAO;
import org.sagebionetworks.repo.model.dbo.dao.dataaccess.RequestUtils;
import org.sagebionetworks.repo.model.educ.EDucFileHandleId;
import org.sagebionetworks.repo.model.educ.EDucSignatureStatus;
import org.sagebionetworks.repo.model.educ.EDucSignerStatus;
import org.sagebionetworks.repo.model.educ.EDucStatusEnum;
import org.sagebionetworks.repo.model.educ.EDucTemplateListRequest;
import org.sagebionetworks.repo.model.educ.EDucTemplatePage;
import org.sagebionetworks.repo.model.educ.EDucTemplateValidationResult;
import org.sagebionetworks.repo.model.educ.EDucSignatureQuota;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.principal.AliasType;
import org.sagebionetworks.repo.model.principal.PrincipalAlias;
import org.sagebionetworks.repo.model.principal.PrincipalAliasDAO;
import org.sagebionetworks.util.Clock;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.stereotype.Service;

@Service
public class EDucManager {

	private static final Logger LOG = LogManager.getLogger(EDucManager.class);

	static final int MAX_ENVELOPES_PER_MONTH = 10;
	static final long THIRTY_DAYS_IN_MS = 30L * 24 * 60 * 60 * 1000;
	static final int MAX_GLOBAL_ENVELOPES_PER_DAY = 100;
	static final long ONE_DAY_IN_MS = 24L * 60 * 60 * 1000;

	private final DocuSignClient docuSignClient;
	private final RequestDAO requestDao;
	private final AccessRequirementDAO accessRequirementDao;
	private final PrincipalAliasDAO principalAliasDao;
	private final NotificationEmailDAO notificationEmailDao;
	private final UserProfileDAO userProfileDao;
	private final EDucQuotaDao eDucQuotaDao;
	private final Clock clock;
	private final FileHandleManager fileHandleManager;

	public EDucManager(DocuSignClient docuSignClient, RequestDAO requestDao,
			AccessRequirementDAO accessRequirementDao, PrincipalAliasDAO principalAliasDao,
			NotificationEmailDAO notificationEmailDao, UserProfileDAO userProfileDao,
			EDucQuotaDao eDucQuotaDao, Clock clock, FileHandleManager fileHandleManager) {
		this.docuSignClient = docuSignClient;
		this.requestDao = requestDao;
		this.accessRequirementDao = accessRequirementDao;
		this.principalAliasDao = principalAliasDao;
		this.notificationEmailDao = notificationEmailDao;
		this.userProfileDao = userProfileDao;
		this.eDucQuotaDao = eDucQuotaDao;
		this.clock = clock;
		this.fileHandleManager = fileHandleManager;
	}

	public EDucTemplatePage listTemplates(UserInfo userInfo, EDucTemplateListRequest request) throws Exception {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(request, "request");
		if (!AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("Only ACT member can perform this action.");
		}
		NextPageToken token = new NextPageToken(request.getNextPageToken());
		int startPosition = (int) token.getOffset();
		int count = (int) token.getLimitForQuery();
		EDucTemplatePage page = docuSignClient.listTemplates(startPosition, count);
		page.setNextPageToken(token.getNextPageTokenForCurrentResults(page.getResults()));
		return page;
	}

	public EDucTemplateValidationResult validateTemplate(UserInfo userInfo, String templateId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(templateId, "templateId");
		if (!AuthorizationUtils.isACTTeamMemberOrAdmin(userInfo)) {
			throw new UnauthorizedException("Only ACT member can perform this action.");
		}
		EDucTemplateValidationResult result = new EDucTemplateValidationResult();
		try {
			docuSignClient.validateTemplate(templateId);
			result.setIsValid(true);
		} catch (IllegalArgumentException e) {
			result.setIsValid(false);
			result.setReason(e.getMessage());
		}
		return result;
	}

	public EDucSignatureQuota routeForSignature(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can route for signature.");
		}

		// Checked ahead of the quota so that a refused call costs the user nothing.
		validateNotAlreadyRouted(request);

		Long userId = userInfo.getId();
		Long arId = Long.parseLong(request.getAccessRequirementId());

		long count = monthlyEnvelopeCount(userId, arId);
		Optional<String> quotaRefusal = reasonQuotaExceeded(count);
		if (quotaRefusal.isPresent()) {
			throw new IllegalArgumentException(quotaRefusal.get());
		}

		request = createDraftEDuc(request);
		String envelopeId = RequestUtils.currentEnvelopeId(request);

		docuSignClient.sendEnvelope(envelopeId);

		eDucQuotaDao.create(userId, arId, envelopeId);
		recordContentHashes(requestId, request);

		EDucSignatureQuota result = new EDucSignatureQuota();
		result.setQuota((long) MAX_ENVELOPES_PER_MONTH);
		result.setRemaining((long) (MAX_ENVELOPES_PER_MONTH - count - 1));
		return result;
	}

	public EDucSignatureQuota getSignatureQuota(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can view the signature quota.");
		}

		Long userId = Long.parseLong(request.getCreatedBy());
		Long arId = Long.parseLong(request.getAccessRequirementId());

		long nowMs = clock.currentTimeMillis();
		long thirtyDaysAgoMs = nowMs - THIRTY_DAYS_IN_MS;

		long count = eDucQuotaDao.getCount(userId, arId, thirtyDaysAgoMs, nowMs);

		EDucSignatureQuota result = new EDucSignatureQuota();
		result.setQuota((long) MAX_ENVELOPES_PER_MONTH);
		result.setRemaining(Math.max(0L, MAX_ENVELOPES_PER_MONTH - count));
		return result;
	}

	// The envelopes the user has routed for the access requirement within the quota's window
	private long monthlyEnvelopeCount(Long userId, Long arId) {
		long nowMs = clock.currentTimeMillis();
		return eDucQuotaDao.getCount(userId, arId, nowMs - THIRTY_DAYS_IN_MS, nowMs);
	}

	/**
	 * @param monthlyCount the user's {@link #monthlyEnvelopeCount}
	 * @return why another envelope may not be routed now, or empty if it may
	 */
	private Optional<String> reasonQuotaExceeded(long monthlyCount) {
		if (monthlyCount >= MAX_ENVELOPES_PER_MONTH) {
			return Optional.of("User has exceeded their eDUC routing quota for the requested access requirement.");
		}
		long nowMs = clock.currentTimeMillis();
		long globalCount = eDucQuotaDao.getGlobalCount(nowMs - ONE_DAY_IN_MS, nowMs);
		if (globalCount >= MAX_GLOBAL_ENVELOPES_PER_DAY) {
			return Optional.of("The global daily eDUC routing limit has been reached. Please try again later.");
		}
		return Optional.empty();
	}

	public EDucSignatureQuota resetQuota(UserInfo userInfo, String accessRequirementId, Long userId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(accessRequirementId, "accessRequirementId");
		ValidateArgument.required(userId, "userId");

		if (!userInfo.isAdmin()) {
			throw new UnauthorizedException("Only an administrator can reset an eDUC quota.");
		}

		// Validate the access requirement exists (throws NotFoundException otherwise).
		accessRequirementDao.get(accessRequirementId);

		Long arId = Long.parseLong(accessRequirementId);

		eDucQuotaDao.deleteByUserAndAccessRequirement(userId, arId);

		EDucSignatureQuota result = new EDucSignatureQuota();
		result.setQuota((long) MAX_ENVELOPES_PER_MONTH);
		result.setRemaining((long) MAX_ENVELOPES_PER_MONTH);
		return result;
	}

	public EDucFileHandleId previewEDuc(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can preview the eDUC.");
		}

		// The envelope exists only to be rendered. Nothing about it is persisted, so that a preview cannot
		// leave behind a draft that is later routed with the content the request happened to have when the
		// preview was taken. Its sender fields are written when it is created, so they need no refreshing.
		// When updating would amend a completed eDUC, the preview is of that amendment, which costs no quota
		// until it is actually routed.
		UpdatePlan plan = planUpdate(request, null);
		String envelopeId = plan instanceof Amendment amendment ? createAmendmentEnvelope(request, amendment)
				: createEnvelopeFromRequest(request);
		byte[] pdfBytes;
		try {
			pdfBytes = docuSignClient.getDocument(envelopeId);
		} finally {
			discardQuietly(envelopeId);
		}

		try {
			S3FileHandle fileHandle = fileHandleManager.createFileFromByteArray(
					userInfo.getId().toString(), new Date(), pdfBytes,
					"eDUC_preview_" + requestId + ".pdf", ContentType.create("application/pdf"), null);
			EDucFileHandleId result = new EDucFileHandleId();
			result.setFileHandleId(fileHandle.getId());
			return result;
		} catch (IOException e) {
			throw new IllegalStateException("Failed to upload preview document.", e);
		}
	}

	/**
	 * Throws away an envelope that was only created in order to render it, without letting the attempt fail
	 * the caller. The document has already been produced by this point, so a failure to tidy up costs an
	 * abandoned draft in the DocuSign account and nothing more — which is not worth turning into an error
	 * the requester sees.
	 */
	private void discardQuietly(String envelopeId) {
		try {
			docuSignClient.discardEnvelope(envelopeId);
		} catch (RuntimeException e) {
			LOG.warn("Failed to discard the envelope created to render a preview: " + envelopeId, e);
		}
	}

	/**
	 * Creates an envelope holding the request's current content, and returns its ID without recording it
	 * anywhere.
	 */
	private String createEnvelopeFromRequest(RequestInterface request) {
		HasDataUseCertificate dataUseCertificate = validateEDucRequest(request);
		// Nothing is being reused, so the collaborator roles are assigned from scratch.
		EDucContent content = buildEDucContent(request, List.of());
		return docuSignClient.createEnvelope(dataUseCertificate.getEDucTemplateId(),
				content.recipients(), content.tabValues());
	}

	/**
	 * Guards {@link #routeForSignature} against being called a second time for an envelope that has
	 * already gone out for signature. Changes to a routed envelope belong to
	 * {@link #updateRoutedEnvelope}, which corrects it in place.
	 * <p>
	 * An envelope still in draft was never sent, so it is not something that has been routed and routing
	 * proceeds, replacing it. One is left recorded whenever the send fails: the envelope is recorded before
	 * it is sent, and not in the same transaction, deliberately — an envelope Synapse has forgotten but
	 * DocuSign has sent would leave signers with a document nobody could cancel or report on, which is
	 * worse than a draft nobody sent. Refusing to route in that state would strand the request, since an
	 * unsent envelope cannot be cancelled either.
	 *
	 * An amendment left in draft is not such an envelope: it sits on top of a completed one, which has been
	 * routed, and {@link #updateRoutedEnvelope} replaces it.
	 *
	 * @throws IllegalArgumentException (HTTP 400) if the envelope exists and is past draft
	 */
	private void validateNotAlreadyRouted(RequestInterface request) {
		List<String> envelopeIds = envelopeIds(request);
		if (envelopeIds.isEmpty()) {
			return;
		}
		EDucStatusEnum status = statusOf(RequestUtils.currentEnvelopeId(request));
		if (envelopeIds.size() == 1 && EDucStatusEnum.draft.equals(status)) {
			return;
		}
		// An envelope that can be neither corrected nor amended is explained, rather than the caller being
		// sent to an update that would refuse them in turn.
		String remedy = reasonNotUpdatable(status).orElse("Update the routed eDUC to apply changes to it.");
		throw new IllegalArgumentException("This eDUC has already been routed for signature. " + remedy);
	}

	/**
	 * Builds the envelope that is about to be routed, from the request's current content, and records it on
	 * the request.
	 * <p>
	 * A new envelope is always created rather than any existing one reused, so that what goes out for
	 * signature is necessarily what the request says now. An envelope already recorded against the request
	 * was never sent, so it is simply replaced.
	 */
	RequestInterface createDraftEDuc(RequestInterface request) {
		String envelopeId = createEnvelopeFromRequest(request);

		request.setEDucSignatureEnvelopeIds(new ArrayList<>(List.of(envelopeId)));
		requestDao.update(request);
		return request;
	}

	/**
	 * Validates that the request's access requirement supports an eDUC and that the request has
	 * the principal investigator and signing official needed to build the envelope.
	 *
	 * @return the access requirement, which carries the eDUC template ID
	 */
	private HasDataUseCertificate validateEDucRequest(RequestInterface request) {
		AccessRequirement ar = accessRequirementDao.get(request.getAccessRequirementId());
		if (!(ar instanceof HasDataUseCertificate dataUseCertificate)) {
			throw new IllegalArgumentException("The access requirement does not support a Data Use Certificate.");
		}
		if (!Boolean.TRUE.equals(dataUseCertificate.getIsDUCRequired())) {
			throw new IllegalArgumentException("The access requirement does not require a DUC.");
		}
		if (StringUtils.isBlank(dataUseCertificate.getEDucTemplateId())) {
			throw new IllegalArgumentException("The access requirement does not have an eDUC template ID configured.");
		}

		PrincipalInvestigator pi = request.getPrincipalInvestigator();
		ValidateArgument.required(pi, "principalInvestigator");
		ValidateArgument.required(pi.getUserId(), "principalInvestigator.userId");
		ValidateArgument.requiredNotBlank(pi.getName(), "principalInvestigator.name");
		ValidateArgument.requiredNotBlank(pi.getInstitutionalEmail(), "principalInvestigator.institutionalEmail");

		SigningOfficial so = request.getSigningOfficial();
		ValidateArgument.required(so, "signingOfficial");
		ValidateArgument.required(so.getInstitutionalEmail(), "signingOfficial.institutionalEmail");
		ValidateArgument.requiredNotBlank(so.getName(), "signingOfficial.name");

		return dataUseCertificate;
	}

	// The recipient identities (email + name per role) and tab values derived from a request that
	// define the eDUC envelope content, used both when creating an envelope and when correcting one.
	private record EDucContent(Map<String, RecipientInfo> recipients,
			Map<RoleLabelKey, String> tabValues) {}

	/**
	 * Derives the envelope content from the request.
	 *
	 * @param existingRecipients the signers already on the envelope, so that a collaborator keeps
	 *        the role they were routed with; empty when the envelope has yet to be created
	 */
	private EDucContent buildEDucContent(RequestInterface request, List<EnvelopeRecipient> existingRecipients) {
		List<String> collaboratorUserIds = buildCollaboratorUserIds(request);
		// Look up each collaborator's profile and user name once and reuse for the recipient
		// identities, the role emails and the tab values.
		List<CollaboratorInfo> collaborators = gatherCollaboratorInfos(collaboratorUserIds);
		Map<String, CollaboratorInfo> collaboratorsByRole = assignCollaboratorRoles(collaborators, existingRecipients);
		Map<String, RecipientInfo> recipients = buildRecipients(request, collaboratorsByRole);
		Map<RoleLabelKey, String> tabValues = buildTabValues(request, collaboratorsByRole);

		return new EDucContent(recipients, tabValues);
	}

	/**
	 * Apply the current content of the request to its routed eDUC.
	 * <p>
	 * An eDUC out for signature is corrected in place, with no new envelope and so no quota impact. A completed eDUC
	 * whose request has since changed only its collaborators is amended: a new envelope, which counts against the
	 * quota, is built on the signed document with the fields of removed collaborators struck through, and routed only
	 * to the added collaborators (or, if nobody was added, completed at once with the requester copied). The amendment
	 * becomes the request's current envelope; cancelling it reverts to the completed one.
	 * <p>
	 * An {@link IllegalArgumentException} (HTTP 400) with a reason is thrown if neither applies: the request has not
	 * been routed, the envelope's status allows no change, an amendment is still out for signature, the request
	 * changed more than its collaborators since completion, nothing changed, there are more added collaborators than
	 * free collaborator places on the document, or the quota is exhausted.
	 *
	 * @return the signature status of the request's current envelope after the update
	 */
	public EDucSignatureStatus updateRoutedEnvelope(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can update the signature.");
		}

		switch (planUpdate(request, userInfo.getId())) {
			case Refusal refusal -> throw new IllegalArgumentException(refusal.reason());
			case Correction correction -> correct(request, correction.envelopeId());
			case Amendment amendment -> amend(userInfo, request, amendment);
		}

		return getSignatureStatus(userInfo, requestId);
	}

	/**
	 * Determine whether the current content of the request could be applied to its routed eDUC envelope (i.e.
	 * whether {@link #updateRoutedEnvelope} would succeed rather than return a 400).
	 *
	 * @return true if an update is possible, false otherwise
	 */
	public boolean canUpdateRoutedEnvelopePrecheck(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can check update status.");
		}

		return !(planUpdate(request, userInfo.getId()) instanceof Refusal);
	}

	static final String NOT_ROUTED = "This request has not been routed for signature.";
	static final String AMENDMENT_IN_FLIGHT = "The eDUC cannot be updated because an amendment of it is out for"
			+ " signature. Cancel the amendment to return to the completed eDUC, then update it again.";
	static final String NOT_AMENDABLE = "The eDUC was completed before its collaborators could be amended. Cancel it"
			+ " and route a new one to change it.";
	static final String MORE_THAN_COLLABORATORS_CHANGED = "The eDUC has been completed, so only its collaborators can"
			+ " be changed. Cancel it and route a new one to make other changes.";
	static final String NOTHING_TO_AMEND = "The completed eDUC already has the request's collaborators, so there is"
			+ " nothing to amend.";

	/** What updating the request's eDUC would do. */
	private sealed interface UpdatePlan permits Refusal, Correction, Amendment {}

	/** Updating is not possible, for the given reason. */
	private record Refusal(String reason) implements UpdatePlan {}

	/** The given envelope, out for signature, is corrected in place. */
	private record Correction(String envelopeId) implements UpdatePlan {}

	/**
	 * A new envelope is built on the completed one.
	 *
	 * @param keptEnvelopeIds the envelopes the amendment goes on top of, oldest first; the last is the one it amends
	 * @param unsentDraftId   an earlier amendment whose send failed, which this one replaces; null if there is none
	 * @param addedByRole     the collaborators added, by the free collaborator role each is given
	 * @param struckRoles     the collaborator roles whose occupants have been removed
	 */
	private record Amendment(List<String> keptEnvelopeIds, String unsentDraftId,
			Map<String, CollaboratorInfo> addedByRole, Set<String> struckRoles) implements UpdatePlan {

		String baseEnvelopeId() {
			return keptEnvelopeIds.get(keptEnvelopeIds.size() - 1);
		}
	}

	/**
	 * Works out what updating the request's eDUC would do, without changing anything.
	 *
	 * @param quotaUserId the user an amendment would count against, whose quota is checked; null to leave the quota
	 *                    unchecked, as a preview does
	 */
	private UpdatePlan planUpdate(RequestInterface request, Long quotaUserId) {
		List<String> envelopeIds = envelopeIds(request);
		if (envelopeIds.isEmpty()) {
			return new Refusal(NOT_ROUTED);
		}
		String unsentDraftId = null;
		EDucStatusEnum status = statusOf(envelopeIds.get(envelopeIds.size() - 1));
		if (EDucStatusEnum.draft.equals(status)) {
			if (envelopeIds.size() == 1) {
				return new Refusal(NOT_ROUTED);
			}
			// An amendment is recorded before it is sent, so a failed send leaves it in draft on top of the
			// completed envelope. That envelope is what gets amended again, the draft being replaced.
			unsentDraftId = envelopeIds.get(envelopeIds.size() - 1);
			envelopeIds = envelopeIds.subList(0, envelopeIds.size() - 1);
			status = statusOf(envelopeIds.get(envelopeIds.size() - 1));
		}
		if (EDucStatusEnum.sent.equals(status) || EDucStatusEnum.delivered.equals(status)) {
			// An amendment's document carries strike-throughs drawn for the collaborators removed when it was
			// built, which correcting its recipients could not redraw.
			return envelopeIds.size() > 1 ? new Refusal(AMENDMENT_IN_FLIGHT)
					: new Correction(envelopeIds.get(0));
		}
		if (EDucStatusEnum.completed.equals(status)) {
			return planAmendment(request, envelopeIds, unsentDraftId, quotaUserId);
		}
		return new Refusal(reasonNotUpdatable(status).orElse(NOT_ROUTED));
	}

	private UpdatePlan planAmendment(RequestInterface request, List<String> envelopeIds, String unsentDraftId,
			Long quotaUserId) {
		try {
			validateEDucRequest(request);
		} catch (IllegalArgumentException e) {
			return new Refusal(e.getMessage());
		}
		String nonCollaboratorHash = requestDao.getEDucNonCollaboratorHash(request.getId());
		if (nonCollaboratorHash == null) {
			return new Refusal(NOT_AMENDABLE);
		}
		if (!nonCollaboratorHash.equals(computeNonCollaboratorHash(request))) {
			return new Refusal(MORE_THAN_COLLABORATORS_CHANGED);
		}

		// Every collaborator role used on any of the envelopes is taken, struck through or not: a struck field is
		// still on the document, and a role whose signer was removed is never given to anyone else.
		Map<String, String> occupantByRole = collaboratorOccupants(envelopeIds);
		Set<String> struckBefore = struckRoles(request.getId(), envelopeIds);
		List<String> collaboratorIds = buildCollaboratorUserIds(request);

		Set<String> present = new HashSet<>();
		Set<String> struck = new LinkedHashSet<>();
		for (Map.Entry<String, String> occupant : occupantByRole.entrySet()) {
			if (struckBefore.contains(occupant.getKey())) {
				continue;
			}
			// A signer whose address no longer resolves to a user cannot be shown to still be a collaborator, so
			// their field is struck through, and if they are one they are added again under their current address.
			String userId = occupant.getValue();
			if (userId != null && collaboratorIds.contains(userId)) {
				present.add(userId);
			} else {
				struck.add(occupant.getKey());
			}
		}
		List<String> addedIds = collaboratorIds.stream().filter(id -> !present.contains(id)).toList();
		if (struck.isEmpty() && addedIds.isEmpty()) {
			return new Refusal(NOTHING_TO_AMEND);
		}

		String baseEnvelopeId = envelopeIds.get(envelopeIds.size() - 1);
		List<String> freeRoles = docuSignClient.getTemplateCollaboratorRoles(baseEnvelopeId).stream()
				.filter(role -> !occupantByRole.containsKey(role)).toList();
		if (addedIds.size() > freeRoles.size()) {
			return new Refusal(String.format(
					"The eDUC has room for %d more collaborator(s), but %d have been added.", freeRoles.size(),
					addedIds.size()));
		}
		if (quotaUserId != null) {
			Optional<String> quotaRefusal = reasonQuotaExceeded(
					monthlyEnvelopeCount(quotaUserId, Long.parseLong(request.getAccessRequirementId())));
			if (quotaRefusal.isPresent()) {
				return new Refusal(quotaRefusal.get());
			}
		}

		Map<String, CollaboratorInfo> addedByRole = new LinkedHashMap<>();
		List<CollaboratorInfo> added = gatherCollaboratorInfos(addedIds);
		for (int i = 0; i < added.size(); i++) {
			addedByRole.put(freeRoles.get(i), added.get(i));
		}
		return new Amendment(List.copyOf(envelopeIds), unsentDraftId, addedByRole, struck);
	}

	/**
	 * The user in each collaborator role signed on the given envelopes, or null for one whose address belongs to no
	 * user.
	 */
	private Map<String, String> collaboratorOccupants(List<String> envelopeIds) {
		Map<String, String> occupantByRole = new LinkedHashMap<>();
		for (String envelopeId : envelopeIds) {
			for (EnvelopeRecipient recipient : docuSignClient.getRecipients(envelopeId)) {
				if (EDucTemplateRoles.isCollaborator(recipient.roleName())) {
					occupantByRole.put(recipient.roleName(), resolveUserId(recipient.email()));
				}
			}
		}
		return occupantByRole;
	}

	// The roles struck through by the amendments among the given envelopes; a cancelled amendment's no longer count
	private Set<String> struckRoles(String requestId, List<String> envelopeIds) {
		Set<String> struck = new HashSet<>();
		for (EDucAmendment amendment : requestDao.getEDucAmendments(requestId)) {
			if (envelopeIds.contains(amendment.getEnvelopeId()) && amendment.getStruckCollaboratorRoles() != null) {
				struck.addAll(amendment.getStruckCollaboratorRoles());
			}
		}
		return struck;
	}

	private void correct(RequestInterface request, String envelopeId) {
		validateEDucRequest(request);
		EDucContent content = buildEDucContent(request, docuSignClient.getRecipients(envelopeId));

		// The template is not named here: a correction has to be placed from the template the
		// envelope was actually created from, which the client resolves from the envelope itself.
		docuSignClient.correctEnvelope(envelopeId, content.recipients(), content.tabValues());
		recordContentHashes(request.getId(), request);
	}

	/**
	 * Routes the amendment, recording it on the request first for the same reason {@link #routeForSignature} records
	 * an envelope before sending it: a sent envelope Synapse has forgotten could be neither cancelled nor reported on.
	 */
	private void amend(UserInfo userInfo, RequestInterface request, Amendment amendment) {
		if (amendment.unsentDraftId() != null) {
			discardQuietly(amendment.unsentDraftId());
		}
		String amendmentId = createAmendmentEnvelope(request, amendment);

		List<String> envelopeIds = new ArrayList<>(amendment.keptEnvelopeIds());
		envelopeIds.add(amendmentId);
		request.setEDucSignatureEnvelopeIds(envelopeIds);
		requestDao.update(request);
		// The hash is only overwritten once the amendment is sent, so this is still the completed envelope's, which
		// no longer changes: a completed envelope cannot be corrected.
		recordAmendment(request.getId(), envelopeIds,
				new EDucAmendment().setEnvelopeId(amendmentId)
						.setReplacedContentHash(requestDao.getEDucContentHash(request.getId()))
						.setStruckCollaboratorRoles(new ArrayList<>(amendment.struckRoles())));

		docuSignClient.sendAmendment(amendmentId);

		eDucQuotaDao.create(userInfo.getId(), Long.parseLong(request.getAccessRequirementId()), amendmentId);
		recordContentHashes(request.getId(), request);
	}

	// Amendments whose envelopes have since been cancelled are dropped, so that the record stays as small as the stack
	private void recordAmendment(String requestId, List<String> envelopeIds, EDucAmendment amendment) {
		List<EDucAmendment> amendments = new ArrayList<>();
		for (EDucAmendment existing : requestDao.getEDucAmendments(requestId)) {
			if (envelopeIds.contains(existing.getEnvelopeId())) {
				amendments.add(existing);
			}
		}
		amendments.add(amendment);
		requestDao.setEDucAmendments(requestId, amendments);
	}

	/**
	 * Creates the amendment's envelope as a draft, without recording it anywhere. An amendment that adds nobody is
	 * copied to the requester, which completes it as soon as it is sent.
	 */
	private String createAmendmentEnvelope(RequestInterface request, Amendment amendment) {
		Map<String, RecipientInfo> signers = collaboratorRecipients(amendment.addedByRole());
		Map<RoleLabelKey, String> tabValues = collaboratorTabValues(amendment.addedByRole());
		RecipientInfo carbonCopy = signers.isEmpty() ? requesterRecipient(request) : null;
		return docuSignClient.createAmendment(amendment.baseEnvelopeId(), signers, tabValues, amendment.struckRoles(),
				carbonCopy);
	}

	private RecipientInfo requesterRecipient(RequestInterface request) {
		CollaboratorInfo requester = gatherCollaboratorInfos(List.of(request.getCreatedBy())).get(0);
		return new RecipientInfo(requester.email(), displayName(requester));
	}

	/**
	 * Why an envelope in the given status can be neither corrected nor amended, or empty if it is one that can be:
	 * out for signature, completed, or an amendment left in draft, which an update replaces.
	 */
	static Optional<String> reasonNotUpdatable(EDucStatusEnum status) {
		return switch (status) {
			case sent, delivered, completed, draft -> Optional.empty();
			case declined -> Optional.of("The eDUC cannot be updated because a signer declined to sign.");
			case voided -> Optional.of("The eDUC cannot be updated because it has been cancelled.");
			case correct -> Optional.of("The eDUC cannot be updated because it is currently being corrected.");
		};
	}

	private EDucStatusEnum statusOf(String envelopeId) {
		return docuSignClient.getEnvelopeStatus(envelopeId).status().getDucStatus();
	}

	private static List<String> envelopeIds(RequestInterface request) {
		return request.getEDucSignatureEnvelopeIds() == null ? List.of() : request.getEDucSignatureEnvelopeIds();
	}

	private void recordContentHashes(String requestId, RequestInterface request) {
		requestDao.setEDucContentHashes(requestId, computeEDucContentHash(request), computeNonCollaboratorHash(request));
	}

	/**
	 * Computes a stable hash of the request fields that determine the eDUC envelope content. This
	 * is recorded whenever the envelope is routed, corrected or amended, so that a later change to any of
	 * these fields can be detected (see {@link #getSignatureStatus} setting includesRequestChanges).
	 */
	static String computeEDucContentHash(RequestInterface request) {
		StringBuilder builder = nonCollaboratorContent(request);

		// Collaborators drive the envelope's recipient set, keyed by userId + change type. The
		// list order is significant because it determines the collaborator_N role assignment.
		List<AccessorChange> accessorChanges = request.getAccessorChanges();
		if (accessorChanges != null) {
			for (AccessorChange change : accessorChanges) {
				if (AccessType.GAIN_ACCESS.equals(change.getType())
						|| AccessType.RENEW_ACCESS.equals(change.getType())) {
					builder.append("accessor=").append(change.getUserId())
							.append(':').append(change.getType()).append('\n');
				}
			}
		}

		// Note, this string encoding will be 64 bytes long
		return DigestUtils.sha256Hex(builder.toString());
	}

	/**
	 * A stable hash of the fields {@link #computeEDucContentHash} covers apart from the collaborators. A completed eDUC
	 * may only be amended while this is unchanged.
	 */
	static String computeNonCollaboratorHash(RequestInterface request) {
		return DigestUtils.sha256Hex(nonCollaboratorContent(request).toString());
	}

	private static StringBuilder nonCollaboratorContent(RequestInterface request) {
		StringBuilder builder = new StringBuilder();
		builder.append("createdBy=").append(request.getCreatedBy()).append('\n');
		builder.append("institution=").append(request.getInstitution()).append('\n');

		PrincipalInvestigator pi = request.getPrincipalInvestigator();
		if (pi != null) {
			builder.append("pi.userId=").append(pi.getUserId()).append('\n');
			builder.append("pi.name=").append(pi.getName()).append('\n');
			builder.append("pi.email=").append(pi.getInstitutionalEmail()).append('\n');
		}

		SigningOfficial so = request.getSigningOfficial();
		if (so != null) {
			builder.append("so.name=").append(so.getName()).append('\n');
			builder.append("so.email=").append(so.getInstitutionalEmail()).append('\n');
		}
		return builder;
	}

	public EDucSignatureStatus getSignatureStatus(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can view signature status.");
		}

		String envelopeId = RequestUtils.currentEnvelopeId(request);
		if (envelopeId == null) {
			throw new IllegalArgumentException("This request does not have a routed DUC.");
		}

		EnvelopeStatusResult result = docuSignClient.getEnvelopeStatus(envelopeId);
		EDucSignatureStatus status = result.status();
		List<String> signerEmails = result.signerEmails();

		status.setDataAccessRequestId(requestId);
		// The routed document reflects the current request content only if the content hash
		// recorded at the last route/correct still matches the request's current content. A user
		// editing their request changes the content (but not the server-managed hash), which flips
		// this to false until the envelope is corrected.
		String storedHash = requestDao.getEDucContentHash(requestId);
		status.setIncludesRequestChanges(storedHash != null && storedHash.equals(computeEDucContentHash(request)));

		if (status.getSignerStatus() != null) {
			PrincipalInvestigator pi = request.getPrincipalInvestigator();
			for (int i = 0; i < status.getSignerStatus().size(); i++) {
				EDucSignerStatus signerStatus = status.getSignerStatus().get(i);
				String email = signerEmails.get(i);
				// The principal investigator is addressed at their institutional email, which need
				// not be a Synapse email alias, so take their user ID straight from the request.
				if (pi != null && Strings.CI.equals(email, pi.getInstitutionalEmail())) {
					signerStatus.setUserId(pi.getUserId());
				} else {
					PrincipalAlias principalAlias = principalAliasDao.findPrincipalWithAlias(email, AliasType.USER_EMAIL);
					if (principalAlias != null) {
						signerStatus.setUserId(principalAlias.getPrincipalId().toString());
					}
				}
			}
		}

		return status;
	}

	/**
	 * Cancels the request's current envelope, voiding it if it is out for signature. If it is an amendment, the
	 * request reverts to the envelope it amended.
	 */
	public void cancelSignature(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can cancel a signature.");
		}

		List<String> envelopeIds = envelopeIds(request);
		if (envelopeIds.isEmpty()) {
			throw new IllegalArgumentException("This request does not have a routed DUC.");
		}
		String envelopeId = envelopeIds.get(envelopeIds.size() - 1);
		List<String> remaining = new ArrayList<>(envelopeIds.subList(0, envelopeIds.size() - 1));

		// Releasing the request from its current envelope is what cancelling is for: for an amendment it reverts
		// to the completed eDUC beneath it, and otherwise it frees the requester to route a new envelope or to go
		// back to attaching a DUC by hand. It is recorded before DocuSign is asked to void anything, so that
		// neither a refusal nor an outage can leave them unable to abandon an envelope.
		request.setEDucSignatureEnvelopeIds(remaining.isEmpty() ? null : remaining);
		requestDao.update(request);
		if (!remaining.isEmpty()) {
			// The content hash is that of the cancelled amendment; the envelope reverted to has the one the amendment
			// replaced. The non-collaborator hash is unchanged, an amendment being only allowed while it is.
			requestDao.setEDucContentHashes(requestId, replacedContentHash(requestId, envelopeId),
					requestDao.getEDucNonCollaboratorHash(requestId));
		}

		voidQuietly(envelopeId);
	}

	/**
	 * The content hash the given amendment replaced, or null if it has no record, in which case the reverted-to
	 * envelope is not claimed to match the request.
	 */
	private String replacedContentHash(String requestId, String amendmentId) {
		for (EDucAmendment amendment : requestDao.getEDucAmendments(requestId)) {
			if (amendmentId.equals(amendment.getEnvelopeId())) {
				return amendment.getReplacedContentHash();
			}
		}
		return null;
	}

	/**
	 * Asks DocuSign to void an envelope, without letting a refusal reach the caller.
	 * <p>
	 * Only an envelope that is out for signature can be voided. A draft nobody was sent, and one that has
	 * reached a state no signer can act on — already voided, declined, completed — are each refused. None of
	 * them needs voiding: what the caller wanted was to stop using the envelope, and that is already
	 * recorded by the time this runs.
	 */
	private void voidQuietly(String envelopeId) {
		try {
			docuSignClient.voidEnvelope(envelopeId, "Cancelled by user.");
		} catch (RuntimeException e) {
			LOG.warn("Could not void the cancelled envelope " + envelopeId
					+ "; the request no longer references it.", e);
		}
	}

	public EDucFileHandleId getSignedDocumentFileHandle(UserInfo userInfo, String requestId) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(requestId, "requestId");

		RequestInterface request = requestDao.get(requestId);

		if (!AuthorizationUtils.isUserCreatorOrAdmin(userInfo, request.getCreatedBy())) {
			throw new UnauthorizedException("Only the request creator or an administrator can retrieve the signed document.");
		}

		String envelopeId = RequestUtils.currentEnvelopeId(request);
		if (envelopeId == null) {
			throw new IllegalArgumentException("This request does not have a routed DUC.");
		}

		byte[] pdfBytes = docuSignClient.getSignedDocument(envelopeId);

		try {
			S3FileHandle fileHandle = fileHandleManager.createFileFromByteArray(
					userInfo.getId().toString(), new Date(), pdfBytes,
					"eDUC_" + requestId + ".pdf", ContentType.create("application/pdf"), null);
			EDucFileHandleId result = new EDucFileHandleId();
			result.setFileHandleId(fileHandle.getId());
			return result;
		} catch (IOException e) {
			throw new IllegalStateException("Failed to upload signed document.", e);
		}
	}

	List<String> buildCollaboratorUserIds(RequestInterface request) {
		PrincipalInvestigator pi = request.getPrincipalInvestigator();
		ValidateArgument.required(pi, "principalInvestigator");
		String piUserId = pi.getUserId();

		LinkedHashSet<String> collaboratorIds = new LinkedHashSet<>();

		collaboratorIds.add(request.getCreatedBy());

		List<AccessorChange> accessorChanges = request.getAccessorChanges();
		if (accessorChanges != null) {
			for (AccessorChange change : accessorChanges) {
				if (AccessType.GAIN_ACCESS.equals(change.getType())
						|| AccessType.RENEW_ACCESS.equals(change.getType())) {
					collaboratorIds.add(change.getUserId());
				}
			}
		}

		collaboratorIds.remove(piUserId);

		return new ArrayList<>(collaboratorIds);
	}

	// A collaborator's looked-up data, gathered once and reused for both the recipient identity
	// and the tab values. email and userName are always present; fullName may be null when the
	// user's profile has no first or last name.
	private record CollaboratorInfo(String userId, String email, String userName, String fullName) {}

	/**
	 * Assigns each collaborator a numbered collaborator role.
	 * <p>
	 * A collaborator already on the envelope keeps the role they were routed with, and the role of
	 * someone who has already signed is never given to anyone else. Without this, roles were assigned
	 * by position in the accessor list, so removing or reordering an accessor shifted everyone after
	 * them onto a different role: a signature could end up attributed to the wrong person, and a
	 * collaborator whose role was occupied by a completed signer would never be asked to sign at all.
	 * Remaining collaborators take the lowest roles still free, so routing a request for the first
	 * time (no existing recipients) assigns them in order from collaborator_1.
	 * 
	 * @return a map whose key is the role name (the key to a signer in an envelope) and whose value is
	 * the info about the collaborator assigned to that role (Synapse ID, email, etc.)
	 */
	private Map<String, CollaboratorInfo> assignCollaboratorRoles(List<CollaboratorInfo> collaborators,
			List<EnvelopeRecipient> existingRecipients) {
		Map<String, CollaboratorInfo> unassigned = new LinkedHashMap<>();
		for (CollaboratorInfo collaborator : collaborators) {
			unassigned.put(collaborator.userId(), collaborator);
		}

		Map<String, CollaboratorInfo> byRole = new LinkedHashMap<>();
		Set<String> unavailableRoles = new HashSet<>();
		for (EnvelopeRecipient recipient : existingRecipients) {
			if (!EDucTemplateRoles.isCollaborator(recipient.roleName())) {
				continue;
			}
			// An unrecognized address (the user may have changed it since the envelope was routed)
			// leaves the role free: whoever ends up with it is sent a new invitation, which is
			// preferable to attributing the role to the wrong person.
			CollaboratorInfo occupant = unassigned.remove(resolveUserId(recipient.email()));
			if (occupant != null) {
				byRole.put(recipient.roleName(), occupant);
				unavailableRoles.add(recipient.roleName());
			} else if (recipient.completed()) {
				// Signed by someone who is no longer a collaborator. The signature stands (DocuSign
				// does not allow removing it) so the role is retired rather than reused.
				unavailableRoles.add(recipient.roleName());
			}
		}

		int nextIndex = 1;
		for (CollaboratorInfo collaborator : unassigned.values()) {
			while (unavailableRoles.contains(EDucTemplateRoles.collaborator(nextIndex))) {
				nextIndex++;
			}
			String role = EDucTemplateRoles.collaborator(nextIndex);
			byRole.put(role, collaborator);
			unavailableRoles.add(role);
		}
		return byRole;
	}

	// The Synapse user an envelope recipient's address belongs to, or null if it belongs to none.
	private String resolveUserId(String email) {
		if (StringUtils.isBlank(email)) {
			return null;
		}
		PrincipalAlias alias = principalAliasDao.findPrincipalWithAlias(email, AliasType.USER_EMAIL);
		return alias == null ? null : alias.getPrincipalId().toString();
	}

	private List<CollaboratorInfo> gatherCollaboratorInfos(List<String> collaboratorUserIds) {
		List<CollaboratorInfo> collaborators = new ArrayList<>(collaboratorUserIds.size());
		for (String collabUserId : collaboratorUserIds) {
			long principalId = Long.parseLong(collabUserId);
			String email = notificationEmailDao.getNotificationEmailForPrincipal(principalId);
			String userName = principalAliasDao.getUserName(principalId);
			UserProfile profile = userProfileDao.get(collabUserId);
			String fullName = buildFullName(profile.getFirstName(), profile.getLastName());
			collaborators.add(new CollaboratorInfo(collabUserId, email, userName, fullName));
		}
		return collaborators;
	}

	/**
	 * Builds the map from DocuSign role name to the recipient's email and name. Every role must
	 * have both before the envelope can be sent. The signing official's and principal
	 * investigator's institutional emails and names come from the request (their presence is
	 * validated in {@link #createDraftEDuc}). A collaborator is addressed at their Synapse
	 * notification email, and their name comes from their user profile (first and/or last name)
	 * when available, otherwise their Synapse user name, which every user is guaranteed to have.
	 */
	private Map<String, RecipientInfo> buildRecipients(RequestInterface request,
			Map<String, CollaboratorInfo> collaboratorsByRole) {
		Map<String, RecipientInfo> recipients = new LinkedHashMap<>();

		PrincipalInvestigator pi = request.getPrincipalInvestigator();
		recipients.put(EDucTemplateRoles.PRINCIPAL_INVESTIGATOR,
				new RecipientInfo(pi.getInstitutionalEmail(), pi.getName()));

		SigningOfficial so = request.getSigningOfficial();
		recipients.put(EDucTemplateRoles.SIGNING_OFFICIAL,
				new RecipientInfo(so.getInstitutionalEmail(), so.getName()));

		recipients.putAll(collaboratorRecipients(collaboratorsByRole));
		return recipients;
	}

	private static Map<String, RecipientInfo> collaboratorRecipients(Map<String, CollaboratorInfo> collaboratorsByRole) {
		Map<String, RecipientInfo> recipients = new LinkedHashMap<>();
		for (Map.Entry<String, CollaboratorInfo> entry : collaboratorsByRole.entrySet()) {
			CollaboratorInfo collaborator = entry.getValue();
			recipients.put(entry.getKey(), new RecipientInfo(collaborator.email(), displayName(collaborator)));
		}
		return recipients;
	}

	// A user's profile name when they have one, otherwise the user name every user is guaranteed to have
	private static String displayName(CollaboratorInfo collaborator) {
		return StringUtils.isBlank(collaborator.fullName()) ? collaborator.userName() : collaborator.fullName();
	}

	private Map<RoleLabelKey, String> buildTabValues(RequestInterface request,
			Map<String, CollaboratorInfo> collaboratorsByRole) {
		Map<RoleLabelKey, String> tabValues = new LinkedHashMap<>();

		String signingOfficialRole = EDucTemplateRoles.SIGNING_OFFICIAL;
		SigningOfficial so = request.getSigningOfficial();
		addIfPresent(tabValues, signingOfficialRole, EDucTemplateRoles.nameTab(signingOfficialRole), so.getName());
		addIfPresent(tabValues, signingOfficialRole, EDucTemplateRoles.emailTab(signingOfficialRole),
				so.getInstitutionalEmail());
		addIfPresent(tabValues, signingOfficialRole, EDucTemplateRoles.institutionTab(signingOfficialRole),
				request.getInstitution());

		String piRole = EDucTemplateRoles.PRINCIPAL_INVESTIGATOR;
		PrincipalInvestigator pi = request.getPrincipalInvestigator();
		addIfPresent(tabValues, piRole, EDucTemplateRoles.nameTab(piRole), pi.getName());
		addIfPresent(tabValues, piRole, EDucTemplateRoles.emailTab(piRole), pi.getInstitutionalEmail());

		String piUserName = principalAliasDao.getUserName(Long.parseLong(pi.getUserId()));
		addIfPresent(tabValues, piRole, EDucTemplateRoles.userNameTab(piRole), piUserName);

		tabValues.putAll(collaboratorTabValues(collaboratorsByRole));
		return tabValues;
	}

	private static Map<RoleLabelKey, String> collaboratorTabValues(Map<String, CollaboratorInfo> collaboratorsByRole) {
		Map<RoleLabelKey, String> tabValues = new LinkedHashMap<>();
		for (Map.Entry<String, CollaboratorInfo> entry : collaboratorsByRole.entrySet()) {
			String role = entry.getKey();
			CollaboratorInfo collaborator = entry.getValue();
			addIfPresent(tabValues, role, EDucTemplateRoles.userNameTab(role), collaborator.userName());
			addIfPresent(tabValues, role, EDucTemplateRoles.nameTab(role), collaborator.fullName());
		}
		return tabValues;
	}

	private static void addIfPresent(Map<RoleLabelKey, String> tabValues, String roleName,
			String tabLabel, String value) {
		if (StringUtils.isNotEmpty(value)) {
			tabValues.put(new RoleLabelKey(roleName, tabLabel), value);
		}
	}

	static String buildFullName(String firstName, String lastName) {
		if (firstName == null && lastName == null) {
			return null;
		}
		if (firstName == null) {
			return lastName;
		}
		if (lastName == null) {
			return firstName;
		}
		return firstName + " " + lastName;
	}
}
