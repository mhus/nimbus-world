package de.mhus.nimbus.world.generator.fauna;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Puts single animals and herds at chosen places, moves and removes them. There are no drafts of entities, players see
 * changes at once. Placed animals are not replaced when the fauna of the hex is generated again.
 */
@Service
@RequiredArgsConstructor
public class AnimalPlacementService {

    private static final int MAX_ANIMALS = 100;
    private static final int MAX_AREA = 256;

    private final AnimalCatalogService catalogService;
    private final AnimalFactory animalFactory;
    private final AnimalStore store;
    private final GroundEditService groundService;
    private final WLayerService layerService;
    private final WWorldService worldService;

    /**
     * Either an animal of a fauna or a model.
     *
     * @param fauna  type of fauna the animal is taken from, null for any
     * @param count  size of the herd
     * @param radius blocks they walk away, null for the default of the animal
     * @param title  shown name, null for random ones
     */
    public record Placement(
            int x, int z, String animal, String fauna, String model, int count, Double radius, String title) {}

    /** Rectangle in world coordinates. */
    public record Area(int x, int z, int sizeX, int sizeZ) {}

    /** @param epoches only if they are not the same for the whole herd */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Member(String name, String title, double x, double y, double z, List<Integer> epoches) {}

    /**
     * @param generated true if the group is replaced when its hex is generated again
     * @param epoches   epochs in which at least one of the animals is
     */
    public record HerdInfo(
            String group, String model, boolean generated, List<Integer> epoches, List<Member> animals) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HerdResult(boolean preview, int animals, List<HerdInfo> herds) {}

    private record Ground(WWorld world, WLayer layer, GroundHeights heights) {}

    /**
     * If one of the animals can not live at its place, none is created.
     *
     * @param epoch first epoch that gets them, those after it as well if they have the same ground. Null for 0
     */
    public HerdResult place(String worldId, Integer epoch, List<Placement> placements, boolean preview) {
        if (placements == null || placements.isEmpty()) {
            throw new IllegalArgumentException("No animals");
        }
        if (placements.stream().anyMatch(placement -> placement.count() < 1)
                || placements.stream().mapToLong(Placement::count).sum() > MAX_ANIMALS) {
            throw new IllegalArgumentException("Pass 1 to " + MAX_ANIMALS + " animals");
        }
        Ground ground = groundOf(worldId, epoch);
        int first = epoch == null ? 0 : epoch;
        List<Integer> epoches = ground.layer().getEpoches().stream()
                .filter(number -> number >= first)
                .toList();
        Random random = new Random();
        List<WEntity> animals = new ArrayList<>();
        for (Placement placement : placements) {
            FaunaAnimalDefinition animal = resolve(worldId, placement);
            AnimalPlace middle = requirePlace(ground, animal.getName(), placement.x(), placement.z());
            if (!middle.fits(animal)) {
                throw new IllegalArgumentException(animal.getName() + " can not live at " + placement.x() + ","
                        + placement.z() + ": it is " + middle.category()
                        + (middle.category() == FaunaCategory.LAND
                                ? ""
                                : ", "
                                        + (middle.height().waterLevel()
                                                - middle.height().groundLevel()) + " deep")
                        + ". See animals_list");
            }
            String group = AnimalNames.placedGroup(
                    HexMathUtil.flatToHex(
                            Vector2Int.builder()
                                    .x(placement.x())
                                    .z(placement.z())
                                    .build(),
                            ground.world().getPublicData().getHexGridSize()),
                    animal.getName());
            animals.addAll(animalFactory.create(
                    ground.world(),
                    new AnimalFactory.Herd(animal, placement.count(), group, placement.title()),
                    middle,
                    ground.heights(),
                    epoches,
                    random));
        }
        if (!preview) {
            store.place(worldId, animals);
        }
        return result(preview, animals);
    }

    /** Herds with an animal in the area at its stored place, it may have walked away from there. */
    public List<HerdInfo> find(String worldId, Area area) {
        if (area.sizeX() < 1 || area.sizeZ() < 1 || area.sizeX() > MAX_AREA || area.sizeZ() > MAX_AREA) {
            throw new IllegalArgumentException("The size of the area has to be 1 to " + MAX_AREA);
        }
        WWorld world = requireWorld(worldId);
        Set<String> chunks = new HashSet<>();
        for (int x = area.x(); x < area.x() + area.sizeX(); x++) {
            for (int z = area.z(); z < area.z() + area.sizeZ(); z++) {
                chunks.add(world.getChunkKey(x, z));
            }
        }
        List<WEntity> near = store.findByChunks(worldId, chunks);
        Set<String> groups = near.stream()
                .filter(animal -> isInside(animal.getPosition(), area))
                .map(animal -> AnimalNames.groupOf(animal.getName()))
                .collect(Collectors.toSet());
        return toHerds(groups.stream()
                .sorted()
                .flatMap(group -> store.find(worldId, group).stream())
                .toList());
    }

    /**
     * Move animals and the place they stay near to.
     *
     * @param names animals or whole groups
     */
    public HerdResult move(String worldId, Integer epoch, Collection<String> names, int dx, int dz, boolean preview) {
        if (dx == 0 && dz == 0) {
            throw new IllegalArgumentException("Nothing to move, all offsets are 0");
        }
        Ground ground = groundOf(worldId, epoch);
        List<WEntity> animals = require(worldId, names);
        for (WEntity animal : animals) {
            Vector3 middle = animal.getMiddlePoint() == null ? animal.getPosition() : animal.getMiddlePoint();
            Vector3 position = move(ground, animal, animal.getPosition(), dx, dz);
            animal.setMiddlePoint(move(ground, animal, middle, dx, dz));
            animal.setPosition(position);
        }
        if (!preview) {
            store.update(worldId, animals);
        }
        return result(preview, animals);
    }

    /**
     * @param epoch first epoch without them, they stay in the earlier ones. Null to remove them from all epochs
     * @param names animals or whole groups
     * @return the animals with the epochs in which they stay
     */
    public HerdResult remove(String worldId, Integer epoch, Collection<String> names, boolean preview) {
        IntPredicate leaving = number -> epoch == null || number >= epoch;
        List<WEntity> animals = require(worldId, names).stream()
                .filter(animal -> epochesOf(animal).isEmpty()
                        || epochesOf(animal).stream().anyMatch(leaving::test))
                .toList();
        if (animals.isEmpty()) {
            throw new IllegalArgumentException("None of them is in epoch " + epoch + " or later, see animals_find");
        }
        if (preview) {
            animals.forEach(animal -> animal.setEpoches(AnimalStore.remaining(animal, leaving)));
        } else {
            store.remove(worldId, animals, leaving);
        }
        return result(preview, animals);
    }

    /** Keeps the height above the ground, which is that of the water for animals in it. */
    private static Vector3 move(Ground ground, WEntity animal, Vector3 position, int dx, int dz) {
        int x = (int) Math.floor(position.getX());
        int z = (int) Math.floor(position.getZ());
        AnimalPlace before =
                AnimalPlace.of(x, z, ground.heights(), ground.world().getSeaLevel());
        AnimalPlace after = requirePlace(ground, animal.getName(), x + dx, z + dz);
        if ((before.category() == FaunaCategory.LAND) != (after.category() == FaunaCategory.LAND)) {
            throw new IllegalArgumentException(animal.getName() + " can not move from " + before.category() + " to "
                    + after.category() + " at " + after.x() + "," + after.z());
        }
        return Vector3.builder()
                .x(position.getX() + dx)
                .y(position.getY() + surfaceOf(after) - surfaceOf(before))
                .z(position.getZ() + dz)
                .build();
    }

    private static int surfaceOf(AnimalPlace place) {
        return Math.max(place.height().groundLevel(), place.height().waterLevel());
    }

    private static AnimalPlace requirePlace(Ground ground, String animal, int x, int z) {
        AnimalPlace place =
                AnimalPlace.of(x, z, ground.heights(), ground.world().getSeaLevel());
        if (ground.heights().findBlock(x, place.height().groundLevel(), z) == null) {
            throw new IllegalArgumentException("There is no ground for " + animal + " at " + x + "," + z);
        }
        return place;
    }

    private FaunaAnimalDefinition resolve(String worldId, Placement placement) {
        if (StringUtils.isBlank(placement.animal()) == StringUtils.isBlank(placement.model())) {
            throw new IllegalArgumentException("Pass either an animal or a model, see animals_list");
        }
        FaunaAnimalDefinition animal = StringUtils.isBlank(placement.model())
                ? catalogService.requireAnimal(worldId, placement.animal(), placement.fauna())
                : catalogService.requireModel(worldId, placement.model());
        if (placement.radius() != null) {
            if (placement.radius() <= 0) {
                throw new IllegalArgumentException("The radius has to be more than 0");
            }
            animal.setRadius(placement.radius());
        }
        return animal;
    }

    private List<WEntity> require(String worldId, Collection<String> names) {
        if (names == null || names.isEmpty()) {
            throw new IllegalArgumentException("No animals");
        }
        // A group and one of its animals may both be listed
        Map<String, WEntity> animals = new LinkedHashMap<>();
        for (String name : names) {
            List<WEntity> found = StringUtils.isBlank(name) ? List.of() : store.find(worldId, name);
            if (found.isEmpty()) {
                throw new IllegalArgumentException("Animal or group not found: " + name + ", see animals_find");
            }
            found.forEach(animal -> animals.put(animal.getName(), animal));
        }
        return new ArrayList<>(animals.values());
    }

    private Ground groundOf(String worldId, Integer epoch) {
        WWorld world = requireWorld(worldId);
        WLayer layer = groundService.requireGroundLayer(worldId, null, epoch == null ? 0 : epoch);
        return new Ground(world, layer, new GroundHeights(layerService, world, layer));
    }

    private WWorld requireWorld(String worldId) {
        return worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }

    private static boolean isInside(Vector3 position, Area area) {
        return position != null
                && position.getX() >= area.x()
                && position.getX() < area.x() + area.sizeX()
                && position.getZ() >= area.z()
                && position.getZ() < area.z() + area.sizeZ();
    }

    private static HerdResult result(boolean preview, List<WEntity> animals) {
        return new HerdResult(preview, animals.size(), toHerds(animals));
    }

    private static List<HerdInfo> toHerds(List<WEntity> animals) {
        Map<String, List<WEntity>> byGroup = animals.stream()
                .collect(Collectors.groupingBy(
                        animal -> AnimalNames.groupOf(animal.getName()), LinkedHashMap::new, Collectors.toList()));
        return byGroup.entrySet().stream()
                .map(herd -> toHerd(herd.getKey(), herd.getValue()))
                .toList();
    }

    private static HerdInfo toHerd(String group, List<WEntity> animals) {
        List<Integer> epoches = animals.stream()
                .flatMap(animal -> epochesOf(animal).stream())
                .distinct()
                .sorted()
                .toList();
        return new HerdInfo(
                group,
                animals.getFirst().getModelId(),
                AnimalStore.GENERATED.equals(animals.getFirst().getSource()),
                epoches,
                animals.stream()
                        .sorted(Comparator.comparing(WEntity::getName))
                        .map(animal -> toMember(animal, epoches))
                        .toList());
    }

    private static Member toMember(WEntity animal, List<Integer> epochesOfHerd) {
        List<Integer> epoches = epochesOf(animal);
        return new Member(
                animal.getName(),
                animal.getPublicData() == null ? null : animal.getPublicData().getTitle(),
                animal.getPosition().getX(),
                animal.getPosition().getY(),
                animal.getPosition().getZ(),
                epoches.equals(epochesOfHerd) ? null : epoches);
    }

    private static List<Integer> epochesOf(WEntity animal) {
        return animal.getEpoches() == null
                ? List.of()
                : animal.getEpoches().stream().sorted().toList();
    }
}
