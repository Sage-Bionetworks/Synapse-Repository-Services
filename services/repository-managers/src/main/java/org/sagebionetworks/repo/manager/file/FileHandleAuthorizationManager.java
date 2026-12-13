package org.sagebionetworks.repo.manager.file;

import java.util.Collection;

import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.dbo.file.FileHandleDao;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.web.NotFoundException;

public interface FileHandleAuthorizationManager {

	/**
	 * Is the user an admin or the creator of the given FileHandle, and does it not require entity authorization?
	 * 
	 * @return whether access is granted and, if not, a String giving the reason why
	 * @throws NotFoundException If the file handle does not exist.
	 */
	AuthorizationStatus canAccessRawFileHandleById(UserInfo userInfo, String fileHandleId) throws NotFoundException;

	/**
	 * Is the user an admin or the creator of every one of the given FileHandles, none of which requires entity
	 * authorization? The file handles are looked up in a single batch.
	 * 
	 * @return Authorized when the collection is empty; otherwise a single status whose denial names
	 *         every file handle the user did not create, or else every one that requires entity authorization.
	 * @throws NotFoundException If any of the file handles does not exist, including for admins.
	 */
	AuthorizationStatus canAccessRawFileHandlesByIds(UserInfo userInfo, Collection<String> fileHandleIds)
			throws NotFoundException;

	/**
	 * Is the user an admin or the creator of every one of the given, already loaded, FileHandles, none of which
	 * requires entity authorization ({@link FileHandleDao#getFileHandleIdsRequiringEntityAuthorization(java.util.List)})?
	 * 
	 * @return Authorized when the collection is empty; otherwise a single status whose denial names
	 *         every file handle the user did not create, or else every one that requires entity authorization.
	 */
	AuthorizationStatus canAccessRawFileHandles(UserInfo userInfo, Collection<FileHandle> fileHandles);

	/**
	 * Can the user make the given FileHandle the data file of the given FileEntity? The user must be an admin or the
	 * creator of the FileHandle. A FileHandle that requires entity authorization must also not be the data file of
	 * another entity, through it or another FileHandle on the same bucket and key, so that one entity serves it.
	 * 
	 * @param entityId the FileEntity, or null for one being created
	 * @throws NotFoundException If the file handle does not exist.
	 */
	AuthorizationStatus canAccessRawFileHandleAsDataFile(UserInfo userInfo, String fileHandleId, String entityId)
			throws NotFoundException;
}
