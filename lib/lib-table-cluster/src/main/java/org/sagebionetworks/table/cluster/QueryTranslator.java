package org.sagebionetworks.table.cluster;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.BooleanUtils;
import org.sagebionetworks.repo.model.dao.table.TableType;
import org.sagebionetworks.repo.model.entity.IdAndVersion;
import org.sagebionetworks.repo.model.table.ColumnModel;
import org.sagebionetworks.repo.model.table.DerivationKind;
import org.sagebionetworks.repo.model.table.SelectColumn;
import org.sagebionetworks.repo.model.table.TableConstants;
import org.sagebionetworks.table.cluster.description.ColumnToAdd;
import org.sagebionetworks.table.cluster.description.QueryIndexDescription;
import org.sagebionetworks.table.cluster.resolution.ColumnSource;
import org.sagebionetworks.table.cluster.resolution.ColumnSourceResolver;
import org.sagebionetworks.table.cluster.resolution.ResolvedColumn;
import org.sagebionetworks.table.cluster.utils.TableModelUtils;
import org.sagebionetworks.table.query.ParseException;
import org.sagebionetworks.table.query.TableQueryParser;
import org.sagebionetworks.table.query.model.DerivedColumn;
import org.sagebionetworks.table.query.model.QueryExpression;
import org.sagebionetworks.table.query.model.QuerySpecification;
import org.sagebionetworks.table.query.model.SelectList;
import org.sagebionetworks.table.query.model.SetFunctionSpecification;
import org.sagebionetworks.table.query.model.SetFunctionType;
import org.sagebionetworks.table.query.model.SqlContext;
import org.sagebionetworks.table.query.model.TextMatchesPredicate;
import org.sagebionetworks.table.query.model.WithListElement;
import org.sagebionetworks.table.query.util.SqlElementUtils;
import org.sagebionetworks.util.ValidateArgument;

/**
 * Provides the translation from the user provided SQL query to the SQL that
 * will be executed against the actual index.
 */
public class QueryTranslator implements TranslatedQuery {

	/**
	 * The input SQL is parsed into this object model.
	 *
	 */
	private final String inputSql;
	
	private final QueryExpression translated;

	/**
	 * This map will contain all of the bind variable values for the translated
	 * query.
	 */
	private final Map<String, Object> parameters;

	/**
	 * The translated SQL.
	 */
	private final String outputSQL;

	/**
	 * The maximum size of each query result row returned by this query.
	 */
	private final int maxRowSizeBytes;

	/**
	 * The maximum number of rows per page for the given query
	 */
	private Long maxRowsPerPage;

	/**
	 * Does this query include ROW_ID and ROW_VERSION?
	 */
	private final boolean includesRowIdAndVersion;

	/**
	 * Should the query results include the row's etag? Note: This is true for view
	 * queries.
	 */
	private final boolean includeEntityEtag;

	/**
	 * Should the query results include the row's benefactorId? True for non-aggregate view queries.
	 */
	private final boolean includeBenefactorId;

	/**
	 * Aggregated results are queries that included one or more aggregation
	 * functions in the select clause. These query results will not match columns in
	 * the table. In addition rowIDs and rowVersionNumbers will be null when
	 * isAggregatedResults = true.
	 */
	private final boolean isAggregatedResult;

	/**
	 * The list of all columns referenced in the select column.
	 */
	private final List<SelectColumn> selectColumns;

	private final boolean isIncludeSearch;

	private final List<ColumnModel> schemaOfSelect;

	private final QueryIndexDescription indexDescription;

	private final SqlContext sqlContext;
	
	private final LinkedHashSet<IdAndVersion> distinctTableIds;
	
	private final List<ColumnModel> tableSchema;
	
	private boolean isCommonTableExpression;
	
	private final String tableHash;

	/**
	 * @param tableId
	 * @param sql
	 * @param columnNameToModelMap
	 * @throws ParseException
	 */
	QueryTranslator(String startingSql, SchemaProvider schemaProvider, Long maxBytesPerPage,
			Boolean includeEntityEtag, Long userId, QueryIndexDescription indexDescription, SqlContext sqlContextIn,
			Long changeNumber, CountSuppressionSpec countSuppressionSpec) {
		ValidateArgument.required(schemaProvider, "schemaProvider");
		ValidateArgument.required(indexDescription, "indexDescription");
		this.tableHash = indexDescription.getTableHash();
		this.inputSql = startingSql;
		try {

			if (sqlContextIn == null) {
				this.sqlContext = SqlContext.query;
			} else {
				this.sqlContext = sqlContextIn;
			}
			QueryExpression transformedModel = new TableQueryParser(startingSql).queryExpression();
			transformedModel.setSqlContext(this.sqlContext);
			SQLTranslatorUtils.translateDefiningClause(transformedModel);
			
			List<QueryPart> parts = transformedModel.stream(QuerySpecification.class).map((q)-> new QueryPart(q, schemaProvider)).collect(Collectors.toList());
			
			distinctTableIds = parts.stream().flatMap(p->p.getMapper().getTableIds().stream()).collect(Collectors.toCollection(LinkedHashSet::new));
			
			QueryPart firstPart = parts.get(0);
			
			tableSchema = firstPart.getMapper().getUnionOfAllTableSchemas();
			
			isCommonTableExpression = transformedModel.getWithListElements().isPresent();
			
			if (!SqlContext.build.equals(this.sqlContext)) {
				int maxParts = isCommonTableExpression ? 2 : 1;
				if (parts.size() > maxParts) {
					throw new IllegalArgumentException(TableConstants.UNION_NOT_SUPPORTED_IN_THIS_CONTEX_MESSAGE);
				}
				parts.stream().filter(p -> p.getMapper().getTableIds().size() > 1).findFirst().ifPresent((p) -> {
					throw new IllegalArgumentException(TableConstants.JOIN_NOT_SUPPORTED_IN_THIS_CONTEX_MESSAGE);
				});
			}

			this.indexDescription = indexDescription;

			// only a view can include the etag
			if (indexDescription.getTableType().isViewEntityType() && includeEntityEtag != null) {
				this.includeEntityEtag = includeEntityEtag;
			} else {
				this.includeEntityEtag = false;
			}
			// A LinkedHashMap is used to ensure serialization is stable.
			this.parameters = new LinkedHashMap<String, Object>();

			List<ColumnModel> unionOfSchemas = firstPart.getMapper().getUnionOfAllTableSchemas();


			// Only the outer query and its UNION branches produce the results; an inlined defining SQL does not.
			List<List<ColumnModel>> partsSelectSchemas = new ArrayList<>(parts.size());
			for(QueryPart part: parts) {
				if (part.getQuerySpecification().isInContext(WithListElement.class)) {
					continue;
				}
				List<ColumnModel> schema = SQLTranslatorUtils.getSchemaOfSelect(part.getQuerySpecification().getSelectList(), part.getMapper());
				partsSelectSchemas.add(schema);
			}
			this.schemaOfSelect = SQLTranslatorUtils.createSchemaOfSelect(partsSelectSchemas);

			// Columns are resolved while the query still names the tables and columns that resolution matches
			// on. The protected counts are suppressed once their expressions have been translated.
			boolean suppressCounts = countSuppressionSpec != null && SqlContext.query.equals(this.sqlContext);
			ColumnSourceResolver resolver = suppressCounts || isCommonTableExpression
					? new ColumnSourceResolver(transformedModel, schemaProvider)
					: null;
			ProtectedCountColumns protectedCounts = suppressCounts
					? ProtectedCountColumns.resolve(resolver, countSuppressionSpec)
					: null;

			if (isCommonTableExpression) {
				SQLTranslatorUtils.translateWithListElement(transformedModel.getWithListElements().get().get(0), resolver);
			}
			
			// Track if this is an aggregate query.
			this.isAggregatedResult = transformedModel.hasAnyAggregateElements();
			this.includesRowIdAndVersion = !this.isAggregatedResult && !this.isCommonTableExpression;
			this.includeBenefactorId = this.includesRowIdAndVersion && indexDescription.getTableType().isViewEntityType();
			// Build headers that describe how the client should read the results of this
			// query.
			this.selectColumns = SQLTranslatorUtils.getSelectColumns(firstPart.getQuerySpecification().getSelectList(), firstPart.getMapper(),
					this.isAggregatedResult);
			if (protectedCounts != null) {
				protectedCounts.markPostProcessed(this.selectColumns);
			}
			// Maximum row size is a function of both the select clause and schema.
			this.maxRowSizeBytes = TableModelUtils.calculateMaxRowSize(selectColumns, TableModelUtils.createColumnNameToModelMap(unionOfSchemas));

			if (maxBytesPerPage != null) {
				this.maxRowsPerPage = Math.max(1, maxBytesPerPage / this.maxRowSizeBytes);
				firstPart.getQuerySpecification().getTableExpression().replacePagination(
						SqlElementUtils.limitMaxRowsPerPage(firstPart.getQuerySpecification().getTableExpression().getPagination(), maxRowsPerPage));
			}

			// Does the query contain any text_matches elements?
			this.isIncludeSearch = transformedModel.getFirstElementOfType(TextMatchesPredicate.class) != null;

			List<ColumnToAdd> columnsToAddToSelect = indexDescription
					.getColumnNamesToAddToSelect(sqlContext, this.includeEntityEtag, this.isAggregatedResult);
			
			
			parts.forEach(p -> {
				SQLTranslatorUtils.addMetadataColumnsToSelect(p.getQuerySpecification().getSelectList(),
						new HashSet<>(p.getMapper().getTableIds()), columnsToAddToSelect);

				// translate each part
				SQLTranslatorUtils.translateModel(p.getQuerySpecification(), parameters, userId, p.getMapper());
			});

			if (protectedCounts != null) {
				protectedCounts.apply();
			}

			this.translated = transformedModel;
			this.outputSQL = transformedModel.toSql();
		}catch (ParseException e) {
			throw new IllegalArgumentException(e);
		}
	}
	
	/**
	 * The select columns whose value is a count protected by cell-level k-anonymity: every count of the
	 * outer query, and each count of an inlined defining SQL that the spec names. A count computed by the
	 * defining SQL is suppressed where it is computed, so every use of it by the outer query (projection,
	 * filter, sort) sees only the suppressed value.
	 */
	private static class ProtectedCountColumns {

		private final CountSuppressionSpec spec;
		private final QuerySpecification outerQuery;
		private final List<DerivedColumn> outerCounts;
		private final QuerySpecification inlinedQuery;
		private final List<DerivedColumn> inlinedCounts;
		private final Set<Integer> postProcessedPositions;

		private ProtectedCountColumns(CountSuppressionSpec spec, QuerySpecification outerQuery,
				List<DerivedColumn> outerCounts, QuerySpecification inlinedQuery, List<DerivedColumn> inlinedCounts,
				Set<Integer> postProcessedPositions) {
			this.spec = spec;
			this.outerQuery = outerQuery;
			this.outerCounts = outerCounts;
			this.inlinedQuery = inlinedQuery;
			this.inlinedCounts = inlinedCounts;
			this.postProcessedPositions = postProcessedPositions;
		}

		/**
		 * @param resolver the resolver of the query, built before any of it is translated.
		 * @throws IllegalStateException if an outer select column contains a count that is not its whole
		 *                               value, or a named defining-SQL count cannot be found as a whole
		 *                               count of the inlined defining SQL.
		 */
		static ProtectedCountColumns resolve(ColumnSourceResolver resolver, CountSuppressionSpec spec) {
			List<DerivedColumn> outerCounts = new ArrayList<>();
			Set<Integer> postProcessedPositions = new HashSet<>();
			List<DerivedColumn> outerColumns = resolver.getOuterQuery().getSelectList().getColumns();
			for (int position = 0; position < outerColumns.size(); position++) {
				DerivedColumn column = outerColumns.get(position);
				if (column.stream(SetFunctionSpecification.class)
						.anyMatch(function -> SetFunctionType.COUNT.equals(function.getSetFunctionType()))) {
					if (!SQLTranslatorUtils.isWholeCount(column)) {
						throw new IllegalStateException("A protected count must be the whole value of its column: " + column.toSql());
					}
					outerCounts.add(column);
					if (isPostProcessing(spec.outerCountPostProcessing())) {
						postProcessedPositions.add(position);
					}
				} else if (isPostProcessing(spec.definingCountPostProcessing())
						&& isProtectedDefiningCount(resolver, column, spec.definingCountColumnIds())) {
					postProcessedPositions.add(position);
				}
			}
			if (spec.definingCountColumnIds().isEmpty()) {
				return new ProtectedCountColumns(spec, resolver.getOuterQuery(), outerCounts, null, List.of(),
						postProcessedPositions);
			}
			IdAndVersion inlinedObjectId = resolver.getInlinedObjectId().orElseThrow(
					() -> new IllegalStateException("Defining SQL counts can only be protected for an inlined defining SQL"));
			// Follow the defining SQL's select order so the generated SQL is stable.
			List<DerivedColumn> inlinedCounts = new ArrayList<>();
			Set<String> found = new HashSet<>();
			for (ResolvedColumn column : resolver.getInlinedColumns()) {
				String boundId = resolver.getBoundColumn(column).getId();
				if (spec.definingCountColumnIds().contains(boundId)) {
					if (!column.isWholeCount()) {
						throw new IllegalStateException("The column " + boundId + " of " + inlinedObjectId
								+ " is not a count computed by its defining SQL");
					}
					inlinedCounts.add(column.getElement());
					found.add(boundId);
				}
			}
			if (!found.containsAll(spec.definingCountColumnIds())) {
				throw new IllegalStateException("The defining SQL of " + inlinedObjectId
						+ " does not produce each of the protected count columns " + spec.definingCountColumnIds());
			}
			return new ProtectedCountColumns(spec, resolver.getOuterQuery(), outerCounts,
					resolver.getInlinedQuery().get(), inlinedCounts, postProcessedPositions);
		}

		private static boolean isPostProcessing(CountPostProcessing postProcessing) {
			return !(postProcessing instanceof CountPostProcessing.None);
		}

		/**
		 * The outer query releases a defining-SQL count unchanged only when its column is the count itself,
		 * whether or not it is renamed. Any expression over the count releases a value derived from it, which
		 * is no longer the count that was post-processed.
		 */
		private static boolean isProtectedDefiningCount(ColumnSourceResolver resolver, DerivedColumn column,
				Set<String> definingCountColumnIds) {
			if (definingCountColumnIds.isEmpty()) {
				return false;
			}
			ResolvedColumn resolved = resolver.resolve(column);
			if (!DerivationKind.IDENTITY.equals(resolved.getKind()) || resolved.getInputs().size() != 1) {
				return false;
			}
			ColumnSource input = resolved.getInputs().get(0);
			return input.getDefinition().map(ResolvedColumn::isWholeCount).orElse(false)
					&& input.getColumnId().filter(definingCountColumnIds::contains).isPresent();
		}

		/**
		 * Flag each select column of the outer query whose released value is a protected count that has been
		 * post-processed.
		 *
		 * @param selectColumns the select columns of the outer query, one for each of its select-list columns
		 *                      in select-list order.
		 */
		void markPostProcessed(List<SelectColumn> selectColumns) {
			for (Integer position : postProcessedPositions) {
				selectColumns.get(position).setIsPostProcessed(true);
			}
		}

		/**
		 * Suppress the protected counts. Must be called after the query is translated, since the
		 * suppression reuses each count's translated expression.
		 */
		void apply() {
			SQLTranslatorUtils.applyCountSuppression(outerQuery, spec.strategy(), spec.threshold(),
					spec.outerCountPostProcessing(), outerCounts);
			if (inlinedQuery != null) {
				SQLTranslatorUtils.applyCountSuppression(inlinedQuery, spec.strategy(), spec.threshold(),
						spec.definingCountPostProcessing(), inlinedCounts);
			}
		}
	}

	private static class QueryPart {

		private final QuerySpecification querySpecification;
		private final TableAndColumnMapper mapper;
		
		QueryPart(QuerySpecification querySpecification, SchemaProvider provider) {
			super();
			this.querySpecification = querySpecification;
			this.mapper = new TableAndColumnMapper(querySpecification, provider);
			
			// SELECT * is replaced with a select including each column in the schema.
			if (BooleanUtils.isTrue(querySpecification.getSelectList().getAsterisk())) {
				SelectList expandedSelectList = mapper.buildSelectAllColumns();
				querySpecification.replaceSelectList(expandedSelectList, null);
			}
		}
		/**
		 * @return the querySpecification
		 */
		public QuerySpecification getQuerySpecification() {
			return querySpecification;
		}
		/**
		 * @return the mapper
		 */
		public TableAndColumnMapper getMapper() {
			return mapper;
		}
		
	}

	/**
	 * Does this query include ROW_ID and ROW_VERSION
	 * 
	 * @return
	 */
	public boolean getIncludesRowIdAndVersion() {
		return this.includesRowIdAndVersion;
	}

	/**
	 * Does this query include ROW_ETAG
	 *
	 * @return
	 */
	public boolean getIncludeEntityEtag() {
		return this.includeEntityEtag;
	}

	@Override
	public boolean getIncludeBenefactorId() {
		return this.includeBenefactorId;
	}

	/**
	 * Get the original input SQL (prior to translation). 
	 * @return
	 */
	public String getInputSql() {
		return inputSql;
	}

	/**
	 * This map contains the values of all bind variables referenced in the
	 * translated output SQL.
	 * 
	 * @return
	 */
	public Map<String, Object> getParameters() {
		return parameters;
	}

	/**
	 * The translated output SQL.
	 * 
	 * @return
	 */
	public String getOutputSQL() {
		return outputSQL;
	}

	/**
	 * Aggregated results are queries that included one or more aggregation
	 * functions in the select clause. These query results will not match columns in
	 * the table. In addition rowIDs and rowVersionNumbers will be null when
	 * isAggregatedResults = true.
	 * 
	 * @return
	 */
	public boolean isAggregatedResult() {
		return isAggregatedResult;
	}

	/**
	 * Get the single TableId from the query. Note: If the SQL includes a JOIN or UNION, this
	 * will return an Optional.empty();
	 * 
	 * @return
	 */
	public Optional<String> getSingleTableIdOptional() {
		int maxParts = isCommonTableExpression ? 2 : 1;
		if (distinctTableIds.size() <= maxParts) {
			return Optional.of(distinctTableIds.iterator().next().toString());
		} else {
			return Optional.empty();
		}
	}
	
	public String getSingleTableId() {
		return getSingleTableIdOptional().orElse(null);
	}

	/**
	 * Get the IdAndVersion for each table referenced in the from clause.
	 * 
	 * @return
	 */
	public List<IdAndVersion> getTableIds() {
		return distinctTableIds.stream().collect(Collectors.toList());
	}

	/**
	 * The list of column models from the select clause.
	 * 
	 * @return
	 */
	public List<SelectColumn> getSelectColumns() {
		return selectColumns;
	}

	/**
	 * All of the Columns of the table.
	 * 
	 * @return
	 */
	public List<ColumnModel> getTableSchema() {
		return tableSchema;
	}

	/**
	 * Get a ColumnModel representation of each column from the SQL's select
	 * statement. Note: When a result ColumnModel does not match any of the columns
	 * from the source table/view, the {@link ColumnModel#getId()} will be null.
	 * 
	 * @return
	 */
	public List<ColumnModel> getSchemaOfSelect() {
		return this.schemaOfSelect;
	}

	/**
	 * The maximum size of each query result row returned by this query.
	 * 
	 * @return
	 */
	int getMaxRowSizeBytes() {
		return maxRowSizeBytes;
	}

	/**
	 * 
	 * @return
	 */
	public Long getMaxRowsPerPage() {
		return maxRowsPerPage;
	}
	
	public QueryExpression getTranslatedModel() {
		return this.translated;
	}
	
	@Override
	public String getTableHash() {
		return tableHash;
	}

	/**
	 * The type of table.
	 * 
	 * @return
	 */
	TableType getTableType() {
		return this.indexDescription.getTableType();
	}

	public boolean isIncludeSearch() {
		return isIncludeSearch;
	}

	public QueryIndexDescription getIndexDescription() {
		return this.indexDescription;
	}

	SqlContext getSqlContext() {
		return this.sqlContext;
	}
	
	public static Builder builder() {
		return new Builder();
	}
	
	public static Builder builder(String sql, Long userId) {
		return new Builder().sql(sql).userId(userId);
	}
	
	public static Builder builder(String sql, SchemaProvider schemaProvider, Long userId) {
		return new Builder().sql(sql).userId(userId).schemaProvider(schemaProvider);
	}
	
	public static Builder builder(String sql, TranslationDependencies dependencies) {
		return new Builder().sql(sql).userId(dependencies.getUserId()).schemaProvider(dependencies.getSchemaProvider())
				.indexDescription(dependencies.getIndexDescription());
	}
	
	public static Builder builder(QuerySpecification model) {
		return new Builder().sql(model.toSql());
	}
	
	public static Builder builder(QuerySpecification model, Long userId) {
		return new Builder().sql(model.toSql()).userId(userId);
	}
	
	public static Builder builder(QuerySpecification model, SchemaProvider schemaProvider, Long maxBytesPerPage, Long userId) {
		return new Builder().sql(model.toSql()).schemaProvider(schemaProvider).maxBytesPerPage(maxBytesPerPage).userId(userId);
	}
	
	public static class Builder {
		
		private String sql;
		private SchemaProvider schemaProvider;
		private Long maxBytesPerPage;
		private Boolean includeEntityEtag;
		private Long userId;
		private QueryIndexDescription indexDescription;
		private SqlContext sqlContext;
		private Long changeNumber;
		private CountSuppressionSpec countSuppressionSpec;


		public Builder sql(String sql) {
			this.sql = sql;
			return this;
		}
		
		public Builder userId(Long userId) {
			this.userId = userId;
			return this;
		}

		public Builder schemaProvider(SchemaProvider schemaProvider) {
			this.schemaProvider = schemaProvider;
			return this;
		}
		
		public Builder maxBytesPerPage(Long maxBytesPerPage) {
			this.maxBytesPerPage = maxBytesPerPage;
			return this;
		}
		
		
		public Builder includeEntityEtag(Boolean includeEntityEtag) {
			this.includeEntityEtag = includeEntityEtag;
			return this;
		}
		
		
		public Builder sqlContext(SqlContext sqlContext) {
			this.sqlContext = sqlContext;
			return this;
		}
		
		
		public Builder indexDescription(QueryIndexDescription indexDescription) {
			this.indexDescription = indexDescription;
			return this;
		}

		public Builder countSuppressionSpec(CountSuppressionSpec countSuppressionSpec) {
			this.countSuppressionSpec = countSuppressionSpec;
			return this;
		}

		public QueryTranslator build() {
			return new QueryTranslator(sql, schemaProvider, maxBytesPerPage, includeEntityEtag, userId, indexDescription,
					sqlContext, changeNumber, countSuppressionSpec);
		}

	}
}
