package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.sagebionetworks.repo.manager.grid.PatchUtils;
import org.sagebionetworks.repo.model.grid.GridConnectionInfo;

/**
 * Batches {@link IntendedChange}s into change set files and sends each to the
 * patch builder. A change set is written to a temporary file as it grows, so
 * only one change is held in memory at a time.
 */
public class IntendedChangePublisher implements AutoCloseable {

	private static final byte LINE_END = '\n';
	private static final int LINE_END_BYTES = 1;

	private final GridConnectionInfo connInfo;
	private final Long maxClockSeq;
	private final PatchBuilderPublisher publisher;
	private final long maxChangeSetBytes;

	private Path changeSetFile;
	private OutputStream changeSetOut;
	private long changeSetBytes;

	/**
	 * Change sets are cut at {@link PatchUtils#MAX_CHANGE_SET_BYTES}.
	 * 
	 * @param connInfo    the connection of the replica that makes the changes
	 * @param maxClockSeq the maximum clock sequence the writer has observed
	 * @param publisher
	 */
	public IntendedChangePublisher(GridConnectionInfo connInfo, Long maxClockSeq, PatchBuilderPublisher publisher) {
		this(connInfo, maxClockSeq, publisher, PatchUtils.MAX_CHANGE_SET_BYTES);
	}

	IntendedChangePublisher(GridConnectionInfo connInfo, Long maxClockSeq, PatchBuilderPublisher publisher,
			long maxChangeSetBytes) {
		this.connInfo = connInfo;
		this.maxClockSeq = maxClockSeq;
		this.publisher = publisher;
		this.maxChangeSetBytes = maxChangeSetBytes;
	}

	/**
	 * Add a change to the current change set.
	 * 
	 * @param change
	 */
	public void publish(IntendedChange change) {
		byte[] line = IntendedChangeSerializable.serialize(change).getBytes(StandardCharsets.UTF_8);
		long lineBytes = line.length + LINE_END_BYTES;
		try {
			if (changeSetOut != null && changeSetBytes + lineBytes > maxChangeSetBytes) {
				sendChangeSet();
			}
			if (changeSetOut == null) {
				changeSetFile = Files.createTempFile("grid-change-set", ".jsonl");
				changeSetOut = new BufferedOutputStream(Files.newOutputStream(changeSetFile));
			}
			changeSetOut.write(line);
			changeSetOut.write(LINE_END);
			changeSetBytes += lineBytes;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Send the current change set, if it has any changes.
	 */
	@Override
	public void close() throws IOException {
		if (changeSetOut != null) {
			sendChangeSet();
		}
	}

	private void sendChangeSet() throws IOException {
		Path file = changeSetFile;
		try {
			changeSetOut.close();
			publisher.sendChangesToPatchBuilder(connInfo, maxClockSeq, file);
		} finally {
			changeSetOut = null;
			changeSetFile = null;
			changeSetBytes = 0;
			Files.deleteIfExists(file);
		}
	}

}
