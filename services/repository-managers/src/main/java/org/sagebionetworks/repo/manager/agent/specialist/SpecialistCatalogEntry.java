package org.sagebionetworks.repo.manager.agent.specialist;

import java.util.function.Supplier;

import org.sagebionetworks.repo.model.agent.SpecialistCard;
import org.sagebionetworks.util.ValidateArgument;

/**
 * One specialist in the {@link SpecialistCatalog}.
 *
 * @param cardSupplier Builds a new copy of the specialist's public card on each call, so no caller can change the
 *                     card another caller sees.
 * @param toolName     The name of the delegation tool in
 *                     {@link org.sagebionetworks.repo.manager.agent.supervisor.SupervisorTools} that a supervisor
 *                     calls to consult this specialist.
 * @param writeCapable True when the specialist can change data in Synapse.
 */
public record SpecialistCatalogEntry(Supplier<SpecialistCard> cardSupplier, String toolName, boolean writeCapable) {

	public SpecialistCatalogEntry {
		ValidateArgument.required(cardSupplier, "cardSupplier");
		ValidateArgument.requiredNotBlank(toolName, "toolName");
	}

	/**
	 * @return A new copy of the specialist's public card.
	 */
	public SpecialistCard newCard() {
		return cardSupplier.get();
	}
}
