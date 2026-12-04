package org.sagebionetworks.repo.manager.grid.internal.replica.view;

import static org.sagebionetworks.repo.model.grid.node.VectorNode.getConstantNodeFromVectorNodeJson;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.commons.io.IOUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.grid.db.GridTransaction;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.Column;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.GridHeader;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowData;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowDataHash;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowMetadata;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowObject;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowValidation;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.RowView;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.SynapseRow;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.Context;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.QueryElement;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.filter.FilterElement;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.query.select.SelectItemElement;
import org.sagebionetworks.repo.manager.grid.util.GridJsonUtils;
import org.sagebionetworks.repo.model.grid.CrdtId;
import org.sagebionetworks.repo.model.grid.GridUtils;
import org.sagebionetworks.repo.model.grid.ReplicaSelectionModel;
import org.sagebionetworks.repo.model.grid.node.ArrayNode;
import org.sagebionetworks.repo.model.grid.node.ConstantNode;
import org.sagebionetworks.repo.model.grid.node.ObjectNode;
import org.sagebionetworks.repo.model.grid.node.RGANode;
import org.sagebionetworks.repo.model.grid.node.VectorNode;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.query.result.QueryResult;
import org.sagebionetworks.repo.model.grid.query.result.Row;
import org.sagebionetworks.repo.model.grid.query.result.SelectColumn;
import org.sagebionetworks.repo.model.jdo.JDOSecondaryPropertyUtils;
import org.sagebionetworks.repo.model.schema.ValidationResults;
import org.sagebionetworks.util.PaginationIterator;
import org.sagebionetworks.util.ValidateArgument;
import org.semver4j.Semver;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;

@Repository
@GridTransaction(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class GridReplicaViewManagerImpl implements GridReplicaViewManager {

	private static final String GRID_INDEX_VIEW_TEMPLATE = loadStringFromClasspath("grid/grid-index-view-template.sql");

	private static RowMapper<RowView> createRowViewMapper(QueryElement query, List<String> orderedSelectColumnName) {
		boolean includeDataHash = Boolean.TRUE.equals(query.getIncludeDataHash());
		return (ResultSet rs, int rowNum) -> {
			ConstantNode[] rowDataConNodes = readSelectedValues(rs.getString("SELECTED_VALS"));
			ValidationResults validationResults = JDOSecondaryPropertyUtils
					.createObjectFromJSON(ValidationResults.class, rs.getString("VAL_RES"));
			if (!Boolean.TRUE.equals(query.getIncludeValidationMessages())) {
				if (validationResults != null) {
					validationResults.setAllValidationMessages(null);
				}
			}
			return new RowView().setArrNodeId(readNullableTimestamp(rs, "AN_REP", "AN_SEQ"))
					.setRowIndex(readNullableLong(rs, "INDEX"))
					.setRowObject(new RowObject()
							.setObjectId(readNullableTimestamp(rs, "RO_REP", "RO_SEQ"))
							.setMetadata(new RowMetadata().setObjectId(readNullableTimestamp(rs, "MO_REP", "MO_SEQ"))
									.setRowValidation(new RowValidation()
											.setValidationResults(validationResults)
											.setConstantId(readNullableTimestamp(rs, "RVC_REP", "RVC_SEQ"))
											.setDataHash(includeDataHash ? rs.getString("VAL_DATA_HASH") : null))
									.setSynapseRow(new SynapseRow().setFromJSON(rs.getString("SYN_ROW"))
											.setConstantId(readNullableTimestamp(rs, "SRC_REP", "SRC_SEQ"))))
							.setData(new RowData()
									.setVectorId(readNullableTimestamp(rs, "VEC_REP", "VEC_SEQ"))
									.setNodes(rowDataConNodes)
									.setRowJsonDocument(GridJsonUtils.gridRowToJsonObject(orderedSelectColumnName, rowDataConNodes))
									.setDataHash(includeDataHash ? RowDataHash.fromVectorJson(rs.getString("VEC_VAL")) : null)));
		};
	}

	private static final Function<List<String>, RowMapper<RowView>> createRowViewAggregationMapper = (List<String> columnNames) -> (ResultSet rs, int rowNum) -> {
		JSONArray rawValues = new JSONArray(rs.getString("SELECTED_VALS"));
		return new RowView().setRowObject(new RowObject().setData(new RowData().setRowJsonDocument(GridJsonUtils.gridRowToJsonObject(columnNames, rawValues))));
	};

	/**
	 * Helper to read a nullable {@link LogicalTimestamp} given the rep and seq
	 * column names;
	 * 
	 * @param rs
	 * @param repName
	 * @param seqName
	 * @return
	 * @throws SQLException
	 */
	public static LogicalTimestamp readNullableTimestamp(ResultSet rs, String repName, String seqName)
			throws SQLException {
		Long rep = readNullableLong(rs, repName);
		Long seq = readNullableLong(rs, seqName);
		return rep == null || seq == null ? null : new LogicalTimestamp().setReplicaId(rep).setSequenceNumber(seq);
	}

	/**
	 * Helper to get nullable long from a result set.
	 * 
	 * @param rs
	 * @param columnName
	 * @return
	 * @throws SQLException
	 */
	public static Long readNullableLong(ResultSet rs, String columnName) throws SQLException {
		long val = rs.getLong(columnName);
		return rs.wasNull() ? null : val;
	}

	/**
	 * Maps a row's SELECTED_VALS array to the CRDT node of each selected column.
	 *
	 * @param selectedValsJson one element per selected column; a JSON null element means the row's
	 *                         data vector has no entry for that column.
	 * @return the nodes that exist, indexed by their position in the selected columns. A column with
	 *         no entry in the row's vector is {@code null} at that position.
	 */
	static ConstantNode[] readSelectedValues(String selectedValsJson) {
		JSONArray selectedVals = new JSONArray(selectedValsJson);
		ConstantNode[] nodes = new ConstantNode[selectedVals.length()];
		for (int i = 0; i < selectedVals.length(); i++) {
			JSONObject nodeJson = selectedVals.optJSONObject(i);
			if (nodeJson != null) {
				nodes[i] = getConstantNodeFromVectorNodeJson(nodeJson);
			}
		}
		return nodes;
	}

	private final GridIndexDao gridIndexDao;

	public GridReplicaViewManagerImpl(GridIndexDao gridIndexDao) {
		super();
		this.gridIndexDao = gridIndexDao;
	}

	@Override
	public List<RowView> querySinglePage(GridHeader header, Long limit, Long offset) {
		return querySinglePage(header, Collections.emptyList(), limit, offset);
	}

	@Override
	public List<RowView> querySinglePage(GridHeader header, List<FilterElement> filters, Long limit, Long offset) {
		ValidateArgument.required(header, "header");
		ValidateArgument.required(filters, "filters");
		ValidateArgument.required(limit, "limit");
		ValidateArgument.required(offset, "offset");
		return querySinglePage(header, new QueryElement().setWhere(filters).setLimit(limit).setOffset(offset));
	}

	@Override
	public List<RowView> querySinglePage(GridHeader header, QueryElement query) {
		ValidateArgument.required(header, "header");
		ValidateArgument.required(query, "query");

		Map<String, Object> params = new HashMap<>();
		params.put("sessionId", GridUtils.gridSessionIdAsLong(header.getSessionId()));
		params.put("replicaId", header.getReplicaId());
		params.put("arrayRep", header.getRowsId().getReplicaId());
		params.put("arraySeq", header.getRowsId().getSequenceNumber());

		StringJoiner joiner = new StringJoiner(",");
		// read the values out of each array in the order defined in the header.
		header.getOrderedColumns().forEach(c -> {
			joiner.add(String.format("JSON_EXTRACT(V1.VEC_VAL, '$.c%d')", c.getVectorIndex()));
		});

		String select = joiner.toString();
		StringBuilder sqlBuilder = new StringBuilder();
		query.toSql(sqlBuilder, params, new Context(header));

		String sql = String.format(GRID_INDEX_VIEW_TEMPLATE, select, sqlBuilder.toString());

		List<SelectColumn> selectColumns = translateSelect(header, query.getSelect());
		List<String> columnNames = selectColumns.stream().map(SelectColumn::getColumnName).collect(Collectors.toList());
		// Choose the appropriate mapper based on whether the query is aggregate
		RowMapper<RowView> mapper = query.isAggregate()
				? createRowViewAggregationMapper.apply(columnNames)
				: createRowViewMapper(query, columnNames);
		return gridIndexDao.query(sql, new MapSqlParameterSource(params), mapper);
	}

	@Override
	public List<RowView> getRowsByVectorIds(GridHeader header, List<LogicalTimestamp> vectorIds) {
		ValidateArgument.required(header, "header");
		ValidateArgument.required(vectorIds, "vectorIds");
		if (vectorIds.isEmpty()) {
			return List.of();
		}
		MapSqlParameterSource params = new MapSqlParameterSource()
				.addValue("sessionId", GridUtils.gridSessionIdAsLong(header.getSessionId()))
				.addValue("replicaId", header.getReplicaId())
				.addValue("arrayRep", header.getRowsId().getReplicaId())
				.addValue("arraySeq", header.getRowsId().getSequenceNumber())
				.addValue("vectorIds", vectorIds.stream()
						.map(id -> new Object[] { id.getReplicaId(), id.getSequenceNumber() }).toList());

		StringJoiner selectedValues = new StringJoiner(",");
		header.getOrderedColumns().forEach(c -> selectedValues.add(String.format("JSON_EXTRACT(V1.VEC_VAL, '$.c%d')", c.getVectorIndex())));

		/*
		 * Starts from the vectors instead of walking the rows array, so the cost depends on the number of IDs, not
		 * on the grid's size. A row's position is not known without the walk, so INDEX is null. Each join matches
		 * the one in grid-index-view-template.sql. STRAIGHT_JOIN keeps the vectors first: with stale statistics,
		 * MySQL can otherwise start from the rows array and read all of it.
		 */
		String sql = String.format("""
				SELECT STRAIGHT_JOIN NULL AS `INDEX`,
					R.NODE_REP AS AN_REP, R.NODE_SEQ AS AN_SEQ,
					O1.OBJ_REP AS RO_REP, O1.OBJ_SEQ AS RO_SEQ,
					V1.VEC_REP AS VEC_REP, V1.VEC_SEQ AS VEC_SEQ,
					JSON_ARRAY(%s) AS SELECTED_VALS,
					O2.OBJ_REP AS MO_REP, O2.OBJ_SEQ AS MO_SEQ,
					O2.OBJ_VAL->>'$.synapseRow[0]' AS SRC_REP,
					O2.OBJ_VAL->>'$.synapseRow[1]' AS SRC_SEQ,
					O2.OBJ_VAL->>'$.rowValidation[0]' AS RVC_REP,
					O2.OBJ_VAL->>'$.rowValidation[1]' AS RVC_SEQ,
					CO1.CON_VAL->>'$[0]' AS VAL_RES,
					CO1.CON_VAL->>'$[0].dataHash' AS VAL_DATA_HASH,
					V1.VEC_VAL AS VEC_VAL,
					CO2.CON_VAL->>'$[0]' AS SYN_ROW
				FROM GRID_REPLICA_VEC V1
				JOIN GRID_REPLICA_OBJ O1 ON (
					O1.SESSION_ID = V1.SESSION_ID
					AND O1.REPLICA_ID = V1.REPLICA_ID
					AND O1.DATA_VEC_REP = V1.VEC_REP
					AND O1.DATA_VEC_SEQ = V1.VEC_SEQ
				) JOIN GRID_REPLICA_RGA R ON (
					R.SESSION_ID = V1.SESSION_ID
					AND R.REPLICA_ID = V1.REPLICA_ID
					AND R.DATA_REP = O1.OBJ_REP
					AND R.DATA_SEQ = O1.OBJ_SEQ
					AND R.CTR_REP = :arrayRep
					AND R.CTR_SEQ = :arraySeq
					AND R.IS_DELETED IS FALSE
				) LEFT JOIN GRID_REPLICA_OBJ O2 ON (
					O2.SESSION_ID = V1.SESSION_ID
					AND O2.REPLICA_ID = V1.REPLICA_ID
					AND CAST(O1.OBJ_VAL->>'$.metadata[0]' AS UNSIGNED) = O2.OBJ_REP
					AND CAST(O1.OBJ_VAL->>'$.metadata[1]' AS UNSIGNED) = O2.OBJ_SEQ
				) LEFT JOIN GRID_REPLICA_CON CO1 ON (
					CO1.SESSION_ID = V1.SESSION_ID
					AND CO1.REPLICA_ID = V1.REPLICA_ID
					AND CAST(O2.OBJ_VAL->>'$.rowValidation[0]' AS UNSIGNED) = CO1.CON_REP
					AND CAST(O2.OBJ_VAL->>'$.rowValidation[1]' AS UNSIGNED) = CO1.CON_SEQ
				) LEFT JOIN GRID_REPLICA_CON CO2 ON (
					CO2.SESSION_ID = V1.SESSION_ID
					AND CO2.REPLICA_ID = V1.REPLICA_ID
					AND CAST(O2.OBJ_VAL->>'$.synapseRow[0]' AS UNSIGNED) = CO2.CON_REP
					AND CAST(O2.OBJ_VAL->>'$.synapseRow[1]' AS UNSIGNED) = CO2.CON_SEQ
				)
				WHERE V1.SESSION_ID = :sessionId
					AND V1.REPLICA_ID = :replicaId
					AND (V1.VEC_REP, V1.VEC_SEQ) IN (:vectorIds)
				""", selectedValues);

		List<String> columnNames = header.getOrderedColumns().stream().map(Column::getName).toList();
		return gridIndexDao.query(sql, params, createRowViewMapper(new QueryElement().setIncludeDataHash(true), columnNames));
	}

	@Override
	public Iterator<RowView> getQueryIterator(GridHeader header, List<FilterElement> filters) {
		return getQueryIterator(header, new QueryElement().setWhere(filters));
	}
	
	@Override
	public Iterator<RowView> getQueryIterator(GridHeader header, QueryElement query) {
		final long ROWS_PER_PAGE = 1_000L;
		final Long callerLimit = query.getLimit();
		final long callerOffset = query.getOffset() != null ? query.getOffset() : 0L;
		return new PaginationIterator<>(
				(long limit, long offset) -> {
					long effectiveLimit = limit;
					if (callerLimit != null) {
						effectiveLimit = Math.min(limit, Math.max(0, callerLimit - offset));
					}
					if (effectiveLimit <= 0) {
						return Collections.emptyList();
					}
					query.setLimit(effectiveLimit);
					query.setOffset(callerOffset + offset);
					return this.querySinglePage(header, query);
				}, ROWS_PER_PAGE);
	}
	
	@Override
	public Optional<GridHeader> readHeader(String gridSessionId, Long replicaId) {
		return readHeader(gridSessionId, replicaId, null);
	}

	@Override
	public Optional<GridHeader> readHeader(String gridSessionId, Long replicaId, Long usersReplicaId) {
		Optional<ObjectNode> rootOpt = gridIndexDao.getRootObject(gridSessionId, replicaId);
		if (rootOpt.isEmpty()) {
			return Optional.empty();
		}
		ObjectNode root = rootOpt.get();
		List<LogicalTimestamp> constantIds = new ArrayList<>();
		LogicalTimestamp selectionId = root.getValue().get("selection");
		LogicalTimestamp selectionConId = null;
		if (selectionId != null && usersReplicaId != null) {
			List<ObjectNode> selections = gridIndexDao.getObjects(gridSessionId, replicaId, List.of(selectionId));
			if (selections.size() == 1) {
				ObjectNode selectionNode = selections.get(0);
				selectionConId = selectionNode.getValue().get(usersReplicaId.toString());
				if(selectionConId != null) {
					constantIds.add(selectionConId);
				}
			}
		}
		LogicalTimestamp docVersionConId = root.getValue().get("doc_version");
		constantIds.add(docVersionConId);

		Map<LogicalTimestamp, ConstantNode> constants = gridIndexDao.getConstants(gridSessionId, replicaId, constantIds)
				.stream().collect(Collectors.toMap(ConstantNode::getId, Function.identity()));

		ConstantNode selectionCon = constants.get(selectionConId);
		ReplicaSelectionModel selectionModel = null;
		if (selectionCon != null) {
			selectionModel = JDOSecondaryPropertyUtils.createEntityFromJSONObject((JSONObject) selectionCon.getConValue().getValue(),
					ReplicaSelectionModel.class);
		}

		ConstantNode docVersion = constants.get(docVersionConId);
		Semver semver = new Semver((String) docVersion.getConValue().getValue());
		if (semver.isGreaterThan(new Semver("0.1.0"))) {
			throw new IllegalArgumentException("Cannot read a document version of: " + semver.toString());
		}
		VectorNode columnNames = gridIndexDao
				.getVectors(gridSessionId, replicaId, List.of(root.getValue().get("columnNames"))).get(0);

		LogicalTimestamp columnOrderArrId = root.getValue().get("columnOrder");
		ArrayNode columnOrder = gridIndexDao.getArrayNode(gridSessionId, replicaId, columnOrderArrId,
				false, 1000L, 0l);

		Map<LogicalTimestamp, Long> columnOrderValues = gridIndexDao
				.getConstants(gridSessionId, replicaId,
						columnOrder.getElements().stream().map(RGANode::getDataId).collect(Collectors.toList()))
				.stream().collect(Collectors.toMap(ConstantNode::getId, (c) -> ((Long) c.getConValue().getValue())));

		List<Column> columns = columnOrder.getElements().stream().map(a -> {
			Long vectorIndex = columnOrderValues.get(a.getDataId());
			String columnName = (String) columnNames.getValues().get(vectorIndex.intValue()).getConValue().getValue();
			return new Column()
				.setVectorIndex(vectorIndex.intValue())
				.setName(columnName)
				.setColumnOrderNodeId(new CrdtId()
					.setRep(a.getId().getReplicaId())
					.setSeq(a.getId().getSequenceNumber())
				);
		}).collect(Collectors.toList());

		Long clockSequenceMaximum = gridIndexDao.getClockSequenceMaximum(gridSessionId, replicaId);

		LogicalTimestamp rowsId = root.getValue().get("rows");
		return Optional.of(new GridHeader().setSessionId(gridSessionId).setReplicaId(replicaId).setRowsId(rowsId)
				.setDocumentVersion(semver).setNodeId(root.getId()).setOrderedColumns(columns)
				.setColumnOrderArrId(columnOrderArrId).setColumnNamesVecId(columnNames.getId())
				.setClockSequenceMaximum(clockSequenceMaximum).setReplicaSelectionModel(selectionModel));
	}

	/**
	 * Helper to load a string from a file on the classpath.
	 * 
	 * @param name
	 * @return
	 */
	private static String loadStringFromClasspath(String name) {
		try (InputStream in = GridReplicaViewManagerImpl.class.getClassLoader().getResourceAsStream(name)) {
			if (in == null) {
				throw new IllegalArgumentException("Cannot find file " + name + " on classpath.");
			}
			return IOUtils.toString(in, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	@Override
	public QueryResult querySinglePageAsQueryResult(GridHeader header, QueryElement query) {
		List<RowView> rowViews = querySinglePage(header, query);
		List<SelectColumn> selectColumns = translateSelect(header, query.getSelect());
		List<Row> rows = rowViews.stream()
				.map(v -> new Row().setValidationResults(translateValidation(v.getRowValidationResults()))
						.setData(v.getRowObject().getData().getRowJsonDocument())
						.setRowId(v.getRowId()))
				.collect(Collectors.toList());
		return new QueryResult().setRows(rows).setSelectColumns(selectColumns);
	}
	
	List<SelectColumn> translateSelect(GridHeader header, List<SelectItemElement> items){
		List<SelectColumn> cols = new ArrayList<>();
		for(int i=0; i<items.size(); i++) {
			SelectItemElement item = items.get(i);
			item.setSelect(new Context(header), Long.valueOf(i), cols);
		}
		return cols;
	}

	org.sagebionetworks.repo.model.grid.query.result.ValidationResults translateValidation(ValidationResults r) {
		if (r == null) {
			return null;
		}
		return new org.sagebionetworks.repo.model.grid.query.result.ValidationResults()
				.setValidationErrorMessage(r.getValidationErrorMessage())
				.setAllValidationMessages(r.getAllValidationMessages()).setIsValid(r.getIsValid());
	}

}
