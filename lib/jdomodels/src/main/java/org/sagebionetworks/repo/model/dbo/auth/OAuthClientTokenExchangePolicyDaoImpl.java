package org.sagebionetworks.repo.model.dbo.auth;

import java.util.Date;
import java.util.Optional;

import org.sagebionetworks.repo.model.ConflictingUpdateException;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.model.oauth.OAuthClientTokenExchangePolicy;
import org.sagebionetworks.repo.model.oauth.internal.OAuthClientTokenExchangePolicyContent;
import org.sagebionetworks.repo.transactions.MandatoryWriteTransaction;
import org.sagebionetworks.repo.transactions.WriteTransaction;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class OAuthClientTokenExchangePolicyDaoImpl implements OAuthClientTokenExchangePolicyDao {

	private static final RowMapper<DBOOAuthClientTokenExchangePolicy> ROW_MAPPER = new DBOOAuthClientTokenExchangePolicy().getTableMapping();

	private final JdbcTemplate jdbcTemplate;

	public OAuthClientTokenExchangePolicyDaoImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public Optional<OAuthClientTokenExchangePolicy> get(String clientId) {
		return jdbcTemplate.query("SELECT * FROM OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY WHERE CLIENT_ID = ?", ROW_MAPPER, Long.parseLong(clientId))
				.stream().findFirst().map(OAuthClientTokenExchangePolicyDaoImpl::toDto);
	}

	@Override
	@MandatoryWriteTransaction
	public Optional<OAuthClientTokenExchangePolicy> getForShare(String clientId) {
		return jdbcTemplate.query("SELECT * FROM OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY WHERE CLIENT_ID = ? FOR SHARE", ROW_MAPPER, Long.parseLong(clientId))
				.stream().findFirst().map(OAuthClientTokenExchangePolicyDaoImpl::toDto);
	}

	@Override
	@WriteTransaction
	public OAuthClientTokenExchangePolicy put(Long modifiedBy, OAuthClientTokenExchangePolicy policy) {
		String json = JDOSecondaryPropertyUtils.createJSONFromObject(toContent(policy).setModifiedBy(modifiedBy.toString()).setModifiedOn(new Date()));
		long clientId = Long.parseLong(policy.getClientId());
		if (policy.getEtag() == null) {
			try {
				jdbcTemplate.update("INSERT INTO OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY (CLIENT_ID, ETAG, POLICY) VALUES (?, UUID(), ?)", clientId, json);
			} catch (DuplicateKeyException e) {
				throw new ConflictingUpdateException("The OAuth client " + clientId + " already has an exchange policy; replace it with its current etag.");
			}
		} else if (jdbcTemplate.update("UPDATE OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY SET ETAG = UUID(), POLICY = ? WHERE CLIENT_ID = ? AND ETAG = ?", json,
				clientId, policy.getEtag()) == 0) {
			throw new ConflictingUpdateException("The exchange policy of the OAuth client " + clientId
					+ " was changed or deleted since you last fetched it; fetch it again and reapply your changes.");
		}
		return get(policy.getClientId()).orElseThrow(() -> new IllegalStateException("The policy was not written."));
	}

	@Override
	@WriteTransaction
	public void delete(String clientId) {
		jdbcTemplate.update("DELETE FROM OAUTH_CLIENT_TOKEN_EXCHANGE_POLICY WHERE CLIENT_ID = ?", Long.parseLong(clientId));
	}

	/**
	 * @return the caller-writable fields of the policy that have no column; the DAO sets modifiedBy and modifiedOn
	 */
	private static OAuthClientTokenExchangePolicyContent toContent(OAuthClientTokenExchangePolicy dto) {
		return new OAuthClientTokenExchangePolicyContent()
				.setMaxScopes(dto.getMaxScopes())
				.setSubjectTokenLifetimeSeconds(dto.getSubjectTokenLifetimeSeconds())
				.setAccessTokenLifetimeSeconds(dto.getAccessTokenLifetimeSeconds())
				.setAllowRefresh(dto.getAllowRefresh())
				.setMaxDelegationLifetimeSeconds(dto.getMaxDelegationLifetimeSeconds())
				.setAllowExecutionConsent(dto.getAllowExecutionConsent());
	}

	private static OAuthClientTokenExchangePolicy toDto(DBOOAuthClientTokenExchangePolicy dbo) {
		OAuthClientTokenExchangePolicyContent content = JDOSecondaryPropertyUtils.createObjectFromJSON(OAuthClientTokenExchangePolicyContent.class,
				dbo.getPolicyJson());
		return new OAuthClientTokenExchangePolicy()
				.setClientId(dbo.getClientId().toString())
				.setMaxScopes(content.getMaxScopes())
				.setSubjectTokenLifetimeSeconds(content.getSubjectTokenLifetimeSeconds())
				.setAccessTokenLifetimeSeconds(content.getAccessTokenLifetimeSeconds())
				.setAllowRefresh(content.getAllowRefresh())
				.setMaxDelegationLifetimeSeconds(content.getMaxDelegationLifetimeSeconds())
				.setAllowExecutionConsent(content.getAllowExecutionConsent())
				.setEtag(dbo.getEtag())
				.setModifiedOn(content.getModifiedOn())
				.setModifiedBy(content.getModifiedBy());
	}

}
