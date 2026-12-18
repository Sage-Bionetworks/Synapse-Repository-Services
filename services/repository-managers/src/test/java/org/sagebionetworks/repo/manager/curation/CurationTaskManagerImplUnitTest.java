package org.sagebionetworks.repo.manager.curation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.AccessControlListManager;
import org.sagebionetworks.repo.manager.AuthorizationManager;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.MessageManager;
import org.sagebionetworks.repo.manager.oauth.OpenIDConnectManager;
import org.sagebionetworks.repo.model.ACCESS_TYPE;
import org.sagebionetworks.repo.model.AuthorizationConstants;
import org.sagebionetworks.repo.model.EntityType;
import org.sagebionetworks.repo.model.ObjectType;
import org.sagebionetworks.repo.model.UnauthorizedException;
import org.sagebionetworks.repo.model.UserGroupDAO;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.auth.AuthorizationStatus;
import org.sagebionetworks.repo.model.auth.CallersContext;
import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.CurationTaskProperties;
import org.sagebionetworks.repo.model.curation.DueDateFilter;
import org.sagebionetworks.repo.model.curation.ListCurationTaskRequest;
import org.sagebionetworks.repo.model.curation.ListCurationTaskResponse;
import org.sagebionetworks.repo.model.curation.TaskBundle;
import org.sagebionetworks.repo.model.curation.TaskState;
import org.sagebionetworks.repo.model.curation.TaskStatus;
import org.sagebionetworks.repo.model.curation.execution.ExternalExecutionTaskProperties;
import org.sagebionetworks.repo.model.curation.execution.NextTaskTemplate;
import org.sagebionetworks.repo.model.curation.execution.RecordSetGenerationExecutionProperties;
import org.sagebionetworks.repo.model.curation.execution.SampleSheetGenerationExecutionProperties;
import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.execution.UploadTaskProperties;
import org.sagebionetworks.repo.model.curation.metadata.FileBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.curation.metadata.RecordBasedMetadataTaskProperties;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskDao;
import org.sagebionetworks.repo.model.dbo.curation.CurationTaskPropertiesType;
import org.sagebionetworks.repo.model.dbo.curation.TaskExecutorDao;
import org.sagebionetworks.repo.model.grid.AuthorizationMode;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.schema.adapter.JSONObjectAdapter;
import org.sagebionetworks.schema.adapter.JSONObjectAdapterException;

@ExtendWith(MockitoExtension.class)
public class CurationTaskManagerImplUnitTest {
    @Mock
    CurationTaskDao mockCurationTaskDao;

    @Mock
    AuthorizationManager mockAuthorizationManager;

    @Mock
    AccessControlListManager mockAclManager;

    @Mock
    EntityManager mockEntityManager;

    @Mock
    UserGroupDAO mockUserGroupDao;

    @Mock
    private AuthorizationStatus mockAuthorizationStatus;

    @Mock
    TaskExecutorDao mockTaskExecutorDao;

    @Mock
    OpenIDConnectManager mockOpenIDConnectManager;

    @Mock
    MessageManager mockMessageManager;

    @Spy
    @InjectMocks
    CurationTaskManagerImpl curationTaskManager;

    Long userId = 101L;
    private UserInfo userInfo;

    Long taskId = 987L;
    String projectId = "syn123";
    String fileViewId = "syn456";
    String recordSetId = "syn789";
    String uploadFolderId = "syn1000";
    Long inputTaskId = 111L;
    Long destinationTaskId = 222L;
    Long assigneePrincipalId = 888L;

    @BeforeEach
    public void setup() {
        userInfo = new UserInfo(false, userId, AuthorizationConstants.DEFAULT_REALM_ID);
        userInfo.setContext(new CallersContext());
    }

    @ParameterizedTest
    @EnumSource(CurationTaskPropertiesType.class)
    public void testCreateCurationTaskWithSuccess(CurationTaskPropertiesType type) {
        CurationTask toCreate = createCurationTask(type);
        CurationTask createdByDao = new CurationTask().setTaskId(999L);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(eq(userId), eq(toCreate))).thenReturn(createdByDao);
        if (CurationTaskPropertiesType.FILE_BASED.equals(type)) {
            when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
            when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        } else if (CurationTaskPropertiesType.RECORD_BASED.equals(type)) {
            when(mockEntityManager.getEntityType(eq(userInfo), eq(recordSetId))).thenReturn(EntityType.recordset);
        }

        // Call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
    }

    @Test
    public void testCreateCurationTaskFailsWithUnknownPropertiesType() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setTaskProperties(new UnknownCurationTaskProperties());
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("Unknown CurationTaskProperties concreteType"));
    }

    @Test
    public void testCreateCurationTaskWithNonExistentAssignee() {
        CurationTask toCreate = createCurationTask(CurationTaskPropertiesType.FILE_BASED)
                .setAssigneePrincipalId(assigneePrincipalId.toString());
        when(mockUserGroupDao.doesIdExist(assigneePrincipalId)).thenReturn(false);

        // call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.createCurationTask(userInfo, toCreate));

        assertEquals("The assigneePrincipalId '888' does not exist.", ex.getMessage());
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
        verifyNoInteractions(mockEntityManager, mockAuthorizationManager);
    }

    @Test
    public void testCreateCurationTaskWithExistingAssignee() {
        CurationTask toCreate = createCurationTask(CurationTaskPropertiesType.FILE_BASED)
                .setAssigneePrincipalId(assigneePrincipalId.toString());
        CurationTask createdByDao = new CurationTask().setTaskId(999L);

        when(mockUserGroupDao.doesIdExist(assigneePrincipalId)).thenReturn(true);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.createCurationTask(eq(userId), eq(toCreate))).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
    }

    @Test
    public void testCreateCurationTaskWithNullAssignee() {
        CurationTask toCreate = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setAssigneePrincipalId(null);
        CurationTask createdByDao = new CurationTask().setTaskId(999L);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.createCurationTask(eq(userId), eq(toCreate))).thenReturn(createdByDao);

        // call under test
        curationTaskManager.createCurationTask(userInfo, toCreate);

        verify(mockUserGroupDao, never()).doesIdExist(any());
    }

    @Test
    public void testCreateCurationTaskWithNonNumericAssignee() {
        CurationTask toCreate = createCurationTask(CurationTaskPropertiesType.FILE_BASED)
                .setAssigneePrincipalId("not-a-principal");

        // call under test - NumberFormatException is an IllegalArgumentException, which maps to a 400
        assertThrows(NumberFormatException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate));

        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
        verifyNoInteractions(mockUserGroupDao);
    }

    @Test
    public void testUpdateCurationTaskWithNonExistentAssignee() {
        CurationTask toUpdate = createCurationTask(CurationTaskPropertiesType.FILE_BASED)
                .setTaskId(taskId)
                .setAssigneePrincipalId(assigneePrincipalId.toString());
        when(mockUserGroupDao.doesIdExist(assigneePrincipalId)).thenReturn(false);

        // call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.updateCurationTask(userInfo, toUpdate));

        assertEquals("The assigneePrincipalId '888' does not exist.", ex.getMessage());
        verify(mockCurationTaskDao, never()).getCurationTask(any());
        verify(mockCurationTaskDao, never()).updateCurationTask(any(), any());
    }

    @Test
    public void testGetCurationTaskWithSuccess() {
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);

        // Call under test
        CurationTask result = curationTaskManager.getCurationTask(userInfo, taskId);

        assertEquals(task, result);
    }

    @Test
    public void testGetCurationTaskWithNotFound() {
        Long nonexistentTaskId = 999L;
        when(mockCurationTaskDao.getCurationTask(nonexistentTaskId)).thenReturn(Optional.empty());
        NotFoundException ex = assertThrows(NotFoundException.class, () -> curationTaskManager.getCurationTask(userInfo, nonexistentTaskId));
        assertTrue(ex.getMessage().contains("Task not found"));
    }

    @ParameterizedTest
    @EnumSource(CurationTaskPropertiesType.class)
    public void testUpdateCurationTaskWithSuccess(CurationTaskPropertiesType type) {
        CurationTask task = createCurationTask(type).setTaskId(taskId);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        if (CurationTaskPropertiesType.FILE_BASED.equals(type)) {
            when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
            when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        } else if (CurationTaskPropertiesType.RECORD_BASED.equals(type)) {
            when(mockEntityManager.getEntityType(eq(userInfo), eq(recordSetId))).thenReturn(EntityType.recordset);
        }
        CurationTask updated = new CurationTask().setTaskId(taskId);
        when(mockCurationTaskDao.updateCurationTask(eq(userId), eq(task))).thenReturn(updated);

        // Call under test
        CurationTask result = curationTaskManager.updateCurationTask(userInfo, task);

        assertSame(updated, result);
    }

    @Test
    public void testUpdateCurationTaskWithProjectIdChangeFails() {
        CurationTask toUpdate = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setTaskId(taskId).setProjectId("syn77777");

        CurationTask existing = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setTaskId(taskId).setProjectId("syn88888"); // different project
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq("syn88888"), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(existing));

        // Call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.updateCurationTask(userInfo, toUpdate));
        assertTrue(ex.getMessage().contains("The project for a MetadataTask cannot be changed"));
    }

    @Test
    public void testHasAuthorizationModeChangedWithBothNull() {
        // call under test
        assertFalse(curationTaskManager.hasAuthorizationModeChanged(null, null));
    }

    @Test
    public void testHasAuthorizationModeChangedWithNullToPresent() {
        // call under test
        assertTrue(curationTaskManager.hasAuthorizationModeChanged(null, AuthorizationMode.SOURCE_BENEFACTOR));
    }

    @Test
    public void testHasAuthorizationModeChangedWithPresentToNull() {
        // call under test
        assertTrue(curationTaskManager.hasAuthorizationModeChanged(AuthorizationMode.SOURCE_BENEFACTOR, null));
    }

    @Test
    public void testHasAuthorizationModeChangedWithSameValue() {
        // call under test
        assertFalse(curationTaskManager.hasAuthorizationModeChanged(AuthorizationMode.SOURCE_BENEFACTOR, AuthorizationMode.SOURCE_BENEFACTOR));
    }

    @Test
    public void testHasAuthorizationModeChangedWithNewValue() {
        // call under test
        assertTrue(curationTaskManager.hasAuthorizationModeChanged(AuthorizationMode.SOURCE_BENEFACTOR, AuthorizationMode.SESSION_OWNER));
    }

    @Test
    public void testUpdateCurationTaskWithSuggestedAuthorizationModeChangeClearsActiveSession() {
        // Existing task has no suggestedAuthorizationMode (null = legacy)
        CurationTask existing = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setTaskId(taskId);

        // Updated task opts in with SOURCE_BENEFACTOR
        FileBasedMetadataTaskProperties newProps = new FileBasedMetadataTaskProperties()
                .setFileViewId(fileViewId)
                .setUploadFolderId(uploadFolderId)
                .setSuggestedAuthorizationMode(AuthorizationMode.SOURCE_BENEFACTOR);
        CurationTask toUpdate = new CurationTask()
                .setTaskId(taskId)
                .setProjectId(projectId)
                .setDataType("fastq")
                .setTaskProperties(newProps);

        CurationTask updated = new CurationTask().setTaskId(taskId);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(existing));
        when(mockCurationTaskDao.updateCurationTask(eq(userId), eq(toUpdate))).thenReturn(updated);
        doReturn(true).when(curationTaskManager).hasAuthorizationModeChanged(any(), any());

        // call under test
        curationTaskManager.updateCurationTask(userInfo, toUpdate);

        verify(curationTaskManager).hasAuthorizationModeChanged(any(), any());
        verify(mockCurationTaskDao).clearActiveSessionId(taskId);
    }

    @Test
    public void testUpdateCurationTaskWithSuggestedAuthorizationModeUnchangedDoesNotClearSession() {
        // Both existing and updated have the same mode
        FileBasedMetadataTaskProperties props = new FileBasedMetadataTaskProperties()
                .setFileViewId(fileViewId)
                .setUploadFolderId(uploadFolderId)
                .setSuggestedAuthorizationMode(AuthorizationMode.SOURCE_BENEFACTOR);
        CurationTask existing = new CurationTask().setTaskId(taskId).setProjectId(projectId).setDataType("fastq").setTaskProperties(props);

        FileBasedMetadataTaskProperties sameProps = new FileBasedMetadataTaskProperties()
                .setFileViewId(fileViewId)
                .setUploadFolderId(uploadFolderId)
                .setSuggestedAuthorizationMode(AuthorizationMode.SOURCE_BENEFACTOR);
        CurationTask toUpdate = new CurationTask().setTaskId(taskId).setProjectId(projectId).setDataType("fastq").setTaskProperties(sameProps);

        CurationTask updated = new CurationTask().setTaskId(taskId);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(existing));
        when(mockCurationTaskDao.updateCurationTask(eq(userId), eq(toUpdate))).thenReturn(updated);
        doReturn(false).when(curationTaskManager).hasAuthorizationModeChanged(any(), any());

        // call under test
        curationTaskManager.updateCurationTask(userInfo, toUpdate);

        verify(curationTaskManager).hasAuthorizationModeChanged(any(), any());
        verify(mockCurationTaskDao, never()).clearActiveSessionId(any());
    }

    @Test
    public void testDeleteCurationTaskWithSuccess() {
        CurationTask toUpdate = createCurationTask(CurationTaskPropertiesType.FILE_BASED);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.DELETE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(toUpdate));
        doNothing().when(mockCurationTaskDao).deleteCurationTask(taskId);

        // Call under test
        curationTaskManager.deleteCurationTask(userInfo, taskId);

        verify(mockCurationTaskDao).deleteCurationTask(taskId);
    }

    @Test
    public void testDeleteCurationTaskWithNotFound() {
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.empty());
        NotFoundException ex = assertThrows(NotFoundException.class, () -> curationTaskManager.deleteCurationTask(userInfo, taskId));
        assertTrue(ex.getMessage().contains("Task not found"));
    }

    @Test
    public void testGetCurationTasksWithSuccess() {
        ListCurationTaskRequest request = new ListCurationTaskRequest().setProjectId(projectId);
        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        CurationTask task2 = createCurationTask(CurationTaskPropertiesType.RECORD_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        TaskBundle bundle2 = new TaskBundle().setTask(task2);
        List<TaskBundle> bundles = Arrays.asList(bundle1, bundle2);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))),
                eq(null), eq(null), isNull(), isNull(), isNull(), eq(false), anyLong(), anyLong())).thenReturn(bundles);

        // Call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(Arrays.asList(task1, task2), response.getPage());
        assertEquals(bundles, response.getBundlePage());
    }

    @Test
    public void testGetCurationTasksWithTaskIdsFilter() {
        List<Long> taskId = List.of(this.taskId);
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setTaskIds(taskId);
        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = List.of(bundle1);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ)))
                .thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))),
                eq(null), eq(null), eq(taskId), isNull(), isNull(), eq(false), anyLong(), anyLong())).thenReturn(bundles);

        // call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(List.of(task1), response.getPage());
        assertEquals(bundles, response.getBundlePage());
    }

    @Test
    public void testGetCurationTasksWithTaskIdsNoProjectId() {
        List<Long> taskIds = List.of(this.taskId);
        ListCurationTaskRequest request = new ListCurationTaskRequest().setTaskIds(taskIds);

        Set<Long> allProjectIds = new HashSet<>(Arrays.asList(100L, 200L));
        Set<Long> accessibleIds = new HashSet<>(Arrays.asList(100L, 200L));

        when(mockCurationTaskDao.getDistinctProjectIds()).thenReturn(allProjectIds);
        when(mockAclManager.getAccessibleBenefactors(eq(userInfo), eq(ObjectType.ENTITY), eq(allProjectIds), eq(ACCESS_TYPE.READ)))
                .thenReturn(accessibleIds);

        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = List.of(bundle1);

        when(mockCurationTaskDao.getCurationTaskBundles(any(), eq(null), eq(null), eq(taskIds),
                isNull(), isNull(), eq(false), anyLong(), anyLong()))
                .thenReturn(bundles);

        // call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(List.of(task1), response.getPage());
        assertEquals(bundles, response.getBundlePage());
        verify(mockCurationTaskDao, never()).getCurationTask(any());
    }

	@Test
	public void testGetCurationTasksWithAssigneeIds() {
		ListCurationTaskRequest request = new ListCurationTaskRequest().setProjectId(projectId)
				.setAssigneeIds(List.of("111", "222"));
		CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
		CurationTask task2 = createCurationTask(CurationTaskPropertiesType.RECORD_BASED);
		TaskBundle bundle1 = new TaskBundle().setTask(task1);
		TaskBundle bundle2 = new TaskBundle().setTask(task2);
		List<TaskBundle> bundles = Arrays.asList(bundle1, bundle2);

		when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY),
				eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
		when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))), eq(List.of(111L,222L)),
				eq(null), isNull(), isNull(), isNull(), eq(false), anyLong(), anyLong())).thenReturn(bundles);

		// Call under test
		ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

		assertEquals(Arrays.asList(task1, task2), response.getPage());
		assertEquals(bundles, response.getBundlePage());
	}
	
	@Test
	public void testGetCurationTasksWithAssigneeIdsNotNumber() {
		ListCurationTaskRequest request = new ListCurationTaskRequest().setProjectId(projectId)
				.setAssigneeIds(List.of("not a number", "222"));

		String message = assertThrows(IllegalArgumentException.class, ()->{
			// Call under test
			curationTaskManager.getCurationTasks(userInfo, request);
		}).getMessage();
		assertEquals("For input string: \"not a number\"", message);
		
        verifyNoMoreInteractions(mockCurationTaskDao, mockAclManager);
	}

    @Test
    public void testGetCurationTasksWithAssignedToMe() {
        Long teamId = 555L;
        Set<Long> groups = new HashSet<>(Arrays.asList(userId, teamId));
        userInfo = new UserInfo(false, userId, AuthorizationConstants.DEFAULT_REALM_ID, groups);

        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setAssignedToMe(true);

        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = Arrays.asList(bundle1);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ)))
                .thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))),
                eq(new ArrayList<>(groups)), eq(null), isNull(), isNull(), isNull(), eq(false), anyLong(), anyLong())).thenReturn(bundles);

        // Call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(Arrays.asList(task1), response.getPage());
        assertEquals(bundles, response.getBundlePage());
    }

    @Test
    public void testGetCurationTasksWithAssignedToMeAndAssigneeIds() {
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setAssignedToMe(true)
                .setAssigneeIds(List.of("111"));

        // Call under test
        String message = assertThrows(IllegalArgumentException.class, () -> {
            curationTaskManager.getCurationTasks(userInfo, request);
        }).getMessage();
        assertTrue(message.contains("Cannot specify both"));

        verifyNoMoreInteractions(mockCurationTaskDao, mockAclManager);
    }

    @Test
    public void testGetCurationTasksWithNoProjectId() {
        ListCurationTaskRequest request = new ListCurationTaskRequest();

        Set<Long> allProjectIds = new HashSet<>(Arrays.asList(100L, 200L, 300L));
        Set<Long> accessibleIds = new HashSet<>(Arrays.asList(100L, 200L));

        when(mockCurationTaskDao.getDistinctProjectIds()).thenReturn(allProjectIds);
        when(mockAclManager.getAccessibleBenefactors(eq(userInfo), eq(ObjectType.ENTITY), eq(allProjectIds), eq(ACCESS_TYPE.READ)))
                .thenReturn(accessibleIds);

        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = Arrays.asList(bundle1);

        when(mockCurationTaskDao.getCurationTaskBundles(any(), eq(null), eq(null), isNull(),
                isNull(), isNull(), eq(false), anyLong(), anyLong()))
                .thenReturn(bundles);

        // Call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(Arrays.asList(task1), response.getPage());
        assertEquals(bundles, response.getBundlePage());
    }

    @Test
    public void testGetCurationTasksWithNoProjectsFound() {
        ListCurationTaskRequest request = new ListCurationTaskRequest();

        when(mockCurationTaskDao.getDistinctProjectIds()).thenReturn(Collections.emptySet());

        // Call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertNotNull(response);
        assertTrue(response.getPage().isEmpty());
        assertTrue(response.getBundlePage().isEmpty());
    }

    @Test
    public void testGetCurationTasksWithNoAccessibleProjects() {
        ListCurationTaskRequest request = new ListCurationTaskRequest();

        Set<Long> allProjectIds = new HashSet<>(Arrays.asList(100L, 200L));
        when(mockCurationTaskDao.getDistinctProjectIds()).thenReturn(allProjectIds);
        when(mockAclManager.getAccessibleBenefactors(eq(userInfo), eq(ObjectType.ENTITY), eq(allProjectIds), eq(ACCESS_TYPE.READ)))
                .thenReturn(Collections.emptySet());

        // Call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertNotNull(response);
        assertTrue(response.getPage().isEmpty());
        assertTrue(response.getBundlePage().isEmpty());
    }

    @Test
    public void testGetCurationTasksWithDueDateFilter() {
        Date start = new Date(1000L);
        Date end = new Date(2000L);
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setDueDate(new DueDateFilter().setStart(start).setEnd(end));
        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = List.of(bundle1);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ)))
                .thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))),
                eq(null), eq(null), isNull(), eq(start), eq(end), eq(false), anyLong(), anyLong()))
                .thenReturn(bundles);

        // call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(List.of(task1), response.getPage());
        assertEquals(bundles, response.getBundlePage());
    }

    @Test
    public void testGetCurationTasksWithDueDateFilterIncludeUnset() {
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setDueDate(new DueDateFilter().setIncludeUnset(true));
        CurationTask task1 = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        TaskBundle bundle1 = new TaskBundle().setTask(task1);
        List<TaskBundle> bundles = List.of(bundle1);

        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ)))
                .thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTaskBundles(eq(List.of(KeyFactory.stringToKey(projectId))),
                eq(null), eq(null), isNull(), isNull(), isNull(), eq(true), anyLong(), anyLong()))
                .thenReturn(bundles);

        // call under test
        ListCurationTaskResponse response = curationTaskManager.getCurationTasks(userInfo, request);

        assertEquals(List.of(task1), response.getPage());
    }

    @Test
    public void testGetCurationTasksWithDueDateFilterStartAfterEndFails() {
        Date start = new Date(2000L);
        Date end = new Date(1000L);
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setDueDate(new DueDateFilter().setStart(start).setEnd(end));

        // call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.getCurationTasks(userInfo, request));
        assertTrue(ex.getMessage().contains("start"));
        verifyNoMoreInteractions(mockCurationTaskDao, mockAclManager);
    }

    @Test
    public void testGetCurationTasksWithEmptyDueDateFilterFails() {
        // An empty DueDateFilter with no fields set is a no-op and should be rejected.
        ListCurationTaskRequest request = new ListCurationTaskRequest()
                .setProjectId(projectId)
                .setDueDate(new DueDateFilter());

        // call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.getCurationTasks(userInfo, request));
        assertTrue(ex.getMessage().contains("dueDate"));
        verifyNoMoreInteractions(mockCurationTaskDao, mockAclManager);
    }

    @Test
    public void testGetTaskStatus() {
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId);
        TaskStatus expectedStatus = new TaskStatus().setTaskId(taskId).setState(TaskState.NOT_STARTED);

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ)))
                .thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getTaskStatus(taskId)).thenReturn(expectedStatus);

        // Call under test
        TaskStatus result = curationTaskManager.getTaskStatus(userInfo, taskId);

        assertSame(expectedStatus, result);
        verify(mockCurationTaskDao).getTaskStatus(taskId);
    }

    @Test
    public void testGetTaskStatusTaskNotFound() {
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.empty());

        // Call under test
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> curationTaskManager.getTaskStatus(userInfo, taskId));
        assertTrue(ex.getMessage().contains("Task not found"));
    }

    @Test
    public void testUpdateTaskStatusWithProjectUpdateAccess() {
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag("etag-1");
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId).setAssigneePrincipalId("999");
        TaskStatus expectedResult = new TaskStatus().setTaskId(taskId).setState(TaskState.IN_PROGRESS);

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.authorized());
        when(mockCurationTaskDao.updateTaskStatus(eq(userId), eq(taskId), eq(statusUpdate))).thenReturn(expectedResult);

        // Call under test
        TaskStatus result = curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate);

        assertSame(expectedResult, result);
        verify(mockCurationTaskDao).updateTaskStatus(userId, taskId, statusUpdate);
    }

    @Test
    public void testUpdateTaskStatusAsDirectAssignee() {
        // The assignee principal ID matches the user's own ID
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag("etag-1");
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId)
                .setAssigneePrincipalId(userId.toString());
        TaskStatus expectedResult = new TaskStatus().setTaskId(taskId).setState(TaskState.IN_PROGRESS);

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        // No UPDATE access on project
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no access"));
        when(mockCurationTaskDao.updateTaskStatus(eq(userId), eq(taskId), eq(statusUpdate))).thenReturn(expectedResult);

        // Call under test
        TaskStatus result = curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate);

        assertSame(expectedResult, result);
    }
    
    @Test
    public void testUpdateTaskStatusWithNullAssignee() {
        // The assignee is null
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag("etag-1");
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId)
                .setAssigneePrincipalId(null);

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        // No UPDATE access on project
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no access"));

        // Call under test
        UnauthorizedException ex = assertThrows(UnauthorizedException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate));
        assertTrue(ex.getMessage().contains("You must have UPDATE access on the project or be an assignee of the task."));
    }

    @Test
    public void testUpdateTaskStatusAsGroupAssignee() {
        Long groupId = 555L;
        // The assignee principal ID is a group the user belongs to
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.COMPLETED).setEtag("etag-2");
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId)
                .setAssigneePrincipalId(groupId.toString());
        TaskStatus expectedResult = new TaskStatus().setTaskId(taskId).setState(TaskState.COMPLETED);

        // Add the group to the user's groups
        Set<Long> groups = new HashSet<>();
        groups.add(groupId);
        userInfo = new UserInfo(false, userId, AuthorizationConstants.DEFAULT_REALM_ID, groups);

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        // No UPDATE access on project
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no access"));
        when(mockCurationTaskDao.updateTaskStatus(eq(userId), eq(taskId), eq(statusUpdate))).thenReturn(expectedResult);

        // Call under test
        TaskStatus result = curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate);

        assertSame(expectedResult, result);
    }

    @Test
    public void testUpdateTaskStatusUnauthorized() {
        Long otherUserId = 999L;
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag("etag-1");
        CurationTask task = new CurationTask().setTaskId(taskId).setProjectId(projectId)
                .setAssigneePrincipalId(otherUserId.toString());

        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(task));
        // No UPDATE access on project
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no access"));

        // Call under test
        UnauthorizedException ex = assertThrows(UnauthorizedException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate));
        assertTrue(ex.getMessage().contains("You must have UPDATE access on the project or be an assignee of the task."));
    }

    @Test
    public void testUpdateTaskStatusTaskNotFound() {
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag("etag-1");
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.empty());

        // Call under test
        NotFoundException ex = assertThrows(NotFoundException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate));
        assertTrue(ex.getMessage().contains("Task not found"));
    }

    @Test
    public void testUpdateTaskStatusMissingState() {
        TaskStatus statusUpdate = new TaskStatus().setState(null).setEtag("etag-1");

        // Call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate));
        assertTrue(ex.getMessage().contains("state"));
    }

    @Test
    public void testUpdateTaskStatusMissingEtag() {
        TaskStatus statusUpdate = new TaskStatus().setState(TaskState.IN_PROGRESS).setEtag(null);

        // Call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, statusUpdate));
        assertTrue(ex.getMessage().contains("etag"));
    }

    @Test
    public void testUpdateTaskStatusNullRequest() {
        // Call under test
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> curationTaskManager.updateTaskStatus(userInfo, taskId, null));
        assertTrue(ex.getMessage().contains("statusUpdate"));
    }

    @Test
    public void testCreateCurationTaskFailsWithMissingProjectId() {
        CurationTask task = createCurationTask().setProjectId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("projectId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithMissingDataType() {
        CurationTask task = createCurationTask().setDataType(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("dataType"));
    }

    @Test
    public void testCreateCurationTaskFailsWithMissingFileViewId() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        ((FileBasedMetadataTaskProperties) task.getTaskProperties()).setFileViewId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("fileViewId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithMissingUploadFolderId() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        ((FileBasedMetadataTaskProperties) task.getTaskProperties()).setUploadFolderId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("uploadFolderId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithMissingRecordSetId() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.RECORD_BASED);
        ((RecordBasedMetadataTaskProperties) task.getTaskProperties()).setRecordSetId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("recordSetId"));
    }

    @Test
    public void testUpdateCurationTaskFailsWithMissingTaskId() {
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);

        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED).setTaskId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.updateCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("taskId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithFileViewIdNotEntityView() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.folder); // Not entityview

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("The fileViewId must be an EntityView."));
    }

    @Test
    public void testCreateCurationTaskFailsWithUploadFolderIdNotFolderOrProject() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.FILE_BASED);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(fileViewId))).thenReturn(EntityType.entityview);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.table); // Not folder or project

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("The uploadFolderId must be a Folder or Project."));
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetIdNotRecordSet() {
        CurationTask task = createCurationTask(CurationTaskPropertiesType.RECORD_BASED);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(recordSetId))).thenReturn(EntityType.folder); // Not recordset

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("The recordSetId must be a RecordSet."));
    }

    @Test
    public void testCreateCurationTaskWithSampleSheetGenerationProperties() {
        CurationTask task = createSampleSheetGenerationTask();
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(inputTaskId).setProjectId(projectId).setTaskProperties(new FileBasedMetadataTaskProperties())));
        when(mockCurationTaskDao.getCurationTask(destinationTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(destinationTaskId).setProjectId(projectId).setTaskProperties(new RecordBasedMetadataTaskProperties())));
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        when(mockCurationTaskDao.createCurationTask(eq(userId), eq(task))).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, task);

        assertSame(createdByDao, result);
    }

    @Test
    public void testCreateCurationTaskFailsWithSampleSheetMissingInputTaskId() {
        CurationTask task = createSampleSheetGenerationTask();
        ((SampleSheetGenerationExecutionProperties) task.getTaskProperties()).setInputTaskId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("inputTaskId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithSampleSheetInputTaskNotFileBased() {
        CurationTask task = createSampleSheetGenerationTask();
        // The referenced input task is record-based instead of file-based.
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(inputTaskId).setTaskProperties(new RecordBasedMetadataTaskProperties())));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("inputTaskId must reference a task with FileBasedMetadataTaskProperties"));
    }

    @Test
    public void testCreateCurationTaskFailsWithSampleSheetInputTaskNotFound() {
        CurationTask task = createSampleSheetGenerationTask();
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("inputTaskId task does not exist"));
    }

    @Test
    public void testCreateCurationTaskFailsWithSampleSheetDestinationTaskNotRecordBased() {
        CurationTask task = createSampleSheetGenerationTask();
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(inputTaskId).setProjectId(projectId).setTaskProperties(new FileBasedMetadataTaskProperties())));
        // The referenced destination task is file-based instead of record-based.
        when(mockCurationTaskDao.getCurationTask(destinationTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(destinationTaskId).setProjectId(projectId).setTaskProperties(new FileBasedMetadataTaskProperties())));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("destinationTaskId must reference a task with RecordBasedMetadataTaskProperties"));
    }

    @Test
    public void testCreateCurationTaskFailsWithSampleSheetInputTaskInDifferentProject() {
        CurationTask task = createSampleSheetGenerationTask();
        // The referenced input task is the right type but lives in a different project.
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(inputTaskId).setProjectId("syn999").setTaskProperties(new FileBasedMetadataTaskProperties())));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("inputTaskId must reference a task in the same project"));
    }

    private CurationTask createSampleSheetGenerationTask() {
        return new CurationTask()
                .setProjectId(projectId)
                .setDataType("sample sheet")
                .setTaskProperties(new SampleSheetGenerationExecutionProperties()
                        .setInputTaskId(inputTaskId)
                        .setDestinationTaskId(destinationTaskId));
    }

    @Test
    public void testCreateCurationTaskWithRecordSetGenerationProperties() {
        CurationTask task = createRecordSetGenerationTask();
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        when(mockCurationTaskDao.getCurationTask(destinationTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(destinationTaskId).setProjectId(projectId).setTaskProperties(new RecordBasedMetadataTaskProperties())));
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        when(mockCurationTaskDao.createCurationTask(eq(userId), eq(task))).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, task);

        assertSame(createdByDao, result);
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetGenMissingFolderId() {
        CurationTask task = createRecordSetGenerationTask();
        ((RecordSetGenerationExecutionProperties) task.getTaskProperties()).setFolderId(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("folderId"));
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetGenMissingInstructions() {
        CurationTask task = createRecordSetGenerationTask();
        ((RecordSetGenerationExecutionProperties) task.getTaskProperties()).setInstructions(null);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("instructions"));
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetGenFolderIdNotFolder() {
        CurationTask task = createRecordSetGenerationTask();
        // The folderId points at an EntityView instead of a Folder.
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.entityview);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("The folderId must be a Folder."));
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetGenDestinationTaskNotRecordBased() {
        CurationTask task = createRecordSetGenerationTask();
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        // The referenced destination task is file-based instead of record-based.
        when(mockCurationTaskDao.getCurationTask(destinationTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(destinationTaskId).setProjectId(projectId).setTaskProperties(new FileBasedMetadataTaskProperties())));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("destinationTaskId must reference a task with RecordBasedMetadataTaskProperties"));
    }

    @Test
    public void testCreateCurationTaskFailsWithRecordSetGenDestinationTaskInDifferentProject() {
        CurationTask task = createRecordSetGenerationTask();
        when(mockEntityManager.getEntityType(eq(userInfo), eq(uploadFolderId))).thenReturn(EntityType.folder);
        // The referenced destination task is the right type but lives in a different project.
        when(mockCurationTaskDao.getCurationTask(destinationTaskId)).thenReturn(Optional.of(
                new CurationTask().setTaskId(destinationTaskId).setProjectId("syn999").setTaskProperties(new RecordBasedMetadataTaskProperties())));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, task));
        assertTrue(ex.getMessage().contains("destinationTaskId must reference a task in the same project"));
    }

    private CurationTask createRecordSetGenerationTask() {
        return new CurationTask()
                .setProjectId(projectId)
                .setDataType("recordset")
                .setTaskProperties(new RecordSetGenerationExecutionProperties()
                        .setFolderId(uploadFolderId)
                        .setInstructions("One row per file; sample = file name without extension.")
                        .setDestinationTaskId(destinationTaskId));
    }

    private TaskExecutorRegistration intakeExecutor() {
        return new TaskExecutorRegistration().setExecutorId("intake").setOauthClientId("555")
                .setSupportedTaskProperties(List.of(UploadTaskProperties.class.getName()));
    }

    private TaskExecutorRegistration cirroExecutor() {
        return new TaskExecutorRegistration().setExecutorId("cirro").setOauthClientId("666")
                .setSupportedTaskProperties(List.of(ExternalExecutionTaskProperties.class.getName()));
    }

    private CurationTask createUploadTask() {
        return new CurationTask()
                .setProjectId(projectId)
                .setDataType("intake:source-1")
                .setTaskProperties(new UploadTaskProperties()
                        .setSourceId("source-1")
                        .setDataFolderId("syn11")
                        .setSubmissionsFolderId("syn12")
                        .setReportFolderId("syn13")
                        .setSidecarSchemaId("org.sage-sidecar-1.0.0")
                        .setExecutorId("intake")
                        .setRunAsPrincipalId(userId)
                        .setNextTaskTemplate(new NextTaskTemplate().setDataType("qc:${sourceId}:${batchId}").setExecutorId("cirro")));
    }

    private CurationTask createExternalExecutionTask() {
        return new CurationTask()
                .setProjectId(projectId)
                .setDataType("qc:source-1:batch-1")
                .setTaskProperties(new ExternalExecutionTaskProperties()
                        .setExecutorId("cirro")
                        .setRunAsPrincipalId(userId)
                        .setInputTaskId(inputTaskId)
                        .setInputRunId(444L));
    }

    private void stubUploadFolders() {
        when(mockEntityManager.getEntityType(userInfo, "syn11")).thenReturn(EntityType.folder);
        when(mockEntityManager.getEntityType(userInfo, "syn12")).thenReturn(EntityType.folder);
        when(mockEntityManager.getEntityType(userInfo, "syn13")).thenReturn(EntityType.folder);
    }

    private void verifyConsentSaved(TaskExecutorRegistration executor) {
        verify(mockOpenIDConnectManager).grantExecutorConsent(userId, executor.getOauthClientId());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskProperties() {
        CurationTask toCreate = createUploadTask();
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, toCreate)).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
        verifyConsentSaved(intakeExecutor());
        verifyConsentSaved(cirroExecutor());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskPropertiesAndNoTemplate() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setNextTaskTemplate(null);
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, toCreate)).thenReturn(createdByDao);

        // call under test
        curationTaskManager.createCurationTask(userInfo, toCreate);

        verifyConsentSaved(intakeExecutor());
        verifyNoMoreInteractions(mockOpenIDConnectManager);
    }

    @Test
    public void testUpdateCurationTaskWithUploadTaskProperties() {
        CurationTask toUpdate = createUploadTask().setTaskId(taskId);
        CurationTask updated = createUploadTask().setTaskId(taskId).setEtag("new-etag");
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(createUploadTask().setTaskId(taskId)));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.updateCurationTask(userId, toUpdate)).thenReturn(updated);

        // call under test
        CurationTask result = curationTaskManager.updateCurationTask(userInfo, toUpdate);

        assertEquals(updated, result);
        verifyConsentSaved(intakeExecutor());
        verifyConsentSaved(cirroExecutor());
    }

    @Test
    public void testCreateCurationTaskWithExternalExecutionTaskProperties() {
        CurationTask toCreate = createExternalExecutionTask();
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(createUploadTask().setTaskId(inputTaskId)));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, toCreate)).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
        verifyConsentSaved(cirroExecutor());
        verifyNoMoreInteractions(mockOpenIDConnectManager);
    }

    private CurationTask createUploadTaskWithErrorContacts() {
        CurationTask task = createUploadTask();
        UploadTaskProperties upload = (UploadTaskProperties) task.getTaskProperties();
        upload.setOnErrorNotifyPrincipalId("401");
        upload.getNextTaskTemplate().setOnErrorNotifyPrincipalId("402");
        return task;
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndErrorContacts() {
        CurationTask toCreate = createUploadTaskWithErrorContacts();
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        stubUploadFolders();
        when(mockUserGroupDao.doesIdExist(401L)).thenReturn(true);
        when(mockUserGroupDao.doesIdExist(402L)).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "401")).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "402")).thenReturn(true);
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, createUploadTaskWithErrorContacts())).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndErrorContactRunAsMayNotMessage() {
        CurationTask toCreate = createUploadTaskWithErrorContacts();
        when(mockUserGroupDao.doesIdExist(401L)).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "401")).thenReturn(false);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The run-as user may not message the onErrorNotifyPrincipalId '401'.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndBootstrapErrorContact() {
        CurationTask toCreate = createUploadTask();
        String allUsers = AuthorizationConstants.BOOTSTRAP_PRINCIPAL.AUTHENTICATED_USERS_GROUP.getPrincipalId().toString();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setOnErrorNotifyPrincipalId(allUsers);
        when(mockUserGroupDao.doesIdExist(Long.valueOf(allUsers))).thenReturn(true);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The onErrorNotifyPrincipalId '273948' is a bootstrap principal.", message);
        verifyNoInteractions(mockMessageManager, mockTaskExecutorDao, mockOpenIDConnectManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndNonExistentErrorContact() {
        CurationTask toCreate = createUploadTaskWithErrorContacts();
        when(mockUserGroupDao.doesIdExist(401L)).thenReturn(false);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The onErrorNotifyPrincipalId '401' does not exist.", message);
        verifyNoInteractions(mockMessageManager, mockTaskExecutorDao, mockOpenIDConnectManager);
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndTemplateErrorContactRunAsMayNotMessage() {
        CurationTask toCreate = createUploadTaskWithErrorContacts();
        stubUploadFolders();
        when(mockUserGroupDao.doesIdExist(401L)).thenReturn(true);
        when(mockUserGroupDao.doesIdExist(402L)).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "401")).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "402")).thenReturn(false);
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The run-as user may not message the nextTaskTemplate.onErrorNotifyPrincipalId '402'.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithExternalExecutionAndErrorContactRunAsMayNotMessage() {
        CurationTask toCreate = createExternalExecutionTask();
        ((ExternalExecutionTaskProperties) toCreate.getTaskProperties()).setOnErrorNotifyPrincipalId("401");
        when(mockUserGroupDao.doesIdExist(401L)).thenReturn(true);
        when(mockMessageManager.canMessage(userInfo, "401")).thenReturn(false);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The run-as user may not message the onErrorNotifyPrincipalId '401'.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @ParameterizedTest
    @ValueSource(longs = { 600L, 2700L, 86_400L })
    public void testCreateCurationTaskWithUploadTaskAndHeartbeatsInBounds(long heartbeatSeconds) {
        CurationTask toCreate = createUploadTask();
        UploadTaskProperties upload = (UploadTaskProperties) toCreate.getTaskProperties();
        upload.setHeartbeatSeconds(heartbeatSeconds);
        upload.getNextTaskTemplate().setHeartbeatSeconds(heartbeatSeconds);
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, toCreate)).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " " })
    public void testCreateCurationTaskWithUploadTaskAndBlankAttestationTextVersion(String version) {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setAttestationTextVersion(version);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("attestationTextVersion must not be blank.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @ParameterizedTest
    @ValueSource(longs = { 0L, 599L, 86_401L })
    public void testCreateCurationTaskWithUploadTaskAndHeartbeatOutOfBounds(long heartbeatSeconds) {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setHeartbeatSeconds(heartbeatSeconds);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("heartbeatSeconds must be from 600 to 86400.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @ParameterizedTest
    @ValueSource(longs = { 599L, 86_401L })
    public void testCreateCurationTaskWithUploadTaskAndTemplateHeartbeatOutOfBounds(long heartbeatSeconds) {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).getNextTaskTemplate().setHeartbeatSeconds(heartbeatSeconds);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("nextTaskTemplate.heartbeatSeconds must be from 600 to 86400.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithExternalExecutionAndHeartbeatOutOfBounds() {
        CurationTask toCreate = createExternalExecutionTask();
        ((ExternalExecutionTaskProperties) toCreate.getTaskProperties()).setHeartbeatSeconds(599L);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("heartbeatSeconds must be from 600 to 86400.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndRunAsOtherUser() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setRunAsPrincipalId(202L);

        // call under test
        String message = assertThrows(UnauthorizedException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("Only the user named by runAsPrincipalId may save this task.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndAdminRunAsOtherUser() {
        UserInfo admin = new UserInfo(true, 303L, AuthorizationConstants.DEFAULT_REALM_ID);
        CurationTask toCreate = createUploadTask();

        // call under test
        assertThrows(UnauthorizedException.class, () -> curationTaskManager.createCurationTask(admin, toCreate));

        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testUpdateCurationTaskWithExternalExecutionAndRunAsOtherUser() {
        CurationTask toUpdate = createExternalExecutionTask().setTaskId(taskId);
        ((ExternalExecutionTaskProperties) toUpdate.getTaskProperties()).setRunAsPrincipalId(202L);

        // call under test
        assertThrows(UnauthorizedException.class, () -> curationTaskManager.updateCurationTask(userInfo, toUpdate));

        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager);
        verify(mockCurationTaskDao, never()).updateCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndMissingRunAs() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setRunAsPrincipalId(null);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("runAsPrincipalId is required.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager);
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndMissingSidecarSchemaId() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).setSidecarSchemaId(null);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("sidecarSchemaId is required.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager);
    }

    @Test
    public void testCreateCurationTaskWithExternalExecutionAndInputTaskNotUploadTask() {
        CurationTask toCreate = createExternalExecutionTask();
        when(mockCurationTaskDao.getCurationTask(inputTaskId)).thenReturn(Optional.of(createCurationTask().setTaskId(inputTaskId)));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The inputTaskId must reference a task with UploadTaskProperties.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndSubmissionsFolderNotFolder() {
        CurationTask toCreate = createUploadTask();
        when(mockEntityManager.getEntityType(userInfo, "syn11")).thenReturn(EntityType.folder);
        when(mockEntityManager.getEntityType(userInfo, "syn12")).thenReturn(EntityType.project);

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The submissionsFolderId must be a Folder.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndTemplateWithoutBatchId() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).getNextTaskTemplate().setDataType("qc:${sourceId}");
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("nextTaskTemplate.dataType must contain ${batchId}.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithExternalExecutionAndNoInput() {
        CurationTask toCreate = createExternalExecutionTask();
        ((ExternalExecutionTaskProperties) toCreate.getTaskProperties()).setInputTaskId(null).setInputRunId(null);
        CurationTask createdByDao = new CurationTask().setTaskId(999L);
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE))).thenReturn(mockAuthorizationStatus);
        when(mockCurationTaskDao.createCurationTask(userId, toCreate)).thenReturn(createdByDao);

        // call under test
        CurationTask result = curationTaskManager.createCurationTask(userInfo, toCreate);

        assertSame(createdByDao, result);
        verifyConsentSaved(cirroExecutor());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndRunAccessToken() {
        CurationTask toCreate = createUploadTask();
        userInfo.setContext(new CallersContext().setActorClientId("555").setTaskId(inputTaskId).setTaskRunId(444L));

        // call under test
        String message = assertThrows(UnauthorizedException.class,
                () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("A run's access token cannot save runAsPrincipalId; the run-as user must save the task.", message);
        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testUpdateCurationTaskWithExternalExecutionAndRunAccessToken() {
        CurationTask toUpdate = createExternalExecutionTask().setTaskId(taskId);
        userInfo.setContext(new CallersContext().setActorClientId("555").setTaskId(inputTaskId).setTaskRunId(444L));

        // call under test
        assertThrows(UnauthorizedException.class, () -> curationTaskManager.updateCurationTask(userInfo, toUpdate));

        verifyNoInteractions(mockTaskExecutorDao, mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).updateCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndNonExistentExecutor() {
        CurationTask toCreate = createUploadTask();
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.empty());

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The executorId 'intake' does not exist.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndExecutorNotSupportingUpload() {
        CurationTask toCreate = createUploadTask();
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(cirroExecutor().setExecutorId("intake")));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The executor 'intake' does not support UploadTaskProperties.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndTemplateExecutorNotSupportingExternalExecution() {
        CurationTask toCreate = createUploadTask();
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(intakeExecutor().setExecutorId("cirro")));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The executor 'cirro' does not support ExternalExecutionTaskProperties.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndNonExistentTemplateExecutor() {
        CurationTask toCreate = createUploadTask();
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.empty());

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("The nextTaskTemplate.executorId 'cirro' does not exist.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndTemplateMissingDataType() {
        CurationTask toCreate = createUploadTask();
        ((UploadTaskProperties) toCreate.getTaskProperties()).getNextTaskTemplate().setDataType(null);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));

        // call under test
        String message = assertThrows(IllegalArgumentException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate)).getMessage();

        assertEquals("nextTaskTemplate.dataType is required.", message);
        verifyNoInteractions(mockOpenIDConnectManager, mockAuthorizationManager);
    }

    @Test
    public void testCreateCurationTaskWithUploadTaskAndNoCreateAccess() {
        CurationTask toCreate = createUploadTask();
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.CREATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no CREATE"));

        // call under test
        assertThrows(UnauthorizedException.class, () -> curationTaskManager.createCurationTask(userInfo, toCreate));

        verifyNoInteractions(mockOpenIDConnectManager);
        verify(mockCurationTaskDao, never()).createCurationTask(any(), any());
    }

    @Test
    public void testUpdateCurationTaskWithUploadTaskAndNoUpdateAccess() {
        CurationTask toUpdate = createUploadTask().setTaskId(taskId);
        stubUploadFolders();
        when(mockTaskExecutorDao.get("intake")).thenReturn(Optional.of(intakeExecutor()));
        when(mockTaskExecutorDao.get("cirro")).thenReturn(Optional.of(cirroExecutor()));
        when(mockCurationTaskDao.getCurationTask(taskId)).thenReturn(Optional.of(createUploadTask().setTaskId(taskId)));
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.READ))).thenReturn(mockAuthorizationStatus);
        when(mockAuthorizationManager.canAccess(eq(userInfo), eq(projectId), eq(ObjectType.ENTITY), eq(ACCESS_TYPE.UPDATE)))
                .thenReturn(AuthorizationStatus.accessDenied("no UPDATE"));

        // call under test
        assertThrows(UnauthorizedException.class, () -> curationTaskManager.updateCurationTask(userInfo, toUpdate));

        verifyNoInteractions(mockOpenIDConnectManager);
        verify(mockCurationTaskDao, never()).updateCurationTask(any(), any());
    }

    private CurationTask createCurationTask() {
        return createCurationTask(CurationTaskPropertiesType.FILE_BASED);
    }

    private CurationTask createCurationTask(CurationTaskPropertiesType type) {
        return new CurationTask()
                .setProjectId(projectId)
                .setDataType("fastq")
                .setTaskProperties(createTaskProperties(type));
    }

    private CurationTaskProperties createTaskProperties(CurationTaskPropertiesType type) {
        switch (type) {
            case FILE_BASED:
                return new FileBasedMetadataTaskProperties()
                    .setUploadFolderId(uploadFolderId)
                    .setFileViewId(fileViewId);
            case RECORD_BASED:
                return new RecordBasedMetadataTaskProperties().setRecordSetId(recordSetId);
            default:
                throw new RuntimeException("Unknown CurationTaskPropertiesType: " + type.name());
        }
    }

    private class UnknownCurationTaskProperties implements CurationTaskProperties {

        @Override
        public String getConcreteType() {
            return "";
        }

        @Override
        public CurationTaskProperties setConcreteType(String concreteType) {
            return null;
        }

        @Override
        public JSONObjectAdapter initializeFromJSONObject(JSONObjectAdapter jsonObjectAdapter) throws JSONObjectAdapterException {
            return null;
        }

        @Override
        public JSONObjectAdapter writeToJSONObject(JSONObjectAdapter jsonObjectAdapter) throws JSONObjectAdapterException {
            return null;
        }
    }

}
