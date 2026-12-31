package de.mhus.nimbus.world.generator.fauna;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.modelbuilder.ConditionEvaluator;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Service;

/**
 * Service for generating fauna (animals) on a single hex grid.
 * Reads fauna configuration from WHexGrid parameters (gf_fauna),
 * loads fauna type definitions from WAnything, and creates WEntity instances.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FaunaGeneratorService {

    private static final String GROUND_LAYER_NAME = "ground";

    private final WWorldService worldService;
    private final WHexGridService hexGridService;
    private final WLayerService layerService;
    private final AnimalCatalogService catalogService;
    private final AnimalFactory animalFactory;
    private final AnimalStore store;

    /**
     * @param fauna    type of fauna of the hex, null if it has none
     * @param epoches  epochs that get the new animals
     * @param animals  number of animals by name
     * @param removed  animals of this hex that were generated before and are in none of these epochs any more
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FaunaResult(
            boolean preview,
            String fauna,
            List<Integer> epoches,
            Map<String, Integer> animals,
            int created,
            int removed) {}

    /**
     * What differs from the parameters of the hex.
     *
     * @param epoch first epoch that gets new animals, null for the first one of the original ground
     * @param fauna type of the fauna instead of gf_fauna
     */
    public record Variation(Integer epoch, String fauna) {

        public static final Variation NONE = new Variation(null, null);
    }

    /**
     * Generate the animals of a hex and replace those that were generated before. Placed ones stay. It counts for the
     * epoch and the later ones, as long as they have the same ground and the same hex. The animals of the others stay.
     */
    public FaunaResult generateFauna(String worldId, int hexQ, int hexR, Variation variation, boolean preview) {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        WLayer ground = findGround(worldId, variation.epoch());
        int epoch = variation.epoch() == null ? Collections.min(ground.getEpoches()) : variation.epoch();
        HexVector2 position = HexVector2.builder().q(hexQ).r(hexR).build();
        WHexGrid hexGrid = hexGridService
                .findByWorldIdAndPositions(worldId, List.of(position), epoch)
                .get(TypeUtil.toStringHexCoord(position));
        if (hexGrid == null) {
            throw new IllegalArgumentException("HexGrid not found: " + hexQ + ";" + hexR + " in epoch " + epoch);
        }
        List<Integer> epoches = ground.getEpoches().stream()
                .filter(number -> number >= epoch && hexGrid.existsInEpoch(number))
                .sorted()
                .toList();
        String faunaType =
                Strings.isBlank(variation.fauna()) ? hexGrid.getParameters().get("gf_fauna") : variation.fauna();
        FaunaTypeDefinition fauna = Strings.isBlank(faunaType)
                ? null
                : catalogService.findFauna(worldId, faunaType).orElse(null);
        if (fauna == null && !Strings.isBlank(variation.fauna())) {
            throw new IllegalArgumentException("Unknown fauna: " + faunaType + ", see animals_list");
        }
        if (fauna == null || fauna.getAnimals() == null || fauna.getAnimals().isEmpty()) {
            log.info("Fauna type '{}' has no animals for hex {},{}", faunaType, hexQ, hexR);
            return new FaunaResult(preview, null, epoches, Map.of(), 0, 0);
        }

        List<WEntity> generated = store.findGenerated(worldId, hexQ, hexR);
        List<WEntity> before =
                generated.stream().filter(animal -> isInOneOf(animal, epoches)).toList();
        // Herds of other epochs keep their names, otherwise both would be moved and removed together
        Set<String> takenGroups = generated.stream()
                .filter(animal -> hasOtherEpoch(animal, epoches))
                .map(animal -> AnimalNames.groupOf(animal.getName()))
                .collect(Collectors.toSet());
        List<WEntity> animals = populate(world, hexGrid, fauna, ground, epoches, takenGroups, hexQ, hexR);
        if (!preview) {
            store.replace(worldId, before, animals, epoches);
            log.info("Generated fauna for hex {},{} epochs {}: {} entities", hexQ, hexR, epoches, animals.size());
        }
        Map<String, Integer> counts = new TreeMap<>();
        animals.forEach(animal -> counts.merge(AnimalNames.animalOf(animal.getName()), 1, Integer::sum));
        return new FaunaResult(preview, faunaType, epoches, counts, animals.size(), before.size());
    }

    private WLayer findGround(String worldId, Integer epoch) {
        WLayer ground = (epoch == null
                        ? layerService.findByWorldIdAndName(worldId, GROUND_LAYER_NAME)
                        : layerService.findByWorldIdAndName(worldId, GROUND_LAYER_NAME, epoch))
                .orElseThrow(() -> new IllegalArgumentException(
                        "World " + worldId + " has no ground" + (epoch == null ? "" : " in epoch " + epoch)));
        if (ground.getEpoches() == null || ground.getEpoches().isEmpty()) {
            throw new IllegalArgumentException("Layer " + ground.getName() + " has no epochs");
        }
        return ground;
    }

    /** An animal without epochs is seen by nobody, so it is replaced as well. */
    private static boolean isInOneOf(WEntity animal, List<Integer> epoches) {
        return animal.getEpoches() == null
                || animal.getEpoches().isEmpty()
                || animal.getEpoches().stream().anyMatch(epoches::contains);
    }

    private static boolean hasOtherEpoch(WEntity animal, List<Integer> epoches) {
        return animal.getEpoches() != null && !epoches.containsAll(animal.getEpoches());
    }

    private List<WEntity> populate(
            WWorld world,
            WHexGrid hexGrid,
            FaunaTypeDefinition fauna,
            WLayer ground,
            List<Integer> epoches,
            Set<String> takenGroups,
            int hexQ,
            int hexR) {
        Integer seaLevel = world.getSeaLevel();
        Random random = new Random();
        GroundHeights heights = new GroundHeights(layerService, world, ground);
        Map<FaunaCategory, List<AnimalPlace>> places = new EnumMap<>(FaunaCategory.class);
        for (Vector2Int position : hexGrid.getFlatPositionSet(world)) {
            AnimalPlace place = AnimalPlace.of(position.getX(), position.getZ(), heights, seaLevel);
            places.computeIfAbsent(place.category(), key -> new ArrayList<>()).add(place);
        }
        Map<String, String> hexContext = extractHexContext(hexGrid.getParameters());

        List<WEntity> animals = new ArrayList<>();
        for (FaunaAnimalDefinition animal : fauna.getAnimals()) {
            if (Strings.isNotBlank(animal.getWhen())
                    && !ConditionEvaluator.evaluate(
                            animal.getWhen(),
                            buildFaunaConditionContext(hexQ, hexR, seaLevel, places, random, hexContext))) {
                continue;
            }
            List<AnimalPlace> candidates = places.values().stream()
                    .flatMap(List::stream)
                    .filter(place -> place.fits(animal))
                    .toList();
            int amount = randomRange(random, animal.getAmountMin(), animal.getAmountMax());
            // A loner is a group of its own
            int groups = animal.getGroupType() == FaunaGroupType.LONER
                    ? amount
                    : randomRange(random, animal.getGroupsMin(), animal.getGroupsMax());
            if (candidates.isEmpty() || groups <= 0) {
                continue;
            }
            int number = 0;
            for (int index = 0; index < groups; index++) {
                while (takenGroups.contains(AnimalNames.generatedGroup(hexQ, hexR, animal.getName(), number))) {
                    number++;
                }
                int size = amount / groups + (index < amount % groups ? 1 : 0);
                AnimalPlace middle = candidates.get(random.nextInt(candidates.size()));
                animals.addAll(animalFactory.create(
                        world,
                        new AnimalFactory.Herd(
                                animal, size, AnimalNames.generatedGroup(hexQ, hexR, animal.getName(), number++), null),
                        middle,
                        heights,
                        epoches,
                        random));
            }
        }
        return animals;
    }

    private Map<String, Object> buildFaunaConditionContext(
            int hexQ,
            int hexR,
            Integer seaLevel,
            Map<FaunaCategory, List<AnimalPlace>> places,
            Random random,
            Map<String, String> hexContext) {
        Map<String, Object> vars = new HashMap<>();
        vars.putAll(hexContext);
        vars.put("hexQ", hexQ);
        vars.put("hexR", hexR);
        if (seaLevel != null) vars.put("seaLevel", seaLevel);
        vars.put("landCount", places.getOrDefault(FaunaCategory.LAND, List.of()).size());
        vars.put(
                "waterCount",
                places.getOrDefault(FaunaCategory.WATER, List.of()).size());
        vars.put("seaCount", places.getOrDefault(FaunaCategory.SEA, List.of()).size());
        vars.put("random", random.nextDouble());
        return vars;
    }

    /**
     * Extract hex grid parameters as context map.
     * Strips known prefixes: g_ and gf_ (e.g. g_builder -> builder, gf_fauna -> fauna).
     */
    private static Map<String, String> extractHexContext(Map<String, String> params) {
        Map<String, String> context = new HashMap<>();
        if (params == null) return context;
        for (var entry : params.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (value == null) continue;
            if (key.startsWith("gf_")) {
                context.put(key.substring(3), value);
            } else if (key.startsWith("g_")) {
                context.put(key.substring(2), value);
            }
        }
        return context;
    }

    private static int randomRange(Random random, int min, int max) {
        if (min >= max) return min;
        return min + random.nextInt(max - min + 1);
    }
}
