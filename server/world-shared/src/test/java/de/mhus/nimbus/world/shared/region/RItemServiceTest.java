package de.mhus.nimbus.world.shared.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

class RItemServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("r1:w1");

    private final RItemRepository repository = mock(RItemRepository.class);
    private final WItemService templates = mock(WItemService.class);
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final RItemService service = new RItemService(repository, templates, mongoTemplate);

    @BeforeEach
    void setUp() {
        when(repository.insert(any(RItem.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void theCollectionOfARegionBelongsToTheRegion() {
        assertThat(RItemService.regionOf(WorldId.unchecked("ymir:Rabenbucht::i-1")))
                .isEqualTo("ymir");
        assertThat(RItemService.regionOf(WorldId.unchecked("@region:ymir"))).isEqualTo("ymir");
    }

    @Test
    void aNewItemTakesTheValuesOfItsTemplate() {
        when(templates.findByItemId(WORLD, "sword"))
                .thenReturn(Optional.of(WItem.builder()
                        .name("sword")
                        .publicData(Item.builder().name("sword").title("Sword").build())
                        .server(Map.of("effects", "physical.damage:12"))
                        .basePrice(16.0)
                        .build()));

        RItem item = service.create(WORLD, "sword");

        assertThat(item.getItemId()).startsWith("sword~");
        assertThat(item.getTemplateId()).isEqualTo("sword");
        assertThat(item.getCondition()).isEqualTo(1);
        assertThat(item.getPublicData().getName()).isEqualTo(item.getItemId());
        assertThat(item.getPublicData().getTitle()).isEqualTo("Sword");
        assertThat(item.getServer()).containsEntry("effects", "physical.damage:12");
        assertThat(item.getBasePrice()).isEqualTo(16.0);
    }

    @Test
    void thereIsNoItemWithoutATemplate() {
        when(templates.findByItemId(WORLD, "nothing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(WORLD, "nothing")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCopyKeepsTheConditionButNotTheId() {
        when(repository.findByRegionIdAndItemId("r1", "sword~a")).thenReturn(Optional.of(sword(0.4)));

        String copy = service.copy(WORLD, "sword~a");

        assertThat(copy).startsWith("sword~").isNotEqualTo("sword~a");
        assertThat(service.copy(WORLD, "wood")).isEqualTo("wood");
        verify(repository).insert(any(RItem.class));
    }

    @Test
    void theResolvedItemKnowsItsCondition() {
        when(repository.findByRegionIdAndItemId("r1", "sword~a")).thenReturn(Optional.of(sword(0.4)));

        WItem item = service.resolve(WORLD, "sword~a").orElseThrow();

        assertThat(item.getName()).isEqualTo("sword~a");
        assertThat(item.templateName()).isEqualTo("sword");
        assertThat(item.getCondition()).isEqualTo(0.4);
        assertThat(item.getPublicData().getCondition()).isEqualTo(0.4);
    }

    @Test
    void theConditionNeverGetsNegative() {
        when(mongoTemplate.findAndModify(
                        any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(RItem.class)))
                .thenReturn(sword(-0.005));

        assertThat(service.wear("r1", "sword~a", 0.01)).contains(0.0);

        verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class), eq(RItem.class));
    }

    @Test
    void stacksDoNotWearOut() {
        assertThat(service.wear("r1", "wood", 0.01)).isEmpty();

        verify(mongoTemplate, never())
                .findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class), eq(RItem.class));
    }

    private static RItem sword(double condition) {
        return RItem.builder()
                .regionId("r1")
                .itemId("sword~a")
                .templateId("sword")
                .publicData(Item.builder().name("sword~a").build())
                .condition(condition)
                .build();
    }
}
