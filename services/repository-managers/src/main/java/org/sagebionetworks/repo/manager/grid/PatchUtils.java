package org.sagebionetworks.repo.manager.grid;

public class PatchUtils {

	/**
	 * This is a limit set by AWS <a href=
	 * "https://docs.aws.amazon.com/apigateway/latest/developerguide/apigateway-execution-service-websocket-limits-table.html">apigateway-execution-service-websocket-limits-table</a>
	 */
	public static long MAX_BYTES_PER_PATCH = 128_000L;

	/**
	 * The largest patch, as compact JSON in UTF-8, that travels inside a websocket
	 * message. A larger patch travels as a file.
	 */
	public static final int INLINE_PATCH_MAX_BYTES = 30_720;

	/**
	 * The largest patch file, as compact JSON in UTF-8, that the hub registers.
	 * Server-side writers fill each patch up to this size, splitting a row across
	 * patches only when the row alone is larger; a single operation larger than
	 * this fails the write. It is also the most patch data that one 'patch-urls'
	 * reply may reference.
	 */
	public static final long MAX_PATCH_BYTES = 64L * 1024 * 1024;

	/**
	 * The most change data, as serialized in a change set file, that one change set
	 * may carry. A change serializes smaller than the patch operations built from
	 * it (about half for short values, approaching equal for long strings), so a
	 * write whose patch fits in {@link #MAX_PATCH_BYTES} is one change set, and so
	 * one patch.
	 */
	public static final long MAX_CHANGE_SET_BYTES = MAX_PATCH_BYTES;

	/**
	 * Given an expected maximum row size, calculate the number of rows that can be
	 * added to a patch while remaining under the AWS websocket limits.
	 * 
	 * @param maxRowSizeBytes
	 * @return
	 */
	public static int calculateRowsPerPatch(Long maxRowSizeBytes) {
		// Note: We estimate a 10% overhead to serialize a row as a patch.
		return maxRowSizeBytes >= MAX_BYTES_PER_PATCH ? 1
				: Math.max(1, Long.valueOf(MAX_BYTES_PER_PATCH / plusTenPerent(maxRowSizeBytes)).intValue());
	}

	/**
	 * Add 10% to the provided value.
	 * 
	 * @param value
	 * @return
	 */
	public static Long plusTenPerent(Long value) {
		return value + Double.valueOf(value * 0.1).longValue();
	}

}
