package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

public class IntendedChangeSerializableTest {

	private List<IntendedChange> changes;
	private String sessionId;
	private Long replicaId;
	private String connectionId;
	private Long clockMax;
	private IntendedChangeSet set;

	@BeforeEach
	public void before() {
		changes = List.of(
				new UpdateMetadataChange()
						.setRowObjectId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L)),
				new UpdateMetadataChange()
						.setRowMetadataId(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L)));

		sessionId = "session123";
		replicaId = 111L;
		connectionId = "con44";
		clockMax = 921L;
		set = new IntendedChangeSet().setChangesKey("change-sets/abc.jsonl").setSessionId(sessionId)
				.setReplicaId(replicaId).setConnectionId(connectionId).setClockSequenceMaximum(clockMax);

	}

	@Test
	public void testSerializeAndReadChanges() {
		// call under test
		String first = IntendedChangeSerializable.serialize(changes.get(0));
		String second = IntendedChangeSerializable.serialize(changes.get(1));
		assertEquals("[0,{\"o\":[1,2]}]", first);
		assertEquals("[0,{\"m\":[3,4]}]", second);

		List<IntendedChange> read = new ArrayList<>();
		// call under test
		IntendedChangeSerializable.readChanges(new BufferedReader(new StringReader(first + "\n" + second + "\n")),
				read::add);
		assertEquals(changes, read);
	}

	@Test
	public void testReadChangesWithEmptyFile() {
		List<IntendedChange> read = new ArrayList<>();
		// call under test
		IntendedChangeSerializable.readChanges(new BufferedReader(new StringReader("")), read::add);
		assertEquals(List.of(), read);
	}

	@Test
	public void testSerializeWithLineBreakInValue() {
		IntendedChange change = new InsertRowChange(new LogicalTimestamp().setReplicaId(123L).setSequenceNumber(1L),
				new LogicalTimestamp().setReplicaId(123L).setSequenceNumber(45L),
				List.of(new ConValue(ConType.STRING, "a\nb"), new ConValue(ConType.STRING, "c\r\nd")),
				new Integer[] { 0, 1 });
		// call under test
		String line = IntendedChangeSerializable.serialize(change);
		// a change must stay on one line of the change set file
		assertFalse(line.contains("\n"));
		assertFalse(line.contains("\r"));
		List<IntendedChange> read = new ArrayList<>();
		IntendedChangeSerializable.readChanges(new BufferedReader(new StringReader(line + "\n")), read::add);
		assertEquals(List.of(change), read);
	}

	@Test
	public void testSerializeDeserializeSet() {
		// call under test
		JSONObject json = IntendedChangeSerializable.serialize(set);
		assertEquals(
				"{\"con\":\"con44\",\"ses\":\"session123\",\"rep\":111,\"max\":921,\"key\":\"change-sets/abc.jsonl\"}",
				json.toString());
		// call under test
		IntendedChangeSet clone = IntendedChangeSerializable.deserialize(json);
		assertEquals(set, clone);
	}

	@ParameterizedTest
	@MethodSource("provideIntendedChanges")
	public void testRoundTripForEachChangeType(IntendedChange change) {
		List<IntendedChange> read = new ArrayList<>();
		// call under test
		IntendedChangeSerializable.readChanges(
				new BufferedReader(new StringReader(IntendedChangeSerializable.serialize(change))), read::add);
		assertEquals(List.of(change), read);
	}

	private static Stream<IntendedChange> provideIntendedChanges() {
	    return Stream.of(
	        new UpdateMetadataChange()
	            .setRowObjectId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L)),
	        
	        new UpdateMetadataChange()
	            .setRowMetadataId(new LogicalTimestamp().setReplicaId(3L).setSequenceNumber(4L)),
	        
	        new InsertRowChange(
	            new LogicalTimestamp().setReplicaId(123L).setSequenceNumber(1L),
	            new LogicalTimestamp().setReplicaId(123L).setSequenceNumber(45L),
	            List.of(new ConValue(ConType.STRING, "a"), new ConValue(ConType.STRING, "b")),
	            new Integer[]{0, 1}
	        ),
	        
	        new DeleteArrayNodeChange(
	            new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(10L),
	            new LogicalTimestamp().setReplicaId(100L).setSequenceNumber(20L)
	        ),
	        
	        new AddColumnChange(
	            new LogicalTimestamp().setReplicaId(50L).setSequenceNumber(5L),
	            new LogicalTimestamp().setReplicaId(50L).setSequenceNumber(15L),
	            100L
	        ),
	        
	        new UpdateColumnNamesChange(
	            new LogicalTimestamp().setReplicaId(60L).setSequenceNumber(6L),
	            Map.of(0, "col1", 1, "col2")
	        )
	    );
	}

}
