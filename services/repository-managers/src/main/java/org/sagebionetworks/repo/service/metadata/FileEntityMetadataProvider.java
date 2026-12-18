package org.sagebionetworks.repo.service.metadata;

import java.util.List;

import org.sagebionetworks.StackConfiguration;
import org.sagebionetworks.repo.manager.file.FileEventUtils;
import org.sagebionetworks.repo.manager.limits.ProjectStorageLimitsManager;
import org.sagebionetworks.repo.manager.sts.StsManager;
import org.sagebionetworks.repo.model.DatastoreException;
import org.sagebionetworks.repo.model.EntityHeader;
import org.sagebionetworks.repo.model.FileEntity;
import org.sagebionetworks.repo.model.InvalidModelException;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.dbo.dao.NodeUtils;
import org.sagebionetworks.repo.model.dbo.file.FileHandleDao;
import org.sagebionetworks.repo.model.file.FileEvent;
import org.sagebionetworks.repo.model.file.FileEventType;
import org.sagebionetworks.repo.model.file.FileHandleAssociateType;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.model.message.TransactionalMessenger;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class FileEntityMetadataProvider implements EntityValidator<FileEntity>, TypeSpecificCreateProvider<FileEntity>,
		TypeSpecificUpdateProvider<FileEntity> {

	private static final String FILE_NAME_OVERRIDE_DEPRECATED_REASON = "fileNameOverride field is deprecated and should not be set.";

	@Autowired
	private StsManager stsManager;
	@Autowired
	private TransactionalMessenger messenger;
	@Autowired
	private StackConfiguration configuration;
	@Autowired
	private ProjectStorageLimitsManager storageLimitsManager;
	@Autowired
	private FileHandleDao fileDao;
	
	@Override
	public void validateEntity(FileEntity entity, EntityEvent event)
			throws InvalidModelException, NotFoundException, DatastoreException, UnauthorizedException {
		if (EventType.CREATE == event.getType() || EventType.UPDATE == event.getType()) {
			// This is for PLFM-1754.
			if (entity.getDataFileHandleId() == null) {
				throw new IllegalArgumentException("FileEntity.dataFileHandleId cannot be null");
			}
			// PLFM-4108 - deprecate fileNameOverride
			if (entity.getFileNameOverride() != null) {
				throw new IllegalArgumentException(FILE_NAME_OVERRIDE_DEPRECATED_REASON);
			}
			
			validateProjectStorageLocationUsageLimit(entity, event.getNewParentPath());
			
			// Note: Parent ID is validated as non-null by AllTypesValidatorImpl.
			stsManager.validateCanAddFile(event.getUserInfo(), entity.getDataFileHandleId(), entity.getParentId());
		}
	}
	
	void validateProjectStorageLocationUsageLimit(FileEntity entity, List<EntityHeader> newParentPath) {
		Long newFileHandleId = KeyFactory.stringToKey(entity.getDataFileHandleId());
				
		fileDao.getStorageLocationId(newFileHandleId).ifPresent(storageLocationId -> {
			String targetProjectId = NodeUtils.getProjectIdFromEntityPath(newParentPath);
			storageLimitsManager.verifyProjectStorageLocationUsageUnderLimit(targetProjectId, storageLocationId);
		});
	}

	@Override
	public void entityCreated(UserInfo userInfo, FileEntity entity) {
		sendFileUploadEvent(userInfo, entity);
	}

	@Override
	public void entityUpdated(UserInfo userInfo, FileEntity entity, boolean wasNewVersionCreated) {
		// A new file handle is attached only if a new version was created
		if (wasNewVersionCreated) {
			sendFileUploadEvent(userInfo, entity);
		}
	}

	private void sendFileUploadEvent(UserInfo userInfo, FileEntity entity) {
		FileEvent fileEvent = FileEventUtils.buildFileEvent(FileEventType.FILE_UPLOAD, userInfo, entity.getDataFileHandleId(), null,
				entity.getId(), FileHandleAssociateType.FileEntity, configuration.getStack(), configuration.getStackInstance());
		messenger.publishMessageAfterCommit(fileEvent);
	}
}
