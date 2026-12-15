package org.sagebionetworks.repo.model.dbo.curation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.sagebionetworks.repo.model.dbo.FieldColumn;
import org.sagebionetworks.repo.model.dbo.MigratableDatabaseObject;
import org.sagebionetworks.repo.model.dbo.TableMapping;
import org.sagebionetworks.repo.model.dbo.migration.BasicMigratableTableTranslation;
import org.sagebionetworks.repo.model.dbo.migration.MigratableTableTranslation;
import org.sagebionetworks.repo.model.migration.MigrationType;
import org.sagebionetworks.repo.model.query.jdo.SqlConstants;

/**
 * One event of a TaskRun's append-only history, migrated with its run as a secondary type of {@link DBOTaskRun}.
 */
public class DBOTaskRunEvent implements MigratableDatabaseObject<DBOTaskRunEvent, DBOTaskRunEvent> {

	private static final FieldColumn[] FIELDS = new FieldColumn[] {
			new FieldColumn("runId", SqlConstants.COL_CURATION_TASK_RUN_EVENT_RUN_ID, true).withIsBackupId(true),
			new FieldColumn("id", SqlConstants.COL_CURATION_TASK_RUN_EVENT_ID, true),
			new FieldColumn("eventType", SqlConstants.COL_CURATION_TASK_RUN_EVENT_EVENT_TYPE),
			new FieldColumn("createdOn", SqlConstants.COL_CURATION_TASK_RUN_EVENT_CREATED_ON),
			new FieldColumn("principalId", SqlConstants.COL_CURATION_TASK_RUN_EVENT_PRINCIPAL_ID),
			new FieldColumn("attempt", SqlConstants.COL_CURATION_TASK_RUN_EVENT_ATTEMPT),
			new FieldColumn("httpStatus", SqlConstants.COL_CURATION_TASK_RUN_EVENT_HTTP_STATUS),
			new FieldColumn("message", SqlConstants.COL_CURATION_TASK_RUN_EVENT_MESSAGE)
	};

	private static final TableMapping<DBOTaskRunEvent> TABLE_MAPPING = new TableMapping<>() {

		@Override
		public DBOTaskRunEvent mapRow(ResultSet rs, int rowNum) throws SQLException {
			return new DBOTaskRunEvent()
					.setRunId(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_EVENT_RUN_ID))
					.setId(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_EVENT_ID))
					.setEventType(rs.getString(SqlConstants.COL_CURATION_TASK_RUN_EVENT_EVENT_TYPE))
					.setCreatedOn(rs.getTimestamp(SqlConstants.COL_CURATION_TASK_RUN_EVENT_CREATED_ON))
					.setPrincipalId(DBOTaskRun.getNullableLong(rs, SqlConstants.COL_CURATION_TASK_RUN_EVENT_PRINCIPAL_ID))
					.setAttempt(DBOTaskRun.getNullableLong(rs, SqlConstants.COL_CURATION_TASK_RUN_EVENT_ATTEMPT))
					.setHttpStatus(DBOTaskRun.getNullableLong(rs, SqlConstants.COL_CURATION_TASK_RUN_EVENT_HTTP_STATUS))
					.setMessage(rs.getString(SqlConstants.COL_CURATION_TASK_RUN_EVENT_MESSAGE));
		}

		@Override
		public String getTableName() {
			return SqlConstants.TABLE_CURATION_TASK_RUN_EVENT;
		}

		@Override
		public String getDDLFileName() {
			return SqlConstants.DDL_CURATION_TASK_RUN_EVENT;
		}

		@Override
		public FieldColumn[] getFieldColumns() {
			return FIELDS;
		}

		@Override
		public Class<? extends DBOTaskRunEvent> getDBOClass() {
			return DBOTaskRunEvent.class;
		}
	};

	private Long runId;
	private Long id;
	private String eventType;
	private Timestamp createdOn;
	private Long principalId;
	private Long attempt;
	private Long httpStatus;
	private String message;

	public Long getRunId() {
		return runId;
	}

	public DBOTaskRunEvent setRunId(Long runId) {
		this.runId = runId;
		return this;
	}

	public Long getId() {
		return id;
	}

	public DBOTaskRunEvent setId(Long id) {
		this.id = id;
		return this;
	}

	public String getEventType() {
		return eventType;
	}

	public DBOTaskRunEvent setEventType(String eventType) {
		this.eventType = eventType;
		return this;
	}

	public Timestamp getCreatedOn() {
		return createdOn;
	}

	public DBOTaskRunEvent setCreatedOn(Timestamp createdOn) {
		this.createdOn = createdOn;
		return this;
	}

	public Long getPrincipalId() {
		return principalId;
	}

	public DBOTaskRunEvent setPrincipalId(Long principalId) {
		this.principalId = principalId;
		return this;
	}

	public Long getAttempt() {
		return attempt;
	}

	public DBOTaskRunEvent setAttempt(Long attempt) {
		this.attempt = attempt;
		return this;
	}

	public Long getHttpStatus() {
		return httpStatus;
	}

	public DBOTaskRunEvent setHttpStatus(Long httpStatus) {
		this.httpStatus = httpStatus;
		return this;
	}

	public String getMessage() {
		return message;
	}

	public DBOTaskRunEvent setMessage(String message) {
		this.message = message;
		return this;
	}

	@Override
	public TableMapping<DBOTaskRunEvent> getTableMapping() {
		return TABLE_MAPPING;
	}

	@Override
	public MigrationType getMigratableTableType() {
		return MigrationType.CURATION_TASK_RUN_EVENT;
	}

	@Override
	public MigratableTableTranslation<DBOTaskRunEvent, DBOTaskRunEvent> getTranslator() {
		return new BasicMigratableTableTranslation<>();
	}

	@Override
	public Class<? extends DBOTaskRunEvent> getBackupClass() {
		return DBOTaskRunEvent.class;
	}

	@Override
	public Class<? extends DBOTaskRunEvent> getDatabaseObjectClass() {
		return DBOTaskRunEvent.class;
	}

	@Override
	public List<MigratableDatabaseObject<?, ?>> getSecondaryTypes() {
		return Collections.emptyList();
	}

	@Override
	public int hashCode() {
		return Objects.hash(attempt, createdOn, eventType, httpStatus, id, message, principalId, runId);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof DBOTaskRunEvent other)) {
			return false;
		}
		return Objects.equals(attempt, other.attempt) && Objects.equals(createdOn, other.createdOn)
				&& Objects.equals(eventType, other.eventType) && Objects.equals(httpStatus, other.httpStatus)
				&& Objects.equals(id, other.id) && Objects.equals(message, other.message)
				&& Objects.equals(principalId, other.principalId) && Objects.equals(runId, other.runId);
	}

}
