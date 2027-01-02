package de.mhus.nimbus.world.life.behavior;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.scrawl.ScriptActionDefinition;
import de.mhus.nimbus.generated.types.ENTITY_POSES;
import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.movement.BlockBasedMovement;
import de.mhus.nimbus.world.shared.gameplay.AreaTiming;
import de.mhus.nimbus.world.shared.gameplay.CombatStrategy;
import de.mhus.nimbus.world.shared.gameplay.EntityCombatData;
import de.mhus.nimbus.world.shared.redis.EffectTriggerPublisher;
import de.mhus.nimbus.world.shared.redis.VitalDeltaPublisher;
import de.mhus.nimbus.world.shared.session.WSessionPosition;
import de.mhus.nimbus.world.shared.session.WSessionService;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CombatBehaviorHandlerTest {

    private static final WorldId WORLD = WorldId.of("a:b").orElseThrow();

    @Mock
    private BlockBasedMovement blockMovement;

    @Mock
    private WSessionService sessionService;

    @Mock
    private VitalDeltaPublisher vitalDeltaPublisher;

    @Mock
    private EffectTriggerPublisher effectTriggerPublisher;

    @Mock
    private WWorldService worldService;

    @InjectMocks
    private CombatBehaviorHandler handler;

    private SimulationState state;

    @BeforeEach
    void setUp() {
        WEntity entity = new WEntity();
        entity.setName("mage");
        entity.setPosition(Vector3.builder().x(0.0).y(64.0).z(0.0).build());
        state = new SimulationState(entity);
        EntityCombatData combatData = new EntityCombatData();
        combatData.initBaseDefaults();
        state.setCombatData(combatData);
        state.setCombatStrategy(CombatStrategy.ATTACK_REPEAT);
        state.enterCombat("@p:c", "session", 0);

        // The player is 10 blocks away
        WSessionPosition position = new WSessionPosition();
        position.setX(10.0);
        position.setY(64.0);
        position.setZ(0.0);
        when(sessionService.getPosition("session")).thenReturn(Optional.of(position));

        WWorld world = new WWorld();
        world.setPublicData(WorldInfo.builder().chunkSize(16).build());
        lenient().when(worldService.getByWorldId(WORLD)).thenReturn(Optional.of(world));
    }

    private static WItem weapon(String rangeType) {
        WItem weapon = new WItem();
        weapon.setServer(Map.of("rangeType", rangeType));
        weapon.setPublicData(Item.builder()
                .parameters(Map.of("range", "12"))
                .onUseEffect(ScriptActionDefinition.builder().scriptId("beam").build())
                .build());
        return weapon;
    }

    @Test
    void rangedWeapon_attacksFromDistanceAndShowsTheEffect() {
        state.setWeapon(weapon("ranged"));

        var pathway = handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);

        assertThat(pathway.getWaypoints().getFirst().getPose()).isEqualTo(ENTITY_POSES.ATTACK);
        assertThat(pathway.getWaypoints().getFirst().getTarget().getX()).isZero();
        verify(effectTriggerPublisher)
                .publishEffect(
                        eq("a:b"),
                        eq(16),
                        eq(state.getWeapon().getPublicData().getOnUseEffect()),
                        eq(new EffectTriggerPublisher.Subject(
                                "mage", state.getEntity().getPosition())),
                        any(),
                        any());
    }

    @Test
    void areaWeapon_attacksOnlyPlayersAroundTheTarget() {
        WItem weapon = weapon("ranged");
        weapon.setServer(Map.of("rangeType", "ranged", "area_radius", "3"));
        state.setWeapon(weapon);

        handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);

        verify(vitalDeltaPublisher)
                .publishAreaAttack(
                        argThat(attack -> attack.getRadius() == 3
                                && attack.getCenter().getX() == 10
                                && "mage".equals(attack.getSourceEntityId())),
                        eq(AreaTiming.AT_ONCE),
                        eq(true),
                        eq(false));
    }

    @Test
    void announcedAttack_waitsForTheStrikeAndPauses() {
        WItem weapon = weapon("ranged");
        weapon.setServer(Map.of("rangeType", "ranged", "area_radius", "3", "area_delay", "2"));
        state.setWeapon(weapon);

        var attack = handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);
        var pause = handler.generateCombatPathway(state.getEntity(), state, 3000, WORLD, 0);

        assertThat(attack.getWaypoints().getLast().getTimestamp()).isEqualTo(3000);
        assertThat(pause.getWaypoints())
                .singleElement()
                .satisfies(waypoint -> assertThat(waypoint.getPose()).isEqualTo(ENTITY_POSES.IDLE));
        verify(vitalDeltaPublisher).publishAreaAttack(any(), eq(new AreaTiming(2, 0, 0.5)), eq(true), eq(false));

        handler.generateCombatPathway(state.getEntity(), state, 5000, WORLD, 0);
        verify(vitalDeltaPublisher, times(2))
                .publishAreaAttack(any(), eq(new AreaTiming(2, 0, 0.5)), eq(true), eq(false));
    }

    @Test
    void lastingArea_isNotRepeatedBeforeItIsOver() {
        WItem weapon = weapon("ranged");
        weapon.setServer(Map.of("rangeType", "ranged", "area_radius", "3", "area_delay", "2", "area_duration", "5"));
        state.setWeapon(weapon);

        handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);
        handler.generateCombatPathway(state.getEntity(), state, 9000, WORLD, 0);
        verify(vitalDeltaPublisher).publishAreaAttack(any(), any(AreaTiming.class), eq(true), eq(false));

        handler.generateCombatPathway(state.getEntity(), state, 10000, WORLD, 0);
        verify(vitalDeltaPublisher, times(2)).publishAreaAttack(any(), any(AreaTiming.class), eq(true), eq(false));
    }

    @Test
    void paralyzedEntity_doesNotAttackButCanComeCloser() {
        state.getCombatData().addHitEffects("paralyze.fight:1:4", "curse");
        state.setWeapon(weapon("ranged"));

        var pathway = handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);

        assertThat(pathway.getWaypoints().getLast().getPose()).isEqualTo(ENTITY_POSES.IDLE);
        verifyNoInteractions(vitalDeltaPublisher);
    }

    @Test
    void paralyzedEntity_staysButFightsWhatItReaches() {
        state.getCombatData().addHitEffects("paralyze.move:1:4", "web");
        state.setWeapon(weapon("melee"));

        var watching = handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);
        assertThat(watching.getWaypoints())
                .allSatisfy(waypoint -> assertThat(waypoint.getTarget().getX()).isZero());
        verifyNoInteractions(blockMovement);

        state.setWeapon(weapon("ranged"));
        handler.generateCombatPathway(state.getEntity(), state, 2000, WORLD, 0);
        verify(vitalDeltaPublisher).publishAttack(any());
    }

    @Test
    void meleeWeapon_comesCloserFirst() {
        state.setWeapon(weapon("melee"));
        when(blockMovement.generatePathway(any(), any(), any(), anyInt(), anyDouble(), eq(1000L), anyInt()))
                .thenReturn(List.of());

        handler.generateCombatPathway(state.getEntity(), state, 1000, WORLD, 0);

        verify(blockMovement).generatePathway(any(), any(), any(), anyInt(), anyDouble(), eq(1000L), anyInt());
        verify(effectTriggerPublisher, never()).publishEffect(any(), anyInt(), any(), any(), any(), any());
    }
}
