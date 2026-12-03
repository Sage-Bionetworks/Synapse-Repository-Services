package org.sagebionetworks.repo.service.dataaccess;

import org.sagebionetworks.repo.model.AccessApproval;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestList;
import org.sagebionetworks.repo.model.dataaccess.AccessRequestListRequest;
import org.sagebionetworks.repo.model.RestrictionInformationBatchRequest;
import org.sagebionetworks.repo.model.RestrictionInformationBatchResponse;
import org.sagebionetworks.repo.model.RestrictionInformationRequest;
import org.sagebionetworks.repo.model.RestrictionInformationResponse;
import org.sagebionetworks.repo.model.dataaccess.AccessRequirementStatus;
import org.sagebionetworks.repo.model.dataaccess.CreateSubmissionRequest;
import org.sagebionetworks.repo.model.dataaccess.OpenSubmissionPage;
import org.sagebionetworks.repo.model.dataaccess.RequestInterface;
import org.sagebionetworks.repo.model.dataaccess.ResearchProject;
import org.sagebionetworks.repo.model.dataaccess.Submission;
import org.sagebionetworks.repo.model.dataaccess.SubmissionInfoPage;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfoPage;
import org.sagebionetworks.repo.model.dataaccess.schema.PublicSubmissionInfoPageRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionInfoPageRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionPage;
import org.sagebionetworks.repo.model.dataaccess.SubmissionPageRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionSearchResponse;
import org.sagebionetworks.repo.model.dataaccess.SubmissionStateChangeRequest;
import org.sagebionetworks.repo.model.dataaccess.SubmissionStatus;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchRequest;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchResponse;
import org.sagebionetworks.repo.model.dataaccess.UserSubmissionSearchResult;

public interface DataAccessService {

	ResearchProject createOrUpdate(Long userId, ResearchProject toCreate);

	ResearchProject getUserOwnResearchProjectForUpdate(Long userId, String accessRequirementId);

	RequestInterface createOrUpdate(Long userId, RequestInterface toCreateOrUpdate);

	RequestInterface getRequestForUpdate(Long userId, String requirementId);

	SubmissionStatus submit(Long userId, CreateSubmissionRequest request);

	SubmissionStatus cancel(Long userId, String submissionId);

	Submission updateState(Long userId, SubmissionStateChangeRequest request);

	SubmissionPage listSubmissions(Long userId, SubmissionPageRequest request);

	void deleteSubmission(Long userId, String submissionId);

	SubmissionInfoPage listInfoForApprovedSubmissions(Long userId, SubmissionInfoPageRequest request);

	PublicSubmissionInfoPage listPublicSubmissionInfo(PublicSubmissionInfoPageRequest request);

	AccessRequirementStatus getAccessRequirementStatus(Long userId, String requirementId);

	RestrictionInformationResponse getRestrictionInformation(Long userId, RestrictionInformationRequest request);

	RestrictionInformationBatchResponse getRestrictionInformationBatch(Long userId, RestrictionInformationBatchRequest request);
	
	OpenSubmissionPage getOpenSubmissions(Long userId, String nextPageToken);

	SubmissionSearchResponse searchSubmissions(Long userId, SubmissionSearchRequest request);

	Submission getSubmission(Long userId, String submissionId);

	Submission getSubmissionForThread(Long userId, String threadId);

	AccessApproval getUserAccessApproval(Long userId, String submissionId);

	UserSubmissionSearchResponse searchUserSubmissions(Long userId, UserSubmissionSearchRequest request);

	AccessRequestList listUserRequests(Long userId, AccessRequestListRequest request);

}
