package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.grid.internal.replica.model.SynapseRow;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;

@ExtendWith(MockitoExtension.class)
public class IntendedChangeHandlersTest {

	/**
	 * How far above the real size the estimate may be, when the real patch's IDs
	 * are as long as the IDs the estimate is sized with.
	 */
	private static final long MARGIN_BYTES = 0;

	@Mock
	private PatchPublisher mockPatchPublisher;
	@Mock
	private PatchBuilder mockPatchBuilder;

	private IntendedChangeHandlers handlers;
	private GridConnectionInfo con;

	@BeforeEach
	public void before() {
		handlers = new IntendedChangeHandlers(List.of(new InsertRowChangeHandler(), new UpdateRowChangeHandler()));
		con = new GridConnectionInfo().setConnectionId("con1").setSessionId("123").setReplicaId(3L);
	}

	static LogicalTimestamp id(long replicaId, long sequence) {
		return new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(sequence);
	}

	static ConValue string(String value) {
		return new ConValue(ConType.STRING, value);
	}

	static Integer[] indexes(int count) {
		return IntStream.range(0, count).boxed().toArray(Integer[]::new);
	}

	static List<ConValue> shortCells(int count) {
		return IntStream.range(0, count).mapToObj(i -> string("c" + i)).toList();
	}

	static Stream<IntendedChange> changes() {
		List<ConValue> mixed = List.of(string("a"), new ConValue(ConType.LONG, 123456789L),
				new ConValue(ConType.DOUBLE, 3.25), new ConValue(ConType.BOOLEAN, true), new ConValue(ConType.NULL, null),
				string("quote \" and \\ and \n and é and 漢字"), new ConValue(ConType.JSON_ARRAY, new JSONArray("[1,\"two\",3]")),
				new ConValue(ConType.JSON_OBJECT, new JSONObject("{\"k\":\"v\"}")));
		ConValue synapseRow = new SynapseRow().setRowId(12345L).setVersionNumber(2L).setEtag("etag-1").toConValue();
		return Stream.of(
				new InsertRowChange(id(7L, 1L), id(7L, 45L), List.of(string("a")), indexes(1)),
				new InsertRowChange(id(7L, 1L), id(7L, 1L), mixed, indexes(mixed.size())),
				new InsertRowChange(id(7L, 1L), id(3L, 45L), shortCells(2000), indexes(2000)),
				new InsertRowChange(id(7L, 1L), id(7L, 45L), List.of(string("x".repeat(100_000)), string("y".repeat(50_000))),
						indexes(2)),
				new InsertRowChange(id(7L, 1L), id(7L, 45L), shortCells(3), indexes(3), synapseRow),
				new UpdateRowChange(id(7L, 2L), List.of(string("b")), new Integer[] { 4 }),
				new UpdateRowChange(id(3L, 2L), mixed, indexes(mixed.size())),
				new UpdateRowChange(id(7L, 2L), shortCells(2000), indexes(2000)),
				new UpdateRowChange(id(7L, 2L), List.of(string("z".repeat(200_000))), new Integer[] { 1 }),
				new UpdateRowChange(id(7L, 2L), shortCells(3), indexes(3), id(7L, 9L), synapseRow));
	}

	/**
	 * The size of the patch a {@link ChangePatchBuilder} writes for the change
	 * alone, after the given clock.
	 */
	long writtenPatchBytes(IntendedChange change, LogicalTimestamp clock) throws IOException {
		List<Long> sizes = new ArrayList<>();
		doAnswer(invocation -> {
			Path file = invocation.getArgument(1);
			sizes.add(Files.size(file));
			Files.delete(file);
			return null;
		}).when(mockPatchPublisher).publishPatch(any(), any(), anyLong());
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, clock, Long.MAX_VALUE)) {
			handlers.handle(builder, change);
			builder.endChange();
			builder.finish();
		}
		assertEquals(1, sizes.size());
		return sizes.get(0);
	}

	@ParameterizedTest
	@MethodSource("changes")
	public void testGetPatchBytesWithShortIds(IntendedChange change) throws IOException {
		long written = writtenPatchBytes(change, id(3L, 99L));
		// call under test
		long estimate = handlers.getPatchBytes(change);
		assertTrue(estimate >= written, () -> estimate + " < " + written);
	}

	@ParameterizedTest
	@MethodSource("changes")
	public void testGetPatchBytesWithLongestIds(IntendedChange change) throws IOException {
		// a clock whose IDs are as long as IDs get, so the estimate should be all but exact
		long written = writtenPatchBytes(change, id(Long.MAX_VALUE - 1, Long.MAX_VALUE - 100_000));
		// call under test
		long estimate = handlers.getPatchBytes(change);
		assertTrue(estimate >= written, () -> estimate + " < " + written);
		assertTrue(estimate - written <= MARGIN_BYTES, () -> estimate + " - " + written + " > " + MARGIN_BYTES);
	}

	@Test
	public void testHandleWithNoHandler() {
		IntendedChange change = new UpdateMetadataChange().setRowMetadataId(id(1L, 2L));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			handlers.handle(mockPatchBuilder, change);
		}).getMessage();
		assertEquals("No handler for: update_row_metadata", message);
		verifyNoInteractions(mockPatchBuilder);
	}

	@Test
	public void testGetPatchBytesWithNoHandler() {
		IntendedChange change = new UpdateMetadataChange().setRowMetadataId(id(1L, 2L));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			handlers.getPatchBytes(change);
		}).getMessage();
		assertEquals("No handler for: update_row_metadata", message);
	}

	@Test
	public void testHandle() {
		UpdateRowChange change = new UpdateRowChange(id(7L, 2L), List.of(string("b")), new Integer[] { 4 });
		// call under test
		handlers.handle(mockPatchBuilder, change);
		verify(mockPatchBuilder).addOperationBuilder(
				org.sagebionetworks.repo.model.grid.patch.operation.builder.Operations.newConstant().setValue(string("b")));
	}
}
