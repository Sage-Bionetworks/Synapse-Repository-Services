package org.sagebionetworks.repo.manager;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The traceparent of the <a href="https://www.w3.org/TR/trace-context/">W3C Trace Context</a>, version 00:
 * 00-{trace-id}-{parent-id}-{trace-flags}.
 */
public final class TraceParent {

	public static final String HEADER = "traceparent";

	// A version above 00 may append fields after the flags (https://www.w3.org/TR/trace-context/#versioning-of-traceparent)
	private static final Pattern TRACEPARENT = Pattern.compile("([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})(-.*)?");
	private static final String VERSION_00 = "00";
	private static final String INVALID_VERSION = "ff";
	private static final String ALL_ZERO_TRACE_ID = "0".repeat(32);
	private static final String ALL_ZERO_PARENT_ID = "0".repeat(16);
	private static final int SAMPLED_FLAG = 1;
	private static final String SAMPLED = "01";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final HexFormat HEX = HexFormat.of();

	private TraceParent() {
	}

	/**
	 * @param traceparent the value of a request's traceparent header, or null when it has none
	 * @return the traceparent when it is a valid version 00 one; the same trace ID, parent ID and sampled flag as
	 *         version 00 when it is a valid one of a higher version; or else a new one that starts a sampled trace
	 */
	public static String validOrNew(String traceparent) {
		Matcher matcher = traceparent == null ? null : TRACEPARENT.matcher(traceparent);
		// A receiver that cannot parse a traceparent restarts the trace rather than rejecting the request
		// (https://www.w3.org/TR/trace-context/#a-traceparent-is-received)
		if (matcher == null || !matcher.matches() || !isValid(matcher)) {
			return "00-" + randomHex(16) + "-" + randomHex(8) + "-" + SAMPLED;
		}
		if (VERSION_00.equals(matcher.group(1))) {
			return traceparent;
		}
		// Version 00 knows only the sampled flag
		int sampled = HexFormat.fromHexDigits(matcher.group(4)) & SAMPLED_FLAG;
		return "00-" + matcher.group(2) + "-" + matcher.group(3) + "-0" + sampled;
	}

	private static boolean isValid(Matcher matcher) {
		String version = matcher.group(1);
		boolean hasTrailingFields = matcher.group(5) != null;
		// Version ff is invalid, version 00 has nothing after its flags, and an all-zero trace ID or parent ID is invalid
		// (https://www.w3.org/TR/trace-context/#traceparent-header-field-values)
		return !INVALID_VERSION.equals(version) && !(VERSION_00.equals(version) && hasTrailingFields)
				&& !ALL_ZERO_TRACE_ID.equals(matcher.group(2)) && !ALL_ZERO_PARENT_ID.equals(matcher.group(3));
	}

	private static String randomHex(int byteCount) {
		byte[] bytes = new byte[byteCount];
		RANDOM.nextBytes(bytes);
		return HEX.formatHex(bytes);
	}
}
