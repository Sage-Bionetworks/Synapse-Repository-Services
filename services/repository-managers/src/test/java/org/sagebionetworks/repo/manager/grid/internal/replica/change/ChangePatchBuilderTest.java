package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.InsertObjectBuilder;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.NewConstantBuilder;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.Operations;

@ExtendWith(MockitoExtension.class)
public class ChangePatchBuilderTest {

	record PublishedPatch(GridConnectionInfo connection, String content, long span) {
	}

	@Mock
	private PatchPublisher mockPatchPublisher;

	private Long replicaId;
	private GridConnectionInfo con;
	private LogicalTimestamp currentClock;
	private List<PublishedPatch> published;

	@BeforeEach
	public void before() {
		replicaId = 3L;
		con = new GridConnectionInfo().setConnectionId("con123").setSessionId("session34").setReplicaId(replicaId);
		currentClock = new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(99L);
		published = new ArrayList<>();
	}

	void capturePublishedPatches() throws IOException {
		doAnswer(invocation -> {
			Path file = invocation.getArgument(1);
			published.add(new PublishedPatch(invocation.getArgument(0), Files.readString(file, StandardCharsets.UTF_8),
					invocation.getArgument(2)));
			Files.delete(file);
			return null;
		}).when(mockPatchPublisher).publishPatch(any(), any(), anyLong());
	}

	static NewConstantBuilder constant(String value) {
		return new NewConstantBuilder().setValue(new ConValue(ConType.STRING, value));
	}

	@Test
	public void testAddOperationBuilderWithSingleOperation() throws IOException {
		capturePublishedPatches();
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 300L)) {
			// call under test
			LogicalTimestamp conId = builder.addOperationBuilder(constant("foo"));
			assertEquals(LogicalTimestamp.newIncrement(currentClock, 1), conId);
			builder.finish();
		}
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"foo\"]]", 1L)), published);
	}

	@Test
	public void testAddOperationBuilderWithMultipleTypes() throws IOException {
		capturePublishedPatches();
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 300L)) {
			// call under test
			LogicalTimestamp fooId = builder.addOperationBuilder(constant("foo"));
			assertEquals(LogicalTimestamp.newIncrement(currentClock, 1), fooId);
			LogicalTimestamp barId = builder.addOperationBuilder(constant("bar"));
			assertEquals(LogicalTimestamp.newIncrement(currentClock, 2), barId);
			LogicalTimestamp newObId = builder.addOperationBuilder(Operations.newObject());
			LinkedHashMap<String, LogicalTimestamp> obMap = new LinkedHashMap<>();
			obMap.put("fooKey", fooId);
			obMap.put("barKey", barId);
			builder.addOperationBuilder(new InsertObjectBuilder().setObjectId(newObId).setMap(obMap));
			builder.endChange();
			builder.finish();
		}
		assertEquals(List.of(new PublishedPatch(con,
				"[[[3,100]],[0,\"foo\"],[0,\"bar\"],[2],[10,102,[[\"fooKey\",100],[\"barKey\",101]]]]", 4L)),
				published);
	}

	@Test
	public void testEndChangeWithNextChangeOverLimit() throws IOException {
		capturePublishedPatches();
		/*
		 * An empty patch "[[[3,100]]]" is 11 bytes and each operation [0,"xxxx"] adds its length plus a separator.
		 * The first two changes fill 47 bytes; the third would add 27 more, past the limit of 60.
		 */
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 60L)) {
			builder.addOperationBuilder(constant("aaaa"));
			// call under test
			builder.endChange();
			builder.addOperationBuilder(constant("bbbb"));
			builder.addOperationBuilder(constant("cccc"));
			builder.endChange();
			verifyNoInteractions(mockPatchPublisher);

			LogicalTimestamp dId = builder.addOperationBuilder(constant("d".repeat(20)));
			// operation IDs continue from the first patch
			assertEquals(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(103L), dId);
			builder.endChange();
			assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"aaaa\"],[0,\"bbbb\"],[0,\"cccc\"]]", 3L)),
					published);

			LogicalTimestamp eId = builder.addOperationBuilder(constant("e"));
			assertEquals(new LogicalTimestamp().setReplicaId(replicaId).setSequenceNumber(104L), eId);
			builder.finish();
		}
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"aaaa\"],[0,\"bbbb\"],[0,\"cccc\"]]", 3L),
				new PublishedPatch(con, "[[[3,103]],[0,\"dddddddddddddddddddd\"],[0,\"e\"]]", 2L)), published);
	}

	@Test
	public void testEndChangeWithChangeExactlyAtLimit() throws IOException {
		capturePublishedPatches();
		// 11 bytes of empty patch + 12 bytes for [0,"aaaa"] with its separator
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 23L)) {
			builder.addOperationBuilder(constant("aaaa"));
			// call under test
			builder.endChange();
			builder.finish();
		}
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"aaaa\"]]", 1L)), published);
	}

	@Test
	public void testEndChangeWithOperationsOfOneChangeKeptTogether() throws IOException {
		capturePublishedPatches();
		// each operation fits alone, but the change does not fit after the first
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 40L)) {
			builder.addOperationBuilder(constant("aaaa"));
			builder.endChange();
			builder.addOperationBuilder(constant("bbbb"));
			builder.addOperationBuilder(constant("cccc"));
			// call under test
			builder.endChange();
			builder.finish();
		}
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"aaaa\"]]", 1L),
				new PublishedPatch(con, "[[[3,101]],[0,\"bbbb\"],[0,\"cccc\"]]", 2L)), published);
	}

	@Test
	public void testEndChangeWithChangeLargerThanPatch() throws IOException {
		capturePublishedPatches();
		// a 30 byte patch holds two of these constants
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 30L)) {
			for (String value : List.of("aa", "bb", "cc", "dd", "ee")) {
				builder.addOperationBuilder(constant(value));
			}
			// call under test
			builder.endChange();
			builder.addOperationBuilder(constant("ff"));
			// call under test
			builder.endChange();
			builder.finish();
		}
		// the large change is split between its operations; the next change still fills the last patch
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"aa\"],[0,\"bb\"]]", 2L),
				new PublishedPatch(con, "[[[3,102]],[0,\"cc\"],[0,\"dd\"]]", 2L),
				new PublishedPatch(con, "[[[3,104]],[0,\"ee\"],[0,\"ff\"]]", 2L)), published);
	}

	@Test
	public void testEndChangeWithOperationLargerThanPatch() throws IOException {
		capturePublishedPatches();
		String large = "d".repeat(20);
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 30L)) {
			builder.addOperationBuilder(constant(large));
			// call under test
			builder.endChange();
			builder.addOperationBuilder(constant("aa"));
			builder.endChange();
			builder.finish();
		}
		// an operation is never split, so it gets a patch of its own even over the limit
		assertEquals(List.of(new PublishedPatch(con, "[[[3,100]],[0,\"" + large + "\"]]", 1L),
				new PublishedPatch(con, "[[[3,101]],[0,\"aa\"]]", 1L)), published);
	}

	@Test
	public void testFinishWithNoOperations() throws IOException {
		try (ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 300L)) {
			// call under test
			builder.finish();
		}
		verifyNoInteractions(mockPatchPublisher);
	}

	@Test
	public void testCloseWithUnfinishedPatch() throws IOException {
		// longer than the write buffer, so the operation reaches the file before the patch is finished
		String unique = UUID.randomUUID().toString() + "x".repeat(10_000);
		ChangePatchBuilder builder = new ChangePatchBuilder(mockPatchPublisher, con, currentClock, 100_000L);
		builder.addOperationBuilder(constant(unique));
		builder.endChange();
		// the unfinished patch is written to a temp file, which close() must delete
		List<Path> created = listTempPatchFilesContaining(unique);
		assertEquals(1, created.size());

		// call under test
		builder.close();

		assertFalse(Files.exists(created.get(0)));
		verifyNoInteractions(mockPatchPublisher);
	}

	/**
	 * The patch files in the shared temp directory that contain the given value,
	 * so that files of other builders are ignored.
	 */
	static List<Path> listTempPatchFilesContaining(String value) throws IOException {
		try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
			return files.filter(p -> {
				String name = p.getFileName().toString();
				return name.startsWith("grid-patch") && name.endsWith(".json") && contains(p, value);
			}).toList();
		}
	}

	static boolean contains(Path file, String value) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8).contains(value);
		} catch (IOException e) {
			// another builder's file, deleted while the directory was listed
			return false;
		}
	}
}
