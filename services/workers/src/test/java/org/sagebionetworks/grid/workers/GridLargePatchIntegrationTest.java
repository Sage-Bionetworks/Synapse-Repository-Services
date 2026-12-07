package org.sagebionetworks.grid.workers;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

import org.java_websocket.WebSocket;
import org.json.JSONArray;
import org.json.JSONObject;
import org.apache.http.entity.ContentType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sagebionetworks.AsynchronousJobWorkerHelper;
import org.sagebionetworks.grid.db.GridIndexManager;
import org.sagebionetworks.repo.manager.EntityManager;
import org.sagebionetworks.repo.manager.UserManager;
import org.sagebionetworks.repo.manager.file.FileHandleManager;
import org.sagebionetworks.repo.manager.grid.GridManager;
import org.sagebionetworks.repo.manager.grid.internal.replica.GridReplicaManager;
import org.sagebionetworks.repo.model.AuthorizationConstants.BOOTSTRAP_PRINCIPAL;
import org.sagebionetworks.repo.model.Project;
import org.sagebionetworks.repo.model.RecordSet;
import org.sagebionetworks.repo.model.UserInfo;
import org.sagebionetworks.repo.model.file.S3FileHandle;
import org.sagebionetworks.repo.model.grid.CreateGridPresignedUrlRequest;
import org.sagebionetworks.repo.model.grid.CreateGridRequest;
import org.sagebionetworks.repo.model.grid.CreateGridResponse;
import org.sagebionetworks.repo.model.grid.CreateReplicaRequest;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.GridReplica;
import org.sagebionetworks.repo.model.grid.GridSession;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.repo.service.EntityService;
import org.sagebionetworks.repo.service.GridService;
import org.sagebionetworks.util.Pair;
import org.sagebionetworks.util.TimeUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * A stored patch too large for a websocket message (PLFM-10035) reaches both the
 * internal replica and a websocket replica through a 'patch-urls' sync reply,
 * between smaller patches that still travel inline.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = { "classpath:test-context.xml" })
public class GridLargePatchIntegrationTest {

	private static final long MAX_WAIT_MS = 120_000;
	private static final int LARGE_PATCH_CONSTANT_COUNT = 50;
	private static final int LARGE_PATCH_CONSTANT_LENGTH = 4_000;
	private static final int MAX_SYNC_ROUNDS = 50;

	@Autowired
	private UserManager userManager;
	@Autowired
	private AsynchronousJobWorkerHelper asynchronousJobWorkerHelper;
	@Autowired
	private GridService gridService;
	@Autowired
	private GridManager gridManager;
	@Autowired
	private GridIndexManager gridIndexManager;
	@Autowired
	private EntityService entityService;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private FileHandleManager fileHandleManager;

	private UserInfo admin;
	private HttpClient httpClient;

	@BeforeEach
	public void before() {
		admin = userManager.getUserInfo(BOOTSTRAP_PRINCIPAL.THE_ADMIN_USER.getPrincipalId());
		httpClient = HttpClient.newHttpClient();
	}

	@AfterEach
	public void after() {
		entityManager.truncateAll();
	}

	/**
	 * The writer's history: a small patch, a patch of about 200 KB, then another
	 * small patch, each saved server-side.
	 */
	record WriterHistory(Long writerId, String smallBefore, String large, String smallAfter, long clockEnd) {
	}

	@Test
	public void testLargePatchSyncWithMixedHistory() throws Exception {
		// Only a grid created from a source has an internal replica, so the grid is created from a small RecordSet.
		Project project = entityService.createEntity(admin.getId(), new Project().setName("LargePatch"), null);
		S3FileHandle fileHandle = fileHandleManager.createFileFromByteArray(admin.getId().toString(), new Date(),
				"id\n1\n".getBytes(StandardCharsets.UTF_8), "data.csv", ContentType.create("text/csv"), null);
		RecordSet recordSet = entityService.createEntity(admin.getId(), new RecordSet().setParentId(project.getId())
				.setName("recordSet").setDataFileHandleId(fileHandle.getId()).setUpsertKey(List.of("id")), null);
		GridSession session = asynchronousJobWorkerHelper.assertJobResponse(admin,
				new CreateGridRequest().setRecordSetId(recordSet.getId()),
				(CreateGridResponse response) -> assertNotNull(response.getGridSession()), MAX_WAIT_MS).getResponse()
				.getGridSession();
		String sessionId = session.getSessionId();
		GridConnectionInfo internalConnection = asynchronousJobWorkerHelper.getInternalGridConnection(sessionId, MAX_WAIT_MS);

		GridReplica writer = gridService
				.createReplica(admin.getId(), new CreateReplicaRequest().setGridSessionId(sessionId)).getReplica();
		WriterHistory history = saveMixedHistory(sessionId, writer.getReplicaId());

		assertInternalReplicaApplies(sessionId, internalConnection.getReplicaId(), history);
		assertWebsocketReplicaSyncs(sessionId, history);
	}

	WriterHistory saveMixedHistory(String sessionId, Long writerId) {
		long seq = 1;
		String smallBefore = String.format("[[[%d,%d]],[0,\"small-before\"]]", writerId, seq);
		seq += 1;
		long largeSeq = seq;
		StringBuilder large = new StringBuilder(String.format("[[[%d,%d]]", writerId, largeSeq));
		String value = "x".repeat(LARGE_PATCH_CONSTANT_LENGTH);
		for (int i = 0; i < LARGE_PATCH_CONSTANT_COUNT; i++) {
			large.append(",[0,\"").append(i).append('-').append(value).append("\"]");
		}
		large.append(']');
		seq += LARGE_PATCH_CONSTANT_COUNT;
		String smallAfter = String.format("[[[%d,%d]],[0,\"small-after\"]]", writerId, seq);
		seq += 1;
		assertTrue(large.toString().getBytes(StandardCharsets.UTF_8).length > 128_000);

		gridManager.savePatch(sessionId, new LogicalTimestamp().setReplicaId(writerId).setSequenceNumber(1L), smallBefore);
		gridManager.savePatch(sessionId, new LogicalTimestamp().setReplicaId(writerId).setSequenceNumber(largeSeq), large.toString());
		gridManager.savePatch(sessionId, new LogicalTimestamp().setReplicaId(writerId).setSequenceNumber(seq - 1), smallAfter);
		return new WriterHistory(writerId, smallBefore, large.toString(), smallAfter, seq);
	}

	/**
	 * Each saved patch notifies the internal replica, which syncs until its clock
	 * covers the writer's last patch and the hub reports it up to date.
	 */
	void assertInternalReplicaApplies(String sessionId, Long internalReplicaId, WriterHistory history) throws Exception {
		TimeUtils.waitFor(MAX_WAIT_MS, 1000L, () -> {
			Long writerClock = gridIndexManager.getClock(sessionId, internalReplicaId).stream()
					.filter(t -> history.writerId().equals(t.getReplicaId())).map(LogicalTimestamp::getSequenceNumber)
					.findFirst().orElse(0L);
			boolean syncComplete = gridIndexManager
					.getNonExpiredMessageChain(sessionId, internalReplicaId, GridReplicaManager.SYNCHRONIZE_CLOCK).isEmpty();
			System.out.println(String.format("Waiting for the internal replica: writer clock=%d of %d, sync complete=%s",
					writerClock, history.clockEnd(), syncComplete));
			return Pair.create(writerClock >= history.clockEnd() && syncComplete, null);
		});
	}

	/**
	 * Sync a websocket replica that has none of the writer's patches, applying
	 * each reply to a local clock, until the hub reports it up to date.
	 */
	void assertWebsocketReplicaSyncs(String sessionId, WriterHistory history) throws Exception {
		GridReplica reader = gridService
				.createReplica(admin.getId(), new CreateReplicaRequest().setGridSessionId(sessionId)).getReplica();
		String url = gridService.createPresignedUrl(admin.getId(), new CreateGridPresignedUrlRequest()
				.setGridSessionId(sessionId).setReplicaId(reader.getReplicaId())).getPresignedUrl();
		BlockingQueue<String> incoming = new LinkedBlockingQueue<>();
		WebSocket ws = asynchronousJobWorkerHelper.createConnection(url, incoming);
		try {
			assertTrue(asynchronousJobWorkerHelper
					.waitForMessage(a -> a.optInt(0) == 8 && "connected".equals(a.optString(1)), incoming));

			// A clock that names the writer is not empty, so the hub sends patches rather than a snapshot.
			Map<Long, Long> clock = new LinkedHashMap<>();
			clock.put(history.writerId(), 1L);
			// the writer's patches as received: "<type>:<id>"
			List<String> writerPatchesReceived = new ArrayList<>();
			byte[] downloadedLarge = null;
			boolean upToDate = false;
			for (int requestId = 1; requestId <= MAX_SYNC_ROUNDS && !upToDate; requestId++) {
				// call under test
				ws.send(String.format("[1,%d,\"synchronize-clock\",%s]", requestId, serializeClock(clock)));
				AtomicReference<JSONArray> reply = new AtomicReference<>();
				int expectedId = requestId;
				assertTrue(asynchronousJobWorkerHelper.waitForMessage(a -> {
					if ((a.optInt(0) == 4 || a.optInt(0) == 5) && a.optInt(1) == expectedId) {
						reply.set(a);
						return true;
					}
					return false;
				}, incoming), "No reply to sync request " + requestId);

				if (reply.get().getInt(0) == 5) {
					upToDate = true;
					continue;
				}
				JSONObject payload = reply.get().getJSONObject(2);
				String type = payload.getString("type");
				JSONArray body = payload.getJSONArray("body");
				for (int i = 0; i < body.length(); i++) {
					Patch patch;
					if ("patches".equals(type)) {
						patch = PatchCompactSerializable.deserialize(body.getJSONArray(i));
					} else {
						assertEquals("patch-urls", type);
						JSONObject entry = body.getJSONObject(i);
						byte[] bytes = download(entry.getString("url"));
						patch = PatchCompactSerializable.deserialize(new JSONArray(new String(bytes, StandardCharsets.UTF_8)));
						assertEquals(LogicalTimestampCompactSerializable.deserialize(entry.getJSONArray("id")), patch.getPatchId());
						if (history.writerId().equals(patch.getPatchId().getReplicaId())) {
							downloadedLarge = bytes;
						}
					}
					LogicalTimestamp next = LogicalTimestamp.newIncrement(patch.getPatchId(), patch.getSpan());
					clock.merge(next.getReplicaId(), next.getSequenceNumber(), Math::max);
					if (history.writerId().equals(patch.getPatchId().getReplicaId())) {
						writerPatchesReceived.add(type + ":" + patch.getPatchId().getSequenceNumber());
					}
				}
			}

			assertTrue(upToDate, "The websocket replica did not finish syncing");
			assertEquals(List.of("patches:1", "patch-urls:2", "patches:" + (history.clockEnd() - 1)), writerPatchesReceived);
			// the URL downloads the exact stored bytes
			assertArrayEquals(history.large().getBytes(StandardCharsets.UTF_8), downloadedLarge);
			assertEquals(history.clockEnd(), clock.get(history.writerId()));
		} finally {
			ws.close();
		}
	}

	private static String serializeClock(Map<Long, Long> clock) {
		List<LogicalTimestamp> timestamps = new ArrayList<>();
		clock.forEach((rep, seq) -> timestamps.add(new LogicalTimestamp().setReplicaId(rep).setSequenceNumber(seq)));
		return LogicalTimestampCompactSerializable.serializeClock(timestamps).toString();
	}

	private byte[] download(String url) throws Exception {
		HttpResponse<byte[]> response = httpClient.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
		assertEquals(200, response.statusCode());
		return response.body();
	}
}
