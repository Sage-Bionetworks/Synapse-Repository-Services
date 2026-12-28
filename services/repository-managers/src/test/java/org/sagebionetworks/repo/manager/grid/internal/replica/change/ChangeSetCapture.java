package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

/**
 * Test helper that records each change set a mocked
 * {@link PatchBuilderPublisher} is sent, reading the changes from the file
 * while it still exists.
 */
public class ChangeSetCapture {

	public record ChangeSet(GridConnectionInfo connection, Long clockSequenceMaximum, List<IntendedChange> changes) {
	}

	private final List<ChangeSet> changeSets = new ArrayList<>();

	private ChangeSetCapture() {
	}

	/**
	 * Stub {@link PatchBuilderPublisher#sendChangesToPatchBuilder} on the given
	 * mock to record every change set it is sent.
	 */
	public static ChangeSetCapture capture(PatchBuilderPublisher mockPublisher) {
		ChangeSetCapture capture = new ChangeSetCapture();
		doAnswer(invocation -> {
			capture.changeSets.add(new ChangeSet(invocation.getArgument(0), invocation.getArgument(1),
					readChanges(invocation.getArgument(2))));
			return null;
		}).when(mockPublisher).sendChangesToPatchBuilder(any(), any(), any());
		return capture;
	}

	public List<ChangeSet> getChangeSets() {
		return changeSets;
	}

	/**
	 * All the changes of every change set, in order.
	 */
	public List<IntendedChange> getAllChanges() {
		return changeSets.stream().flatMap(s -> s.changes().stream()).toList();
	}

	public static List<IntendedChange> readChanges(Path changeSetFile) {
		List<IntendedChange> changes = new ArrayList<>();
		try (BufferedReader reader = Files.newBufferedReader(changeSetFile, StandardCharsets.UTF_8)) {
			IntendedChangeSerializable.readChanges(reader, changes::add);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return changes;
	}

}
