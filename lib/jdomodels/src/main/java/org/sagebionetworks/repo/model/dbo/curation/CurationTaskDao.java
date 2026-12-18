package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.sagebionetworks.repo.model.curation.CurationTask;
import org.sagebionetworks.repo.model.curation.TaskBundle;
import org.sagebionetworks.repo.model.curation.TaskState;
import org.sagebionetworks.repo.model.curation.TaskStatus;

public interface CurationTaskDao {
    CurationTask createCurationTask(Long userId, CurationTask toCreate);

    CurationTask updateCurationTask(Long userId, CurationTask toUpdate);

    Optional<CurationTask> getCurationTask(Long taskId);

    void deleteCurationTask(Long taskId);

    List<CurationTask> getCurationTasks(Long projectId, long limit, long offset);

    TaskStatus getTaskStatus(Long taskId);

    TaskStatus updateTaskStatus(Long userId, Long taskId, TaskStatus statusUpdate);

    /**
     * Clears the activeSessionId from the execution details of the given task, if execution details exist.
     * Must be called within an existing write transaction.
     */
    void clearActiveSessionId(Long taskId);

    List<TaskBundle> getCurationTaskBundles(List<Long> projectIds, List<Long> assigneeIds,
            List<TaskState> stateFilter, List<Long> taskIds, Date dueDateStart, Date dueDateEnd,
            boolean includeUnsetDueDate, long limit, long offset);

    Set<Long> getDistinctProjectIds();

    /**
     * @return true if the project has a task with the given dataType, compared as the unique key on (dataType,
     *         project) compares it
     */
    boolean doesDataTypeExist(Long projectId, String dataType);

    /**
     * @return the dataType of the project's task whose dataType equals the given one as the unique key on (dataType,
     *         project) compares it, which ignores case, or empty if the project has no such task
     */
    Optional<String> getMatchingDataType(Long projectId, String dataType);

    /**
     * @return the task's etag, holding the task's row lock until the transaction ends
     * @throws org.sagebionetworks.repo.web.NotFoundException if the task does not exist
     */
    String getEtagForCurationTaskForUpdate(Long taskId);

}
