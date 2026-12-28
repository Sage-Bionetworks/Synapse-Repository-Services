package org.sagebionetworks.grid.workers.message;

import java.util.Objects;

import org.json.JSONObject;
import org.sagebionetworks.repo.model.grid.EventContext;

/**
 * Message from a server-side replica to the hub to register a patch it has
 * already uploaded to the grid patch bucket. The body is
 * <code>{"key": "&lt;S3 key&gt;"}</code>.
 */
public class NewPatchFileRegistrationMessage implements RequestDataMessage {

	private final Integer requestId;
	private final EventContext context;
	private final String s3Key;

	public NewPatchFileRegistrationMessage(EventContext context, Integer id, JSONObject body) {
		this.requestId = id;
		this.context = context;
		this.s3Key = body.getString("key");
	}

	/**
	 * Request ID provided by the client making this request.
	 * 
	 * @return
	 */
	public Integer getRequestId() {
		return requestId;
	}

	public EventContext getContext() {
		return context;
	}

	/**
	 * The S3 key of the uploaded patch.
	 * 
	 * @return
	 */
	public String getS3Key() {
		return s3Key;
	}

	@Override
	public int hashCode() {
		return Objects.hash(context, requestId, s3Key);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		NewPatchFileRegistrationMessage other = (NewPatchFileRegistrationMessage) obj;
		return Objects.equals(context, other.context) && Objects.equals(requestId, other.requestId)
				&& Objects.equals(s3Key, other.s3Key);
	}

	@Override
	public String toString() {
		return "NewPatchFileRegistrationMessage [requestId=" + requestId + ", context=" + context + ", s3Key=" + s3Key
				+ "]";
	}

}
