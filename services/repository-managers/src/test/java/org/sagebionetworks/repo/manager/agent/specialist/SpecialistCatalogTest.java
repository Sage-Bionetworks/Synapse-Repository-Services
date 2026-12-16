package org.sagebionetworks.repo.manager.agent.specialist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.manager.agent.specialist.entitymetadata.EntityMetadataSpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.filesummary.FileSummarySpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.gridmetadata.GridMetadataSpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.gridquery.GridQuerySpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.gridupdate.GridUpdateSpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.jsonschema.JsonSchemaSpecialistFactory;
import org.sagebionetworks.repo.manager.agent.specialist.tablequery.TableQuerySpecialistFactory;
import org.sagebionetworks.repo.manager.agent.supervisor.SpecialistToolProvider;
import org.sagebionetworks.repo.manager.agent.supervisor.SupervisorTools;
import org.sagebionetworks.repo.model.agent.SpecialistCard;
import org.sagebionetworks.repo.model.agent.SpecialistExample;
import org.sagebionetworks.repo.model.agent.SpecialistLifecycleState;
import org.sagebionetworks.repo.model.agent.SpecialistType;
import org.springframework.ai.tool.ToolCallback;

@ExtendWith(MockitoExtension.class)
public class SpecialistCatalogTest {

	@Mock
	private TableQuerySpecialistFactory mockTableQuerySpecialistFactory;
	@Mock
	private JsonSchemaSpecialistFactory mockJsonSchemaSpecialistFactory;
	@Mock
	private FileSummarySpecialistFactory mockFileSummarySpecialistFactory;
	@Mock
	private EntityMetadataSpecialistFactory mockEntityMetadataSpecialistFactory;
	@Mock
	private GridQuerySpecialistFactory mockGridQuerySpecialistFactory;
	@Mock
	private GridUpdateSpecialistFactory mockGridUpdateSpecialistFactory;
	@Mock
	private GridMetadataSpecialistFactory mockGridMetadataSpecialistFactory;

	private SpecialistCatalog catalog;

	@BeforeEach
	public void before() {
		catalog = new SpecialistCatalog();
	}

	@Test
	public void testGetEntriesWithEveryType() {
		// call under test
		List<SpecialistCatalogEntry> entries = catalog.getEntries();

		List<SpecialistType> types = entries.stream().map(e -> e.newCard().getSpecialistType()).toList();
		List<SpecialistType> expected = Arrays.stream(SpecialistType.values())
				.sorted((a, b) -> a.name().compareTo(b.name())).toList();
		assertEquals(expected, types);
	}

	@Test
	public void testGetEntryWithEveryType() {
		for (SpecialistType type : SpecialistType.values()) {
			// call under test
			SpecialistCatalogEntry entry = catalog.getEntry(type);
			assertEquals(type, entry.newCard().getSpecialistType());
		}
	}

	@Test
	public void testGetEntryWithNullType() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			catalog.getEntry(null);
		}).getMessage();
		assertEquals("type is required.", message);
	}

	@Test
	public void testGetEntriesWithCompleteCards() {
		for (SpecialistCatalogEntry entry : catalog.getEntries()) {
			// call under test
			SpecialistCard card = entry.newCard();
			assertNotNull(card.getSpecialistType());
			assertNotBlank(card.getDisplayName());
			assertNotBlank(card.getDescription());
			assertNotBlank(card.getProvider());
			assertNotNull(card.getExternal());
			if (card.getExternal()) {
				assertNotBlank(card.getDataHandlingNotes());
			}
			assertTrue(card.getVersion().matches("^\\d+\\.\\d+\\.\\d+$"), card.getVersion());
			assertNotNull(card.getLifecycleState());
			if (!SpecialistLifecycleState.ACTIVE.equals(card.getLifecycleState())) {
				assertNotNull(card.getReplacedBy());
				assertNotBlank(card.getLifecycleNotes());
			}
			assertFalse(card.getCapabilities().isEmpty());
			card.getCapabilities().forEach(SpecialistCatalogTest::assertNotBlank);
			assertNotBlank(card.getInputDescription());
			assertNotBlank(card.getOutputDescription());
			assertNotNull(card.getRequiredAccessLevel());
			assertFalse(card.getExampleInvocations().isEmpty());
			for (SpecialistExample example : card.getExampleInvocations()) {
				assertNotBlank(example.getQuery());
				assertNotBlank(example.getResponsePreview());
			}
		}
	}

	@Test
	public void testNewCardWithNewCopyEachCall() {
		SpecialistCatalogEntry entry = catalog.getEntry(SpecialistType.TABLE_QUERY);
		// call under test
		SpecialistCard first = entry.newCard();
		first.setDisplayName("changed");
		SpecialistCard second = entry.newCard();

		assertNotSame(first, second);
		assertEquals(TableQuerySpecialistFactory.DISPLAY_NAME, second.getDisplayName());
	}

	@Test
	public void testGetEntriesWithTextOnlyDelegationTools() {
		// The tools are never invoked here; the provider only reflects over their @JSONEntityTool annotations.
		SpecialistToolProvider toolProvider = new SpecialistToolProvider(new SupervisorTools(
				mockTableQuerySpecialistFactory, mockJsonSchemaSpecialistFactory, mockFileSummarySpecialistFactory,
				mockEntityMetadataSpecialistFactory, mockGridQuerySpecialistFactory, mockGridUpdateSpecialistFactory,
				mockGridMetadataSpecialistFactory));
		for (SpecialistCatalogEntry entry : catalog.getEntries()) {
			// call under test
			List<ToolCallback> tools = toolProvider.getTools(entry.toolName());

			assertEquals(1, tools.size());
			JSONObject schema = new JSONObject(tools.get(0).getToolDefinition().inputSchema());
			assertEquals("object", schema.getString("type"));
			JSONObject properties = schema.getJSONObject("properties");
			assertEquals(List.of("message"), List.copyOf(properties.keySet()));
			assertEquals("string", properties.getJSONObject("message").getString("type"));
			assertEquals(List.of("message"), schema.getJSONArray("required").toList());
		}
	}

	@Test
	public void testValidateNotRetiredWithActive() {
		// call under test
		catalog.validateNotRetired(SpecialistType.TABLE_QUERY);
	}

	@Test
	public void testValidateNotRetiredWithDeprecated() {
		catalog = catalogWithEntityMetadataCard(EntityMetadataSpecialistFactory.card()
				.setLifecycleState(SpecialistLifecycleState.DEPRECATED).setReplacedBy(SpecialistType.TABLE_QUERY)
				.setLifecycleNotes("Retires on 2027-06-30."));
		// call under test
		catalog.validateNotRetired(SpecialistType.ENTITY_METADATA);
	}

	@Test
	public void testValidateNotRetiredWithRetired() {
		catalog = catalogWithEntityMetadataCard(EntityMetadataSpecialistFactory.card()
				.setLifecycleState(SpecialistLifecycleState.RETIRED).setReplacedBy(SpecialistType.TABLE_QUERY)
				.setLifecycleNotes("Ask the table query specialist about file views instead."));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			catalog.validateNotRetired(SpecialistType.ENTITY_METADATA);
		}).getMessage();
		assertEquals("The specialist ENTITY_METADATA is retired. Use TABLE_QUERY instead. "
				+ "Ask the table query specialist about file views instead.", message);
	}

	@Test
	public void testValidateNotRetiredWithRetiredAndNoReplacement() {
		catalog = catalogWithEntityMetadataCard(
				EntityMetadataSpecialistFactory.card().setLifecycleState(SpecialistLifecycleState.RETIRED));
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			catalog.validateNotRetired(SpecialistType.ENTITY_METADATA);
		}).getMessage();
		assertEquals("The specialist ENTITY_METADATA is retired.", message);
	}

	@Test
	public void testConstructorWithDuplicateEntry() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			new SpecialistCatalog(List.of(tableQueryEntry(), tableQueryEntry(), entityMetadataEntry(
					EntityMetadataSpecialistFactory.card())));
		}).getMessage();
		assertEquals("Duplicate catalog entry for TABLE_QUERY", message);
	}

	@Test
	public void testConstructorWithMissingEntry() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			new SpecialistCatalog(List.of(tableQueryEntry()));
		}).getMessage();
		assertEquals("Missing catalog entries for [ENTITY_METADATA]", message);
	}

	@Test
	public void testConstructorWithNullSpecialistType() {
		String message = assertThrows(IllegalArgumentException.class, () -> {
			// call under test
			new SpecialistCatalog(List.of(tableQueryEntry(),
					entityMetadataEntry(EntityMetadataSpecialistFactory.card().setSpecialistType(null))));
		}).getMessage();
		assertEquals("card.specialistType is required.", message);
	}

	private static SpecialistCatalog catalogWithEntityMetadataCard(SpecialistCard card) {
		return new SpecialistCatalog(List.of(tableQueryEntry(), entityMetadataEntry(card)));
	}

	private static SpecialistCatalogEntry tableQueryEntry() {
		return new SpecialistCatalogEntry(TableQuerySpecialistFactory::card, SupervisorTools.TOOL_TABLE_QUERY, false);
	}

	private static SpecialistCatalogEntry entityMetadataEntry(SpecialistCard card) {
		return new SpecialistCatalogEntry(() -> card, SupervisorTools.TOOL_ENTITY_METADATA, false);
	}

	private static void assertNotBlank(String value) {
		assertNotNull(value);
		assertFalse(value.isBlank());
	}
}
