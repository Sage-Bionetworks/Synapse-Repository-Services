package org.sagebionetworks.repo.model.dbo.file.download.v2;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

import org.sagebionetworks.repo.model.auth.IdentityProviderName;
import org.sagebionetworks.repo.model.dbo.DDLUtilsImpl;
import org.sagebionetworks.repo.model.download.Action;
import org.sagebionetworks.repo.model.download.ActionRequiredCount;
import org.sagebionetworks.repo.model.download.AuthenticateWithIdentityProvider;
import org.sagebionetworks.repo.model.download.DownloadViaDelegatedClient;
import org.sagebionetworks.repo.model.download.EnableTwoFa;
import org.sagebionetworks.repo.model.download.MeetAccessRequirement;
import org.sagebionetworks.repo.model.download.RequestDownload;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

public class ActionsRequiredDao {

	public static final String TEMP_ACTION_REQUIRED_TEMPLATE = DDLUtilsImpl.loadSQLFromClasspath("sql/TempActionRequired-ddl.sql");
	
	public static final RowMapper<ActionRequiredCount> ACTION_MAPPER = (ResultSet rs, int rowNum) -> {
		ActionType type = ActionType.valueOf(rs.getString("ACTION_TYPE"));
		Long actionId = rs.getLong("ACTION_ID");
		Long count = rs.getLong("COUNT");
		Action action = null;
		switch (type) {
		case ACCESS_REQUIREMENT:
			action = new MeetAccessRequirement().setAccessRequirementId(actionId);
			break;
		case DOWNLOAD_PERMISSION:
			action = new RequestDownload().setBenefactorId(actionId);
			break;
		case ENABLE_TWO_FA:
			action = new EnableTwoFa().setAccessRequirementId(actionId);
			break;
		case AUTHENTICATE_WITH_IDENTITY_PROVIDER:
			action = new AuthenticateWithIdentityProvider().setAccessRequirementId(actionId).setIdentityProviders(
					JDOSecondaryPropertyUtils.readJsonToEnumList(rs.getString("IDENTITY_PROVIDERS"), IdentityProviderName.class));
			break;
		case DOWNLOAD_VIA_DELEGATED_CLIENT:
			action = new DownloadViaDelegatedClient().setAccessRequirementId(actionId).setDelegatedClientIds(
					JDOSecondaryPropertyUtils.readJsonToStringList(rs.getString("DELEGATED_CLIENT_IDS")));
			break;
		default:
			throw new IllegalStateException("Unknown type: " + type.name());
		}
		return new ActionRequiredCount().setCount(count).setAction(action);
	};
	
	private static String getTempTableName(long userId) {
		return "U" + userId + "A";
	}
	
	private JdbcTemplate jdbcTemplate;
	
	public ActionsRequiredDao(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}
	
	public JdbcTemplate getJdbcTemplate() {
		return jdbcTemplate;
	}
	
	public String createActionsRequiredTable(long userId, long batchSize, FilesBatchProvider filesProvider, EntityActionRequiredCallback callback) {
		String tableName = getTempTableName(userId);
		jdbcTemplate.update(String.format(TEMP_ACTION_REQUIRED_TEMPLATE, tableName));
		List<Long> batch = null;
		long limit = batchSize;
		long offset = 0L;
		do {
			batch = filesProvider.getBatchOfFiles(limit, offset);
			offset += limit;
			if (batch.isEmpty()) {
				break;
			}
			// Determine the sub-set that requires some actions
			List<FileActionRequired> actions = callback.filter(batch);
			// Add the sub-set to the temporary table.
			addBatchOfActionsToTempTable(actions.toArray(new FileActionRequired[actions.size()]), tableName);
		} while (batch.size() == batchSize);
		
		return tableName;
	}
	
	public List<ActionRequiredCount> getActionsRequiredCount(long userId, long limit) {
		String tableName = getTempTableName(userId);
		// Every row for one action carries the same identity providers and delegated clients, so any one of them
		// stands for the group
		// The table name is an identifier, so it cannot be bound, and is built only from the numeric user id
		String sql = String.format("SELECT ACTION_TYPE, ACTION_ID, ANY_VALUE(IDENTITY_PROVIDERS) AS IDENTITY_PROVIDERS,"
				+ " ANY_VALUE(DELEGATED_CLIENT_IDS) AS DELEGATED_CLIENT_IDS, COUNT(*) AS COUNT FROM %s"
				+ " GROUP BY ACTION_TYPE, ACTION_ID ORDER BY COUNT DESC LIMIT ?", tableName);
		return jdbcTemplate.query(sql, ACTION_MAPPER, limit);
	}
	
	public void dropActionsRequiredTable(long userId) {
		jdbcTemplate.update(String.format("DROP TEMPORARY TABLE IF EXISTS %S ", getTempTableName(userId)));
	}
	
	private void addBatchOfActionsToTempTable(FileActionRequired[] actions, String tableName) {
		if (actions.length < 1) {
			return;
		}
		String sql = String.format("INSERT IGNORE INTO %S (FILE_ID, ACTION_TYPE, ACTION_ID, IDENTITY_PROVIDERS, DELEGATED_CLIENT_IDS) VALUES (?,?,?,?,?)", tableName);
		jdbcTemplate.batchUpdate(sql, new BatchPreparedStatementSetter() {
			@Override
			public void setValues(PreparedStatement ps, int i) throws SQLException {
				FileActionRequired required = actions[i];
				int index = 0;
				ps.setLong(++index, required.getFileId());
				Action action = required.getAction();
				String identityProviders = null;
				String delegatedClientIds = null;
				if (action instanceof MeetAccessRequirement) {
					ps.setString(++index, ActionType.ACCESS_REQUIREMENT.name());
					ps.setLong(++index, ((MeetAccessRequirement) action).getAccessRequirementId());
				} else if (action instanceof RequestDownload) {
					ps.setString(++index, ActionType.DOWNLOAD_PERMISSION.name());
					ps.setLong(++index, ((RequestDownload) action).getBenefactorId());
				} else if (action instanceof EnableTwoFa) {
					ps.setString(++index, ActionType.ENABLE_TWO_FA.name());
					ps.setLong(++index, ((EnableTwoFa) action).getAccessRequirementId());
				} else if (action instanceof AuthenticateWithIdentityProvider) {
					ps.setString(++index, ActionType.AUTHENTICATE_WITH_IDENTITY_PROVIDER.name());
					ps.setLong(++index, ((AuthenticateWithIdentityProvider) action).getAccessRequirementId());
					identityProviders = JDOSecondaryPropertyUtils
							.writeEnumListToJson(((AuthenticateWithIdentityProvider) action).getIdentityProviders());
				} else if (action instanceof DownloadViaDelegatedClient) {
					ps.setString(++index, ActionType.DOWNLOAD_VIA_DELEGATED_CLIENT.name());
					ps.setLong(++index, ((DownloadViaDelegatedClient) action).getAccessRequirementId());
					delegatedClientIds = JDOSecondaryPropertyUtils
							.writeStringListToJson(((DownloadViaDelegatedClient) action).getDelegatedClientIds());
				} else {
					throw new IllegalStateException("Unknown action type: " + action.getClass().getName());
				}
				setNullableString(ps, ++index, identityProviders);
				setNullableString(ps, ++index, delegatedClientIds);
			}

			@Override
			public int getBatchSize() {
				return actions.length;
			}
		});
	}

	private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
		if (value == null) {
			ps.setNull(index, Types.VARCHAR);
		} else {
			ps.setString(index, value);
		}
	}
}
