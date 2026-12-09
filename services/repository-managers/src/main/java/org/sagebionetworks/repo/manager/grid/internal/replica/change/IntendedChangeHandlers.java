package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.sagebionetworks.repo.model.grid.patch.LogicalTimestamp;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactSerializable;
import org.sagebionetworks.repo.model.grid.patch.compact.PatchCompactWriter;
import org.sagebionetworks.repo.model.grid.patch.operation.Operation;
import org.sagebionetworks.repo.model.grid.patch.operation.builder.OperationBuilder;
import org.springframework.stereotype.Component;

/**
 * Turns each {@link IntendedChange} into patch operations with the
 * {@link ChangeHandler} for its type.
 */
@Component
public class IntendedChangeHandlers {

	/**
	 * The ID every operation is sized with: no real ID serializes longer.
	 */
	private static final LogicalTimestamp LONGEST_ID = new LogicalTimestamp().setReplicaId(Long.MAX_VALUE)
			.setSequenceNumber(Long.MAX_VALUE);

	/**
	 * The bytes of a patch with no operations: the brackets around it and its header.
	 */
	private static final long EMPTY_PATCH_BYTES = 2
			+ PatchCompactSerializable.serializeHeader(LONGEST_ID).toString().getBytes(StandardCharsets.UTF_8).length;

	private final Map<IntendedChangeType, ChangeHandler<?>> handlers;

	public IntendedChangeHandlers(List<ChangeHandler<?>> handlers) {
		this.handlers = handlers.stream().collect(Collectors.toMap(ChangeHandler::getType, h -> h));
	}

	/**
	 * Add the operations of a change to a patch.
	 * 
	 * @param builder
	 * @param change
	 * @throws IllegalArgumentException if there is no handler for the change's
	 *                                  type
	 */
	public void handle(PatchBuilder builder, IntendedChange change) {
		ChangeHandler<?> handler = handlers.get(change.getType());
		if (handler == null) {
			throw new IllegalArgumentException("No handler for: " + change.getType());
		}
		((ChangeHandler<IntendedChange>) handler).handleChange(builder, change);
	}

	/**
	 * The most bytes a patch that holds only this change can have.
	 * 
	 * @param change
	 * @return
	 */
	public long getPatchBytes(IntendedChange change) {
		SizingPatchBuilder sizer = new SizingPatchBuilder();
		handle(sizer, change);
		return EMPTY_PATCH_BYTES + sizer.operationBytes;
	}

	/**
	 * Counts the bytes of the operations it is given, each issued the longest ID,
	 * so the count is never smaller than the bytes of the real operations.
	 */
	private static class SizingPatchBuilder implements PatchBuilder {

		private long operationBytes;

		@Override
		public LogicalTimestamp addOperationBuilder(OperationBuilder builder) {
			Operation operation = builder.build(LONGEST_ID);
			operationBytes += PatchCompactSerializable.serializeOperation(operation).toString()
					.getBytes(StandardCharsets.UTF_8).length + PatchCompactWriter.OPERATION_OVERHEAD_BYTES;
			return LONGEST_ID;
		}

	}

}
