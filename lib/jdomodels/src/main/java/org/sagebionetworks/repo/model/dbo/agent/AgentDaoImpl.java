package org.sagebionetworks.repo.model.dbo.agent;

import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_ACT_SETTINGS_ETAG;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_ACT_SETTINGS_MODIFIED_BY;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_ACT_SETTINGS_MODIFIED_ON;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_ACT_SETTINGS_REGISTRATION_ID;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_ACT_SETTINGS_SETTINGS;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_AWS_AGENT_ID;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_AWS_ALIAS_ID;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_CREATED_ON;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_DEFINITION;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_REGISTERED_BY;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_REGISTRATION_ID;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_REG_TYPE;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_ACCESS_LEVEL;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_CONTEXT;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_CREATED_BY;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_CREATED_ON;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_ETAG;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_MODIFIED_ON;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_REGISTRATION_ID;
import static org.sagebionetworks.repo.model.query.jdo.SqlConstants.COL_AGENT_SESSION_SESSION_ID;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.annotation.PostConstruct;

import org.sagebionetworks.ids.IdGenerator;
import org.sagebionetworks.ids.IdType;
import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.agent.AgentAccessLevel;
import org.sagebionetworks.repo.model.agent.AgentRegistration;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettings;
import org.sagebionetworks.repo.model.agent.AgentRegistrationActSettingsBundle;
import org.sagebionetworks.repo.model.agent.AgentRegistrationRequest;
import org.sagebionetworks.repo.model.agent.AgentSession;
import org.sagebionetworks.repo.model.agent.AgentType;
import org.sagebionetworks.repo.model.agent.SessionContext;
import org.sagebionetworks.repo.model.agent.TraceEvent;
import org.sagebionetworks.repo.model.agent.internal.SupervisorAgentDefinition;
import org.sagebionetworks.repo.model.dbo.DBOBasicDao;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.transactions.NewWriteTransaction;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.util.JsonEntityUtils;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class AgentDaoImpl implements AgentDao {

	private final IdGenerator idGenerator;
	private final DBOBasicDao basicDao;
	private final JdbcTemplate jdbcTemplate;

	private final RowMapper<AgentSession> SESSION_MAPPER = (ResultSet rs, int rowNum) -> {
		return new AgentSession().setSessionId(rs.getString(COL_AGENT_SESSION_SESSION_ID))
				.setAgentAccessLevel(AgentAccessLevel.valueOf(rs.getString(COL_AGENT_SESSION_ACCESS_LEVEL)))
				.setStartedBy(rs.getLong(COL_AGENT_SESSION_CREATED_BY))
				.setStartedOn(rs.getTimestamp(COL_AGENT_SESSION_CREATED_ON))
				.setModifiedOn(rs.getTimestamp(COL_AGENT_SESSION_MODIFIED_ON))
				.setAgentRegistrationId(rs.getString(COL_AGENT_SESSION_REGISTRATION_ID))
				.setEtag(rs.getString(COL_AGENT_SESSION_ETAG)).setSessionContext(
						JsonEntityUtils.fromJsonString(rs.getString(COL_AGENT_SESSION_CONTEXT), SessionContext.class));
	};

	private final RowMapper<AgentRegistration> REGISTATION_MAPPER = (ResultSet rs, int rowNum) -> {
		AgentRegistration registration = new AgentRegistration()
				.setAgentRegistrationId(rs.getString(COL_AGENT_REG_REGISTRATION_ID))
				.setAwsAgentId(rs.getString(COL_AGENT_REG_AWS_AGENT_ID))
				.setAwsAliasId(rs.getString(COL_AGENT_REG_AWS_ALIAS_ID))
				.setRegisteredOn(rs.getTimestamp(COL_AGENT_REG_CREATED_ON))
				.setType(AgentType.valueOf(rs.getString(COL_AGENT_REG_TYPE)))
				.setRegisteredBy(rs.getObject(COL_AGENT_REG_REGISTERED_BY, Long.class));
		SupervisorAgentDefinition definition = JDOSecondaryPropertyUtils
				.createObjectFromJSON(SupervisorAgentDefinition.class, rs.getString(COL_AGENT_REG_DEFINITION));
		if (definition != null) {
			registration.setName(definition.getName()).setDescription(definition.getDescription())
					.setInstructions(definition.getInstructions()).setModel(definition.getModel())
					.setDelegatedSpecialists(definition.getDelegatedSpecialists())
					.setKnowledgeBases(definition.getKnowledgeBases())
					.setResponseMetadataSchemaId(definition.getResponseMetadataSchemaId());
		}
		return registration;
	};

	private final RowMapper<AgentRegistrationActSettingsBundle> ACT_SETTINGS_MAPPER = (ResultSet rs, int rowNum) -> {
		return new AgentRegistrationActSettingsBundle()
				.setAgentRegistrationId(Long.toString(rs.getLong(COL_AGENT_REG_ACT_SETTINGS_REGISTRATION_ID)))
				.setEtag(rs.getString(COL_AGENT_REG_ACT_SETTINGS_ETAG))
				.setModifiedOn(rs.getTimestamp(COL_AGENT_REG_ACT_SETTINGS_MODIFIED_ON))
				.setModifiedBy(Long.toString(rs.getLong(COL_AGENT_REG_ACT_SETTINGS_MODIFIED_BY)))
				.setSettings(JsonEntityUtils.fromJsonString(rs.getString(COL_AGENT_REG_ACT_SETTINGS_SETTINGS),
						AgentRegistrationActSettings.class));
	};

	@Autowired
	public AgentDaoImpl(IdGenerator idGenerator, DBOBasicDao basicDao, JdbcTemplate jdbcTemplate) {
		super();
		this.idGenerator = idGenerator;
		this.basicDao = basicDao;
		this.jdbcTemplate = jdbcTemplate;
	}
	
	@PostConstruct
	public void bootstrap() {
		jdbcTemplate.update(
				"INSERT IGNORE INTO AGENT_REGISTRATION (REGISTRATION_ID, AWS_AGENT_ID, AWS_ALIAS_ID, AGENT_TYPE, CREATED_ON) VALUES (?,?,?,?,?)",
				DBOAgentSession.BOOTSTRAP_REGISTRATION_ID, "KVLLOFNAR0", "TSTALIASID", AgentType.BASELINE.name(),
				new Timestamp(System.currentTimeMillis()));
	}

	@WriteTransaction
	@Override
	public AgentSession createSession(Long userId, AgentAccessLevel accessLevel, String registrationId,
			SessionContext context) {
		ValidateArgument.required(userId, "userId");
		ValidateArgument.required(accessLevel, "accessLevel");
		ValidateArgument.required(registrationId, "registrationId");
		Timestamp now = new Timestamp(System.currentTimeMillis());
		DBOAgentSession dbo = new DBOAgentSession().setId(idGenerator.generateNewId(IdType.AGENT_SESSION_ID))
				.setEtag(UUID.randomUUID().toString()).setCreatedBy(userId).setCreatedOn(now).setModifiedOn(now)
				.setSessionId(UUID.randomUUID().toString()).setRegistrationId(Long.parseLong(registrationId))
				.setAccessLevel(accessLevel.name()).setContextJson(JsonEntityUtils.toJsonString(context));
		basicDao.createNew(dbo);
		return getAgentSession(dbo.getSessionId()).get();
	}

	@Override
	public Optional<AgentSession> getAgentSession(String sessionId) {
		ValidateArgument.required(sessionId, sessionId);
		try {
			return Optional.of(jdbcTemplate.queryForObject("SELECT * FROM AGENT_SESSION WHERE SESSION_ID = ?",
					SESSION_MAPPER, sessionId));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

	@WriteTransaction
	@Override
	public AgentSession updateSession(String sessionId, AgentAccessLevel accessLevel) {
		ValidateArgument.required(sessionId, "sessionId");
		ValidateArgument.required(accessLevel, "accessLevel");
		jdbcTemplate.update(
				"UPDATE AGENT_SESSION SET ETAG = UUID(), MODIFIED_ON = NOW(), ACCESS_LEVEL = ? WHERE SESSION_ID = ?",
				accessLevel.name(), sessionId);
		return getAgentSession(sessionId).get();
	}

	@WriteTransaction
	@Override
	public void truncateAll() {
		jdbcTemplate.update("DELETE FROM AGENT_REGISTRATION_ACT_SETTINGS WHERE REGISTRATION_ID > -1");
		jdbcTemplate.update("DELETE FROM AGENT_REGISTRATION WHERE REGISTRATION_ID > 1");
		jdbcTemplate.update("DELETE FROM AGENT_SESSION WHERE ID > 0");
	}

	@WriteTransaction
	@Override
	public AgentRegistrationActSettingsBundle setAgentRegistrationActSettings(String registrationId, Long modifiedBy,
			String etag, AgentRegistrationActSettings settings) {
		ValidateArgument.required(registrationId, "registrationId");
		ValidateArgument.required(modifiedBy, "modifiedBy");
		ValidateArgument.required(settings, "settings");
		long registrationIdLong = Long.parseLong(registrationId);
		// Optimistic concurrency control: when settings already exist the caller must present the current etag.
		getCurrentSettingsEtagForUpdate(registrationIdLong).ifPresent(currentEtag -> {
			if (!currentEtag.equals(etag)) {
				throw new ConflictingUpdateException("The settings for agent registration '" + registrationId
						+ "' have changed since they were last read. Please fetch the latest settings and try again.");
			}
		});
		String settingsJson = JsonEntityUtils.toJsonString(settings);
		jdbcTemplate.update(
				"INSERT INTO AGENT_REGISTRATION_ACT_SETTINGS (REGISTRATION_ID, ETAG, MODIFIED_ON, MODIFIED_BY, SETTINGS)"
						+ " VALUES (?, UUID(), NOW(3), ?, ?)"
						+ " ON DUPLICATE KEY UPDATE ETAG = UUID(), MODIFIED_ON = NOW(3), MODIFIED_BY = ?, SETTINGS = ?",
				registrationIdLong, modifiedBy, settingsJson, modifiedBy, settingsJson);
		return getAgentRegistrationActSettings(registrationId).get();
	}

	private Optional<String> getCurrentSettingsEtagForUpdate(long registrationIdLong) {
		try {
			return Optional.of(jdbcTemplate.queryForObject(
					"SELECT ETAG FROM AGENT_REGISTRATION_ACT_SETTINGS WHERE REGISTRATION_ID = ? FOR UPDATE", String.class,
					registrationIdLong));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

	@Override
	public Optional<AgentRegistrationActSettingsBundle> getAgentRegistrationActSettings(String registrationId) {
		ValidateArgument.required(registrationId, "registrationId");
		try {
			return Optional.of(jdbcTemplate.queryForObject(
					"SELECT * FROM AGENT_REGISTRATION_ACT_SETTINGS WHERE REGISTRATION_ID = ?", ACT_SETTINGS_MAPPER,
					Long.parseLong(registrationId)));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

	@NewWriteTransaction
	@Override
	public void addTraceToJob(String jobId, long timestamp, String message) {
		ValidateArgument.required(jobId, "jobId");
		ValidateArgument.required(message, "message");
		long jobIdLong = Long.parseLong(jobId);
		jdbcTemplate.update(
				"INSERT INTO AGENT_TRACE (JOB_ID, TIME_STAMP, MESSAGE) VALUES (?,?,?) ON DUPLICATE KEY UPDATE MESSAGE = ?",
				jobIdLong, timestamp, message, message);

	}

	@Override
	public List<TraceEvent> listTraceEvents(String jobId, Long timestamp) {
		ValidateArgument.required(jobId, "jobId");
		Long jobIdLong = Long.parseLong(jobId);
		if (timestamp == null) {
			timestamp = 0L;
		}
		return jdbcTemplate.query(
				"SELECT TIME_STAMP, MESSAGE FROM AGENT_TRACE WHERE JOB_ID = ? AND TIME_STAMP > ? ORDER BY TIME_STAMP ASC",
				(ResultSet rs, int rowNum) -> {
					return new TraceEvent().setTimestamp(rs.getLong("TIME_STAMP")).setMessage(rs.getString("MESSAGE"));
				}, jobIdLong, timestamp);
	}

	@WriteTransaction
	@Override
	public AgentRegistration createOrGetRegistration(AgentType type, AgentRegistrationRequest request) {
		ValidateArgument.required(type, "type");
		ValidateArgument.requirement(!AgentType.SUPERVISOR.equals(type),
				"Use createOrGetSupervisorRegistration() for a SUPERVISOR registration.");
		return getRegistration(request).orElseGet(() -> {
			long regId = idGenerator.generateNewId(IdType.AGENT_REGISTRATION_ID);
			jdbcTemplate.update(
					"INSERT IGNORE INTO AGENT_REGISTRATION (REGISTRATION_ID, AWS_AGENT_ID, AWS_ALIAS_ID, AGENT_TYPE, CREATED_ON) VALUES (?,?,?,?,?)",
					regId, request.getAwsAgentId(), request.getAwsAliasId(), type.name(), new Timestamp(System.currentTimeMillis()));
			return getRegistration(request).get();
		});
	}

	@WriteTransaction
	@Override
	public AgentRegistration createOrGetSupervisorRegistration(Long registeredBy, SupervisorAgentDefinition definition) {
		ValidateArgument.required(registeredBy, "registeredBy");
		ValidateArgument.required(definition, "definition");
		// An agent is defined by its content alone, so registeredBy is not part of the hash: identical definitions
		// from different users share one registration.
		String definitionHash = SupervisorAgentDefinitionHash.compute(definition);
		return getRegistrationByDefinitionHash(definitionHash).orElseGet(() -> {
			long regId = idGenerator.generateNewId(IdType.AGENT_REGISTRATION_ID);
			// INSERT IGNORE so a concurrent registration of the same definition loses the race on the unique hash
			// key and both callers read back the same row.
			jdbcTemplate.update(
					"INSERT IGNORE INTO AGENT_REGISTRATION (REGISTRATION_ID, AGENT_TYPE, CREATED_ON, DEFINITION, DEFINITION_HASH, REGISTERED_BY) VALUES (?,?,NOW(3),?,?,?)",
					regId, AgentType.SUPERVISOR.name(), JDOSecondaryPropertyUtils.createJSONFromObject(definition),
					definitionHash, registeredBy);
			return getRegistrationByDefinitionHash(definitionHash).get();
		});
	}

	Optional<AgentRegistration> getRegistrationByDefinitionHash(String definitionHash) {
		try {
			return Optional.of(jdbcTemplate.queryForObject("SELECT * FROM AGENT_REGISTRATION WHERE DEFINITION_HASH = ?",
					REGISTATION_MAPPER, definitionHash));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

	Optional<AgentRegistration> getRegistration(AgentRegistrationRequest request) {
		ValidateArgument.required(request, "request");
		ValidateArgument.required(request.getAwsAgentId(), "request.awsAgentId");
		ValidateArgument.required(request.getAwsAliasId(), "request.awsAliasId");
		try {
			return Optional.of(jdbcTemplate.queryForObject(
					"SELECT * FROM AGENT_REGISTRATION WHERE AWS_AGENT_ID = ? AND AWS_ALIAS_ID = ?", REGISTATION_MAPPER,
					request.getAwsAgentId(), request.getAwsAliasId()));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

	@Override
	public Optional<AgentRegistration> getRegeistration(String registrationId) {
		ValidateArgument.required(registrationId, "registrationId");
		try {
			return Optional.of(jdbcTemplate.queryForObject("SELECT * FROM AGENT_REGISTRATION WHERE REGISTRATION_ID = ?",
					REGISTATION_MAPPER, registrationId));
		} catch (EmptyResultDataAccessException e) {
			return Optional.empty();
		}
	}

}
