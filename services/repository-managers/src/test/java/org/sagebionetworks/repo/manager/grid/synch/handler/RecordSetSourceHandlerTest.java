package org.sagebionetworks.repo.manager.grid.synch.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.file.CsvFileHandleProvider;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.export.GridRecordSetExporter;
import org.sagebionetworks.repo.manager.grid.internal.replica.validation.GridRowValidator;
import org.sagebionetworks.repo.manager.grid.synch.SessionSchema;
import org.sagebionetworks.repo.manager.grid.synch.core.SyncOutcomeHandler;
import org.sagebionetworks.repo.manager.grid.synch.core.SynchronizationLogic;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItem;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItemReader;
import org.sagebionetworks.repo.manager.grid.synch.io.RowSourceItemReference;
import org.sagebionetworks.repo.manager.grid.synch.row.CellCopyItem;
import org.sagebionetworks.repo.manager.grid.synch.row.RowCopyItem;
import org.sagebionetworks.repo.manager.grid.synch.row.RowSourceReader;
import org.sagebionetworks.repo.manager.grid.synch.row.RowSyncRules;
import org.sagebionetworks.repo.manager.table.RecordSetSchemaResolver;
import org.sagebionetworks.repo.manager.table.RecordSetSchemaResolver.ReconciledSchema;
import org.sagebionetworks.repo.model.NodeDAO;
import org.sagebionetworks.repo.model.RecordSet;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.dao.asynch.AsyncJobProgressCallback;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.SyncType;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.schema.JsonSchemaObjectBinding;
import org.sagebionetworks.repo.model.schema.JsonSchemaVersionInfo;
import org.sagebionetworks.repo.model.table.ColumnModel;
import org.sagebionetworks.repo.model.table.ColumnType;
import org.sagebionetworks.repo.model.table.CsvTableDescriptor;
import org.sagebionetworks.repo.web.NotFoundException;
import org.sagebionetworks.util.FileProvider;

import au.com.bytecode.opencsv.CSVReader;

@ExtendWith(MockitoExtension.class)
public class RecordSetSourceHandlerTest {

	@Mock
	private UserInfo mockUser;
	@Mock
	private EntityManager mockEntityManager;
	@Mock
	private FileHandleManager mockFileHandleManager;
	@Mock
	private CsvFileHandleProvider mockCsvFileHandleProvider;
	@Mock
	private RecordSetSchemaResolver mockSchemaResolver;
	@Mock
	private FileProvider mockFileProvider;
	@Mock
	private GridRecordSetExporter mockRecordSetExporter;
	@Mock
	private GridRowValidator mockGridRowValidator;
	@Mock
	private AsyncJobProgressCallback mockCallback;
	@Mock
	private CSVReader mockLatestReader;
	@Mock
	private CSVReader mockBaselineReader;
	@Mock
	private NodeDAO mockNodeDao;

	private GridSession session;
	private RecordSet recordSet;
	private RecordSet baselineRecordSet;
	private S3FileHandle latestFileHandle;
	private S3FileHandle baselineFileHandle;
	private CsvTableDescriptor csvDescriptor;
	private ReconciledSchema reconciledSchema;
	private File tempFile;

	// Expected keys (single-column upsertKey "id" of INTEGER type)
	private final String keyOne = UpsertKeyEncoder.encode(List.of(new ConValue(ConType.LONG, 1L)));
	private final String keyTwo = UpsertKeyEncoder.encode(List.of(new ConValue(ConType.LONG, 2L)));

	private static final String[] EXTRA_HEADER = { "id", "name", "extra" };
	private static final String[] FLAG_HEADER = { "id", "name", "flag" };

	@BeforeEach
	public void before() throws IOException {
		csvDescriptor = new CsvTableDescriptor().setIsFirstLineHeader(true);
		session = new GridSession().setSessionId("321").setSourceEntityId("syn1").setSourceEntityVersionNumber(2L);

		recordSet = new RecordSet().setId("syn1").setDataFileHandleId("fhLatest").setUpsertKey(List.of("id"))
				.setCsvDescriptor(csvDescriptor);
		baselineRecordSet = new RecordSet().setId("syn1").setDataFileHandleId("fhBaseline").setCsvDescriptor(csvDescriptor);

		latestFileHandle = new S3FileHandle().setId("fhLatest");
		baselineFileHandle = new S3FileHandle().setId("fhBaseline");

		reconciledSchema = new ReconciledSchema(List.of(
				new ColumnModel().setName("id").setColumnType(ColumnType.INTEGER),
				new ColumnModel().setName("name").setColumnType(ColumnType.STRING).setMaximumSize(50L)),
				List.of(), Collections.emptyList());

		tempFile = Files.createTempFile("RecordSetSourceHandlerTest", ".bin").toFile();
	}

	@AfterEach
	public void after() {
		if (tempFile != null) {
			tempFile.delete();
		}
	}

	/**
	 * Wire the common stubs and construct the handler (which runs initialize()).
	 * Latest CSV has rows id=1,2; baseline (version 2) has only id=1.
	 */
	private RecordSetSourceHandler buildHandler() throws IOException {
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				new String[] { "2", "Bob" }, null);

		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor)).thenReturn(mockBaselineReader);
		when(mockBaselineReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);

		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		return new RecordSetSourceHandler(mockUser, session, mockEntityManager, mockFileHandleManager,
				mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);
	}

	@Test
	public void testGetCurrentSourceSchema() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test
		assertEquals(List.of("id", "name"), handler.getCurrentSourceSchema());
	}

	@Test
	public void testGetSourceVersion() throws IOException {
		recordSet.setVersionNumber(9L);
		RecordSetSourceHandler handler = buildHandler();
		// call under test — the version the grid synchronized to (latest revision read)
		assertEquals(Optional.of(9L), handler.getSourceVersion());
	}

	@Test
	public void testGetSessionSchema() throws IOException {
		when(mockEntityManager.findBoundSchema("syn1")).thenReturn(Optional.of(new JsonSchemaObjectBinding()
				.setJsonSchemaVersionInfo(new JsonSchemaVersionInfo().set$id("my.org-Schema-1.0.0"))));
		RecordSetSourceHandler handler = buildHandler();
		// call under test
		assertEquals(Optional.of(new SessionSchema("my.org-Schema-1.0.0")), handler.getSessionSchema());
	}

	/**
	 * The schema is bound to the RecordSet, so the session's recorded $id follows
	 * it, including when the binding is removed — a present SessionSchema with a
	 * null $id, not an empty Optional, which would leave the stale $id in place.
	 */
	@Test
	public void testGetSessionSchemaWithNoBoundSchema() throws IOException {
		// findBoundSchema returns empty (Mockito default) → no schema id
		RecordSetSourceHandler handler = buildHandler();
		// call under test
		assertEquals(Optional.of(new SessionSchema(null)), handler.getSessionSchema());
	}

	@Test
	public void testGetRowKeyMatchesSourceRowKey() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// A grid row whose upsertKey cell "id" = 1 must produce the same key as the
		// CSV source row id=1 (parity).
		RowCopyItem gridRow = org.mockito.Mockito.mock(RowCopyItem.class);
		when(gridRow.getCells()).thenReturn(
				List.of(new CellCopyItem().setName("id").setValue(new ConValue(ConType.LONG, 1L)),
						new CellCopyItem().setName("name").setValue(new ConValue(ConType.STRING, "Alice"))));

		// call under test
		assertEquals(keyOne, handler.getRowKey(gridRow));
	}

	@Test
	public void testWasInSyncedBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// Baseline (version 2) contained only id=1.
		// call under test
		assertTrue(handler.wasInSyncedBaseline(keyOne));
		assertFalse(handler.wasInSyncedBaseline(keyTwo));
	}

	@Test
	public void testChangedSinceBaselineWhenUnchanged() throws IOException {
		// Latest id=1 ("Alice") matches baseline id=1 ("Alice") → not changed.
		RecordSetSourceHandler handler = buildHandler();
		// call under test
		assertFalse(handler.changedSinceBaseline(keyOne));
	}

	@Test
	public void testChangedSinceBaselineWhenChanged() throws IOException {
		// Latest id=1 ("Alice2") differs from baseline id=1 ("Alice") → changed, so a
		// row the user deleted from the grid will be re-imported.
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice2" },
				null);
		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor)).thenReturn(mockBaselineReader);
		when(mockBaselineReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);
		// call under test
		assertTrue(handler.changedSinceBaseline(keyOne));
	}

	@Test
	public void testChangedSinceBaselineWhenNotInBothRevisions() throws IOException {
		// id=2 is only in the latest revision (not the baseline) → it is a new row,
		// not a change; only rows present in BOTH revisions can be "changed".
		RecordSetSourceHandler handler = buildHandler();
		// call under test
		assertFalse(handler.changedSinceBaseline(keyTwo));
	}

	/**
	 * The baseline revision can be deleted after the grid synchronized to it. The
	 * handler must still build, so the user can resolve the reported
	 * BASELINE_MISSING by synchronizing; otherwise the session is permanently
	 * unsynchronizable. With no baseline to diff, no deletions are inferred. Here
	 * the grid synchronized to v2, v2 was deleted, and v3 is the latest.
	 */
	@Test
	public void testWasInSyncedBaselineWithDeletedBaselineVersion() throws IOException {
		recordSet.setVersionNumber(3L);
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);
		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenThrow(new NotFoundException("no such version"));
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);

		// call under test
		assertFalse(handler.wasInSyncedBaseline(keyOne));
		assertFalse(handler.changedSinceBaseline(keyOne));
		// The latest revision is still read, so the merge can proceed.
		assertEquals(List.of("id", "name"), handler.getCurrentSourceSchema());
		// Nothing is read from the missing baseline revision.
		verify(mockFileHandleManager, never()).getRawFileHandleUnchecked("fhBaseline");
	}

	@Test
	public void testWasInSyncedBaselineWithNullVersion() throws IOException {
		// A legacy session with no synced version has an empty baseline → no deletions inferred.
		session.setSourceEntityVersionNumber(null);
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);

		// call under test
		assertFalse(handler.wasInSyncedBaseline(keyOne));
	}

	@Test
	public void testGetSourceRowReaderRoundTrip() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		when(mockFileProvider.createRandomAccessFile(tempFile, "r"))
				.thenReturn(new RandomAccessFile(tempFile, "r"));

		// call under test
		try (RowSourceItemReader reader = handler.getSourceRowReader()) {
			Optional<RowSourceItemReference> row1 = reader.consumeRow(keyOne);
			assertTrue(row1.isPresent());
			RowSourceItem fetched = row1.get().fetchRow();
			Map<String, ConValue> data = fetched.getData();
			assertEquals(new ConValue(ConType.LONG, 1L), data.get("id"));
			assertEquals(new ConValue(ConType.STRING, "Alice"), data.get("name"));

			assertTrue(reader.consumeRow(keyTwo).isPresent());
		}
	}

	private RowCopyItem gridRowWithId(ConValue idValue) {
		RowCopyItem row = mock(RowCopyItem.class);
		when(row.getCells())
				.thenReturn(List.of(new CellCopyItem().setName("id").setValue(idValue)));
		return row;
	}

	@Test
	public void testCreateSynchRowWithCompleteKey() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		Map<String, Integer> headerIndex = Map.of("id", 0, "name", 1);
		// call under test — a complete upsertKey row gets the deterministic encoded key
		RowSourceItem row = handler.createSynchRow(new String[] { "1", "Alice" }, headerIndex);
		assertEquals(keyOne, row.getKey());
	}

	@Test
	public void testCreateSynchRowWithIncompleteKeyGetsUniqueKey() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		Map<String, Integer> headerIndex = Map.of("id", 0, "name", 1);
		// call under test — two keyless rows (no "id") must get distinct keys so they
		// do not collapse in the disk index, and neither collides with a real key.
		RowSourceItem rowA = handler.createSynchRow(new String[] { "", "Alice" }, headerIndex);
		RowSourceItem rowB = handler.createSynchRow(new String[] { "", "Bob" }, headerIndex);
		assertNotEquals(rowA.getKey(), rowB.getKey());
		assertNotEquals(keyOne, rowA.getKey());
		assertNotEquals(
				UpsertKeyEncoder.encode(List.of(new ConValue(ConType.UNDEFINED, null))), rowA.getKey());
	}

	private int countSourceRows(RecordSetSourceHandler handler) throws IOException {
		when(mockFileProvider.createRandomAccessFile(tempFile, "r")).thenReturn(new RandomAccessFile(tempFile, "r"));
		try (RowSourceItemReader reader = handler.getSourceRowReader()) {
			int count = 0;
			java.util.Iterator<RowSourceItemReference> it = reader.remainingRows();
			while (it.hasNext()) {
				it.next();
				count++;
			}
			return count;
		}
	}

	@Test
	public void testKeylessSourceRowImportedWhenNotInBaseline() throws IOException {
		// The synced baseline does not hold the keyless row, so it is a new row and
		// must be present in the source.
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("1", "Alice")), 3L,
				rows(row("1", "Alice"), row("", "Keyless")));
		// call under test
		assertEquals(2, countSourceRows(handler));
	}

	/**
	 * Deleting the revision the grid synchronized to (v2) makes an older revision
	 * (v1) the latest. With no baseline to show which keyless rows the grid already
	 * holds, v1's keyless rows are imported as on a first sync — otherwise a
	 * PULL_PUSH would publish a revision missing them.
	 */
	@Test
	public void testKeylessSourceRowImportedWithDeletedBaselineVersion() throws IOException {
		recordSet.setVersionNumber(1L);
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				new String[] { "", "Keyless" }, null);
		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenThrow(new NotFoundException("no such version"));
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);

		// call under test
		// Both the complete-key row (id=1) and the keyless row are in the source.
		assertEquals(2, countSourceRows(handler));
		assertFalse(handler.wasInSyncedBaseline(keyOne));
	}

	@Test
	public void testKeylessSourceRowOmittedWhenAlreadySynced() throws IOException {
		// Latest revision (2) equals the synced baseline (2): the grid already
		// reflects this revision, so the keyless row must NOT be re-imported (this
		// prevents PULL -> PULL_PUSH and redundant PULLs from duplicating it).
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("1", "Alice"), row("", "Keyless")),
				2L, rows(row("1", "Alice"), row("", "Keyless")));
		// call under test — only the complete-key row (id=1) remains in the source
		assertEquals(1, countSourceRows(handler));
	}

	/**
	 * A keyless row the grid already holds is not offered again when a newer
	 * revision still contains it, so the grid keeps a single copy.
	 */
	@Test
	public void testSynchronizeWithKeylessRowInGridAndInNewerRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L,
				rows(row("", "Keyless")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless"), outcomes);
	}

	/**
	 * A keyless row the user deleted from the grid is not offered again when a newer
	 * revision still contains it, so the deletion stays.
	 */
	@Test
	public void testSynchronizeWithKeylessRowDeletedFromGridAndInNewerRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L,
				rows(row("", "Keyless")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of());

		assertEquals(List.of(), outcomes);
	}

	/**
	 * A keyless row the user edited in the grid is not joined by the unedited
	 * source copy when a newer revision still contains it.
	 */
	@Test
	public void testSynchronizeWithKeylessRowEditedInGridAndInNewerRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L,
				rows(row("", "Keyless")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless edited")));

		assertEquals(List.of("kept Keyless edited"), outcomes);
	}

	@Test
	public void testSynchronizeWithKeylessRowAddedSinceBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L,
				rows(row("", "Keyless"), row("", "New")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless", "added New"), outcomes);
	}

	/**
	 * A keyless row has no identity other than its content, so a row whose content
	 * changed since the baseline is a new row, and the grid's earlier copy is kept.
	 */
	@Test
	public void testSynchronizeWithKeylessRowChangedSinceBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L,
				rows(row("", "Keyless changed")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless", "added Keyless changed"), outcomes);
	}

	/**
	 * Each baseline occurrence accounts for one occurrence in the latest revision,
	 * so only the occurrence beyond the baseline's is offered.
	 */
	@Test
	public void testSynchronizeWithKeylessRowRepeatedSinceBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Dup")), 3L,
				rows(row("", "Dup"), row("", "Dup")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Dup")));

		assertEquals(List.of("kept Dup", "added Dup"), outcomes);
	}

	@Test
	public void testSynchronizeWithKeylessRowRepeatedInBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Dup"), row("", "Dup")), 3L,
				rows(row("", "Dup")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Dup"), keylessGridRow("Dup")));

		assertEquals(List.of("kept Dup", "kept Dup"), outcomes);
	}

	/**
	 * Accounting for keyless rows leaves complete-key rows to the keyed merge.
	 */
	@Test
	public void testSynchronizeWithKeyedAndKeylessRowsAndNewerRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("1", "Alice"), row("", "Keyless")),
				3L, rows(row("1", "Alice"), row("", "Keyless"), row("", "New")));

		// call under test
		List<String> outcomes = synchronizeRows(handler,
				List.of(keyedGridRow(1L, "Alice"), keylessGridRow("Keyless")));

		assertEquals(List.of("matched", "kept Keyless", "added New"), outcomes);
	}

	@Test
	public void testSynchronizeWithKeylessRowAndBaselineAsLatestRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 2L,
				rows(row("", "Keyless")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless"), outcomes);
	}

	/**
	 * With no baseline there is nothing to tell a keyless row the grid already holds
	 * from a new one, so every keyless source row is offered.
	 */
	@Test
	public void testSynchronizeWithKeylessRowAndNoBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(null, rows(), 3L, rows(row("", "Keyless")));

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless", "added Keyless"), outcomes);
	}

	/**
	 * A keyless grid row is never matched to the source, so it stays in the grid
	 * even when a newer revision no longer contains it.
	 */
	@Test
	public void testSynchronizeWithKeylessRowRemovedFromNewerRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRevisions(2L, rows(row("", "Keyless")), 3L, rows());

		// call under test
		List<String> outcomes = synchronizeRows(handler, List.of(keylessGridRow("Keyless")));

		assertEquals(List.of("kept Keyless"), outcomes);
	}

	/**
	 * Builds a handler for a session synchronized to {@code baselineVersion} (null
	 * for none) whose source's latest revision is {@code latestVersion}. Rows are
	 * (id, name); a blank id leaves the row without a complete upsertKey.
	 */
	private RecordSetSourceHandler buildHandlerWithRevisions(Long baselineVersion, List<String[]> baselineRows,
			long latestVersion, List<String[]> latestRows) throws IOException {
		return buildHandlerWithCsvs(baselineVersion, withIdNameHeader(baselineRows), latestVersion,
				withIdNameHeader(latestRows), reconciledSchema);
	}

	/**
	 * Builds a handler for a session synchronized to {@code baselineVersion} (null
	 * for none) whose source's latest revision is {@code latestVersion}. Each CSV is
	 * given as its lines, header first.
	 */
	private RecordSetSourceHandler buildHandlerWithCsvs(Long baselineVersion, List<String[]> baselineCsv,
			long latestVersion, List<String[]> latestCsv, ReconciledSchema schema) throws IOException {
		session.setSourceEntityVersionNumber(baselineVersion);
		recordSet.setVersionNumber(latestVersion);
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any())).thenReturn(schema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		stubLines(mockLatestReader, latestCsv);
		if (baselineVersion != null) {
			when(mockEntityManager.getEntityForVersion(mockUser, "syn1", baselineVersion, RecordSet.class))
					.thenReturn(baselineRecordSet);
			when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
			when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor))
					.thenReturn(mockBaselineReader);
			stubLines(mockBaselineReader, baselineCsv);
		}
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		return new RecordSetSourceHandler(mockUser, session, mockEntityManager, mockFileHandleManager,
				mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider, mockRecordSetExporter,
				mockGridRowValidator, mockNodeDao);
	}

	private static List<String[]> withIdNameHeader(List<String[]> rows) {
		List<String[]> lines = new ArrayList<>();
		lines.add(new String[] { "id", "name" });
		lines.addAll(rows);
		return lines;
	}

	/**
	 * Stubs the reader to return the given lines, then the end of the file.
	 */
	private void stubLines(CSVReader reader, List<String[]> lines) throws IOException {
		List<String[]> rest = new ArrayList<>(lines.subList(1, lines.size()));
		rest.add(null);
		when(reader.readNext()).thenReturn(lines.get(0), rest.toArray(new String[0][]));
	}

	private static String[] row(String... values) {
		return values;
	}

	private static List<String[]> rows(String[]... rows) {
		return List.of(rows);
	}

	private RowCopyItem keyedGridRow(long id, String name) {
		RowCopyItem row = mock(RowCopyItem.class);
		when(row.getCells()).thenReturn(List.of(new CellCopyItem().setName("id").setValue(new ConValue(ConType.LONG, id)),
				new CellCopyItem().setName("name").setValue(new ConValue(ConType.STRING, name))));
		return row;
	}

	private RowCopyItem keylessGridRow(String name) {
		RowCopyItem row = mock(RowCopyItem.class);
		when(row.getCells()).thenReturn(
				List.of(new CellCopyItem().setName("id").setValue(new ConValue(ConType.UNDEFINED, null)),
						new CellCopyItem().setName("name").setValue(new ConValue(ConType.STRING, name))));
		return row;
	}

	/**
	 * Runs the row synchronization of the given grid rows against the handler's
	 * source and describes the outcome of each row in the order the engine reports
	 * them: "kept" for a grid row that stays in the grid, "added" for a source row
	 * added to the grid.
	 */
	private List<String> synchronizeRows(RecordSetSourceHandler handler, List<RowCopyItem> gridRows)
			throws IOException {
		when(mockFileProvider.createRandomAccessFile(tempFile, "r")).thenReturn(new RandomAccessFile(tempFile, "r"));
		RecordingRowOutcomes outcomes = new RecordingRowOutcomes();
		try (RowSourceItemReader reader = handler.getSourceRowReader()) {
			new SynchronizationLogic().synchronize(gridRows.stream(), new RowSourceReader(reader),
					new RowSyncRules(handler), outcomes);
		}
		return outcomes.outcomes;
	}

	private static class RecordingRowOutcomes implements SyncOutcomeHandler<RowCopyItem, RowSourceItemReference> {

		private final List<String> outcomes = new ArrayList<>();

		@Override
		public void onNewCopyItem(RowCopyItem copyItem, String key) {
			outcomes.add("kept " + nameOf(copyItem.getCells().stream()
					.filter(cell -> cell.getName().equals("name")).findFirst().orElseThrow().getValue()));
		}

		@Override
		public void onNewSourceItem(RowSourceItemReference sourceItem) {
			outcomes.add("added " + nameOf(sourceItem.fetchRow().getData().get("name")));
		}

		@Override
		public void onCopyAndSourceMatch(RowCopyItem copyItem, RowSourceItemReference sourceItem) {
			outcomes.add("matched");
		}

		@Override
		public void onCopyAndSourceConflict(RowCopyItem copyItem, RowSourceItemReference sourceItem) {
			outcomes.add("conflict");
		}

		@Override
		public void onDeletedFromSource(RowCopyItem copyItem) {
			outcomes.add("deleted from source");
		}

		@Override
		public void onDeletedFromCopy(RowSourceItemReference sourceItem) {
			outcomes.add("deleted from grid");
		}

		private static String nameOf(ConValue value) {
			return String.valueOf(value.getValue());
		}
	}

	@Test
	public void testIsUnmatchableCopyRowWithCompleteKey() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test — a grid row with a complete, first-seen upsertKey is matchable
		assertFalse(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.LONG, 1L)), keyOne));
	}

	@Test
	public void testIsUnmatchableCopyRowWithIncompleteKey() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test — a grid row with an incomplete upsertKey is not matchable
		String incompleteKey = UpsertKeyEncoder.encode(List.of(new ConValue(ConType.UNDEFINED, null)));
		assertTrue(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.UNDEFINED, null)), incompleteKey));
	}

	@Test
	public void testIsUnmatchableCopyRowFirstCompleteKeyIsMatchableSecondIsFrozen() throws IOException {
		// Two grid rows share the same complete key: the first occurrence is
		// matchable; the second (duplicate) is not matchable
		RecordSetSourceHandler handler = buildHandler();

		// call under test
		assertFalse(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.LONG, 1L)), keyOne));
		assertTrue(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.LONG, 1L)), keyOne));
	}

	@Test
	public void testIsUnmatchableCopyRowTwoIncompleteKeyRowsBothFrozenViaCompletenessNotDedup() throws IOException {
		// Two rows both encode the same degenerate incomplete-key string. Both must
		// be unmatchable, the dedupe logic should not apply.
		RecordSetSourceHandler handler = buildHandler();
		String incompleteKey = UpsertKeyEncoder.encode(List.of(new ConValue(ConType.UNDEFINED, null)));

		// call under test
		assertTrue(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.UNDEFINED, null)), incompleteKey));
		assertTrue(handler.isUnmatchableCopyRow(gridRowWithId(new ConValue(ConType.UNDEFINED, null)), incompleteKey));
	}

	/**
	 * Build a handler whose latest CSV has a duplicate complete-key row (id=1
	 * appears twice with different names) plus one unique row (id=2).
	 * The baseline still has only id=1 (Alice).
	 */
	private RecordSetSourceHandler buildHandlerWithDuplicateSourceKey() throws IOException {
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		// id=1 appears twice; id=2 appears once
		when(mockLatestReader.readNext()).thenReturn(
				new String[] { "id", "name" },
				new String[] { "1", "Alice" },
				new String[] { "1", "Bob" },
				new String[] { "2", "Charlie" },
				null);

		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor)).thenReturn(mockBaselineReader);
		when(mockBaselineReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);

		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		return new RecordSetSourceHandler(mockUser, session, mockEntityManager, mockFileHandleManager,
				mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);
	}

	@Test
	public void testDuplicateSourceKeyFirstOccurrenceMatchedSecondOccurrenceSurvivesToRemainingRows()
			throws IOException {
		// When the source CSV has two rows with the same key (id=1 → Alice and Bob),
		// consuming keyOne must return the first occurrence (Alice), and the duplicate
		// (Bob) must survive in remainingRows() so Phase 2 can add it to the copy.
		RecordSetSourceHandler handler = buildHandlerWithDuplicateSourceKey();
		when(mockFileProvider.createRandomAccessFile(tempFile, "r"))
				.thenReturn(new RandomAccessFile(tempFile, "r"));

		try (RowSourceItemReader reader = handler.getSourceRowReader()) {
			// call under test — first occurrence returned
			Optional<RowSourceItemReference> consumed = reader.consumeRow(keyOne);
			assertTrue(consumed.isPresent());
			assertEquals(new ConValue(ConType.STRING, "Alice"), consumed.get().fetchRow().getData().get("name"));

			// call under test — duplicate (Bob) and Charlie survive as remaining rows
			Iterator<RowSourceItemReference> remaining = reader.remainingRows();
			assertTrue(remaining.hasNext());
			assertEquals(new ConValue(ConType.STRING, "Bob"), remaining.next().fetchRow().getData().get("name"));
			assertTrue(remaining.hasNext());
			assertEquals(new ConValue(ConType.STRING, "Charlie"), remaining.next().fetchRow().getData().get("name"));
			assertFalse(remaining.hasNext());
		}
	}

	@Test
	public void testChangedSinceBaselineWithDuplicateSourceKeyUsesFirstOccurrence() throws IOException {
		// When the source CSV has two rows with the same key and the first occurrence
		// is identical to the baseline, changedSinceBaseline must return false.
		// A bug where latestHashByKey stores the last occurrence's hash would
		// incorrectly return true when the duplicate rows differ from each other.
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		// id=1 appears twice: first is Alice (same as baseline), second is Bob (different)
		when(mockLatestReader.readNext()).thenReturn(
				new String[] { "id", "name" },
				new String[] { "1", "Alice" },
				new String[] { "1", "Bob" },
				null);

		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor)).thenReturn(mockBaselineReader);
		when(mockBaselineReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);

		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);

		// call under test — first occurrence (Alice) matches baseline (Alice): not changed
		assertFalse(handler.changedSinceBaseline(keyOne));
	}

	@Test
	public void testValidateSyncTypeRecordSetNullThrows() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test — the manager applies the PULL_PUSH default before calling
		// this, so a null here is a contract violation.
		assertThrows(IllegalArgumentException.class, () -> handler.validateSyncType(null));
	}

	@Test
	public void testValidateSyncTypeRecordSetPull() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test — RecordSet supports PULL (no exception)
		handler.validateSyncType(SyncType.PULL);
	}

	@Test
	public void testValidateSyncTypeRecordSetPullPush() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// call under test — RecordSet supports PULL_PUSH (no exception)
		handler.validateSyncType(SyncType.PULL_PUSH);
	}

	@Test
	public void testIsColumnExcludedFromMatchingWithGridOnlyColumn() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// Source schema is [id, name]; a grid column absent from the source is preserved
		// (excluded from matching so it is never dropped or pushed).
		// call under test
		assertTrue(handler.isColumnExcludedFromMatching("extra"));
	}

	@Test
	public void testIsColumnExcludedFromMatchingWithSourceColumn() throws IOException {
		RecordSetSourceHandler handler = buildHandler();
		// A column present in the source schema participates in keyed matching.
		// call under test
		assertFalse(handler.isColumnExcludedFromMatching("id"));
		assertFalse(handler.isColumnExcludedFromMatching("name"));
	}

	/**
	 * Build a handler over an explicit latest/baseline row pair, for tests that need a
	 * specific value in a specific column. A null baselineRow gives the baseline
	 * revision a header and no data rows.
	 */
	private RecordSetSourceHandler buildHandlerWithRows(ReconciledSchema schema, String[] header, String[] latestRow,
			String[] baselineRow) throws IOException {
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any())).thenReturn(schema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(header, latestRow, null);

		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor)).thenReturn(mockBaselineReader);
		if (baselineRow == null) {
			when(mockBaselineReader.readNext()).thenReturn(header, null);
		} else {
			when(mockBaselineReader.readNext()).thenReturn(header, baselineRow, null);
		}

		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		return new RecordSetSourceHandler(mockUser, session, mockEntityManager, mockFileHandleManager,
				mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider, mockRecordSetExporter,
				mockGridRowValidator, mockNodeDao);
	}

	/**
	 * The baseline for the per-column deletion tests: "extra" holds a value in each
	 * of two keyed rows.
	 */
	private static List<String[]> extraBaseline() {
		return rows(EXTRA_HEADER, row("1", "Alice", "x"), row("2", "Bob", "y"));
	}

	/**
	 * The grid is synchronized to the latest revision, whose "extra" column is not
	 * a JSON Schema property.
	 */
	@Test
	public void testIsColumnDeletedByUserWithBaselineAsLatestRevision() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(5L, extraBaseline(), 5L, extraBaseline(),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A JSON Schema property is always imported, even when its values are
	 * unchanged.
	 */
	@Test
	public void testIsColumnDeletedByUserWithJsonSchemaProperty() throws IOException {
		ReconciledSchema schema = new ReconciledSchema(
				List.of(new ColumnModel().setName("id").setColumnType(ColumnType.INTEGER),
						new ColumnModel().setName("name").setColumnType(ColumnType.STRING).setMaximumSize(50L),
						new ColumnModel().setName("key").setColumnType(ColumnType.STRING).setMaximumSize(50L)),
				List.of(), List.of("id", "name", "key"));
		List<String[]> csv = rows(row("id", "name", "key"), row("1", "Alice", "k1"), row("2", "Bob", "k2"));
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, csv, 3L, csv, schema);

		// call under test
		assertFalse(handler.isColumnDeletedByUser("key"));
	}

	/**
	 * With no synced version there is no baseline, so no deletion is inferred.
	 */
	@Test
	public void testIsColumnDeletedByUserWithNullBaselineVersion() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(null, rows(), 3L, extraBaseline(),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * PLFM-10134: a newer revision that leaves the column's values unchanged, such
	 * as one another session pushed without edits, keeps the column deleted.
	 */
	@Test
	public void testIsColumnDeletedByUserWithNewerRevisionAndSameValues() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L, extraBaseline(),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A push writes rows in the pushing grid's order, so a reordered revision does
	 * not change the column.
	 */
	@Test
	public void testIsColumnDeletedByUserWithRowsReordered() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("2", "Bob", "y"), row("1", "Alice", "x")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testIsColumnDeletedByUserWithOtherColumnChanged() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alicia", "x"), row("2", "Bob", "y")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A column added to the source is not in the baseline, so it is imported even
	 * though the deleted column stays deleted.
	 */
	@Test
	public void testIsColumnDeletedByUserWithColumnAddedToSource() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(new String[] { "id", "name", "extra", "added" }, row("1", "Alice", "x", "new"),
						row("2", "Bob", "y", "new")),
				schemaWithNonPropertyColumns("extra", "added"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
		assertFalse(handler.isColumnDeletedByUser("added"));
	}

	/**
	 * A column missing from the baseline is imported even when it has no values, so
	 * the user sees the source's new column.
	 */
	@Test
	public void testIsColumnDeletedByUserWithColumnNotInBaseline() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L,
				rows(new String[] { "id", "name" }, row("1", "Alice")), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "")), schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A row removed from the source holds no data the grid has not seen.
	 */
	@Test
	public void testIsColumnDeletedByUserWithRowRemovedFromSource() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "x")), schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testIsColumnDeletedByUserWithRowAddedWithoutValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "x"), row("2", "Bob", "y"), row("3", "Carol", "")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A row added with a value in the column is data the user has not seen.
	 */
	@Test
	public void testIsColumnDeletedByUserWithRowAddedWithValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "x"), row("2", "Bob", "y"), row("3", "Carol", "z")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testIsColumnDeletedByUserWithColumnValueChanged() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "changed"), row("2", "Bob", "y")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testIsColumnDeletedByUserWithColumnValueCleared() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", ""), row("2", "Bob", "y")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * Values are compared after translation, so a re-exported CSV that formats a
	 * number differently does not change the column.
	 */
	@Test
	public void testIsColumnDeletedByUserWithReformattedValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, rows(EXTRA_HEADER, row("1", "Alice", "1.50")),
				3L, rows(EXTRA_HEADER, row("1", "Alice", "1.5")),
				schemaWithNonPropertyColumns(ColumnType.DOUBLE, "extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testIsColumnDeletedByUserWithKeylessRowUnchanged() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L,
				rows(EXTRA_HEADER, row("", "Keyless", "x"), row("1", "Alice", "y")), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "y"), row("", "Keyless", "x")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * Without a key, a keyless row removed from the source cannot be told apart from
	 * one whose value changed, so the column is imported.
	 */
	@Test
	public void testIsColumnDeletedByUserWithKeylessRowRemovedFromSource() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L,
				rows(EXTRA_HEADER, row("", "Keyless", "x"), row("1", "Alice", "y")), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "y")), schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * A repeated key is a row added since the baseline, so its value is data the
	 * user has not seen.
	 */
	@Test
	public void testIsColumnDeletedByUserWithDuplicateKeyRowWithValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, extraBaseline(), 3L,
				rows(EXTRA_HEADER, row("1", "Alice", "x"), row("2", "Bob", "y"), row("1", "Alice", "z")),
				schemaWithNonPropertyColumns("extra"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	/**
	 * The baseline for the BOOLEAN column deletion tests: "flag" is true in one row
	 * and blank in the other.
	 */
	private static List<String[]> flagBaseline() {
		return rows(FLAG_HEADER, row("1", "Alice", "true"), row("2", "Bob", ""));
	}

	/**
	 * PLFM-10134: a blank BOOLEAN cell translates to false, which a push writes
	 * back, so a revision pushed without edits holds false where the baseline held
	 * a blank cell.
	 */
	@Test
	public void testIsColumnDeletedByUserWithBlankBooleanPushedAsFalse() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, flagBaseline(), 3L,
				rows(FLAG_HEADER, row("1", "Alice", "true"), row("2", "Bob", "false")),
				schemaWithNonPropertyColumns(ColumnType.BOOLEAN, "flag"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("flag"));
	}

	@Test
	public void testIsColumnDeletedByUserWithBooleanRowAddedWithoutValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, flagBaseline(), 3L,
				rows(FLAG_HEADER, row("1", "Alice", "true"), row("2", "Bob", ""), row("3", "Carol", "")),
				schemaWithNonPropertyColumns(ColumnType.BOOLEAN, "flag"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("flag"));
	}

	@Test
	public void testIsColumnDeletedByUserWithBooleanValueCleared() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L, flagBaseline(), 3L,
				rows(FLAG_HEADER, row("1", "Alice", ""), row("2", "Bob", "")),
				schemaWithNonPropertyColumns(ColumnType.BOOLEAN, "flag"));

		// call under test
		assertFalse(handler.isColumnDeletedByUser("flag"));
	}

	/**
	 * A blank list cell translates to [""], which a push writes back, and a row
	 * added with a blank list cell has no value in the column.
	 */
	@Test
	public void testIsColumnDeletedByUserWithBlankListCells() throws IOException {
		String[] header = { "id", "name", "tags" };
		RecordSetSourceHandler handler = buildHandlerWithCsvs(2L,
				rows(header, row("1", "Alice", "[\"a\"]"), row("2", "Bob", "")), 3L,
				rows(header, row("1", "Alice", "[\"a\"]"), row("2", "Bob", "[\"\"]"), row("3", "Carol", "")),
				schemaWithNonPropertyColumns(ColumnType.STRING_LIST, "tags"));

		// call under test
		assertTrue(handler.isColumnDeletedByUser("tags"));
	}

	@Test
	public void testColumnsDeletedByUserWithUnchangedChangedAndAddedColumns() {
		Map<String, ConValue> blankValues = Map.of("unchanged1", text(""), "unchanged2", text(""), "changed1",
				text(""), "changed2", text(""), "added1", text(""), "added2", text(""));
		ColumnValueDigests baseline = new ColumnValueDigests(
				Set.of("unchanged1", "unchanged2", "changed1", "changed2"), blankValues);
		baseline.addRow("k1", Map.of("unchanged1", text("a"), "unchanged2", text("b"), "changed1", text("c"),
				"changed2", text("d")));
		ColumnValueDigests latest = new ColumnValueDigests(blankValues.keySet(), blankValues);
		latest.addRow("k1", Map.of("unchanged1", text("a"), "unchanged2", text("b"), "changed1", text("c2"),
				"changed2", text("d2"), "added1", text("e"), "added2", text("f")));

		// call under test
		Set<String> deleted = RecordSetSourceHandler.columnsDeletedByUser(blankValues.keySet(), baseline, latest);

		assertEquals(Set.of("unchanged1", "unchanged2"), deleted);
	}

	/**
	 * A schema of (id, name) followed by the given STRING columns. Only id and name
	 * are JSON Schema properties.
	 */
	private static ReconciledSchema schemaWithNonPropertyColumns(String... columnNames) {
		return schemaWithNonPropertyColumns(ColumnType.STRING, columnNames);
	}

	/**
	 * A schema of (id, name) followed by the given columns of the given type. Only
	 * id and name are JSON Schema properties.
	 */
	private static ReconciledSchema schemaWithNonPropertyColumns(ColumnType type, String... columnNames) {
		List<ColumnModel> columns = new ArrayList<>(List.of(
				new ColumnModel().setName("id").setColumnType(ColumnType.INTEGER),
				new ColumnModel().setName("name").setColumnType(ColumnType.STRING).setMaximumSize(50L)));
		for (String columnName : columnNames) {
			columns.add(new ColumnModel().setName(columnName).setColumnType(type)
					.setMaximumSize(ColumnType.STRING.equals(type) ? 50L : null));
		}
		return new ReconciledSchema(columns, List.of(), List.of("id", "name"));
	}

	private static ConValue text(String value) {
		return new ConValue(ConType.STRING, value);
	}

	/**
	 * Deleting the revision the grid synchronized to (v2) makes an older revision
	 * (v1) the latest. A v1 column absent from the grid may be one the rollback
	 * restored rather than one the user removed, so with no readable baseline it is
	 * imported — otherwise a PULL_PUSH would publish a revision missing its data.
	 */
	@Test
	public void testIsColumnDeletedByUserWithDeletedBaselineVersion() throws IOException {
		ReconciledSchema schema = schemaWithNonPropertyColumns("extra");
		session.setSourceEntityVersionNumber(2L);
		recordSet.setVersionNumber(1L);

		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any())).thenReturn(schema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name", "extra" }, (String[]) null);
		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenThrow(new NotFoundException("no such version"));
		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		RecordSetSourceHandler handler = new RecordSetSourceHandler(mockUser, session, mockEntityManager,
				mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver, mockFileProvider,
				mockRecordSetExporter, mockGridRowValidator, mockNodeDao);

		// call under test
		assertFalse(handler.isColumnDeletedByUser("extra"));
	}

	@Test
	public void testGetBenefactorIds() throws IOException {
		when(mockNodeDao.getBenefactor(recordSet.getId())).thenReturn("syn9999");

		RecordSetSourceHandler handler = buildHandler();
		// call under test
		Set<Long> ids = handler.getBenefactorIds();

		assertEquals(1, ids.size());
		assertTrue(ids.contains(9999L));
	}

	/**
	 * Regression test for PLFM-9853. The "id" column is inferred as INTEGER from
	 * the latest revision's CSV, but the synced baseline revision (an independent,
	 * immutable CSV) holds a non-numeric value in that same column. Loading the
	 * baseline hashes must not fail the whole sync.
	 */
	@Test
	public void testInitializeWithTypeIncompatibleBaselineKeyValue() throws IOException {
		// call under test — must not throw NumberFormatException
		// The baseline (older) revision holds a non-numeric specimen id in the "id"
		// column, which the latest revision's CSV inference typed as INTEGER.
		RecordSetSourceHandler handler = buildHandlerWithRows(reconciledSchema, new String[] { "id", "name" },
				new String[] { "1", "Alice" }, new String[] { "JH-2-009-518B9-A_1", "Alice" });

		// The real numeric-keyed baseline row is gone (replaced by the mismatched
		// row), so the latest revision's numeric key is no longer in the baseline...
		assertFalse(handler.wasInSyncedBaseline(keyOne));
		// ...and the mismatched value is preserved (as text) under its own key rather
		// than being dropped, so it is not misdetected as a user deletion of "id"=1.
		String fallbackKey = UpsertKeyEncoder
				.encode(List.of(new ConValue(ConType.STRING, "JH-2-009-518B9-A_1")));
		assertTrue(handler.wasInSyncedBaseline(fallbackKey));
	}

	/**
	 * A row unchanged across both revisions, including its type-incompatible
	 * value, must still be reported as unchanged — the leniency fallback must not
	 * affect the row's content hash.
	 */
	@Test
	public void testChangedSinceBaselineWithUnchangedTypeIncompatibleValue() throws IOException {
		RecordSetSourceHandler handler = buildHandlerWithRows(reconciledSchema, new String[] { "id", "name" },
				new String[] { "JH-2-009-518B9-A_1", "Alice" }, new String[] { "JH-2-009-518B9-A_1", "Alice" });

		String fallbackKey = UpsertKeyEncoder
				.encode(List.of(new ConValue(ConType.STRING, "JH-2-009-518B9-A_1")));
		// call under test
		assertFalse(handler.changedSinceBaseline(fallbackKey));
	}

	/**
	 * Regression test for a blank cell in a non-key column typed INTEGER: blank
	 * cells carry no type information during inference (a column can legitimately
	 * be inferred INTEGER despite having blanks), so translating one must not throw.
	 */
	@Test
	public void testCreateSynchRowWithBlankNonKeyIntegerCell() throws IOException {
		ReconciledSchema schemaWithNumericNonKeyColumn = new ReconciledSchema(List.of(
				new ColumnModel().setName("id").setColumnType(ColumnType.INTEGER),
				new ColumnModel().setName("name").setColumnType(ColumnType.STRING).setMaximumSize(50L),
				new ColumnModel().setName("age").setColumnType(ColumnType.INTEGER)),
				List.of(), Collections.emptyList());

		RecordSetSourceHandler handler = buildHandlerWithRows(schemaWithNumericNonKeyColumn,
				new String[] { "id", "name", "age" }, new String[] { "1", "Alice", "" }, null);

		Map<String, Integer> headerIndex = Map.of("id", 0, "name", 1, "age", 2);
		// call under test — a blank cell in a non-key INTEGER column must not throw
		RowSourceItem row = handler.createSynchRow(new String[] { "1", "Alice", "" }, headerIndex);
		assertEquals(new ConValue(ConType.UNDEFINED, null), row.getData().get("age"));
	}

	/**
	 * The handler creates its temp file during initialize() (for the latest
	 * revision), before loadBaseline reads the baseline revision. Because
	 * initialize() runs from the constructor, a failure there escapes before the
	 * handler is ever returned to a try-with-resources, so close() would never run
	 * and the temp file would leak unless the constructor cleans up on failure.
	 */
	@Test
	public void testConstructorWithInitializeFailureAfterTempFileCreated() throws IOException {
		when(mockEntityManager.getEntity(mockUser, "syn1", RecordSet.class)).thenReturn(recordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhLatest")).thenReturn(latestFileHandle);
		when(mockSchemaResolver.getReconciledSchema(eq("syn1"), eq(latestFileHandle), any()))
				.thenReturn(reconciledSchema);
		when(mockCsvFileHandleProvider.getCsvReader(latestFileHandle, csvDescriptor)).thenReturn(mockLatestReader);
		when(mockLatestReader.readNext()).thenReturn(new String[] { "id", "name" }, new String[] { "1", "Alice" },
				null);

		// Fail after the temp file has already been created, while opening the
		// baseline's CSV (a failure unrelated to translation, e.g. an unavailable file).
		when(mockEntityManager.getEntityForVersion(mockUser, "syn1", 2L, RecordSet.class))
				.thenReturn(baselineRecordSet);
		when(mockFileHandleManager.getRawFileHandleUnchecked("fhBaseline")).thenReturn(baselineFileHandle);
		when(mockCsvFileHandleProvider.getCsvReader(baselineFileHandle, csvDescriptor))
				.thenThrow(new IllegalStateException("boom"));

		when(mockFileProvider.createTempFile(any(), any())).thenReturn(tempFile);
		when(mockFileProvider.createFileOutputStream(tempFile)).thenReturn(new FileOutputStream(tempFile));

		assertTrue(tempFile.exists());

		// call under test
		assertThrows(IllegalStateException.class, () -> new RecordSetSourceHandler(mockUser, session,
				mockEntityManager, mockFileHandleManager, mockCsvFileHandleProvider, mockSchemaResolver,
				mockFileProvider, mockRecordSetExporter, mockGridRowValidator, mockNodeDao));

		assertFalse(tempFile.exists());
		// Nothing past the failure point may have run.
		verifyNoInteractions(mockBaselineReader);
	}

}

