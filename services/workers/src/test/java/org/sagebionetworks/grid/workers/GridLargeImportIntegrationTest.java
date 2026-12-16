package org.sagebionetworks.grid.workers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.apache.http.entity.ContentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.AsynchronousJobWorkerHelper;
import org.sagebionetworks.grid.db.GridIndexDao;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.PatchUtils;
import org.sagebionetworks.repo.manager.grid.internal.replica.view.GridReplicaViewManager;
import org.sagebionetworks.repo.manager.schema.JsonSchemaManager;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.RecordSet;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.dbo.grid.GridDao;
import org.sagebionetworks.repo.model.entity.BindSchemaToEntityRequest;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.grid.CreateGridRequest;
import org.sagebionetworks.repo.model.grid.CreateGridResponse;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.GridCsvImportRequest;
import org.sagebionetworks.repo.model.grid.GridCsvImportResponse;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.PatchInfo;
import org.sagebionetworks.repo.model.schema.CreateSchemaRequest;
import org.sagebionetworks.repo.model.schema.JsonSchema;
import org.sagebionetworks.repo.model.schema.Organization;
import org.sagebionetworks.repo.model.schema.Type;
import org.sagebionetworks.repo.model.table.ColumnModel;
import org.sagebionetworks.repo.model.table.ColumnType;
import org.sagebionetworks.repo.model.table.CsvTableDescriptor;
import org.sagebionetworks.repo.service.EntityService;
import org.sagebionetworks.util.Pair;
import org.sagebionetworks.util.TimeUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * A server-side writer builds each change set into as few patches as the patch
 * size limit allows (PLFM-10036), so a large CSV import becomes a single patch of
 * the importing replica, and the validation of the imported rows writes patches
 * larger than a websocket message.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:test-context.xml" })
public class GridLargeImportIntegrationTest {

	private static final long MAX_WAIT_MS = 120_000;
	private static final int IMPORT_ROW_COUNT = 4_571;
	private static final int COLUMN_COUNT = 40;
	/**
	 * Larger than {@link PatchUtils#MAX_BYTES_PER_PATCH}, where server-side writers used to cut patches.
	 */
	private static final long LARGE_PATCH_BYTES = PatchUtils.MAX_BYTES_PER_PATCH;
	private static final long MAX_PATCHES = 10_000;

	@Autowired
	private UserManager userManager;
	@Autowired
	private AsynchronousJobWorkerHelper asynchronousJobWorkerHelper;
	@Autowired
	private EntityService entityService;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private FileHandleManager fileHandleManager;
	@Autowired
	private JsonSchemaManager jsonSchemaManager;
	@Autowired
	private GridDao gridDao;
	@Autowired
	private GridIndexDao gridIndexDao;
	@Autowired
	private GridReplicaViewManager gridReplicaViewManager;

	private UserInfo admin;
	private List<String> columnNames;

	@BeforeEach
	public void before() {
		admin = userManager.getUserInfo(BOOTSTRAP_PRINCIPAL.THE_ADMIN_USER.getPrincipalId());
		jsonSchemaManager.truncateAll();
		entityManager.truncateAll();
		columnNames = new ArrayList<>(COLUMN_COUNT);
		for (int col = 0; col < COLUMN_COUNT; col++) {
			columnNames.add("c" + col);
		}
	}

	@AfterEach
	public void after() {
		jsonSchemaManager.truncateAll();
		entityManager.truncateAll();
	}

	@Test
	public void testCsvImportWithLargeChangeSet() throws Exception {
		GridSession session = createGridWithSchema();
		String sessionId = session.getSessionId();
		GridConnectionInfo internalConnection = asynchronousJobWorkerHelper.getInternalGridConnection(sessionId,
				MAX_WAIT_MS);

		S3FileHandle importFile = uploadCsv("import.csv", IMPORT_ROW_COUNT, "import");
		List<ColumnModel> importSchema = columnNames.stream()
				.map(name -> new ColumnModel().setName(name).setColumnType(ColumnType.STRING))
				.collect(Collectors.toList());

		// call under test
		GridCsvImportResponse importResponse = asynchronousJobWorkerHelper.assertJobResponse(admin,
				new GridCsvImportRequest().setSessionId(sessionId)
						.setCsvDescriptor(new CsvTableDescriptor().setIsFirstLineHeader(true))
						.setFileHandleId(importFile.getId()).setSchema(importSchema),
				(GridCsvImportResponse response) -> assertNotNull(response), MAX_WAIT_MS).getResponse();
		assertEquals(new GridCsvImportResponse().setSessionId(sessionId).setTotalCount((long) IMPORT_ROW_COUNT)
				.setCreatedCount((long) IMPORT_ROW_COUNT).setUpdatedCount(0L), importResponse);

		Long importReplicaId = gridDao.getUserConnection(sessionId, admin.getId(), EventSource.IMPORT).orElseThrow()
				.getReplicaId();

		// The patch builder reserves the end of the change set's patches as the writer's high-water mark.
		Long importEnd = TimeUtils.waitFor(MAX_WAIT_MS, 1000L, () -> {
			Optional<Long> highWater = gridDao.getReplicaSequenceHighWater(sessionId, importReplicaId);
			Optional<Long> internalClock = gridIndexDao.getClockSequenceNumber(sessionId,
					internalConnection.getReplicaId(), importReplicaId);
			System.out.println(String.format("Waiting for the internal replica to apply the import: end=%s clock=%s",
					highWater, internalClock));
			boolean applied = highWater.isPresent() && internalClock.isPresent()
					&& internalClock.get() >= highWater.get();
			return Pair.create(applied, highWater.orElse(null));
		});

		List<PatchInfo> importPatches = listPatches(sessionId, importReplicaId);
		assertEquals(1, importPatches.size(), "The import must be written as a single patch: " + importPatches);
		PatchInfo importPatch = importPatches.get(0);
		assertTrue(importPatch.getPatchId().getSequenceNumber() < importEnd);
		assertTrue(importPatch.getSizeBytes() > LARGE_PATCH_BYTES,
				"The import patch is only " + importPatch.getSizeBytes() + " bytes");

		// Most columns are typed as integer or boolean in the schema, so every row is invalid. Validation is done
		// once the internal replica has applied every VALIDATION patch and shows every row as invalid.
		Long internalReplicaId = internalConnection.getReplicaId();
		int totalRowCount = IMPORT_ROW_COUNT + 1;
		PatchInfo largestValidationPatch = TimeUtils.waitFor(MAX_WAIT_MS, 2000L, () -> {
			Optional<GridConnectionInfo> validation = gridDao.getSingletonConnection(sessionId,
					EventSource.VALIDATION);
			if (validation.isEmpty()) {
				System.out.println("Waiting for the validation replica...");
				return Pair.create(false, null);
			}
			Long validationReplicaId = validation.get().getReplicaId();
			Optional<Long> highWater = gridDao.getReplicaSequenceHighWater(sessionId, validationReplicaId);
			Optional<Long> internalClock = gridIndexDao.getClockSequenceNumber(sessionId, internalReplicaId,
					validationReplicaId);
			Optional<PatchInfo> largest = listPatches(sessionId, validationReplicaId).stream()
					.max((a, b) -> Long.compare(a.getSizeBytes(), b.getSizeBytes()));
			boolean applied = highWater.isPresent() && internalClock.isPresent()
					&& internalClock.get() >= highWater.get();
			boolean large = largest.map(p -> p.getSizeBytes() > LARGE_PATCH_BYTES).orElse(false);
			// only count rows once the cheaper conditions hold
			int invalidRows = applied && large ? countInvalidRows(sessionId, internalReplicaId, totalRowCount) : -1;
			System.out.println(String.format(
					"Waiting for validation: end=%s clock=%s largest patch=%s invalid rows=%d of %d", highWater,
					internalClock, largest.map(PatchInfo::getSizeBytes), invalidRows, totalRowCount));
			return Pair.create(invalidRows == totalRowCount, largest.orElse(null));
		});
		assertTrue(largestValidationPatch.getSizeBytes() > LARGE_PATCH_BYTES);
	}

	int countInvalidRows(String sessionId, Long internalReplicaId, int totalRowCount) {
		return gridReplicaViewManager.readHeader(sessionId, internalReplicaId)
				.map(header -> (int) gridReplicaViewManager
						.querySinglePage(header, Long.valueOf(totalRowCount + 1), 0L).stream()
						.filter(r -> r.getRowValidationResults() != null
								&& !r.getRowValidationResults().getIsValid())
						.count())
				.orElse(0);
	}

	/**
	 * Create a grid from a one-row RecordSet bound to a schema that types most
	 * columns as integer or boolean.
	 */
	GridSession createGridWithSchema() throws Exception {
		Project project = entityService.createEntity(admin.getId(), new Project().setName("LargeImport"), null);
		S3FileHandle seedFile = uploadCsv("seed.csv", 1, "seed");
		RecordSet recordSet = entityService.createEntity(admin.getId(),
				new RecordSet().setParentId(project.getId()).setName("recordSet").setDataFileHandleId(seedFile.getId())
						.setUpsertKey(List.of(columnNames.get(0))),
				null);

		Organization org = asynchronousJobWorkerHelper.getOrCreateOrganization(admin.getId(), "gridtestorg");
		Map<String, JsonSchema> properties = new HashMap<>();
		Type[] types = { Type.string, Type.integer, Type._boolean };
		for (int col = 0; col < COLUMN_COUNT; col++) {
			properties.put(columnNames.get(col), new JsonSchema().setType(types[col % types.length]));
		}
		JsonSchema schema = new JsonSchema().set$id(org.getName() + "-largeImportSchema").setProperties(properties);
		String schemaId = jsonSchemaManager.createJsonSchema(admin, new CreateSchemaRequest().setSchema(schema))
				.getNewVersionInfo().get$id();
		entityService.bindSchemaToEntity(admin.getId(),
				new BindSchemaToEntityRequest().setEntityId(recordSet.getId()).setSchema$id(schemaId));

		return asynchronousJobWorkerHelper.assertJobResponse(admin,
				new CreateGridRequest().setRecordSetId(recordSet.getId()),
				(CreateGridResponse response) -> assertNotNull(response.getGridSession()), MAX_WAIT_MS).getResponse()
				.getGridSession();
	}

	/**
	 * Upload a CSV with a header and the given number of rows. The first column
	 * holds a key unique to the prefix and row.
	 */
	S3FileHandle uploadCsv(String fileName, int rowCount, String keyPrefix) throws IOException {
		StringBuilder csv = new StringBuilder(String.join(",", columnNames)).append('\n');
		for (int row = 0; row < rowCount; row++) {
			csv.append(keyPrefix).append('_').append(row);
			for (int col = 1; col < COLUMN_COUNT; col++) {
				csv.append(",data_").append(row).append('_').append(col);
			}
			csv.append('\n');
		}
		return fileHandleManager.createFileFromByteArray(admin.getId().toString(), new Date(),
				csv.toString().getBytes(StandardCharsets.UTF_8), fileName, ContentType.create("text/csv"), null);
	}

	List<PatchInfo> listPatches(String sessionId, Long replicaId) {
		return gridDao.listMissingPatchInfoForClock(sessionId, List.of(), MAX_PATCHES).stream()
				.filter(p -> replicaId.equals(p.getPatchId().getReplicaId())).collect(Collectors.toList());
	}

}
