package de.mhus.nimbus.world.generator.fauna;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.EntityChangePublisher;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WEntityService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Animals of the generator and those that were placed. Players see changes at once. */
@Component
@RequiredArgsConstructor
class AnimalStore {

    /** Source of animals that belong to the biome of their hex. */
    static final String GENERATED = "fauna-generator";

    /** Source of animals that were put somewhere on purpose. */
    static final String PLACED = "fauna-placed";

    private final WEntityService entityService;
    private final EntityChangePublisher changePublisher;

    /** Generated animals of a hex, wherever they are now. */
    List<WEntity> findGenerated(String worldId, int hexQ, int hexR) {
        return entityService
                .findByNamePrefix(WorldId.unchecked(worldId), AnimalNames.generatedPrefixOf(hexQ, hexR))
                .stream()
                .filter(entity -> GENERATED.equals(entity.getSource()))
                .toList();
    }

    /** Animals in some chunks and those next to them. */
    List<WEntity> findByChunks(String worldId, Collection<String> chunkKeys) {
        return Stream.of(GENERATED, PLACED)
                .flatMap(source ->
                        entityService.findBySourceAndChunks(WorldId.unchecked(worldId), source, chunkKeys).stream())
                .toList();
    }

    /** @param name of an animal or of its whole group */
    List<WEntity> find(String worldId, String name) {
        return entityService.findByNamePrefix(WorldId.unchecked(worldId), name).stream()
                .filter(entity -> GENERATED.equals(entity.getSource()) || PLACED.equals(entity.getSource()))
                .filter(entity -> name.equals(entity.getName()) || name.equals(AnimalNames.groupOf(entity.getName())))
                .toList();
    }

    /** Replace generated animals by new ones in some epochs. Those that are in other epochs as well stay there. */
    void replace(String worldId, List<WEntity> before, List<WEntity> animals, Collection<Integer> epoches) {
        leave(before, epoches::contains);
        animals.forEach(animal -> animal.setSource(GENERATED));
        entityService.saveAll(animals);
        publish(worldId, Stream.concat(before.stream(), animals.stream()));
    }

    void place(String worldId, List<WEntity> animals) {
        animals.forEach(animal -> animal.setSource(PLACED));
        update(worldId, animals);
    }

    void update(String worldId, List<WEntity> animals) {
        entityService.saveAll(animals);
        publish(worldId, animals.stream());
    }

    /** Remove animals from the epochs. Those that are in other epochs as well stay there. */
    void remove(String worldId, List<WEntity> animals, IntPredicate epoches) {
        leave(animals, epoches);
        publish(worldId, animals.stream());
    }

    /** Epochs in which an animal stays when it leaves some of them. */
    static List<Integer> remaining(WEntity animal, IntPredicate leaving) {
        return animal.getEpoches() == null
                ? List.of()
                : animal.getEpoches().stream()
                        .filter(epoch -> !leaving.test(epoch))
                        .toList();
    }

    private void leave(List<WEntity> animals, IntPredicate epoches) {
        animals.forEach(animal -> animal.setEpoches(new ArrayList<>(remaining(animal, epoches))));
        Map<Boolean, List<WEntity>> byStaying = animals.stream()
                .collect(
                        Collectors.partitioningBy(animal -> !animal.getEpoches().isEmpty()));
        entityService.deleteAll(byStaying.get(false));
        entityService.saveAll(byStaying.get(true));
    }

    private void publish(String worldId, Stream<WEntity> animals) {
        changePublisher.publish(worldId, animals.map(WEntity::getName).toList());
    }
}
