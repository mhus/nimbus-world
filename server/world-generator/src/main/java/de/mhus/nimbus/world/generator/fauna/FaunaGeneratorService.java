package de.mhus.nimbus.world.generator.fauna;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector2Int;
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
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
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
     * @param fauna   type of fauna of the hex, null if it has none
     * @param animals number of animals by name
     * @param removed animals of this hex that were generated before
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FaunaResult(boolean preview, String fauna, Map<String, Integer> animals, int created, int removed) {}

    /** Generate the animals of a hex and replace those that were generated before. Placed ones stay. */
    public FaunaResult generateFauna(String worldId, int hexQ, int hexR, boolean preview) {
        WWorld world = worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
        WHexGrid hexGrid = hexGridService
                .findByWorldIdAndPosition(
                        worldId, HexVector2.builder().q(hexQ).r(hexR).build())
                .orElseThrow(() -> new IllegalArgumentException("HexGrid not found: " + hexQ + ";" + hexR));
        String faunaType = hexGrid.getParameters().get("gf_fauna");
        FaunaTypeDefinition fauna = Strings.isBlank(faunaType)
                ? null
                : catalogService.findFauna(worldId, faunaType).orElse(null);
        if (fauna == null || fauna.getAnimals() == null || fauna.getAnimals().isEmpty()) {
            log.info("Fauna type '{}' has no animals for hex {},{}", faunaType, hexQ, hexR);
            return new FaunaResult(preview, null, Map.of(), 0, 0);
        }

        List<WEntity> animals = populate(world, hexGrid, fauna, hexQ, hexR);
        List<WEntity> before = store.findGenerated(worldId, hexQ, hexR);
        if (!preview) {
            store.replace(worldId, before, animals);
            log.info("Generated fauna for hex {},{}: {} entities", hexQ, hexR, animals.size());
        }
        Map<String, Integer> counts = new TreeMap<>();
        animals.forEach(animal -> counts.merge(AnimalNames.animalOf(animal.getName()), 1, Integer::sum));
        return new FaunaResult(preview, faunaType, counts, animals.size(), before.size());
    }

    private List<WEntity> populate(WWorld world, WHexGrid hexGrid, FaunaTypeDefinition fauna, int hexQ, int hexR) {
        WLayer ground = layerService
                .findByWorldIdAndName(world.getWorldId(), GROUND_LAYER_NAME)
                .orElse(null);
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
                    .filter(place -> animal.fitsCategory(place.category()))
                    .toList();
            int amount = randomRange(random, animal.getAmountMin(), animal.getAmountMax());
            // A loner is a group of its own
            int groups = animal.getGroupType() == FaunaGroupType.LONER
                    ? amount
                    : randomRange(random, animal.getGroupsMin(), animal.getGroupsMax());
            if (candidates.isEmpty() || groups <= 0) {
                continue;
            }
            for (int index = 0; index < groups; index++) {
                int size = amount / groups + (index < amount % groups ? 1 : 0);
                AnimalPlace middle = candidates.get(random.nextInt(candidates.size()));
                animals.addAll(animalFactory.create(
                        world,
                        new AnimalFactory.Herd(
                                animal, size, AnimalNames.generatedGroup(hexQ, hexR, animal.getName(), index), null),
                        middle,
                        heights,
                        ground == null ? List.of(0) : ground.getEpoches(),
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
