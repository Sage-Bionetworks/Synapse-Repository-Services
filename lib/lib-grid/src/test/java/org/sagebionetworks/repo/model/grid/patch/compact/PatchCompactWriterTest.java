package org.sagebionetworks.repo.model.grid.patch.compact;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.junit.jupiter.api.Test;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.Patch;
import org.sagebionetworks.repo.model.grid.patch.operation.Operation;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.Operations;

public class PatchCompactWriterTest {

	private final LogicalTimestamp patchId = new LogicalTimestamp().setReplicaId(4L).setSequenceNumber(10L);

	@Test
	public void testWriteOperationWithSeveralOperations() throws IOException {
		Patch patch = new Patch().setPatchId(patchId);
		LogicalTimestamp arrayId = patch.addNewOperation(Operations.newArray());
		LogicalTimestamp valueId = patch
				.addNewOperation(Operations.newConstant().setValue(new ConValue(ConType.STRING, "café")));
		patch.addNewOperation(Operations.insertArray().setArrayId(arrayId).setReferenceId(arrayId)
				.setElementIds(List.of(valueId, new LogicalTimestamp().setReplicaId(9L).setSequenceNumber(3L))));
		patch.addNewOperation(Operations.insertObject().setObjectId(arrayId).setMap(Map.of("k", valueId)));
		String expected = PatchCompactSerializable.serialize(patch).toString();

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PatchCompactWriter writer = new PatchCompactWriter(out, patchId);
		for (Operation op : patch.getOperations()) {
			// call under test
			writer.writeOperation(PatchCompactSerializable.serializeOperation(op).toString().getBytes(StandardCharsets.UTF_8));
		}
		long sizeBeforeClose = writer.getSizeBytes();
		writer.close();

		assertEquals(expected, out.toString(StandardCharsets.UTF_8));
		assertEquals(out.size(), sizeBeforeClose);
		assertEquals(patch, PatchCompactSerializable.deserialize(new JSONArray(out.toString(StandardCharsets.UTF_8))));
	}

	@Test
	public void testCloseWithNoOperations() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		PatchCompactWriter writer = new PatchCompactWriter(out, patchId);
		long sizeBeforeClose = writer.getSizeBytes();
		// call under test
		writer.close();

		assertEquals("[[[4,10]]]", out.toString(StandardCharsets.UTF_8));
		assertEquals(out.size(), sizeBeforeClose);
	}

}
