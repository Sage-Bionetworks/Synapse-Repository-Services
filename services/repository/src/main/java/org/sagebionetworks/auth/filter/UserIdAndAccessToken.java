package org.sagebionetworks.auth.filter;

public class UserIdAndAccessToken {
	private String userId;
	private String accessToken;
	// the user acting as userId (read-only impersonation), or null
	private String impersonatingUserId;
	public UserIdAndAccessToken(String userId, String accessToken) {
		this(userId, accessToken, null);
	}
	public UserIdAndAccessToken(String userId, String accessToken, String impersonatingUserId) {
		super();
		this.userId = userId;
		this.accessToken = accessToken;
		this.impersonatingUserId = impersonatingUserId;
	}
	public String getImpersonatingUserId() {
		return impersonatingUserId;
	}
	public String getUserId() {
		return userId;
	}
	public void setUserId(String userId) {
		this.userId = userId;
	}
	public String getAccessToken() {
		return accessToken;
	}
	public void setAccessToken(String accessToken) {
		this.accessToken = accessToken;
	}
	@Override
	public int hashCode() {
		final int prime = 31;
		int result = 1;
		result = prime * result + ((accessToken == null) ? 0 : accessToken.hashCode());
		result = prime * result + ((userId == null) ? 0 : userId.hashCode());
		result = prime * result + ((impersonatingUserId == null) ? 0 : impersonatingUserId.hashCode());
		return result;
	}
	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		UserIdAndAccessToken other = (UserIdAndAccessToken) obj;
		if (accessToken == null) {
			if (other.accessToken != null)
				return false;
		} else if (!accessToken.equals(other.accessToken))
			return false;
		if (userId == null) {
			if (other.userId != null)
				return false;
		} else if (!userId.equals(other.userId))
			return false;
		if (impersonatingUserId == null) {
			if (other.impersonatingUserId != null)
				return false;
		} else if (!impersonatingUserId.equals(other.impersonatingUserId))
			return false;
		return true;
	}
	
	

}
