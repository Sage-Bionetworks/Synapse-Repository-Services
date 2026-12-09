package org.sagebionetworks.grid.workers.message.factory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.grid.workers.message.NewPatchFileRegistrationMessage;
import org.sagebionetworks.grid.workers.message.NewPatchRegistrationMessage;
import org.sagebionetworks.grid.workers.message.RequestDataMessage;
import org.sagebionetworks.grid.workers.message.SynchronizeClockMessage;
import org.sagebionetworks.repo.model.grid.EventContext;
import org.sagebionetworks.repo.model.grid.EventSource;
import org.sagebionetworks.repo.model.grid.EventType;
import org.sagebionetworks.repo.model.grid.message.JsonRxMessageType;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.LogicalTimestampCompactSerializable;

public class RequestDataMessageFactoryTest {

	private RequestDataMessageFactory factory;
	private EventContext context;
	private Integer requestId;
	private String key;

	@BeforeEach
	public void before() {
		factory = new RequestDataMessageFactory();
		context = new EventContext(EventType.MESSAGE, EventSource.INTERNAL, "con123");
		requestId = 1010;
		key = "123/22/0b1e7d3a-6f8c-4c1e-9a52-2f4d1c7e8b90.json";
	}

	@Test
	public void testType() {
		// call under test
		assertEquals(JsonRxMessageType.RequestData, factory.type());
	}

	@Test
	public void testCreateMessageWithPatchFile() {
		JSONObject body = new JSONObject().put("key", key);

		// call under test
		RequestDataMessage message = factory.createMessage(context, requestId, "patch-file", body);

		assertEquals(new NewPatchFileRegistrationMessage(context, requestId, new JSONObject().put("key", key)),
				message);
		assertEquals(key, ((NewPatchFileRegistrationMessage) message).getS3Key());
	}

	@Test
	public void testCreateMessageWithPatchFileAndJSONArrayBody() {
		JSONArray body = new JSONArray().put(key);

		String error = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			factory.createMessage(context, requestId, "patch-file", body);
		}).getMessage();
		assertEquals("patch-file body must be a JSON object.", error);
	}

	@Test
	public void testCreateMessageWithPatchFileAndNullBody() {
		String error = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			factory.createMessage(context, requestId, "patch-file", null);
		}).getMessage();
		assertEquals("patch-file body must be a JSON object.", error);
	}

	@Test
	public void testCreateMessageWithPatch() {
		String patch = "[[[9,1]],[0]]";

		// call under test
		RequestDataMessage message = factory.createMessage(context, requestId, "patch", new JSONArray(patch));

		assertEquals(new NewPatchRegistrationMessage(context, requestId, new JSONArray(patch)), message);
	}

	@Test
	public void testCreateMessageWithPatchAndJSONObjectBody() {
		JSONObject body = new JSONObject().put("key", key);

		String error = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			factory.createMessage(context, requestId, "patch", body);
		}).getMessage();
		assertEquals("patch body must be a JSON array.", error);
	}

	@Test
	public void testCreateMessageWithSynchronizeClock() {
		List<LogicalTimestamp> clock = List.of(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L));

		// call under test
		RequestDataMessage message = factory.createMessage(context, requestId, "synchronize-clock",
				LogicalTimestampCompactSerializable.serializeClock(clock));

		assertEquals(new SynchronizeClockMessage(context, requestId,
				LogicalTimestampCompactSerializable.serializeClock(clock)), message);
	}

	@Test
	public void testCreateMessageWithUnknownMethod() {
		String error = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			factory.createMessage(context, requestId, "unknown", new JSONObject());
		}).getMessage();
		assertEquals("Unknown notification message with method: unknown", error);
	}

}
