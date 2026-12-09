package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.sagebionetworks.repo.model.grid.GridConnectionInfo;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactWriter;
import org.sagebionetworks.repo.model.grid.patch.operation.Operation;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.OperationBuilder;
import org.sagebionetworks.util.ValidateArgument;

/**
 * Builds patches from changes, writing each patch to a temporary file. The
 * operations of one change are kept together: a patch is only ever cut between
 * changes, and a patch is only cut when the next change would make it larger
 * than the limit.
 * <p>
 * Call {@link #endChange()} after the operations of each change, then
 * {@link #finish()} to publish the last patch. {@link #close()} deletes a patch
 * that was never finished.
 */
public class ChangePatchBuilder implements Closeable, PatchBuilder {

	private final PatchPublisher patchPublisher;
	private final GridConnectionInfo connection;
	private final long maxBytesPerPatch;

	// The patch being written: its ID and the span of the operations already written to it.
	private LogicalTimestamp patchId;
	private long patchSpan;
	private Path patchFile;
	private PatchCompactWriter patchWriter;

	// The serialized operations of the current change, not yet written to a patch.
	private final List<byte[]> changeOperations = new ArrayList<>();
	private long changeSpan;
	private long changeBytes;

	public ChangePatchBuilder(PatchPublisher patchPublisher, GridConnectionInfo connection,
			LogicalTimestamp currentClock, long maxBytesPerPatch) {
		this.patchPublisher = patchPublisher;
		this.connection = connection;
		this.maxBytesPerPatch = maxBytesPerPatch;
		this.patchId = LogicalTimestamp.newIncrement(currentClock, 1);
	}

	@Override
	public LogicalTimestamp addOperationBuilder(OperationBuilder builder) {
		ValidateArgument.required(builder, "builder");
		/*
		 * Operation IDs run on continuously from one patch to the next, so the ID an operation is issued here stays
		 * right whichever patch the change ends up in.
		 */
		Operation operation = builder.build(LogicalTimestamp.newIncrement(patchId, patchSpan + changeSpan));
		byte[] serialized = PatchCompactSerializable.serializeOperation(operation).toString()
				.getBytes(StandardCharsets.UTF_8);
		changeOperations.add(serialized);
		changeSpan += operation.getSpan();
		changeBytes += serialized.length + PatchCompactWriter.OPERATION_OVERHEAD_BYTES;
		return operation.getOperationId();
	}

	/**
	 * Write the operations added since the last call to a patch, starting a new
	 * patch first if they do not fit in the current one.
	 * 
	 * @throws IllegalArgumentException if the operations do not fit in an empty
	 *                                  patch
	 */
	public void endChange() {
		if (changeOperations.isEmpty()) {
			return;
		}
		try {
			if (patchWriter != null && patchWriter.getSizeBytes() + changeBytes > maxBytesPerPatch) {
				publishPatch();
			}
			if (patchWriter == null) {
				startPatch();
				long patchBytes = patchWriter.getSizeBytes() + changeBytes;
				if (patchBytes > maxBytesPerPatch) {
					throw new IllegalArgumentException(String.format(
							"A single change makes a patch of %d bytes, more than the %d bytes a patch may hold.",
							patchBytes, maxBytesPerPatch));
				}
			}
			for (byte[] operation : changeOperations) {
				patchWriter.writeOperation(operation);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		patchSpan += changeSpan;
		changeOperations.clear();
		changeSpan = 0;
		changeBytes = 0;
	}

	/**
	 * End the current change and publish the last patch, if it has any
	 * operations.
	 */
	public void finish() {
		endChange();
		if (patchWriter != null) {
			try {
				publishPatch();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	/**
	 * Delete the file of a patch that was never published.
	 */
	@Override
	public void close() throws IOException {
		if (patchWriter != null) {
			try {
				patchWriter.close();
			} finally {
				Files.deleteIfExists(patchFile);
				patchWriter = null;
				patchFile = null;
			}
		}
	}

	public long getMaxBytesPerPatch() {
		return maxBytesPerPatch;
	}

	private void startPatch() throws IOException {
		patchFile = Files.createTempFile("grid-patch", ".json");
		patchWriter = new PatchCompactWriter(new BufferedOutputStream(Files.newOutputStream(patchFile)), patchId);
	}

	private void publishPatch() throws IOException {
		patchWriter.close();
		Path file = patchFile;
		patchWriter = null;
		patchFile = null;
		// The publisher owns the file from here.
		patchPublisher.publishPatch(connection, file, patchSpan);
		patchId = LogicalTimestamp.newIncrement(patchId, patchSpan);
		patchSpan = 0;
	}

}
