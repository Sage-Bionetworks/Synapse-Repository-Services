package org.sagebionetworks.repo.model.dbo.curation;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.sagebionetworks.ids.IdGenerator;
import org.sagebionetworks.ids.IdType;
import org.sagebionetworks.repo.model.curation.execution.TaskRun;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEvent;
import org.sagebionetworks.repo.model.curation.execution.TaskRunEventType;
import org.sagebionetworks.repo.model.curation.execution.TaskRunState;
import org.sagebionetworks.repo.model.curation.internal.TaskRunContent;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.transactions.MandatoryWriteTransaction;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class TaskRunDaoImpl implements TaskRunDao {

	private static final RowMapper<DBOTaskRun> ROW_MAPPER = new DBOTaskRun().getTableMapping();
	private static final RowMapper<DBOTaskRunEvent> EVENT_ROW_MAPPER = new DBOTaskRunEvent().getTableMapping();

	private final JdbcTemplate jdbcTemplate;
	private final IdGenerator idGenerator;

	public TaskRunDaoImpl(JdbcTemplate jdbcTemplate, IdGenerator idGenerator) {
		this.jdbcTemplate = jdbcTemplate;
		this.idGenerator = idGenerator;
	}

	@Override
	@WriteTransaction
	public TaskRun create(TaskRun run) {
		Long runId = idGenerator.generateNewId(IdType.CURATION_TASK_RUN_ID);
		Date now = new Date();
		TaskRunContent content = toContent(run).setCreatedOn(now);
		Timestamp createdOn = new Timestamp(now.getTime());
		jdbcTemplate.update("INSERT INTO CURATION_TASK_RUN (ID, ETAG, TASK_ID, STATE, ATTEMPTS, NEXT_ATTEMPT_ON, RESULT_FILE_HANDLE_ID,"
				+ " MODIFIED_ON, HEARTBEAT_SECONDS, RUN) VALUES (?, UUID(), ?, 'PENDING', 0, ?, ?, ?, ?, ?)",
				runId, run.getTaskId(), createdOn, toLong(run.getResultFileHandleId()), createdOn, run.getHeartbeatSeconds(),
				JDOSecondaryPropertyUtils.createJSONFromObject(content));
		return get(runId).orElseThrow(() -> new IllegalStateException("The run was not created."));
	}

	@Override
	public Optional<TaskRun> get(Long runId) {
		return jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE ID = ?", ROW_MAPPER, runId).stream().findFirst()
				.map(TaskRunDaoImpl::toDto);
	}

	@Override
	@MandatoryWriteTransaction
	public Optional<TaskRun> getForUpdate(Long runId) {
		return jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE ID = ? FOR UPDATE", ROW_MAPPER, runId).stream().findFirst()
				.map(TaskRunDaoImpl::toDto);
	}

	@Override
	public List<TaskRun> list(Long taskId, TaskRunState state, long limit, long offset) {
		// Run IDs are issued in creation order, so the (TASK_ID, STATE) index, the (STATE, ID) index or the primary key
		// serves both the filter and the order
		List<DBOTaskRun> page;
		if (taskId != null && state != null) {
			page = jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE TASK_ID = ? AND STATE = ? ORDER BY ID DESC LIMIT ? OFFSET ?", ROW_MAPPER,
					taskId, state.name(), limit, offset);
		} else if (taskId != null) {
			page = jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE TASK_ID = ? ORDER BY ID DESC LIMIT ? OFFSET ?", ROW_MAPPER, taskId, limit,
					offset);
		} else if (state != null) {
			page = jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE STATE = ? ORDER BY ID DESC LIMIT ? OFFSET ?", ROW_MAPPER, state.name(),
					limit, offset);
		} else {
			page = jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN ORDER BY ID DESC LIMIT ? OFFSET ?", ROW_MAPPER, limit, offset);
		}
		return page.stream().map(TaskRunDaoImpl::toDto).collect(Collectors.toList());
	}

	@Override
	@WriteTransaction
	public TaskRun update(TaskRun run) {
		TaskRun current = get(run.getRunId())
				.orElseThrow(() -> new NotFoundException("A run with ID " + run.getRunId() + " does not exist."));
		TaskRunContent content = toContent(run).setCreatedOn(current.getCreatedOn());
		jdbcTemplate.update("UPDATE CURATION_TASK_RUN SET ETAG = UUID(), STATE = ?, RESULT_FILE_HANDLE_ID = ?, MODIFIED_ON = NOW(3), RUN = ? WHERE ID = ?",
				run.getState().name(), toLong(run.getResultFileHandleId()), JDOSecondaryPropertyUtils.createJSONFromObject(content),
				run.getRunId());
		return get(run.getRunId()).orElseThrow(() -> new IllegalStateException("The run was not updated."));
	}

	@Override
	public List<TaskRun> getSilentRunningRuns(Date now, long limit) {
		// The (STATE, MODIFIED_ON) index keeps the scan to RUNNING runs, which are few, and serves the order
		return jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN WHERE STATE = 'RUNNING' AND MODIFIED_ON <= ? - INTERVAL HEARTBEAT_SECONDS SECOND"
				+ " ORDER BY MODIFIED_ON, ID LIMIT ?", ROW_MAPPER, new Timestamp(now.getTime()), limit).stream()
				.map(TaskRunDaoImpl::toDto).collect(Collectors.toList());
	}

	@Override
	public List<Long> getDueRunIds(Date now, long limit) {
		// The (STATE, NEXT_ATTEMPT_ON) index serves both the filter and the order
		return jdbcTemplate.queryForList(
				"SELECT ID FROM CURATION_TASK_RUN WHERE STATE = 'PENDING' AND NEXT_ATTEMPT_ON <= ? ORDER BY NEXT_ATTEMPT_ON, ID LIMIT ?",
				Long.class, new Timestamp(now.getTime()), limit);
	}

	@Override
	@WriteTransaction
	public Optional<Long> claimAttempt(Long runId, Date now, Date nextAttemptOn) {
		int claimed = jdbcTemplate.update("UPDATE CURATION_TASK_RUN SET ATTEMPTS = ATTEMPTS + 1, NEXT_ATTEMPT_ON = ?, ETAG = UUID()"
				+ " WHERE ID = ? AND STATE = 'PENDING' AND NEXT_ATTEMPT_ON <= ?",
				new Timestamp(nextAttemptOn.getTime()), runId, new Timestamp(now.getTime()));
		if (claimed == 0) {
			return Optional.empty();
		}
		// The row lock taken by the update keeps other claims out until this transaction ends
		return Optional.of(jdbcTemplate.queryForObject("SELECT ATTEMPTS FROM CURATION_TASK_RUN WHERE ID = ?", Long.class, runId));
	}

	@Override
	@WriteTransaction
	public boolean bindRefreshToken(Long runId, Long refreshTokenId) {
		return jdbcTemplate.update(
				"UPDATE CURATION_TASK_RUN SET REFRESH_TOKEN_ID = ?, ETAG = UUID(), MODIFIED_ON = NOW(3) WHERE ID = ? AND REFRESH_TOKEN_ID IS NULL",
				refreshTokenId, runId) == 1;
	}

	@Override
	public Optional<Long> getRunIdForRefreshToken(Long refreshTokenId) {
		return jdbcTemplate.queryForList("SELECT ID FROM CURATION_TASK_RUN WHERE REFRESH_TOKEN_ID = ?", Long.class, refreshTokenId)
				.stream().findFirst();
	}

	@Override
	public Optional<Long> getRefreshTokenId(Long runId) {
		return jdbcTemplate.queryForList("SELECT REFRESH_TOKEN_ID FROM CURATION_TASK_RUN WHERE ID = ?", Long.class, runId).stream()
				.filter(Objects::nonNull).findFirst();
	}

	@Override
	@WriteTransaction
	public TaskRunEvent addEvent(TaskRunEvent event) {
		Long eventId = idGenerator.generateNewId(IdType.CURATION_TASK_RUN_EVENT_ID);
		jdbcTemplate.update("INSERT INTO CURATION_TASK_RUN_EVENT (RUN_ID, ID, EVENT_TYPE, CREATED_ON, PRINCIPAL_ID, ATTEMPT, HTTP_STATUS, MESSAGE)"
				+ " VALUES (?, ?, ?, NOW(3), ?, ?, ?, ?)",
				event.getRunId(), eventId, event.getType().name(), toLong(event.getPrincipalId()), event.getAttempt(), event.getHttpStatus(),
				truncate(event.getMessage()));
		// Migration finds a changed run by its etag, which is how the new event of a secondary table is copied
		jdbcTemplate.update("UPDATE CURATION_TASK_RUN SET ETAG = UUID() WHERE ID = ?", event.getRunId());
		return toDto(jdbcTemplate.queryForObject("SELECT * FROM CURATION_TASK_RUN_EVENT WHERE RUN_ID = ? AND ID = ?", EVENT_ROW_MAPPER,
				event.getRunId(), eventId));
	}

	@Override
	public List<TaskRunEvent> listEvents(Long runId, long limit, long offset) {
		// Event IDs are issued in the order the events happen, and the (RUN_ID, ID) primary key serves the filter and the order
		return jdbcTemplate.query("SELECT * FROM CURATION_TASK_RUN_EVENT WHERE RUN_ID = ? ORDER BY ID LIMIT ? OFFSET ?", EVENT_ROW_MAPPER,
				runId, limit, offset).stream().map(TaskRunDaoImpl::toDto).collect(Collectors.toList());
	}

	/**
	 * MESSAGE counts characters, so a message is cut at a code point
	 */
	private static String truncate(String message) {
		if (message == null || message.codePointCount(0, message.length()) <= MAX_EVENT_MESSAGE_LENGTH) {
			return message;
		}
		return message.substring(0, message.offsetByCodePoints(0, MAX_EVENT_MESSAGE_LENGTH));
	}

	private static TaskRunEvent toDto(DBOTaskRunEvent dbo) {
		return new TaskRunEvent()
				.setEventId(dbo.getId())
				.setRunId(dbo.getRunId())
				.setType(TaskRunEventType.valueOf(dbo.getEventType()))
				.setOccurredOn(new Date(dbo.getCreatedOn().getTime()))
				.setPrincipalId(dbo.getPrincipalId() == null ? null : dbo.getPrincipalId().toString())
				.setAttempt(dbo.getAttempt())
				.setHttpStatus(dbo.getHttpStatus())
				.setMessage(dbo.getMessage());
	}

	/**
	 * @return the fields of the run that have no column; the DAO sets createdOn
	 */
	private static TaskRunContent toContent(TaskRun dto) {
		return new TaskRunContent()
				.setTrigger(dto.getTrigger())
				.setSubmittedBy(dto.getSubmittedBy())
				.setRunAs(dto.getRunAs())
				.setExecutorId(dto.getExecutorId())
				.setOutcome(dto.getOutcome())
				.setProgress(dto.getProgress())
				.setMessage(dto.getMessage())
				.setSubmissionEntityId(dto.getSubmissionEntityId())
				.setSubmissionVersionNumber(dto.getSubmissionVersionNumber())
				.setBatchId(dto.getBatchId())
				.setAttestationTextVersion(dto.getAttestationTextVersion())
				.setTraceparent(dto.getTraceparent());
	}

	private static TaskRun toDto(DBOTaskRun dbo) {
		TaskRunContent content = JDOSecondaryPropertyUtils.createObjectFromJSON(TaskRunContent.class, dbo.getRunJson());
		return new TaskRun()
				.setRunId(dbo.getId())
				.setTaskId(dbo.getTaskId())
				.setState(TaskRunState.valueOf(dbo.getState()))
				.setResultFileHandleId(dbo.getResultFileHandleId() == null ? null : dbo.getResultFileHandleId().toString())
				.setTrigger(content.getTrigger())
				.setSubmittedBy(content.getSubmittedBy())
				.setRunAs(content.getRunAs())
				.setExecutorId(content.getExecutorId())
				.setOutcome(content.getOutcome())
				.setProgress(content.getProgress())
				.setMessage(content.getMessage())
				.setSubmissionEntityId(content.getSubmissionEntityId())
				.setSubmissionVersionNumber(content.getSubmissionVersionNumber())
				.setBatchId(content.getBatchId())
				.setAttestationTextVersion(content.getAttestationTextVersion())
				.setTraceparent(content.getTraceparent())
				.setCreatedOn(content.getCreatedOn())
				.setModifiedOn(new Date(dbo.getModifiedOn().getTime()))
				.setHeartbeatSeconds(dbo.getHeartbeatSeconds());
	}

	private static Long toLong(String value) {
		return value == null ? null : Long.valueOf(value);
	}

}
