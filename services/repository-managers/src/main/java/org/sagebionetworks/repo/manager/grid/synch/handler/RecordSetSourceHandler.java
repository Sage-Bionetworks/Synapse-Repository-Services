package org.sagebionetworks.repo.manager.grid.synch.handler;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.entity.RecordSetCsvDescriptors;
import org.sagebionetworks.repo.manager.file.CsvFileHandleProvider;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.export.GridRecordSetExporter;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.GridRowValidator;
import org.sagebionetworks.repo.manager.grid.row.translator.ColumnTypeToConType;
import org.sagebionetworks.repo.manager.grid.row.translator.Translator;
import org.sagebionetworks.repo.manager.grid.synch.SessionSchema;
import org.sagebionetworks.repo.manager.grid.synch.io.DiskPointer;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItem;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItemReader;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItemWriter;
import org.sagebionetworks.repo.manager.grid.synch.row.CellCopyItem;
import org.sagebionetworks.repo.manager.grid.synch.row.RowCopyItem;
import org.sagebionetworks.repo.manager.table.RecordSetSchemaResolver;
import org.sagebionetworks.repo.manager.table.RecordSetSchemaResolver.ReconciledSchema;
import org.sagebionetworks.repo.model.NodeDAO;
import org.sagebionetworks.repo.model.RecordSet;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.file.FileHandle;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.SyncType;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.jdo.KeyFactory;
import org.sagebionetworks.repo.model.table.ColumnModel;
import org.sagebionetworks.repo.model.table.CsvTableDescriptor;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.FileProvider;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import au.com.bytecode.opencsv.CSVReader;

/**
 * {@link SourceHandler} for a grid session sourced from a RecordSet. The source
 * rows are the RecordSet's latest revision CSV, keyed by the RecordSet's current
 * {@code upsertKey}.
 * <p>
 * Only the grid is mutated in real-time during a merge. The RecordSet itself is
 * written only by the separate push (export) step, so all mutating operations
 * here are no-ops.
 * <p>
 * Deletion detection uses the synced-revision baseline: the key-set of the
 * revision recorded on the session ({@code sourceEntityVersionNumber}). A row
 * present in the latest revision but absent from the grid is treated as a user
 * deletion iff its key existed in that baseline (see
 * {@link #wasInSyncedBaseline(String)}). A baseline that cannot be read — no
 * baseline at all (e.g. legacy sessions) or a baseline revision that has since
 * been deleted — yields an empty key-set, so no deletions are inferred.
 * <p>
 * A keyless row (incomplete {@code upsertKey}) has no identity other than its
 * content, so the baseline also records how many times each keyless row's
 * content occurs. A keyless row in the latest revision is offered to the grid
 * only when the baseline does not account for it, so a keyless row the grid
 * already holds is not duplicated and one the user deleted stays deleted.
 * <p>
 * Columns follow the same rule as rows: a source column absent from the grid is
 * treated as a user deletion when it is in the baseline and its values have not
 * changed since (see {@link #isColumnDeletedByUser(String)}).
 */
@Component
@Scope("prototype")
public class RecordSetSourceHandler implements SourceHandler {

	private final UserInfo user;
	private final GridSession session;
	private final EntityManager entityManager;
	private final FileHandleManager fileHandleManager;
	private final CsvFileHandleProvider csvFileHandleProvider;
	private final RecordSetSchemaResolver schemaResolver;
	private final FileProvider fileProvider;
	private final GridRecordSetExporter recordSetExporter;
	private final GridRowValidator gridRowValidator;
	private final NodeDAO nodeDao;

	private List<ColumnModel> schema;
	private List<String> upsertKey;
	private Set<String> requiredColumnNames;
	private Set<String> jsonSchemaColumnNames;
	private Map<String, Translator> translators;
	// The source columns a user deletion can apply to (all but JSON Schema
	// properties, which the source always imports), each mapped to the value a blank
	// cell in it translates to.
	private Map<String, ConValue> blankValueByDeletableColumn;
	private CsvTableDescriptor csvDescriptor;
	private List<DiskPointer> diskPointers;
	private File tempFile;
	// Full-row content hash keyed by upsertKey, for complete-key rows only, used to
	// detect rows changed between the synced baseline and the latest revision.
	private Map<String, byte[]> latestHashByKey;
	private Map<String, byte[]> baselineHashByKey;
	private Set<String> columnsDeletedByUser;
	private Long sourceVersion;
	private SessionSchema sessionSchema;
	private RecordSet recordSet;
	private Set<String> keyColumns;
	private final Set<String> seenRowKeys = new HashSet<>();

	public RecordSetSourceHandler(UserInfo user, GridSession session, EntityManager entityManager,
			FileHandleManager fileHandleManager, CsvFileHandleProvider csvFileHandleProvider,
			RecordSetSchemaResolver schemaResolver, FileProvider fileProvider,
			GridRecordSetExporter recordSetExporter, GridRowValidator gridRowValidator, NodeDAO nodeDao) throws IOException {
		this.user = user;
		this.session = session;
		this.entityManager = entityManager;
		this.fileHandleManager = fileHandleManager;
		this.csvFileHandleProvider = csvFileHandleProvider;
		this.schemaResolver = schemaResolver;
		this.fileProvider = fileProvider;
		this.recordSetExporter = recordSetExporter;
		this.gridRowValidator = gridRowValidator;
		this.nodeDao = nodeDao;
		try {
			initialize();
		} catch (RuntimeException | IOException e) {
			// initialize() creates the temp file before it can fail (e.g. while loading
			// the baseline revision). Since construction never completes, this handler
			// is never returned to a try-with-resources, so close() would otherwise
			// never run and the temp file would leak on every retry of a failing sync.
			close();
			throw e;
		}
	}

	void initialize() throws IOException {
		RecordSet recordSet = entityManager.getEntity(user, session.getSourceEntityId(), RecordSet.class);
		this.recordSet = recordSet;
		this.upsertKey = recordSet.getUpsertKey();
		this.keyColumns = new HashSet<>(recordSet.getUpsertKey());
		this.sourceVersion = recordSet.getVersionNumber();
		this.sessionSchema = SessionSchema.of(entityManager.findBoundSchema(recordSet.getId()));
		this.csvDescriptor = RecordSetCsvDescriptors.orDefault(recordSet);
		// A baseline that cannot be read leaves nothing to diff against, so the sync
		// treats the latest revision as the grid's first rather than failing. The cost:
		// rows and columns the user removed from the grid are re-imported once, and
		// keyless rows the grid already holds are imported again, since only a readable
		// baseline shows which keyless rows the grid was already offered.
		Optional<RecordSet> baseline = findBaselineRevision(recordSet.getId(), session.getSourceEntityVersionNumber());

		FileHandle latestFileHandle = fileHandleManager.getRawFileHandleUnchecked(recordSet.getDataFileHandleId());

		ReconciledSchema reconciled = schemaResolver.getReconciledSchema(recordSet.getId(), latestFileHandle,
				csvDescriptor);
		this.schema = reconciled.getSchema();
		this.requiredColumnNames = reconciled.getRequiredColumnIndices().stream().map(i -> schema.get(i).getName())
				.collect(Collectors.toSet());
		this.jsonSchemaColumnNames = new HashSet<>(reconciled.getJsonSchemaColumnNames());
		this.translators = schema.stream().collect(Collectors.toMap(ColumnModel::getName,
				cm -> ColumnTypeToConType.lookUpType(cm.getColumnType()).getTranslator()));
		this.blankValueByDeletableColumn = schema.stream().map(ColumnModel::getName)
				.filter(name -> !jsonSchemaColumnNames.contains(name))
				.collect(Collectors.toMap(name -> name,
						name -> translators.get(name).translateLeniently("", requiredColumnNames.contains(name))));

		/*
		 * Stream the latest revision CSV to a disk-based index, keyed by upsertKey.
		 *
		 * Duplicate complete-key rows are all preserved. The first occurrence is
		 * matched to the copy during Phase 1; any additional occurrences survive as
		 * remaining rows and are added to the copy during Phase 2.
		 *
		 * Keyless source rows (incomplete upsertKey) get a synthetic UUID identity and
		 * are added as new rows, but only those that are new since the grid's synced
		 * baseline (see removeKeylessRowsInBaseline). When the grid is already
		 * synchronized to this revision (a readable baseline == latest), none are new.
		 */
		this.tempFile = fileProvider.createTempFile("RecordSetSource-" + recordSet.getId(), ".bin");
		this.diskPointers = new ArrayList<>();
		this.latestHashByKey = new HashMap<>();
		Set<String> keylessRowKeys = new HashSet<>();
		ColumnValueDigests latestColumns;
		try (CSVReader reader = csvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor);
				RowSourceItemWriter writer = new RowSourceItemWriter(fileProvider.createFileOutputStream(tempFile))) {
			Map<String, Integer> headerIndex = readHeader(reader);
			latestColumns = new ColumnValueDigests(headerIndex.keySet(), blankValueByDeletableColumn);
			String[] row;
			while ((row = reader.readNext()) != null) {
				RowSourceItem synchRow = createSynchRow(row, headerIndex);
				if (!hasCompleteUpsertKey(synchRow.getData())) {
					keylessRowKeys.add(synchRow.getKey());
					latestColumns.addRow(null, synchRow.getData());
				} else {
					// Record the hash of the first complete-key occurrence for change detection
					// (putIfAbsent ensures duplicates do not overwrite the first occurrence's hash,
					// which is the row matched during Phase 1 of the sync).
					latestHashByKey.putIfAbsent(synchRow.getKey(), synchRow.getHash());
					latestColumns.addRow(synchRow.getKey(), synchRow.getData());
				}
				diskPointers.add(writer.nextRow(synchRow));
			}
		}

		SyncedBaseline synced = baseline.isPresent() ? loadBaseline(baseline.get(), latestHashByKey.keySet())
				: SyncedBaseline.unreadable();
		this.baselineHashByKey = synced.hashByKey;
		removeKeylessRowsInBaseline(keylessRowKeys, synced);
		this.columnsDeletedByUser = columnsDeletedByUser(blankValueByDeletableColumn.keySet(), synced.columns,
				latestColumns);
	}

	/**
	 * @param deletableColumnNames the source columns a user deletion can apply to
	 * @param baseline             the columns of the synced baseline
	 * @param latest               the columns of the latest revision
	 * @return the deletable columns whose absence from the grid is a user deletion:
	 *         those in the baseline that hold the same values in both revisions
	 */
	static Set<String> columnsDeletedByUser(Set<String> deletableColumnNames, ColumnValueDigests baseline,
			ColumnValueDigests latest) {
		return deletableColumnNames.stream()
				.filter(baseline::hasColumn)
				.filter(name -> baseline.hasSameValues(latest, name))
				.collect(Collectors.toUnmodifiableSet());
	}

	/**
	 * @return the revision the grid last synchronized to, or empty if it cannot be
	 *         read: no version is recorded (legacy sessions), or the recorded
	 *         revision has since been deleted
	 */
	Optional<RecordSet> findBaselineRevision(String recordSetId, Long baselineVersion) {
		if (baselineVersion == null) {
			return Optional.empty();
		}
		try {
			return Optional.of(entityManager.getEntityForVersion(user, recordSetId, baselineVersion, RecordSet.class));
		} catch (NotFoundException e) {
			return Optional.empty();
		}
	}

	/**
	 * A keyless row in the latest revision whose content the baseline also holds
	 * was already offered to the grid when it synchronized to the baseline. The
	 * grid either still has it or the user deleted it, so offering it again would
	 * duplicate the row or undo the deletion. Each baseline occurrence accounts for
	 * one latest occurrence, so content repeated more often than in the baseline is
	 * still offered.
	 */
	void removeKeylessRowsInBaseline(Set<String> keylessRowKeys, SyncedBaseline baseline) {
		diskPointers.removeIf(
				pointer -> keylessRowKeys.contains(pointer.getKey()) && baseline.consumeKeylessRow(pointer.getHash()));
	}

	/**
	 * Read the CSV header row and return a map of column name to its zero-based
	 * index in the CSV. If the descriptor indicates there is no header, returns an
	 * empty map (columns are then matched by schema order only).
	 */
	Map<String, Integer> readHeader(CSVReader reader) throws IOException {
		Map<String, Integer> headerIndex = new HashMap<>();
		if (Boolean.FALSE.equals(csvDescriptor.getIsFirstLineHeader())) {
			return headerIndex;
		}
		String[] header = reader.readNext();
		if (header != null) {
			for (int i = 0; i < header.length; i++) {
				headerIndex.put(header[i], i);
			}
		}
		return headerIndex;
	}

	/**
	 * Build a source row from a CSV data row. Each schema column's value is read
	 * from the CSV by matching column name (via the header index); schema columns
	 * absent from the CSV are translated as `undefined`.
	 *
	 * <p>
	 * A row with a complete upsertKey is keyed deterministically via
	 * {@link UpsertKeyEncoder}, so it matches the grid copy row for the same logical
	 * row. A row with an <em>incomplete</em> upsertKey (any key column null/blank)
	 * cannot be matched, so it is given a fresh random UUID key.
	 */
	RowSourceItem createSynchRow(String[] csvRow, Map<String, Integer> headerIndex) {
		TreeMap<String, ConValue> data = new TreeMap<>();
		for (ColumnModel column : schema) {
			String name = column.getName();
			String raw = rawValue(csvRow, headerIndex, name);
			if (keyColumns.contains(name) && isBlank(raw)) {
				// Incomplete key cell: keep the row, don't attempt to translate (and
				// possibly fail) — mark it undefined so it reads as a keyless row.
				data.put(name, new ConValue(ConType.UNDEFINED, null));
			} else {
				// Column types come from the latest revision's schema, but this method also
				// re-reads the synced baseline revision — an independent, immutable CSV that
				// may hold a value that schema cannot represent (e.g. alphanumeric where the
				// latest revision inferred an integer). Translate leniently so such a cell is
				// carried through as text instead of failing the whole sync.
				data.put(name, translators.get(name).translateLeniently(raw, requiredColumnNames.contains(name)));
			}
		}
		// The UUID ensures keyless rows are never matched to a copy row AND are always
		// imported as new rows.
		String key = hasCompleteUpsertKey(data) ? UpsertKeyEncoder.encodeFromData(data, upsertKey)
				: UUID.randomUUID().toString();
		return new RowSourceItem(data, key);
	}

	private static boolean isBlank(String value) {
		return value == null || value.trim().isEmpty();
	}

	/**
	 * Load the synced baseline revision: the full-row content hash of each
	 * complete-key row, keyed by the row's upsertKey (computed with the current key
	 * columns and translators, so keys and hashes are comparable to the latest
	 * revision), the number of occurrences of each keyless row's content, and the
	 * values of each deletable column. When the baseline contains duplicate keys,
	 * only the first occurrence's hash is stored, consistent with how the latest
	 * revision is tracked.
	 *
	 * @param latestRowKeys the {@code upsertKey}s of the latest revision's
	 *                      complete-key rows; only the baseline rows with one of
	 *                      these keys count toward the column values
	 */
	SyncedBaseline loadBaseline(RecordSet baseline, Set<String> latestRowKeys) throws IOException {
		FileHandle baselineFileHandle = fileHandleManager.getRawFileHandleUnchecked(baseline.getDataFileHandleId());
		CsvTableDescriptor baselineDescriptor = RecordSetCsvDescriptors.orDefault(baseline);
		try (CSVReader reader = csvFileHandleProvider.getCsvReader(baselineFileHandle, baselineDescriptor)) {
			Map<String, Integer> headerIndex = readHeader(reader);
			SyncedBaseline synced = new SyncedBaseline(
					new ColumnValueDigests(headerIndex.keySet(), blankValueByDeletableColumn));
			String[] row;
			while ((row = reader.readNext()) != null) {
				RowSourceItem baselineRow = createSynchRow(row, headerIndex);
				if (hasCompleteUpsertKey(baselineRow.getData())) {
					synced.hashByKey.putIfAbsent(baselineRow.getKey(), baselineRow.getHash());
					// A row removed from the source since the baseline holds no data the grid
					// has not seen, so it does not count as a change to any column.
					if (latestRowKeys.contains(baselineRow.getKey())) {
						synced.columns.addRow(baselineRow.getKey(), baselineRow.getData());
					}
				} else {
					synced.addKeylessRow(baselineRow.getHash());
					// Without a key, a keyless row removed since the baseline cannot be told
					// apart from one that was edited, so it counts as a change.
					synced.columns.addRow(null, baselineRow.getData());
				}
			}
			return synced;
		}
	}

	/**
	 * The rows of the synced baseline revision that the latest revision is compared
	 * against.
	 */
	static final class SyncedBaseline {

		private final Map<String, byte[]> hashByKey = new HashMap<>();
		// Keyed by the hex of the content hash; a keyless row has no other identity.
		private final Map<String, Integer> keylessRowCounts = new HashMap<>();
		private final ColumnValueDigests columns;

		SyncedBaseline(ColumnValueDigests columns) {
			this.columns = columns;
		}

		/**
		 * @return a baseline with no rows and no columns, for a baseline that cannot be
		 *         read
		 */
		static SyncedBaseline unreadable() {
			return new SyncedBaseline(new ColumnValueDigests(Set.of(), Map.of()));
		}

		void addKeylessRow(byte[] contentHash) {
			keylessRowCounts.merge(HexFormat.of().formatHex(contentHash), 1, Integer::sum);
		}

		/**
		 * @return true if a keyless row with this content is in the baseline and not
		 *         yet accounted for, in which case this call accounts for it
		 */
		boolean consumeKeylessRow(byte[] contentHash) {
			String hex = HexFormat.of().formatHex(contentHash);
			Integer remaining = keylessRowCounts.get(hex);
			if (remaining == null) {
				return false;
			}
			if (remaining == 1) {
				keylessRowCounts.remove(hex);
			} else {
				keylessRowCounts.put(hex, remaining - 1);
			}
			return true;
		}
	}

	private static String rawValue(String[] csvRow, Map<String, Integer> headerIndex, String columnName) {
		Integer index = headerIndex.get(columnName);
		if (index == null || index >= csvRow.length) {
			return null;
		}
		return csvRow[index];
	}

	@Override
	public RowSourceItemReader getSourceRowReader() throws IOException {
		return new RowSourceItemReader(diskPointers, fileProvider.createRandomAccessFile(tempFile, "r"));
	}

	@Override
	public SourceWriter createSourceWriter(SyncType syncType) {
		return new RecordSetSourceWriter(user, recordSetExporter, gridRowValidator, recordSet, csvDescriptor,
				sessionSchema.schema$Id(), syncType);
	}

	@Override
	public String getRowKey(RowCopyItem rowView) {
		Map<String, ConValue> cellsByName = rowView.getCells().stream()
				.collect(Collectors.toMap(CellCopyItem::getName, CellCopyItem::getValue, (a, b) -> b));
		return UpsertKeyEncoder.encodeFromData(cellsByName, upsertKey);
	}

	@Override
	public List<String> getCurrentSourceSchema() {
		return schema.stream().map(ColumnModel::getName).collect(Collectors.toList());
	}

	@Override
	public boolean wasInSyncedBaseline(String key) {
		return baselineHashByKey.containsKey(key);
	}

	/**
	 * A complete-key row changed since the baseline when it is present in both the
	 * baseline and latest revisions and their full-row hashes differ. Note: because
	 * this uses a full-row hash, a schema change between the two revisions (added or
	 * removed columns) also counts as a change, so deleted rows would be re-imported
	 * on a schema change.
	 */
	@Override
	public boolean changedSinceBaseline(String key) {
		byte[] baselineHash = baselineHashByKey.get(key);
		byte[] latestHash = latestHashByKey.get(key);
		return baselineHash != null && latestHash != null && !Arrays.equals(baselineHash, latestHash);
	}

	/**
	 * A grid row whose {@code upsertKey} is incomplete cannot be matched to a source
	 * row. It is excluded from the keyed merge, but the row is still included in the grid
	 * (as well as the CSV if this is a PULL_PUSH).
	 */
	@Override
	public boolean isUnmatchableCopyRow(RowCopyItem row, String key) {
		Map<String, ConValue> cellsByName = row.getCells().stream()
				.collect(Collectors.toMap(CellCopyItem::getName, CellCopyItem::getValue, (a, b) -> b));
		if (!hasCompleteUpsertKey(cellsByName)) {
			return true;
		}
		return !seenRowKeys.add(key);
	}

	@Override
	public Optional<Long> getSourceVersion() {
		return Optional.ofNullable(sourceVersion);
	}

	/**
	 * A RecordSet's schema is bound to the RecordSet itself, so the session's
	 * schema follows it — including being cleared when the binding is removed.
	 */
	@Override
	public Optional<SessionSchema> getSessionSchema() {
		return Optional.of(sessionSchema);
	}

	/**
	 * @return true iff every {@code upsertKey} column has a non-null/defined value
	 *         in the given row data. A row without a complete key cannot be matched
	 *         in the merge process, so it is always copied to the copy from the source
	 *         and vice versa.
	 */
	boolean hasCompleteUpsertKey(Map<String, ConValue> cellsByName) {
		for (String keyColumn : upsertKey) {
			if (isNullValue(cellsByName.get(keyColumn))) {
				return false;
			}
		}
		return true;
	}

	static boolean isNullValue(ConValue value) {
		return value == null || value.getValue() == null
				|| ConType.NULL.equals(value.getType())
				|| ConType.UNDEFINED.equals(value.getType());
	}

	@Override
	public Set<Long> getBenefactorIds() {
		return Collections.singleton(KeyFactory.stringToKey(nodeDao.getBenefactor(recordSet.getId())));
	}

	/**
	 * RecordSet sources support both {@link SyncType#PULL} and
	 * {@link SyncType#PULL_PUSH}. A {@code null} requested type defaults to
	 * {@link SyncType#PULL_PUSH}.
	 */
	@Override
	public void validateSyncType(SyncType syncType) {
		ValidateArgument.required(syncType, "syncType");
		switch (syncType) {
            case PULL -> {
				// allowed
			}
            case PULL_PUSH -> {
				// allowed
            }
        }
	}

	/**
	 * A grid column absent from the current source schema is preserved untouched
	 * during Phase 1 — never dropped from the grid and never pushed as a source
	 * schema change. This is how RecordSet keeps user-added (and prior-sync)
	 * columns across a synchronization.
	 */
	@Override
	public boolean isColumnExcludedFromMatching(String columnName) {
		return !getCurrentSourceSchema().contains(columnName);
	}

	/**
	 * A source column absent from the grid is treated as a user deletion when the
	 * synced baseline can be read, the column is in the baseline, and the column
	 * has no data the grid has not seen: each row the latest revision shares with
	 * the baseline holds the same value in it, and no row added since has a value
	 * in it. A cell has no value when it is empty or holds what an empty cell
	 * translates to, such as false for a BOOLEAN column. A keyless row has no
	 * identity, so one removed since the baseline also counts as new data. This
	 * keeps the engine from re-importing a column the user removed, even after a
	 * newer revision that leaves the column unchanged, while a column with new data
	 * is imported so the user sees that data. JSON Schema properties are always
	 * imported.
	 */
	@Override
	public boolean isColumnDeletedByUser(String columnName) {
		return columnsDeletedByUser.contains(columnName);
	}

	@Override
	public void close() {
		if (tempFile != null) {
			tempFile.delete();
		}
	}
}
