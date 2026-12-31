package de.mhus.nimbus.world.generator.fauna;

import de.mhus.nimbus.generated.types.Entity;
import de.mhus.nimbus.generated.types.Vector2Int;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WEntityType;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/** Creates the entities of animals. */
@Component
@RequiredArgsConstructor
class AnimalFactory {

    private static final int ATTEMPTS = 20;

    /** Highest step between two animals of a herd, otherwise some would stand on a cliff. */
    private static final int MAX_STEP = 2;

    private final FaunaNameService nameService;

    /**
     * @param group start of the names of all its animals
     * @param title shown name of the animals, null for random ones
     */
    record Herd(FaunaAnimalDefinition animal, int size, String group, String title) {}

    private record AnimalIdentity(FaunaGender gender, String displayName) {}

    /** The animals stand next to each other around the middle and stay near it. */
    List<WEntity> create(
            WWorld world, Herd herd, AnimalPlace middle, GroundHeights heights, List<Integer> epoches, Random random) {
        List<WEntity> entities = new ArrayList<>();
        Set<Vector2Int> taken = new HashSet<>();
        for (AnimalIdentity identity : generateGroupIdentities(herd.animal(), herd.size(), random)) {
            AnimalPlace place = findPlace(herd, middle, heights, world.getSeaLevel(), taken, random);
            entities.add(create(world, herd, identity, middle, place, epoches));
        }
        return entities;
    }

    private static AnimalPlace findPlace(
            Herd herd,
            AnimalPlace middle,
            GroundHeights heights,
            Integer seaLevel,
            Set<Vector2Int> taken,
            Random random) {
        int radius = 1 + (int) Math.ceil(Math.sqrt(herd.size()));
        AnimalPlace place = middle;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (place.category() == middle.category()
                    && place.fits(herd.animal())
                    && Math.abs(place.height().groundLevel() - middle.height().groundLevel()) <= MAX_STEP
                    && taken.add(Vector2Int.builder().x(place.x()).z(place.z()).build())) {
                return place;
            }
            place = AnimalPlace.of(
                    middle.x() + random.nextInt(2 * radius + 1) - radius,
                    middle.z() + random.nextInt(2 * radius + 1) - radius,
                    heights,
                    seaLevel);
        }
        return middle;
    }

    private static WEntity create(
            WWorld world,
            Herd herd,
            AnimalIdentity identity,
            AnimalPlace middle,
            AnimalPlace place,
            List<Integer> epoches) {
        FaunaAnimalDefinition animal = herd.animal();
        String name = AnimalNames.memberOf(herd.group());
        Map<String, String> server = new HashMap<>();
        server.put("roam_radius", String.valueOf(animal.getRadius()));
        if (animal.getCollect() != null) {
            server.putAll(animal.getCollect().toServerInfo());
        }
        return WEntity.builder()
                .worldId(world.getWorldId())
                .name(name)
                .publicData(Entity.builder()
                        .name(name)
                        .title(StringUtils.defaultIfBlank(herd.title(), identity.displayName()))
                        .gender(identity.gender().name())
                        .model(animal.getModel())
                        .solid(true)
                        .interactive(true)
                        .clientPhysics(true)
                        .build())
                .modelId(animal.getModel())
                .type(WEntityType.ANIMAL)
                .position(positionOf(animal, place))
                .middlePoint(positionOf(animal, middle))
                .speed(animal.getSpeed())
                .behaviorModel(animal.getBehaviorModel())
                .behaviorConfig(buildBehaviorConfig(animal))
                .server(server)
                .epoches(new ArrayList<>(epoches))
                .enabled(true)
                .build();
    }

    /** The middle of the block. */
    static Vector3 positionOf(FaunaAnimalDefinition animal, AnimalPlace place) {
        return Vector3.builder()
                .x(place.x() + 0.5)
                .y(place.heightOf(animal))
                .z(place.z() + 0.5)
                .build();
    }

    /**
     * Generate gender and display name assignments for all animals in a group,
     * based on the animal definition's group type.
     */
    private List<AnimalIdentity> generateGroupIdentities(FaunaAnimalDefinition animal, int groupSize, Random random) {

        FaunaGroupType groupType = animal.getGroupType();
        List<AnimalIdentity> identities = new ArrayList<>();

        switch (groupType) {
            case LONER, MIXED -> {
                for (int i = 0; i < groupSize; i++) {
                    FaunaGender gender = pickRandomGender(animal, random);
                    String firstName = nameService.randomNameForGender(gender, random);
                    String lastName = nameService.differentNameForGender(gender, firstName, random);
                    identities.add(new AnimalIdentity(gender, firstName + " " + lastName));
                }
            }
            case HERD -> {
                FaunaGender herdGender = pickRandomGender(animal, random);
                for (int i = 0; i < groupSize; i++) {
                    String firstName = nameService.randomNameForGender(herdGender, random);
                    String lastName = nameService.differentNameForGender(herdGender, firstName, random);
                    identities.add(new AnimalIdentity(herdGender, firstName + " " + lastName));
                }
            }
            case HAREM -> {
                // Leader is always male, rest female
                String maleFirstName = nameService.randomMasculineName(random);
                String maleSurname = nameService.differentNameForGender(FaunaGender.M, maleFirstName, random);
                identities.add(new AnimalIdentity(FaunaGender.M, maleFirstName + " " + maleSurname));

                for (int i = 1; i < groupSize; i++) {
                    String femFirstName = nameService.randomFeminineName(random);
                    identities.add(new AnimalIdentity(FaunaGender.W, femFirstName + " " + maleSurname));
                }
            }
        }

        return identities;
    }

    /**
     * Pick a random gender from the allowed genders using configured weights.
     */
    private FaunaGender pickRandomGender(FaunaAnimalDefinition animal, Random random) {
        List<FaunaGender> allowed = animal.getGenders();
        if (allowed == null || allowed.isEmpty()) return FaunaGender.D;
        if (allowed.size() == 1) return allowed.getFirst();

        double totalWeight = 0;
        double[] weights = new double[allowed.size()];
        for (int i = 0; i < allowed.size(); i++) {
            double w =
                    switch (allowed.get(i)) {
                        case M -> animal.getWeightM();
                        case W -> animal.getWeightW();
                        case D -> animal.getWeightD();
                    };
            weights[i] = w;
            totalWeight += w;
        }

        double roll = random.nextDouble() * totalWeight;
        double cumulative = 0;
        for (int i = 0; i < allowed.size(); i++) {
            cumulative += weights[i];
            if (roll < cumulative) return allowed.get(i);
        }
        return allowed.getLast();
    }

    private static Map<String, Object> buildBehaviorConfig(FaunaAnimalDefinition animal) {
        Map<String, Object> config = new HashMap<>();
        // Default movement parameters
        config.put("minStepDistance", 2);
        config.put("maxStepDistance", 5);
        config.put("waypointsPerPath", 6);
        config.put("minIdleDuration", 1000);
        config.put("maxIdleDuration", 3000);
        config.put("pathwayInterval", 5000);
        // Override with animal-specific config
        if (animal.getBehaviorConfig() != null) {
            config.putAll(animal.getBehaviorConfig());
        }
        return config;
    }
}
