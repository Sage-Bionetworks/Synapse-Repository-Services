package org.sagebionetworks.repo.manager.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.sagebionetworks.repo.model.AuthorizationConstants.DEFAULT_REALM_ID;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.AuthorizationUtils;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.dbo.file.FileHandleDao;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.web.NotFoundException;

@ExtendWith(MockitoExtension.class)
public class FileHandleAuthorizationManagerImplTest {

	@Mock
	private FileHandleDao fileHandleDao;

	@InjectMocks
	private FileHandleAuthorizationManagerImpl manager;

	private UserInfo userInfo;
	private UserInfo adminUser;
	private FileHandle owned;
	private FileHandle notOwnedOne;
	private FileHandle notOwnedTwo;

	@BeforeEach
	public void before() {
		userInfo = new UserInfo(false, 123L, DEFAULT_REALM_ID);
		adminUser = new UserInfo(true, 455L, DEFAULT_REALM_ID);
		owned = handle("1", "123");
		notOwnedOne = handle("2", "999");
		notOwnedTwo = handle("3", "999");
	}

	private static FileHandle handle(String id, String createdBy) {
		FileHandle handle = new S3FileHandle();
		handle.setId(id);
		handle.setCreatedBy(createdBy);
		return handle;
	}

	private String denied(String ids) {
		return String.format(AuthorizationUtils.FILE_HANDLE_UNAUTHORIZED_TEMPLATE, ids, userInfo.getId().toString());
	}

	@Test
	public void testCanAccessRawFileHandleByIdWithCreator() {
		when(fileHandleDao.getFileHandlesOrThrow(List.of("1"))).thenReturn(Map.of("1", owned));
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of());
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleById(userInfo, "1");
		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanAccessRawFileHandleByIdWithNonCreator() {
		when(fileHandleDao.getFileHandlesOrThrow(List.of("2"))).thenReturn(Map.of("2", notOwnedOne));
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleById(userInfo, "2");
		assertEquals(AuthorizationStatus.accessDenied(
				"Only the creator of a FileHandle can access it directly by its ID.  FileHandleId = '2', UserId = '123'"), status);
	}

	@Test
	public void testCanAccessRawFileHandleByIdWithAdmin() {
		when(fileHandleDao.getFileHandlesOrThrow(List.of("2"))).thenReturn(Map.of("2", notOwnedOne));
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("2"))).thenReturn(Set.of());
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleById(adminUser, "2");
		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanAccessRawFileHandleByIdWithAdminAndMissingFile() {
		when(fileHandleDao.getFileHandlesOrThrow(List.of("2")))
				.thenThrow(new NotFoundException("The FileHandle does not exist: 2"));
		String message = assertThrows(NotFoundException.class, () -> {
			// call under test
			manager.canAccessRawFileHandleById(adminUser, "2");
		}).getMessage();
		assertEquals("The FileHandle does not exist: 2", message);
	}

	@Test
	public void testCanAccessRawFileHandlesByIdsWithEmpty() {
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandlesByIds(userInfo, Collections.emptyList());
		assertEquals(AuthorizationStatus.authorized(), status);
		verifyNoInteractions(fileHandleDao);
	}

	@Test
	public void testCanAccessRawFileHandlesByIdsWithMultipleDenied() {
		List<String> ids = List.of("3", "1", "2", "3");
		when(fileHandleDao.getFileHandlesOrThrow(ids))
				.thenReturn(Map.of("1", owned, "2", notOwnedOne, "3", notOwnedTwo));
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandlesByIds(userInfo, ids);
		assertEquals(AuthorizationStatus.accessDenied(denied("3, 2")), status);
		verify(fileHandleDao).getFileHandlesOrThrow(ids);
	}

	@Test
	public void testCanAccessRawFileHandlesWithOwned() {
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of());
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandles(userInfo, List.of(owned));
		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanAccessRawFileHandlesWithCreatorAndStorageRequiringEntityAuthorization() {
		FileHandle ownedTwo = handle("4", "123");
		FileHandle ownedThree = handle("5", "123");
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("5", "1", "4"))).thenReturn(Set.of("5", "4"));
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandles(userInfo, List.of(ownedThree, owned, ownedTwo));
		assertEquals(AuthorizationStatus.accessDenied(
				"The storage of the file handles 4, 5 requires entity authorization, so they can only be the data file of one FileEntity."), status);
	}

	@Test
	public void testCanAccessRawFileHandlesWithAdminAndStorageRequiringEntityAuthorization() {
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("2"))).thenReturn(Set.of("2"));
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandles(adminUser, List.of(notOwnedOne));
		assertEquals(AuthorizationStatus.accessDenied(
				"The storage of the file handles 2 requires entity authorization, so they can only be the data file of one FileEntity."), status);
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithNonCreator() {
		when(fileHandleDao.get("2")).thenReturn(notOwnedOne);
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(userInfo, "2", "syn9");
		assertEquals(AuthorizationStatus.accessDenied(denied("2")), status);
		verify(fileHandleDao, never()).getFileHandleIdsRequiringEntityAuthorization(anyList());
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithUnprotectedFile() {
		when(fileHandleDao.get("1")).thenReturn(owned);
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of());
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(userInfo, "1", "syn9");
		assertEquals(AuthorizationStatus.authorized(), status);
		verify(fileHandleDao, never()).isDataFileOfAnotherEntity(anyString(), anyLong());
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithProtectedFileOfNoOtherEntity() {
		when(fileHandleDao.get("1")).thenReturn(owned);
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of("1"));
		when(fileHandleDao.isDataFileOfAnotherEntity("1", 9L)).thenReturn(false);
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(userInfo, "1", "syn9");
		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithProtectedFileOfAnotherEntity() {
		when(fileHandleDao.get("1")).thenReturn(owned);
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of("1"));
		when(fileHandleDao.isDataFileOfAnotherEntity("1", 9L)).thenReturn(true);
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(userInfo, "1", "syn9");
		assertEquals(AuthorizationStatus.accessDenied(
				"The storage of the file handle 1 requires entity authorization, and its file is already the data file of another entity."), status);
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithAdminAndProtectedFileOfAnotherEntity() {
		when(fileHandleDao.get("2")).thenReturn(notOwnedOne);
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("2"))).thenReturn(Set.of("2"));
		when(fileHandleDao.isDataFileOfAnotherEntity("2", null)).thenReturn(true);
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(adminUser, "2", null);
		assertEquals(AuthorizationStatus.accessDenied(
				"The storage of the file handle 2 requires entity authorization, and its file is already the data file of another entity."), status);
	}

	@Test
	public void testCanAccessRawFileHandleAsDataFileWithProtectedFileOfNewEntity() {
		when(fileHandleDao.get("1")).thenReturn(owned);
		when(fileHandleDao.getFileHandleIdsRequiringEntityAuthorization(List.of("1"))).thenReturn(Set.of("1"));
		when(fileHandleDao.isDataFileOfAnotherEntity("1", null)).thenReturn(false);
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandleAsDataFile(userInfo, "1", null);
		assertEquals(AuthorizationStatus.authorized(), status);
	}

	@Test
	public void testCanAccessRawFileHandlesWithNotOwned() {
		// call under test
		AuthorizationStatus status = manager.canAccessRawFileHandles(userInfo, List.of(notOwnedOne, owned, notOwnedTwo));
		assertEquals(AuthorizationStatus.accessDenied(denied("2, 3")), status);
		verifyNoInteractions(fileHandleDao);
	}
}
