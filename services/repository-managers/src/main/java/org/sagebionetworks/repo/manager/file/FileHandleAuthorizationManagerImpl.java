package org.sagebionetworks.repo.manager.file;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.dbo.file.FileHandleDao;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class FileHandleAuthorizationManagerImpl implements FileHandleAuthorizationManager {

	static final String REQUIRES_ENTITY_AUTHORIZATION_TEMPLATE = "The storage of the file handles %s requires entity authorization, so they can only be the data file of one FileEntity.";
	static final String DATA_FILE_OF_ANOTHER_ENTITY_TEMPLATE = "The storage of the file handle %s requires entity authorization, and its file is already the data file of another entity.";

	private final FileHandleDao fileHandleDao;

	@Autowired
	public FileHandleAuthorizationManagerImpl(FileHandleDao fileHandleDao) {
		super();
		this.fileHandleDao = fileHandleDao;
	}

	@Override
	public AuthorizationStatus canAccessRawFileHandleById(UserInfo userInfo, String fileHandleId)
			throws NotFoundException {
		ValidateArgument.required(fileHandleId, "fileHandleId");
		return canAccessRawFileHandlesByIds(userInfo, List.of(fileHandleId));
	}

	@Override
	public AuthorizationStatus canAccessRawFileHandlesByIds(UserInfo userInfo, Collection<String> fileHandleIds)
			throws NotFoundException {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(fileHandleIds, "fileHandleIds");
		if (fileHandleIds.isEmpty()) {
			return AuthorizationStatus.authorized();
		}
		// Existence is checked for admins too, so a missing file is never accepted.
		Map<String, FileHandle> handles = fileHandleDao.getFileHandlesOrThrow(fileHandleIds);
		return canAccessRawFileHandles(userInfo, fileHandleIds.stream().distinct().map(handles::get).toList());
	}

	@Override
	public AuthorizationStatus canAccessRawFileHandles(UserInfo userInfo, Collection<FileHandle> fileHandles) {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(fileHandles, "fileHandles");
		AuthorizationStatus creatorOrAdmin = canAccessAsCreatorOrAdmin(userInfo, fileHandles);
		if (!creatorOrAdmin.isAuthorized() || fileHandles.isEmpty()) {
			return creatorOrAdmin;
		}
		Set<String> requiringEntityAuthorization = fileHandleDao
				.getFileHandleIdsRequiringEntityAuthorization(fileHandles.stream().map(FileHandle::getId).distinct().toList());
		if (requiringEntityAuthorization.isEmpty()) {
			return AuthorizationStatus.authorized();
		}
		return AuthorizationStatus.accessDenied(String.format(REQUIRES_ENTITY_AUTHORIZATION_TEMPLATE,
				String.join(", ", new TreeSet<>(requiringEntityAuthorization))));
	}

	@Override
	public AuthorizationStatus canAccessRawFileHandleAsDataFile(UserInfo userInfo, String fileHandleId, String entityId)
			throws NotFoundException {
		ValidateArgument.required(userInfo, "userInfo");
		ValidateArgument.required(fileHandleId, "fileHandleId");
		AuthorizationStatus creatorOrAdmin = canAccessAsCreatorOrAdmin(userInfo, List.of(fileHandleDao.get(fileHandleId)));
		if (!creatorOrAdmin.isAuthorized()
				|| fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of(fileHandleId)).isEmpty()) {
			return creatorOrAdmin;
		}
		if (fileHandleDao.isDataFileOfAnotherEntity(fileHandleId, entityId == null ? null : KeyFactory.stringToKey(entityId))) {
			return AuthorizationStatus.accessDenied(String.format(DATA_FILE_OF_ANOTHER_ENTITY_TEMPLATE, fileHandleId));
		}
		return creatorOrAdmin;
	}

	private static AuthorizationStatus canAccessAsCreatorOrAdmin(UserInfo userInfo, Collection<FileHandle> fileHandles) {
		List<String> denied = fileHandles.stream()
				.filter(handle -> !AuthorizationUtils.isUserCreatorOrAdmin(userInfo, handle.getCreatedBy()))
				.map(FileHandle::getId).distinct().toList();
		if (denied.isEmpty()) {
			return AuthorizationStatus.authorized();
		}
		return AuthorizationStatus.accessDenied(String.format(AuthorizationUtils.FILE_HANDLE_UNAUTHORIZED_TEMPLATE,
				String.join(", ", denied), userInfo.getId().toString()));
	}

}
