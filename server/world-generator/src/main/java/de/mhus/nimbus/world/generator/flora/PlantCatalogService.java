package de.mhus.nimbus.world.generator.flora;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Plants that are defined for the biomes of a region, and the blueprints they are built from. */
@Service
@RequiredArgsConstructor
public class PlantCatalogService {

    private static final String FLORA_COLLECTION = "flora";

    private final WAnythingService anythingService;

    /**
     * @param flora     types of flora it belongs to, in all of them it looks the same
     * @param blueprint null for a stack of blocks
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record PlantInfo(
            String name,
            List<String> flora,
            List<FloraCategory> grows,
            String blueprint,
            Map<String, String> parameters,
            List<String> blocks) {}

    /** @param title may be null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BlueprintInfo(String name, String title, String description) {}

    public record Catalog(List<PlantInfo> plants, List<BlueprintInfo> blueprints) {}

    /** All plants and blueprints by name. A plant that looks different in some biomes is listed more than once. */
    public Catalog list(String worldId) {
        List<PlantInfo> plants = new ArrayList<>();
        floras(worldId).forEach((flora, definition) -> {
            for (FloraPlantDefinition plant : definition.getPlants()) {
                PlantInfo info = toInfo(flora, plant);
                plants.stream()
                        .filter(other -> isSame(other, info))
                        .findFirst()
                        .ifPresentOrElse(other -> other.flora().add(flora), () -> plants.add(info));
            }
        });
        plants.sort(Comparator.comparing(PlantInfo::name));
        return new Catalog(
                plants,
                anythingService.findByWorldIdAndCollection(regionOf(worldId), PlantBuilder.BLUEPRINTS).stream()
                        .map(entry -> new BlueprintInfo(entry.getName(), entry.getTitle(), entry.getDescription()))
                        .sorted(Comparator.comparing(BlueprintInfo::name))
                        .toList());
    }

    public Optional<FloraTypeDefinition> findFlora(String worldId, String flora) {
        return anythingService
                .findByWorldIdAndCollectionAndName(regionOf(worldId), FLORA_COLLECTION, flora)
                .flatMap(entry -> entry.getDataAs(FloraTypeDefinition.class));
    }

    /**
     * @param flora type of flora, null for the first one that has a plant with this name
     */
    public FloraPlantDefinition requirePlant(String worldId, String name, String flora) {
        Stream<FloraTypeDefinition> definitions =
                StringUtils.isBlank(flora) ? floras(worldId).values().stream() : findFlora(worldId, flora).stream();
        return definitions
                .filter(definition -> definition.getPlants() != null)
                .flatMap(definition -> definition.getPlants().stream())
                .filter(plant -> plant.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown plant: " + name
                        + (StringUtils.isBlank(flora) ? "" : " in flora " + flora) + ", see plants_list"));
    }

    /** Names of the plants that belong on the surface of the water. */
    public Set<String> findFloating(String worldId) {
        return floras(worldId).values().stream()
                .flatMap(definition -> definition.getPlants().stream())
                .filter(FloraPlantDefinition::isFloating)
                .map(FloraPlantDefinition::getName)
                .collect(Collectors.toSet());
    }

    private Map<String, FloraTypeDefinition> floras(String worldId) {
        Map<String, FloraTypeDefinition> floras = new TreeMap<>();
        for (WAnything entry : anythingService.findByWorldIdAndCollection(regionOf(worldId), FLORA_COLLECTION)) {
            entry.getDataAs(FloraTypeDefinition.class)
                    .filter(definition -> definition.getPlants() != null)
                    .ifPresent(definition -> floras.put(entry.getName(), definition));
        }
        return floras;
    }

    private static PlantInfo toInfo(String flora, FloraPlantDefinition plant) {
        List<FloraCategory> grows = new ArrayList<>();
        if (plant.isLand()) {
            grows.add(FloraCategory.LAND);
        }
        if (plant.isWater()) {
            grows.add(FloraCategory.WATER);
        }
        if (plant.isSea()) {
            grows.add(FloraCategory.SEA);
        }
        return new PlantInfo(
                plant.getName(),
                new ArrayList<>(List.of(flora)),
                grows,
                plant.getModel(),
                plant.getParameters(),
                plant.getBlocks());
    }

    private static boolean isSame(PlantInfo first, PlantInfo second) {
        return first.equals(new PlantInfo(
                second.name(),
                first.flora(),
                second.grows(),
                second.blueprint(),
                second.parameters(),
                second.blocks()));
    }

    private static String regionOf(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid world: " + worldId))
                .toRegionCollection()
                .getId();
    }
}
