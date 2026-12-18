package org.sagebionetworks.repo.manager.file.preview;

import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.sagebionetworks.repo.model.BucketAndKey;
import org.sagebionetworks.repo.model.DatastoreException;
import org.sagebionetworks.repo.model.backup.FileHandleBackup;
import org.sagebionetworks.repo.model.dao.FileHandleMetadataType;
import org.sagebionetworks.repo.model.dbo.file.FileHandleDao;
import org.sagebionetworks.repo.model.dbo.persistence.DBOFileHandle;
import org.sagebionetworks.repo.model.file.CloudProviderFileHandleInterface;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.file.FileHandleResults;
import org.sagebionetworks.repo.model.file.FileHandleStatus;
import org.sagebionetworks.repo.web.NotFoundException;

import com.google.common.collect.Maps;

/**
 * A simple stub implementation of the FileMetadataDao.
 * 
 * @author jmhill
 *
 */
public class StubFileMetadataDao implements FileHandleDao {

	Map<String, FileHandle> map = new HashMap<String, FileHandle>();
	Map<String, FileHandleBackup> backupMap = new HashMap<String, FileHandleBackup>();

	@Override
	public void setPreviewId(String fileId, String previewId)
			throws DatastoreException, NotFoundException {
		// Get the file form the mad
		CloudProviderFileHandleInterface metadata = (CloudProviderFileHandleInterface) map.get(fileId);
		if(metadata == null) throw new NotFoundException("");
		metadata.setPreviewId(previewId);
	}

	@Override
	public FileHandle get(String id) throws DatastoreException,
			NotFoundException {
		FileHandle metadata = map.get(id);
		if(metadata == null) throw new NotFoundException("");
		return metadata;
	}

	@Override
	public void delete(String id) {
		map.remove(id);
	}

	@Override
	public boolean doesExist(String id) {
		return map.keySet().contains(id);
	}

	@Override
	public String getHandleCreator(String fileHandleId)
			throws NotFoundException {
		return map.get(fileHandleId).getCreatedBy();
	}

	@Override
	public Optional<String> getPreviewFileHandleId(String handleId) throws NotFoundException {
		String previewId = ((CloudProviderFileHandleInterface)map.get(handleId)).getPreviewId();
		
 		return Optional.of(previewId);
	}

	@Override
	public FileHandleResults getAllFileHandles(Iterable<String> ids,
			boolean includePreviews) {
		throw new UnsupportedOperationException("Not supported");
	}

	@Override
	public long getNumberOfReferencesToFile(FileHandleMetadataType metadataType, String bucketName, String key) {
		// TODO Auto-generated method stub
		return 0;
	}
	@Override
	public long getCount() throws DatastoreException {
		// TODO Auto-generated method stub
		return 0;
	}
	
	@Override
	public long getMaxId() throws DatastoreException {
		return map.size();
	}

	@Override
	public Map<String, FileHandle> getAllFileHandlesBatch(Iterable<String> fileHandleIds) {
		Map<String, FileHandle> result = Maps.newHashMap();
		for (String fileHandleId : fileHandleIds) {
			result.put(fileHandleId, map.get(fileHandleId));
		}
		return result;
	}

	@Override
	public Map<String, FileHandle> getFileHandlesOrThrow(Collection<String> ids) throws NotFoundException {
		Map<String, FileHandle> result = Maps.newHashMap();
		for (String id : ids) {
			result.put(id, get(id));
		}
		return result;
	}

	@Override
	public Set<String> getFileHandleIdsCreatedByUserNotRequiringEntityAuthorization(Long createdById,
			List<String> fileHandleIds) {
		throw new UnsupportedOperationException();
	}

	@Override
	public Set<String> getFileHandleIdsRequiringEntityAuthorization(List<String> fileHandleIds) {
		throw new UnsupportedOperationException();
	}

	@Override
	public boolean isDataFileOfAnotherEntity(String fileHandleId, Long entityId) {
		throw new UnsupportedOperationException();
	}

	@Override
	public Map<String, String> getFileHandlePreviewIds(List<String> fileHandlePreviewIds) {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public void createBatch(List<FileHandle> toCreate) {
		// TODO Auto-generated method stub
		
	}
	
	@Override
	public void createBatchDbo(List<DBOFileHandle> dbos) {
		// TODO Auto-generated method stub
		
	}

	@Override
	public FileHandle createFile(FileHandle metadata) {
		// Create the metadata
		String id = ""+map.size()+1;
		metadata.setId(id);
		metadata.setCreatedOn(new Date());
		map.put(id, metadata);
		return metadata;
	}
	
	@Override
	public boolean isMatchingMD5(String sourceFileHandleId, String targetFileHandleId) {
		// TODO Auto-generated method stub
		return false;
	}

	@Override
	public void truncateTable() {
		// TODO Auto-generated method stub
		
	}

	@Override
	public List<Long> updateStatusForBatch(List<Long> ids, FileHandleStatus newStatus, FileHandleStatus currentStatus,
			int updatedOnBeforeDays) {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public List<FileHandle> getFileHandlesBatchByStatus(List<Long> ids, FileHandleStatus status) {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public List<DBOFileHandle> getDBOFileHandlesBatch(List<Long> ids, int updatedOnBeforeDays) {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public int getAvailableOrEarlyUnlinkedFileHandlesCount(String bucketName, String key, Instant modifiedAfter) {
		// TODO Auto-generated method stub
		return 0;
	}
	
	@Override
	public List<String> getUnlinkedKeysForBucket(String bucketName, Instant modifiedBefore, int limit) {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public boolean hasStatusBatch(List<Long> ids, FileHandleStatus status) {
		// TODO Auto-generated method stub
		return false;
	}
	
	@Override
	public int updateStatusByBucketAndKey(String bucket, String key, FileHandleStatus newStatus, FileHandleStatus currentStatus,
			Instant modifiedBefore) {
		// TODO Auto-generated method stub
		return 0;
	}
	
	@Override
	public Set<Long> clearPreviewByKeyAndStatus(String bucketName, String key, FileHandleStatus status) {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public Set<Long> getReferencedPreviews(Set<Long> previewIds) {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public Set<BucketAndKey> getBucketAndKeyBatch(Set<Long> ids) {
		// TODO Auto-generated method stub
		return null;
	}
	
	@Override
	public void deleteBatch(Set<Long> ids) {
		// TODO Auto-generated method stub
		
	}
	
	@Override
	public void deleteUnavailableByBucketAndKey(String bucketName, String key) {
		// TODO Auto-generated method stub
		
	}
	
	@Override
	public Long getContentSizeByKey(String bucketName, String key) {
		// TODO Auto-generated method stub
		return null;
	}

	@Override
	public Optional<Long> getStorageLocationId(Long fileHandleId) {
		// TODO Auto-generated method stub
		return Optional.empty();
	}
}
