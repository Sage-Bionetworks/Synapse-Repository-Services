package org.sagebionetworks.repo.manager.grid.internal.replica.change;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Turns each {@link IntendedChange} into patch operations with the
 * {@link ChangeHandler} for its type.
 */
@Component
public class IntendedChangeHandlers {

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

}
