package org.sagebionetworks.repo.model.dbo.curation;

import java.sql.ResultSet;
import java.sql.SQLException;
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
 * A TaskExecutorRegistration: one per OAuth client, with the fields that have no column in its REGISTRATION document.
 */
public class DBOTaskExecutor implements MigratableDatabaseObject<DBOTaskExecutor, DBOTaskExecutor> {

	private static final FieldColumn[] FIELDS = new FieldColumn[] {
			new FieldColumn("clientId", SqlConstants.COL_TASK_EXECUTOR_CLIENT_ID, true).withIsBackupId(true),
			new FieldColumn("executorId", SqlConstants.COL_TASK_EXECUTOR_EXECUTOR_ID),
			new FieldColumn("etag", SqlConstants.COL_TASK_EXECUTOR_ETAG).withIsEtag(true),
			new FieldColumn("registrationJson", SqlConstants.COL_TASK_EXECUTOR_REGISTRATION)
	};

	private static final TableMapping<DBOTaskExecutor> TABLE_MAPPING = new TableMapping<>() {

		@Override
		public DBOTaskExecutor mapRow(ResultSet rs, int rowNum) throws SQLException {
			return new DBOTaskExecutor()
					.setClientId(rs.getLong(SqlConstants.COL_TASK_EXECUTOR_CLIENT_ID))
					.setExecutorId(rs.getString(SqlConstants.COL_TASK_EXECUTOR_EXECUTOR_ID))
					.setEtag(rs.getString(SqlConstants.COL_TASK_EXECUTOR_ETAG))
					.setRegistrationJson(rs.getString(SqlConstants.COL_TASK_EXECUTOR_REGISTRATION));
		}

		@Override
		public String getTableName() {
			return SqlConstants.TABLE_TASK_EXECUTOR;
		}

		@Override
		public String getDDLFileName() {
			return SqlConstants.DDL_TASK_EXECUTOR;
		}

		@Override
		public FieldColumn[] getFieldColumns() {
			return FIELDS;
		}

		@Override
		public Class<? extends DBOTaskExecutor> getDBOClass() {
			return DBOTaskExecutor.class;
		}
	};

	private Long clientId;
	private String executorId;
	private String etag;
	private String registrationJson;

	public Long getClientId() {
		return clientId;
	}

	public DBOTaskExecutor setClientId(Long clientId) {
		this.clientId = clientId;
		return this;
	}

	public String getExecutorId() {
		return executorId;
	}

	public DBOTaskExecutor setExecutorId(String executorId) {
		this.executorId = executorId;
		return this;
	}

	public String getEtag() {
		return etag;
	}

	public DBOTaskExecutor setEtag(String etag) {
		this.etag = etag;
		return this;
	}

	public String getRegistrationJson() {
		return registrationJson;
	}

	public DBOTaskExecutor setRegistrationJson(String registrationJson) {
		this.registrationJson = registrationJson;
		return this;
	}

	@Override
	public TableMapping<DBOTaskExecutor> getTableMapping() {
		return TABLE_MAPPING;
	}

	@Override
	public MigrationType getMigratableTableType() {
		return MigrationType.TASK_EXECUTOR;
	}

	@Override
	public MigratableTableTranslation<DBOTaskExecutor, DBOTaskExecutor> getTranslator() {
		return new BasicMigratableTableTranslation<>();
	}

	@Override
	public Class<? extends DBOTaskExecutor> getBackupClass() {
		return DBOTaskExecutor.class;
	}

	@Override
	public Class<? extends DBOTaskExecutor> getDatabaseObjectClass() {
		return DBOTaskExecutor.class;
	}

	@Override
	public List<MigratableDatabaseObject<?, ?>> getSecondaryTypes() {
		return Collections.emptyList();
	}

	@Override
	public int hashCode() {
		return Objects.hash(clientId, etag, executorId, registrationJson);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof DBOTaskExecutor other)) {
			return false;
		}
		return Objects.equals(clientId, other.clientId) && Objects.equals(etag, other.etag)
				&& Objects.equals(executorId, other.executorId) && Objects.equals(registrationJson, other.registrationJson);
	}

}
