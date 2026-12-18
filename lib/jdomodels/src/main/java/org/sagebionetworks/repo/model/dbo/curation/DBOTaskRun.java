package org.sagebionetworks.repo.model.dbo.curation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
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
 * A TaskRun with its scheduling and token-binding state, when it last changed and how long it may stay silent, and the
 * fields that have no column in its RUN document. Its events are its secondary type.
 */
public class DBOTaskRun implements MigratableDatabaseObject<DBOTaskRun, DBOTaskRun> {

	private static final FieldColumn[] FIELDS = new FieldColumn[] {
			new FieldColumn("id", SqlConstants.COL_CURATION_TASK_RUN_ID, true).withIsBackupId(true),
			new FieldColumn("etag", SqlConstants.COL_CURATION_TASK_RUN_ETAG).withIsEtag(true),
			new FieldColumn("taskId", SqlConstants.COL_CURATION_TASK_RUN_TASK_ID),
			new FieldColumn("state", SqlConstants.COL_CURATION_TASK_RUN_STATE),
			new FieldColumn("attempts", SqlConstants.COL_CURATION_TASK_RUN_ATTEMPTS),
			new FieldColumn("nextAttemptOn", SqlConstants.COL_CURATION_TASK_RUN_NEXT_ATTEMPT_ON),
			new FieldColumn("refreshTokenId", SqlConstants.COL_CURATION_TASK_RUN_REFRESH_TOKEN_ID),
			new FieldColumn("resultFileHandleId", SqlConstants.COL_CURATION_TASK_RUN_RESULT_FILE_HANDLE_ID).withHasFileHandleRef(true),
			new FieldColumn("modifiedOn", SqlConstants.COL_CURATION_TASK_RUN_MODIFIED_ON),
			new FieldColumn("heartbeatSeconds", SqlConstants.COL_CURATION_TASK_RUN_HEARTBEAT_SECONDS),
			new FieldColumn("runJson", SqlConstants.COL_CURATION_TASK_RUN_RUN)
	};

	private static final TableMapping<DBOTaskRun> TABLE_MAPPING = new TableMapping<>() {

		@Override
		public DBOTaskRun mapRow(ResultSet rs, int rowNum) throws SQLException {
			return new DBOTaskRun()
					.setId(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_ID))
					.setEtag(rs.getString(SqlConstants.COL_CURATION_TASK_RUN_ETAG))
					.setTaskId(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_TASK_ID))
					.setState(rs.getString(SqlConstants.COL_CURATION_TASK_RUN_STATE))
					.setAttempts(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_ATTEMPTS))
					.setNextAttemptOn(rs.getTimestamp(SqlConstants.COL_CURATION_TASK_RUN_NEXT_ATTEMPT_ON))
					.setRefreshTokenId(getNullableLong(rs, SqlConstants.COL_CURATION_TASK_RUN_REFRESH_TOKEN_ID))
					.setResultFileHandleId(getNullableLong(rs, SqlConstants.COL_CURATION_TASK_RUN_RESULT_FILE_HANDLE_ID))
					.setModifiedOn(rs.getTimestamp(SqlConstants.COL_CURATION_TASK_RUN_MODIFIED_ON))
					.setHeartbeatSeconds(rs.getLong(SqlConstants.COL_CURATION_TASK_RUN_HEARTBEAT_SECONDS))
					.setRunJson(rs.getString(SqlConstants.COL_CURATION_TASK_RUN_RUN));
		}

		@Override
		public String getTableName() {
			return SqlConstants.TABLE_CURATION_TASK_RUN;
		}

		@Override
		public String getDDLFileName() {
			return SqlConstants.DDL_CURATION_TASK_RUN;
		}

		@Override
		public FieldColumn[] getFieldColumns() {
			return FIELDS;
		}

		@Override
		public Class<? extends DBOTaskRun> getDBOClass() {
			return DBOTaskRun.class;
		}
	};

	private Long id;
	private String etag;
	private Long taskId;
	private String state;
	private Long attempts;
	private Timestamp nextAttemptOn;
	private Long refreshTokenId;
	private Long resultFileHandleId;
	private Timestamp modifiedOn;
	private Long heartbeatSeconds;
	private String runJson;

	public Long getId() {
		return id;
	}

	public DBOTaskRun setId(Long id) {
		this.id = id;
		return this;
	}

	public String getEtag() {
		return etag;
	}

	public DBOTaskRun setEtag(String etag) {
		this.etag = etag;
		return this;
	}

	public Long getTaskId() {
		return taskId;
	}

	public DBOTaskRun setTaskId(Long taskId) {
		this.taskId = taskId;
		return this;
	}

	public String getState() {
		return state;
	}

	public DBOTaskRun setState(String state) {
		this.state = state;
		return this;
	}

	public Long getAttempts() {
		return attempts;
	}

	public DBOTaskRun setAttempts(Long attempts) {
		this.attempts = attempts;
		return this;
	}

	public Timestamp getNextAttemptOn() {
		return nextAttemptOn;
	}

	public DBOTaskRun setNextAttemptOn(Timestamp nextAttemptOn) {
		this.nextAttemptOn = nextAttemptOn;
		return this;
	}

	public Long getRefreshTokenId() {
		return refreshTokenId;
	}

	public DBOTaskRun setRefreshTokenId(Long refreshTokenId) {
		this.refreshTokenId = refreshTokenId;
		return this;
	}

	public Long getResultFileHandleId() {
		return resultFileHandleId;
	}

	public DBOTaskRun setResultFileHandleId(Long resultFileHandleId) {
		this.resultFileHandleId = resultFileHandleId;
		return this;
	}

	public Timestamp getModifiedOn() {
		return modifiedOn;
	}

	public DBOTaskRun setModifiedOn(Timestamp modifiedOn) {
		this.modifiedOn = modifiedOn;
		return this;
	}

	public Long getHeartbeatSeconds() {
		return heartbeatSeconds;
	}

	public DBOTaskRun setHeartbeatSeconds(Long heartbeatSeconds) {
		this.heartbeatSeconds = heartbeatSeconds;
		return this;
	}

	public String getRunJson() {
		return runJson;
	}

	public DBOTaskRun setRunJson(String runJson) {
		this.runJson = runJson;
		return this;
	}

	@Override
	public TableMapping<DBOTaskRun> getTableMapping() {
		return TABLE_MAPPING;
	}

	@Override
	public MigrationType getMigratableTableType() {
		return MigrationType.CURATION_TASK_RUN;
	}

	@Override
	public MigratableTableTranslation<DBOTaskRun, DBOTaskRun> getTranslator() {
		return new BasicMigratableTableTranslation<>();
	}

	@Override
	public Class<? extends DBOTaskRun> getBackupClass() {
		return DBOTaskRun.class;
	}

	@Override
	public Class<? extends DBOTaskRun> getDatabaseObjectClass() {
		return DBOTaskRun.class;
	}

	@Override
	public List<MigratableDatabaseObject<?, ?>> getSecondaryTypes() {
		return List.of(new DBOTaskRunEvent());
	}

	@Override
	public int hashCode() {
		return Objects.hash(attempts, etag, heartbeatSeconds, id, modifiedOn, nextAttemptOn, refreshTokenId, resultFileHandleId, runJson, state,
				taskId);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof DBOTaskRun other)) {
			return false;
		}
		return Objects.equals(attempts, other.attempts) && Objects.equals(etag, other.etag)
				&& Objects.equals(heartbeatSeconds, other.heartbeatSeconds) && Objects.equals(id, other.id)
				&& Objects.equals(modifiedOn, other.modifiedOn) && Objects.equals(nextAttemptOn, other.nextAttemptOn)
				&& Objects.equals(refreshTokenId, other.refreshTokenId)
				&& Objects.equals(resultFileHandleId, other.resultFileHandleId) && Objects.equals(runJson, other.runJson)
				&& Objects.equals(state, other.state) && Objects.equals(taskId, other.taskId);
	}

	static Long getNullableLong(ResultSet rs, String columnName) throws SQLException {
		long value = rs.getLong(columnName);
		return rs.wasNull() ? null : value;
	}

}
