package org.sagebionetworks.repo.model.dbo.curation;

import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.sagebionetworks.repo.model.curation.execution.TaskExecutorRegistration;
import org.sagebionetworks.repo.model.curation.internal.TaskExecutorContent;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.transactions.MandatoryWriteTransaction;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.sagebionetworks.repo.web.NotFoundException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class TaskExecutorDaoImpl implements TaskExecutorDao {

	private static final String CONSTRAINT_EXECUTOR_ID = "TASK_EXECUTOR_EXECUTOR_ID";

	private static final RowMapper<DBOTaskExecutor> ROW_MAPPER = new DBOTaskExecutor().getTableMapping();

	private final JdbcTemplate jdbcTemplate;

	public TaskExecutorDaoImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	@WriteTransaction
	public TaskExecutorRegistration create(Long createdBy, TaskExecutorRegistration registration) {
		Date now = new Date();
		TaskExecutorContent content = toContent(registration).setCreatedBy(createdBy.toString()).setCreatedOn(now).setModifiedOn(now);
		try {
			jdbcTemplate.update("INSERT INTO TASK_EXECUTOR (CLIENT_ID, EXECUTOR_ID, ETAG, REGISTRATION) VALUES (?, ?, UUID(), ?)",
					Long.parseLong(registration.getOauthClientId()), registration.getExecutorId(),
					JDOSecondaryPropertyUtils.createJSONFromObject(content));
		} catch (DuplicateKeyException e) {
			// The only unique keys are the executorId and the primary key, the OAuth client
			if (Objects.toString(e.getMostSpecificCause().getMessage(), "").contains(CONSTRAINT_EXECUTOR_ID)) {
				throw new IllegalArgumentException("An executor with ID '" + registration.getExecutorId() + "' already exists.", e);
			}
			throw new IllegalArgumentException("The OAuth client " + registration.getOauthClientId() + " is already registered as an executor.", e);
		}
		return get(registration.getExecutorId()).orElseThrow(() -> new IllegalStateException("The executor was not created."));
	}

	@Override
	public Optional<TaskExecutorRegistration> get(String executorId) {
		return jdbcTemplate.query("SELECT * FROM TASK_EXECUTOR WHERE EXECUTOR_ID = ?", ROW_MAPPER, executorId).stream().findFirst()
				.map(TaskExecutorDaoImpl::toDto);
	}

	@Override
	public List<TaskExecutorRegistration> list(long limit, long offset) {
		return jdbcTemplate.query("SELECT * FROM TASK_EXECUTOR ORDER BY EXECUTOR_ID LIMIT ? OFFSET ?", ROW_MAPPER, limit, offset).stream()
				.map(TaskExecutorDaoImpl::toDto).collect(Collectors.toList());
	}

	@Override
	public boolean isExecutorClient(String oauthClientId) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM TASK_EXECUTOR WHERE CLIENT_ID = ?", Long.class, Long.parseLong(oauthClientId)) > 0;
	}

	@Override
	@MandatoryWriteTransaction
	public Optional<String> getExecutorIdForShare(String oauthClientId) {
		return jdbcTemplate.queryForList("SELECT EXECUTOR_ID FROM TASK_EXECUTOR WHERE CLIENT_ID = ? FOR SHARE", String.class,
				Long.parseLong(oauthClientId)).stream().findFirst();
	}

	@Override
	@WriteTransaction
	public TaskExecutorRegistration update(TaskExecutorRegistration registration) {
		TaskExecutorRegistration current = get(registration.getExecutorId())
				.orElseThrow(() -> new NotFoundException("An executor with ID '" + registration.getExecutorId() + "' does not exist."));
		TaskExecutorContent content = toContent(registration).setCreatedBy(current.getCreatedBy()).setCreatedOn(current.getCreatedOn())
				.setModifiedOn(new Date());
		jdbcTemplate.update("UPDATE TASK_EXECUTOR SET ETAG = UUID(), REGISTRATION = ? WHERE EXECUTOR_ID = ?",
				JDOSecondaryPropertyUtils.createJSONFromObject(content), registration.getExecutorId());
		return get(registration.getExecutorId()).orElseThrow(() -> new IllegalStateException("The executor was not updated."));
	}

	@Override
	@WriteTransaction
	public void delete(String executorId) {
		jdbcTemplate.update("DELETE FROM TASK_EXECUTOR WHERE EXECUTOR_ID = ?", executorId);
	}

	/**
	 * @return the caller-writable fields of the registration that have no column; the DAO sets createdBy, createdOn and
	 *         modifiedOn
	 */
	private static TaskExecutorContent toContent(TaskExecutorRegistration dto) {
		return new TaskExecutorContent()
				.setEndpointUrl(dto.getEndpointUrl())
				.setLaunch(dto.getLaunch())
				.setSupportedTaskProperties(dto.getSupportedTaskProperties())
				.setDescription(dto.getDescription())
				.setTraceUrlTemplate(dto.getTraceUrlTemplate());
	}

	private static TaskExecutorRegistration toDto(DBOTaskExecutor dbo) {
		TaskExecutorContent content = JDOSecondaryPropertyUtils.createObjectFromJSON(TaskExecutorContent.class, dbo.getRegistrationJson());
		return new TaskExecutorRegistration()
				.setExecutorId(dbo.getExecutorId())
				.setOauthClientId(dbo.getClientId().toString())
				.setEndpointUrl(content.getEndpointUrl())
				.setLaunch(content.getLaunch())
				.setSupportedTaskProperties(content.getSupportedTaskProperties())
				.setDescription(content.getDescription())
				.setTraceUrlTemplate(content.getTraceUrlTemplate())
				.setCreatedBy(content.getCreatedBy())
				.setCreatedOn(content.getCreatedOn())
				.setModifiedOn(content.getModifiedOn());
	}

}
