package org.sagebionetworks.repo.model.dbo.auth;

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
 * An OAuthClientTokenExchangePolicy: one per OAuth client, with the fields that have no column in its POLICY document.
 */
public class DBOOAuthClientTokenExchangePolicy
		implements MigratableDatabaseObject<DBOOAuthClientTokenExchangePolicy, DBOOAuthClientTokenExchangePolicy> {

	private static final FieldColumn[] FIELDS = new FieldColumn[] {
			new FieldColumn("clientId", SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_CLIENT_ID, true).withIsBackupId(true),
			new FieldColumn("etag", SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_ETAG).withIsEtag(true),
			new FieldColumn("policyJson", SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_POLICY)
	};

	private static final TableMapping<DBOOAuthClientTokenExchangePolicy> TABLE_MAPPING = new TableMapping<>() {

		@Override
		public DBOOAuthClientTokenExchangePolicy mapRow(ResultSet rs, int rowNum) throws SQLException {
			return new DBOOAuthClientTokenExchangePolicy()
					.setClientId(rs.getLong(SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_CLIENT_ID))
					.setEtag(rs.getString(SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_ETAG))
					.setPolicyJson(rs.getString(SqlConstants.COL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY_POLICY));
		}

		@Override
		public String getTableName() {
			return SqlConstants.TABLE_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY;
		}

		@Override
		public String getDDLFileName() {
			return SqlConstants.DDL_OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY;
		}

		@Override
		public FieldColumn[] getFieldColumns() {
			return FIELDS;
		}

		@Override
		public Class<? extends DBOOAuthClientTokenExchangePolicy> getDBOClass() {
			return DBOOAuthClientTokenExchangePolicy.class;
		}
	};

	private Long clientId;
	private String etag;
	private String policyJson;

	public Long getClientId() {
		return clientId;
	}

	public DBOOAuthClientTokenExchangePolicy setClientId(Long clientId) {
		this.clientId = clientId;
		return this;
	}

	public String getEtag() {
		return etag;
	}

	public DBOOAuthClientTokenExchangePolicy setEtag(String etag) {
		this.etag = etag;
		return this;
	}

	public String getPolicyJson() {
		return policyJson;
	}

	public DBOOAuthClientTokenExchangePolicy setPolicyJson(String policyJson) {
		this.policyJson = policyJson;
		return this;
	}

	@Override
	public TableMapping<DBOOAuthClientTokenExchangePolicy> getTableMapping() {
		return TABLE_MAPPING;
	}

	@Override
	public MigrationType getMigratableTableType() {
		return MigrationType.OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY;
	}

	@Override
	public MigratableTableTranslation<DBOOAuthClientTokenExchangePolicy, DBOOAuthClientTokenExchangePolicy> getTranslator() {
		return new BasicMigratableTableTranslation<>();
	}

	@Override
	public Class<? extends DBOOAuthClientTokenExchangePolicy> getBackupClass() {
		return DBOOAuthClientTokenExchangePolicy.class;
	}

	@Override
	public Class<? extends DBOOAuthClientTokenExchangePolicy> getDatabaseObjectClass() {
		return DBOOAuthClientTokenExchangePolicy.class;
	}

	@Override
	public List<MigratableDatabaseObject<?, ?>> getSecondaryTypes() {
		return Collections.emptyList();
	}

	@Override
	public int hashCode() {
		return Objects.hash(clientId, etag, policyJson);
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof DBOOAuthClientTokenExchangePolicy other)) {
			return false;
		}
		return Objects.equals(clientId, other.clientId) && Objects.equals(etag, other.etag)
				&& Objects.equals(policyJson, other.policyJson);
	}

}
