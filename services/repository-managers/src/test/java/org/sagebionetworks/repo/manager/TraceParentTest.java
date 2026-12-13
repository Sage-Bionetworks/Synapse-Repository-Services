package org.sagebionetworks.repo.manager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

public class TraceParentTest {

	private static final Pattern NEW_TRACEPARENT = Pattern.compile("00-[0-9a-f]{32}-[0-9a-f]{16}-01");

	@ParameterizedTest
	@ValueSource(strings = {
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
			// not sampled
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00",
			// flags version 00 does not know yet
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-03" })
	public void testValidOrNewWithValidTraceparent(String traceparent) {
		// call under test
		assertEquals(traceparent, TraceParent.validOrNew(traceparent));
	}

	@ParameterizedTest
	@CsvSource({
			"01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01, 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
			"cc-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00, 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00",
			// Only the sampled flag survives the downgrade
			"01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-ff, 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
			"fe-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-02, 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00",
			// A higher version may append fields
			"01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-what-the-future-holds, 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01" })
	public void testValidOrNewWithHigherVersion(String traceparent, String downgraded) {
		// call under test
		assertEquals(downgraded, TraceParent.validOrNew(traceparent));
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {
			"00-4BF92F3577B34DA6A3CE929D0E0E4736-00F067AA0BA902B7-01",
			"ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
			"0-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
			"00-4bf92f3577b34da6a3ce929d0e0e473-00f067aa0ba902b7-01",
			"00-4bf92f3577b34da6a3ce929d0e0e47366-00f067aa0ba902b7-01",
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b-01",
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-1",
			"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01-extra",
			"01-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01extra",
			"00-00000000000000000000000000000000-00f067aa0ba902b7-01",
			"00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01",
			"01-00000000000000000000000000000000-00f067aa0ba902b7-01" })
	public void testValidOrNewWithAbsentOrInvalidTraceparent(String traceparent) {
		// call under test
		String replaced = TraceParent.validOrNew(traceparent);

		assertNotEquals(traceparent, replaced);
		assertTrue(NEW_TRACEPARENT.matcher(replaced).matches(), replaced);
	}

	@Test
	public void testValidOrNewWithNewTraceparent() {
		String generated = TraceParent.validOrNew(null);

		// call under test
		assertEquals(generated, TraceParent.validOrNew(generated));

		// Each new trace has its own trace and parent IDs
		String other = TraceParent.validOrNew(null);
		assertNotEquals(generated.substring(3, 35), other.substring(3, 35));
		assertNotEquals(generated.substring(36, 52), other.substring(36, 52));
	}
}
