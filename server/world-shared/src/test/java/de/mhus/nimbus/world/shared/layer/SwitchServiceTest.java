package de.mhus.nimbus.world.shared.layer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockMetadata;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.world.shared.layer.ModelEditService.BlockPosition;
import de.mhus.nimbus.world.shared.layer.SwitchService.Connection;
import de.mhus.nimbus.world.shared.layer.SwitchService.Options;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Change;
import de.mhus.nimbus.world.shared.layer.VisibleBlockService.Place;
import de.mhus.nimbus.world.shared.world.LogicConditionService;
import de.mhus.nimbus.world.shared.world.LogicEditService;
import de.mhus.nimbus.world.shared.world.LogicEditService.Rule;
import de.mhus.nimbus.world.shared.world.LogicEffect;
import de.mhus.nimbus.world.shared.world.WBlockType;
import de.mhus.nimbus.world.shared.world.WBlockTypeService;
import de.mhus.nimbus.world.shared.world.WLogicRule;
import de.mhus.nimbus.world.shared.world.WLogicRuleService;
import de.mhus.nimbus.world.shared.world.WLogicStateService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SwitchServiceTest {

    private static final String WORLD = "earth:town";
    private static final BlockPosition LEVER = new BlockPosition(1, 5, 3);
    private static final BlockPosition LEVER2 = new BlockPosition(2, 5, 3);
    private static final BlockPosition DOOR = new BlockPosition(9, 5, 3);

    @Mock
    private VisibleBlockService blockService;

    @Mock
    private WBlockTypeService blockTypeService;

    @Mock
    private WLogicRuleService ruleService;

    @Mock
    private WLogicStateService stateService;

    @Mock
    private LogicConditionService conditionService;

    @Captor
    private ArgumentCaptor<List<Change>> drafted;

    private SwitchService service;

    @BeforeEach
    void setUp() {
        LogicEditService logic = new LogicEditService(ruleService, stateService, conditionService);
        service = new SwitchService(blockService, blockTypeService, logic);
        block(LEVER, "lever", null);
        block(LEVER2, "lever", null);
        block(DOOR, "gate", Map.of("action", "door", "toggleType", "group", "toggleGroup", "g"));
        type("lever", 28);
        type("lever_on", 7);
        lenient()
                .when(blockService.draft(any()))
                .thenAnswer(call -> call.<List<Change>>getArgument(0).stream()
                        .map(Change::place)
                        .toList());
        lenient().when(ruleService.save(any())).thenAnswer(call -> call.getArgument(0));
        lenient().when(stateService.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void allSwitchesOpenTheDoor() {
        Connection connection = service.connect(
                WORLD,
                "gate",
                List.of(LEVER, LEVER2),
                List.of(DOOR),
                new Options(false, false, null, "lever_on"),
                null);

        String condition = "state.gate.switch1 == 'on' && state.gate.switch2 == 'on'";
        Map<String, String> door =
                Map.of("blockKey", "9,5,3", "action", "door", "toggleType", "group", "toggleGroup", "g");
        assertThat(connection.rules())
                .extracting(Rule::name, Rule::condition)
                .containsExactly(tuple("gate_open", condition), tuple("gate_close", "!(" + condition + ")"));
        assertThat(connection.rules().getFirst().effects())
                .singleElement()
                .satisfies(effect -> assertThat(effect.getParameters())
                        .containsAllEntriesOf(door)
                        .containsEntry("value", "open"));
        assertThat(connection.visible()).isTrue();

        verify(blockService).draft(drafted.capture());
        Block lever = drafted.getValue().getFirst().block();
        assertThat(lever.getMetadata().getServer())
                .containsEntry("states", "off,on")
                .containsEntry("logic", "state.gate.switch1 = '{status}'");
        assertThat(lever.getModifiers().get("on").getVisibility().getShape()).isEqualTo(7);
        assertThat(drafted.getValue().getLast().block().getMetadata().getServer())
                .containsEntry("condition", condition)
                .containsEntry("toggleGroup", "g");
    }

    @Test
    void theSwitchGoesOffByItself() {
        Connection connection =
                service.connect(WORLD, "gate", List.of(LEVER), List.of(DOOR), new Options(false, true, 5, null), null);

        assertThat(connection.visible()).isFalse();
        assertThat(connection.rules().getFirst().effects())
                .extracting(LogicEffect::getType, LogicEffect::getParameters)
                .contains(
                        tuple(
                                "block_status",
                                Map.of("blockKey", "1,5,3", "value", "off", "defaultState", "off", "delay", "5")),
                        tuple("state_update", Map.of("switch1", "off", "delay", "5")));
        verify(blockService).draft(drafted.capture());
        assertThat(drafted.getValue().getLast().block().getMetadata().getServer())
                .doesNotContainKey("condition");
    }

    @Test
    void nothingChangesIfTheDoorCannotBeOpened() {
        assertThatThrownBy(() -> service.connect(
                        WORLD, "gate", List.of(LEVER), List.of(LEVER2), new Options(false, false, null, null), null))
                .hasMessageContaining("Block at 2,5,3 cannot be opened");
        verify(blockService, never()).draft(any());
        verify(ruleService, never()).save(any());
    }

    @Test
    void rulesOfOthersAreNotReplaced() {
        when(ruleService.findByWorldId(WORLD))
                .thenReturn(List.of(
                        WLogicRule.builder().name("quest").rulePackage("gate").build()));

        assertThatThrownBy(() -> service.connect(
                        WORLD, "gate", List.of(LEVER), List.of(DOOR), new Options(false, false, null, null), null))
                .hasMessageContaining("contains the rule quest already");
        verify(ruleService, never()).delete(any());
    }

    private void block(BlockPosition position, String type, Map<String, String> serverInfo) {
        Block block = Block.builder()
                .blockTypeId(type)
                .position(ModelEditService.toVector(position))
                .metadata(
                        serverInfo == null
                                ? null
                                : BlockMetadata.builder().server(serverInfo).build())
                .build();
        lenient()
                .when(blockService.require(WORLD, ModelEditService.toVector(position), null))
                .thenReturn(new Place(
                        WLayer.builder().name("structures").build(),
                        null,
                        0,
                        false,
                        LayerBlock.builder().block(block).build()));
    }

    private void type(String name, int shape) {
        BlockType type = BlockType.builder()
                .modifiers(Map.of(
                        "default",
                        BlockModifier.builder()
                                .visibility(VisibilityModifier.builder()
                                        .shape(shape)
                                        .build())
                                .build()))
                .build();
        lenient()
                .when(blockTypeService.findByBlockId(any(), eq(name)))
                .thenReturn(Optional.of(WBlockType.builder().publicData(type).build()));
    }
}
