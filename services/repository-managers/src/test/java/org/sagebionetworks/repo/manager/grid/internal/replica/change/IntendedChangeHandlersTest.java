package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.grid.patch.ConType;
import org.sagebionetworks.repo.model.grid.patch.ConValue;
import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.Operations;

@ExtendWith(MockitoExtension.class)
public class IntendedChangeHandlersTest {

	@Mock
	private PatchBuilder mockPatchBuilder;

	private IntendedChangeHandlers handlers;

	@BeforeEach
	public void before() {
		handlers = new IntendedChangeHandlers(List.of(new InsertRowChangeHandler(), new UpdateRowChangeHandler()));
	}

	@Test
	public void testHandle() {
		ConValue value = new ConValue(ConType.STRING, "b");
		UpdateRowChange change = new UpdateRowChange(
				new LogicalTimestamp().setReplicaId(7L).setSequenceNumber(2L), List.of(value), new Integer[] { 4 });
		// call under test
		handlers.handle(mockPatchBuilder, change);
		verify(mockPatchBuilder).addOperationBuilder(Operations.newConstant().setValue(value));
	}

	@Test
	public void testHandleWithNoHandler() {
		IntendedChange change = new UpdateMetadataChange()
				.setRowMetadataId(new LogicalTimestamp().setReplicaId(1L).setSequenceNumber(2L));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			handlers.handle(mockPatchBuilder, change);
		}).getMessage();
		assertEquals("No handler for: update_row_metadata", message);
		verifyNoInteractions(mockPatchBuilder);
	}
}
