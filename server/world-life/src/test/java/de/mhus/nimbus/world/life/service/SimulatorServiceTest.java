package de.mhus.nimbus.world.life.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.Entity;
import de.mhus.nimbus.generated.types.EntityModel;
import de.mhus.nimbus.generated.types.EntityPathway;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.generated.types.Waypoint;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.life.behavior.BehaviorRegistry;
import de.mhus.nimbus.world.life.behavior.CombatBehaviorHandler;
import de.mhus.nimbus.world.life.model.ChunkCoordinate;
import de.mhus.nimbus.world.life.model.SimulationState;
import de.mhus.nimbus.world.life.redis.PathwayPublisher;
import de.mhus.nimbus.world.life.redis.RemoteEntityActivationPublisher;
import de.mhus.nimbus.world.life.scene.ScenePart;
import de.mhus.nimbus.world.shared.gameplay.EntityCombatData;
import de.mhus.nimbus.world.shared.gameplay.WeaponRange;
import de.mhus.nimbus.world.shared.redis.EntityStateRedisService;
import de.mhus.nimbus.world.shared.redis.EntityStatusPublisher;
import de.mhus.nimbus.world.shared.redis.VitalDeltaBroadcastMessage;
import de.mhus.nimbus.world.shared.redis.WorldRedisMessagingService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WEntityModel;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import de.mhus.nimbus.world.shared.world.WEntityService;
import de.mhus.nimbus.world.shared.world.WItem;
import de.mhus.nimbus.world.shared.world.WItemService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class SimulatorServiceTest {

    private static final WorldId WORLD = WorldId.unchecked("earth:town");
    private static final ChunkCoordinate CHUNK = new ChunkCoordinate(0, 0);

    @Mock
    private WEntityService entityService;

    @Mock
    private BehaviorRegistry behaviorRegistry;

    @Mock
    private MultiWorldChunkService multiWorldChunkService;

    @Mock
    private PathwayPublisher pathwayPublisher;

    @Mock
    private EntityOwnershipService ownershipService;

    @Mock
    private EntityStatusPublisher entityStatusPublisher;

    @Mock
    private WWorldService worldService;

    @Mock
    private WWorldInstanceService worldInstanceService;

    @Mock
    private WorldRedisMessagingService redisMessaging;

    @Mock
    private RemoteEntityActivationPublisher remoteEntityActivationPublisher;

    @Mock
    private de.mhus.nimbus.world.life.behavior.RemotePathwayQueue remotePathwayQueue;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Captor
    private ArgumentCaptor<BiConsumer<String, String>> handler;

    @Mock
    private EntityStateRedisService entityStateRedisService;

    @Mock
    private DefeatTriggerService defeatTriggerService;

    @Mock
    private WEntityModelService entityModelService;

    @Mock
    private WItemService itemService;

    @Mock
    private CombatBehaviorHandler combatBehaviorHandler;

    @Mock
    private SessionCommandService sessionCommandService;

    @InjectMocks
    private SimulatorService service;

    private final List<WEntity> stored = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(entityService.findEnabledByChunks(any(), any(), anyInt())).thenAnswer(call -> List.copyOf(stored));
        lenient().when(multiWorldChunkService.getActiveChunks(WORLD)).thenReturn(Set.of(CHUNK));
        lenient().when(worldService.getByWorldId(any(WorldId.class))).thenReturn(Optional.empty());
        stored.add(animal("deer", 1));
        stored.add(animal("fox", 1));
        service.initialize();
        verify(redisMessaging).subscribeToAllWorlds(eq("entities.changed"), handler.capture());
        service.onChunksActivated(WORLD, Set.of(CHUNK));
    }

    @Test
    void refreshesOnlyTheChangedEntities() {
        var fox = service.findSimulationState(WORLD, "fox");
        stored.set(0, animal("deer", 5));
        stored.set(1, animal("fox", 5));
        stored.add(animal("wolf", 1));

        changed("deer", "wolf");

        assertThat(service.getSimulationStates(WORLD)).containsOnlyKeys("deer", "fox", "wolf");
        assertThat(service.findSimulationState(WORLD, "deer")
                        .getEntity()
                        .getPosition()
                        .getX())
                .isEqualTo(5);
        assertThat(service.findSimulationState(WORLD, "fox")).isSameAs(fox);
        verify(entityStatusPublisher, never()).publishStatusUpdate(any(), any(), any(), any());
    }

    @Test
    void inAnotherEpochOthersArePresent() {
        WorldId story = WorldId.unchecked("earth:town::abc");
        WorldId elsewhere = WorldId.unchecked("earth:town::other");
        when(multiWorldChunkService.getActiveChunks(story)).thenReturn(Set.of(CHUNK));
        service.onChunksActivated(story, Set.of(CHUNK));
        service.onChunksActivated(elsewhere, Set.of(CHUNK));
        when(entityService.findEnabledByChunks(eq(story), any(), eq(1)))
                .thenReturn(List.of(animal("fox", 1), animal("wolf", 1)));

        service.handleEpochSwitch("{\"epoch\":1,\"instanceId\":\"earth:town::abc\"}");

        assertThat(service.getSimulationStates(story)).containsOnlyKeys("fox", "wolf");
        assertThat(service.getSimulationStates(elsewhere)).containsOnlyKeys("deer", "fox");
        verify(entityStatusPublisher)
                .publishStatusUpdate(story.getId(), "deer", Map.of(EntityStatusPublisher.GONE, 1), null);
    }

    @Test
    void letsDeletedEntitiesDisappear() {
        stored.removeFirst();

        changed("deer", "never-seen");

        assertThat(service.getSimulationStates(WORLD)).containsOnlyKeys("fox");
        verify(entityStatusPublisher)
                .publishStatusUpdate(WORLD.getId(), "deer", Map.of(EntityStatusPublisher.GONE, 1), null);
        verify(ownershipService).releaseEntity(WORLD, "deer");
        verify(entityStatusPublisher, never()).publishStatusUpdate(any(), eq("never-seen"), any(), any());
    }

    @Test
    void loadsTheEntitiesOfAnotherEpoch() {
        var epochs = ArgumentCaptor.forClass(BiConsumer.class);
        verify(redisMessaging).subscribeToAllWorlds(eq("epoch.switch"), epochs.capture());

        epochs.getValue()
                .accept(
                        "world:" + WORLD.getFullBaseId() + ":epoch.switch",
                        "{\"epoch\":3,\"instanceId\":\"earth:town\"}");

        verify(entityService, atLeastOnce()).findEnabledByChunks(any(), any(), eq(3));
    }

    @Test
    void stopsWhereItIsAndNotAtTheEndOfItsWay() {
        var deer = service.findSimulationState(WORLD, "deer");
        long now = System.currentTimeMillis();
        deer.setCurrentPathway(EntityPathway.builder()
                .entityId("deer")
                .waypoints(List.of(waypoint(now - 50_000, 0), waypoint(now + 50_000, 100)))
                .build());
        deer.getEntity().setPosition(Vector3.builder().x(100).y(1).z(1).build());
        when(worldService.getByWorldId(any(WorldId.class)))
                .thenReturn(Optional.of(WWorld.builder()
                        .publicData(WorldInfo.builder().chunkSize(32).build())
                        .build()));

        service.forceIdlePathway(WORLD, "deer", deer);

        assertThat(deer.getCurrentPathway().getWaypoints())
                .allSatisfy(waypoint -> assertThat(waypoint.getTarget().getX()).isCloseTo(50, within(1.0)));
    }

    @Test
    void playsItsPartOfASceneUntilItHasToFight() {
        when(worldService.getByWorldId(any(WorldId.class)))
                .thenReturn(Optional.of(WWorld.builder()
                        .publicData(WorldInfo.builder().chunkSize(32).build())
                        .build()));
        when(ownershipService.isOwnedByThisPod(WORLD, "fox")).thenReturn(true);
        long now = System.currentTimeMillis();
        ScenePart part = new ScenePart(
                EntityPathway.builder()
                        .entityId("fox")
                        .waypoints(List.of(waypoint(now, 0), waypoint(now + 60_000, 10)))
                        .build(),
                List.of(new ScenePart.Line(now, "Hello", 3), new ScenePart.Line(now + 50_000, "Bye", 3)),
                now + 60_000);

        service.joinScene(WORLD, part);
        service.simulationLoop();

        var fox = service.findSimulationState(WORLD, "fox");
        assertThat(fox.getCurrentPathway()).isSameAs(part.pathway());
        verify(behaviorRegistry, never()).getBehavior(any());
        verify(sessionCommandService).sendToWorld(WORLD.getId(), "entitySay", List.of("fox", "3.0", "Hello"));

        fox.setCombatData(EntityCombatData.fromEntityProperties(Map.of("vital_health", "10")));
        fox.enterCombat("@user:hero", "session", now);
        service.simulationLoop();

        assertThat(fox.getScene()).isNull();
        service.joinScene(WORLD, part);
        assertThat(fox.getScene()).as("who fights does not join").isNull();
    }

    @Test
    void diesInTheMiddleOfAFight() {
        when(worldService.getByWorldId(any(WorldId.class)))
                .thenReturn(Optional.of(WWorld.builder()
                        .publicData(WorldInfo.builder().chunkSize(32).build())
                        .build()));
        when(ownershipService.isOwnedByThisPod(eq(WORLD), any())).thenReturn(true);
        var fox = service.findSimulationState(WORLD, "fox");
        fox.setCombatData(EntityCombatData.fromEntityProperties(Map.of("vital_health", "10")));
        fox.getCombatData().getVital("health").setCurrent(0);
        fox.getAttackers().add("@user:hero");
        fox.enterCombat("@user:hero", "session", System.currentTimeMillis());

        service.simulationLoop();

        assertThat(fox.getLifecycleState()).isEqualTo(SimulationState.LifecycleState.DEAD);
        assertThat(fox.isInCombat()).isFalse();
        verify(defeatTriggerService).onDefeat(eq(WORLD), anyInt(), eq(fox.getEntity()), any());
    }

    @Test
    void staysWhereItIsWhileItIsParalyzed() {
        when(worldService.getByWorldId(any(WorldId.class)))
                .thenReturn(Optional.of(WWorld.builder()
                        .publicData(WorldInfo.builder().chunkSize(32).build())
                        .build()));
        when(ownershipService.isOwnedByThisPod(eq(WORLD), any())).thenReturn(true);
        var fox = service.findSimulationState(WORLD, "fox");
        fox.setCombatData(EntityCombatData.fromEntityProperties(Map.of("vital_health", "10")));
        fox.getCombatData().addHitEffects("paralyze.move:1:10", "web");

        service.simulationLoop();

        assertThat(fox.getCurrentPathway().getWaypoints())
                .allSatisfy(waypoint -> assertThat(waypoint.getTarget())
                        .isEqualTo(fox.getEntity().getPosition()));
        // only the deer goes on
        verify(behaviorRegistry, times(1)).getBehavior(any());
    }

    @Test
    void staysDeadWhenItIsLoadedAgain() {
        long died = System.currentTimeMillis() - 60_000;
        bearDied(false, died);

        changed("bear");

        var bear = service.findSimulationState(WORLD, "bear");
        assertThat(bear.getLifecycleState()).isEqualTo(SimulationState.LifecycleState.DEAD);
        assertThat(bear.getLifecycleTimestamp()).isEqualTo(died);
        assertThat(bear.getCombatData().getVital("health").getCurrent()).isZero();
        assertThat(service.canBeHit(bear, hit(1))).isFalse();
        verify(entityStatusPublisher, never()).publishStatusUpdate(any(), eq("bear"), any(), any());
    }

    @Test
    void disappearsWhileNobodyIsThere() {
        long died = System.currentTimeMillis() - 150_000;
        bearDied(false, died);

        changed("bear");

        var bear = service.findSimulationState(WORLD, "bear");
        assertThat(bear.getLifecycleState()).isEqualTo(SimulationState.LifecycleState.GONE);
        assertThat(bear.getLifecycleTimestamp()).isEqualTo(died + bear.getFadeTimeMs());
        verify(entityStateRedisService).setLifecycle(WORLD.getId(), "bear", EntityStateRedisService.LIFECYCLE_GONE);
    }

    @Test
    void livesAgainWhenItsTimeIsOver() {
        bearDied(true, System.currentTimeMillis() - 130_000);

        changed("bear");

        var bear = service.findSimulationState(WORLD, "bear");
        assertThat(bear.getLifecycleState()).isEqualTo(SimulationState.LifecycleState.ALIVE);
        assertThat(bear.getCombatData().getVital("health").getCurrent()).isPositive();
        verify(entityStateRedisService).removeAll(WORLD.getId(), "bear");
    }

    @Test
    void anotherOneWithTheSameNameDidNotDie() {
        WEntity other = animal("fox", 1);
        other.setId("other");
        stored.set(1, other);

        changed("deer", "fox");

        verify(entityStateRedisService).removeAll(WORLD.getId(), "fox");
        verify(entityStateRedisService, never()).removeAll(WORLD.getId(), "deer");
    }

    @Test
    void loadedOnesAreNotCreatedAgain() {
        var fox = service.findSimulationState(WORLD, "fox");
        clearInvocations(entityStateRedisService, entityStatusPublisher);

        service.onChunksActivated(WORLD, Set.of(CHUNK));

        assertThat(service.findSimulationState(WORLD, "fox")).isSameAs(fox);
        verifyNoInteractions(entityStatusPublisher);
    }

    @Test
    void canOnlyBeHitFromNearby() {
        var fox = service.findSimulationState(WORLD, "fox");

        assertThat(service.canBeHit(fox, hit(5))).isTrue();
        assertThat(service.canBeHit(fox, hit(50))).isFalse();
    }

    private static VitalDeltaBroadcastMessage hit(double x) {
        return VitalDeltaBroadcastMessage.builder()
                .sourcePosition(Vector3.builder().x(x).y(1).z(1).build())
                .weaponRange(new WeaponRange(0, 5, 0))
                .build();
    }

    private void bearDied(boolean gone, long since) {
        WEntity bear = animal("bear", 1);
        bear.setServer(new HashMap<>(Map.of("vital_health", "10")));
        stored.add(bear);
        when(entityStateRedisService.findDeath(WORLD.getId(), "bear"))
                .thenReturn(Optional.of(new EntityStateRedisService.Death(gone, since)));
    }

    private static Waypoint waypoint(long timestamp, double x) {
        return Waypoint.builder()
                .timestamp(timestamp)
                .target(Vector3.builder().x(x).y(1).z(1).build())
                .build();
    }

    private void changed(String... names) {
        handler.getValue()
                .accept(
                        "world:" + WORLD.getFullBaseId() + ":entities.changed",
                        "{\"names\":[\"" + String.join("\",\"", names) + "\"]}");
    }

    private static WEntity animal(String name, double x) {
        return WEntity.builder()
                .name(name)
                .worldId(WORLD.getId())
                .position(Vector3.builder().x(x).y(1).z(1).build())
                .affectedChunks(List.of("0:0"))
                .build();
    }

    @Test
    void onlyAnimalsFightWithoutTheirWeapon() {
        lenient().when(itemService.findByItemId(any(), eq("wand"))).thenReturn(Optional.of(new WItem()));
        when(entityModelService.findByModelId(any(), any())).thenAnswer(call -> {
            WEntityModel model = new WEntityModel();
            model.setPublicData(EntityModel.builder()
                    .type("bear".equals(call.getArgument(1)) ? "animal" : "avatar")
                    .build());
            return Optional.of(model);
        });
        stored.add(armed("bear"));
        stored.add(armed("mage"));

        changed("bear", "mage");

        assertThat(service.findSimulationState(WORLD, "bear").getWeapon()).isNull();
        assertThat(service.findSimulationState(WORLD, "mage").getWeapon()).isNotNull();
    }

    private static WEntity armed(String name) {
        WEntity entity = animal(name, 1);
        entity.setPublicData(Entity.builder().name(name).model(name).build());
        entity.setServer(new HashMap<>(Map.of("combat_weapon", "wand")));
        return entity;
    }
}
