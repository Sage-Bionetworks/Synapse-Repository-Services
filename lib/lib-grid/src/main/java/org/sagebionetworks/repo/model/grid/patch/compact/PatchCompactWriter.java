package org.sagebionetworks.repo.model.grid.patch.compact;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.util.ValidateArgument;

/**
 * Writes a compact patch to a stream one operation at a time, so a patch is
 * never held in memory as a whole. The bytes written are those of
 * {@link PatchCompactSerializable#serialize(org.sagebionetworks.repo.model.grid.patch.Patch)}
 * for a patch without metadata.
 */
public class PatchCompactWriter implements Closeable {

	private static final byte ARRAY_START = '[';
	private static final byte SEPARATOR = ',';
	private static final byte ARRAY_END = ']';

	/**
	 * The bytes one more operation adds to a patch beyond its own: the separator
	 * before it.
	 */
	public static final int OPERATION_OVERHEAD_BYTES = 1;

	/**
	 * The bytes {@link #close()} adds: the end of the patch array.
	 */
	private static final int CLOSE_BYTES = 1;

	private final OutputStream out;
	private long sizeBytes;

	/**
	 * Start a patch by writing its header.
	 * 
	 * @param out     the stream the patch is written to; closed by
	 *                {@link #close()}
	 * @param patchId the ID of the patch and of its first operation
	 */
	public PatchCompactWriter(OutputStream out, LogicalTimestamp patchId) throws IOException {
		ValidateArgument.required(out, "out");
		ValidateArgument.required(patchId, "patchId");
		this.out = out;
		write(ARRAY_START);
		write(PatchCompactSerializable.serializeHeader(patchId).toString().getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Append an operation, as serialized by
	 * {@link PatchCompactSerializable#serializeOperation(org.sagebionetworks.repo.model.grid.patch.operation.Operation)}
	 * in UTF-8.
	 * 
	 * @param operation
	 */
	public void writeOperation(byte[] operation) throws IOException {
		write(SEPARATOR);
		write(operation);
	}

	/**
	 * The bytes the patch has once it is closed.
	 * 
	 * @return
	 */
	public long getSizeBytes() {
		return sizeBytes + CLOSE_BYTES;
	}

	/**
	 * End the patch and close the stream.
	 */
	@Override
	public void close() throws IOException {
		try {
			out.write(ARRAY_END);
		} finally {
			out.close();
		}
	}

	private void write(byte b) throws IOException {
		out.write(b);
		sizeBytes++;
	}

	private void write(byte[] bytes) throws IOException {
		out.write(bytes);
		sizeBytes += bytes.length;
	}

}
