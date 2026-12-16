package org.sagebionetworks.repo.manager.agent.specialist;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.sagebionetworks.repo.manager.agent.specialist.entitymetadata.EntityMetadataSpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.tablequery.TableQuerySpecialistFactory;
import org.sagebionetworks.repo.manager.agent.supervisor.SupervisorTools;
import org.sagebionetworks.repo.model.agent.SpecialistCard;
import org.sagebionetworks.repo.model.agent.SpecialistLifecycleState;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.sagebionetworks.util.ValidateArgument;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The specialists a SUPERVISOR registration may delegate to. Each {@link SpecialistType} has exactly one entry,
 * holding its public card, its delegation tool in {@link SupervisorTools}, and whether it can write data.
 */
@Service
public class SpecialistCatalog {

	private final Map<SpecialistType, SpecialistCatalogEntry> entries;

	@Autowired
	public SpecialistCatalog() {
		this(List.of(
				new SpecialistCatalogEntry(TableQuerySpecialistFactory::card, SupervisorTools.TOOL_TABLE_QUERY, false),
				new SpecialistCatalogEntry(EntityMetadataSpecialistFactory::card, SupervisorTools.TOOL_ENTITY_METADATA,
						false)));
	}

	/**
	 * @param entries Exactly one entry for each {@link SpecialistType}.
	 */
	SpecialistCatalog(List<SpecialistCatalogEntry> entries) {
		Map<SpecialistType, SpecialistCatalogEntry> byType = new EnumMap<>(SpecialistType.class);
		for (SpecialistCatalogEntry entry : entries) {
			SpecialistType type = entry.newCard().getSpecialistType();
			ValidateArgument.required(type, "card.specialistType");
			ValidateArgument.requirement(byType.put(type, entry) == null, "Duplicate catalog entry for " + type);
		}
		Set<SpecialistType> missing = Arrays.stream(SpecialistType.values()).filter(t -> !byType.containsKey(t))
				.collect(Collectors.toSet());
		ValidateArgument.requirement(missing.isEmpty(), "Missing catalog entries for " + missing);
		this.entries = byType;
	}

	/**
	 * @return The entry for the given specialist.
	 */
	public SpecialistCatalogEntry getEntry(SpecialistType type) {
		ValidateArgument.required(type, "type");
		return entries.get(type);
	}

	/**
	 * @return Every entry, sorted by the name of its specialist type.
	 */
	public List<SpecialistCatalogEntry> getEntries() {
		return entries.entrySet().stream().sorted(Comparator.comparing(e -> e.getKey().name()))
				.map(Map.Entry::getValue).toList();
	}

	/**
	 * @throws IllegalArgumentException when the specialist is RETIRED. The message names the specialist to use
	 *                                  instead and includes the card's migration guidance, when the card has them.
	 */
	public void validateNotRetired(SpecialistType type) {
		SpecialistCard card = getEntry(type).newCard();
		if (!SpecialistLifecycleState.RETIRED.equals(card.getLifecycleState())) {
			return;
		}
		StringBuilder message = new StringBuilder("The specialist ").append(type).append(" is retired.");
		if (card.getReplacedBy() != null) {
			message.append(" Use ").append(card.getReplacedBy()).append(" instead.");
		}
		if (card.getLifecycleNotes() != null) {
			message.append(' ').append(card.getLifecycleNotes());
		}
		throw new IllegalArgumentException(message.toString());
	}
}
