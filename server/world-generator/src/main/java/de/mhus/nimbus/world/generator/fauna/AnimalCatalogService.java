package de.mhus.nimbus.world.generator.fauna;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.WAnything;
import de.mhus.nimbus.world.shared.world.WAnythingService;
import de.mhus.nimbus.world.shared.world.WEntityModel;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import de.mhus.nimbus.world.shared.world.WItemService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Animals that are defined for the biomes of a region, and the models of animals. */
@Service
@RequiredArgsConstructor
public class AnimalCatalogService {

    private static final String FAUNA_COLLECTION = "fauna";
    private static final String ANIMAL_TYPE = "animal";
    private static final String DEFAULT_BEHAVIOR = "PreyAnimalBehavior";
    private static final double DEFAULT_RADIUS = 20;

    private final WAnythingService anythingService;
    private final WEntityModelService modelService;
    private final WItemService itemService;

    /**
     * @param lives  where it can be
     * @param amount number of animals in a hex
     * @param radius blocks it walks away from its place
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AnimalInfo(
            String name,
            String fauna,
            String model,
            List<FaunaCategory> lives,
            String amount,
            double radius,
            String when,
            AnimalCollect collect) {}

    /** @param models all models of animals, also those that belong to no fauna */
    public record Catalog(List<AnimalInfo> animals, List<String> models) {}

    public Catalog list(String worldId) {
        List<AnimalInfo> animals = new ArrayList<>();
        faunas(worldId)
                .forEach((fauna, definition) -> definition.getAnimals().stream()
                        .map(animal -> toInfo(fauna, animal))
                        .forEach(animals::add));
        return new Catalog(
                animals,
                modelService.findByWorldIdAndType(regionOf(worldId), ANIMAL_TYPE).stream()
                        .map(WEntityModel::getName)
                        .sorted()
                        .toList());
    }

    /** @throws IllegalArgumentException if the reward of an animal is wrong */
    public Optional<FaunaTypeDefinition> findFauna(String worldId, String fauna) {
        Optional<FaunaTypeDefinition> found = anythingService
                .findByWorldIdAndCollectionAndName(regionOf(worldId).getId(), FAUNA_COLLECTION, fauna)
                .flatMap(entry -> entry.getDataAs(FaunaTypeDefinition.class));
        found.map(FaunaTypeDefinition::getAnimals)
                .ifPresent(animals -> animals.forEach(animal -> requireReward(worldId, animal)));
        return found;
    }

    private void requireReward(String worldId, FaunaAnimalDefinition animal) {
        if (animal.getCollect() == null) {
            return;
        }
        try {
            itemService.requireExisting(regionOf(worldId), animal.getCollect().items());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Animal " + animal.getName() + ": " + e.getMessage(), e);
        }
    }

    /** @param fauna type of fauna, null for the first one that has an animal with this name */
    public FaunaAnimalDefinition requireAnimal(String worldId, String name, String fauna) {
        Stream<FaunaTypeDefinition> definitions =
                StringUtils.isBlank(fauna) ? faunas(worldId).values().stream() : findFauna(worldId, fauna).stream();
        FaunaAnimalDefinition found = definitions
                .filter(definition -> definition.getAnimals() != null)
                .flatMap(definition -> definition.getAnimals().stream())
                .filter(animal -> animal.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown animal: " + name
                        + (StringUtils.isBlank(fauna) ? "" : " in fauna " + fauna) + ", see animals_list"));
        requireReward(worldId, found);
        return found;
    }

    /** An animal that belongs to no fauna, it lives on land. */
    public FaunaAnimalDefinition requireModel(String worldId, String model) {
        modelService
                .findByModelId(regionOf(worldId), model)
                .filter(entry -> entry.getPublicData() != null
                        && ANIMAL_TYPE.equals(entry.getPublicData().getType()))
                .orElseThrow(() ->
                        new IllegalArgumentException("Unknown model of an animal: " + model + ", see animals_list"));
        return FaunaAnimalDefinition.builder()
                .name(StringUtils.substringAfterLast(":" + model, ":"))
                .model(model)
                .land(true)
                .radius(DEFAULT_RADIUS)
                .behaviorModel(DEFAULT_BEHAVIOR)
                .build();
    }

    private Map<String, FaunaTypeDefinition> faunas(String worldId) {
        Map<String, FaunaTypeDefinition> faunas = new TreeMap<>();
        for (WAnything entry :
                anythingService.findByWorldIdAndCollection(regionOf(worldId).getId(), FAUNA_COLLECTION)) {
            entry.getDataAs(FaunaTypeDefinition.class)
                    .filter(definition -> definition.getAnimals() != null)
                    .ifPresent(definition -> faunas.put(entry.getName(), definition));
        }
        return faunas;
    }

    private static AnimalInfo toInfo(String fauna, FaunaAnimalDefinition animal) {
        return new AnimalInfo(
                animal.getName(),
                fauna,
                animal.getModel(),
                Stream.of(FaunaCategory.values())
                        .filter(animal::fitsCategory)
                        // Those that fly can start on land, but do not live there
                        .filter(category -> category != FaunaCategory.LAND || animal.isLand())
                        .toList(),
                animal.getAmountMin() + "-" + animal.getAmountMax(),
                animal.getRadius(),
                StringUtils.trimToNull(animal.getWhen()),
                animal.getCollect());
    }

    private static WorldId regionOf(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid world: " + worldId))
                .toRegionCollection();
    }
}
