package de.mhus.nimbus.world.generator.flora;

import java.util.ArrayList;
import java.util.List;

/** Places of the plants that need room around them, e.g. trees with a wide crown. */
class PlantSpacing {

    private record Place(int x, int z, double spacing) {}

    private final List<Place> places = new ArrayList<>();

    /** Two plants keep the mean of their spacings. Those without a spacing grow everywhere, also below a tree. */
    boolean hasRoom(FloraPlantDefinition plant, int x, int z) {
        if (plant.getSpacing() == null) {
            return true;
        }
        return places.stream()
                .noneMatch(
                        place -> Math.hypot(place.x() - x, place.z() - z) < (place.spacing() + plant.getSpacing()) / 2);
    }

    void add(FloraPlantDefinition plant, int x, int z) {
        if (plant.getSpacing() != null) {
            places.add(new Place(x, z, plant.getSpacing()));
        }
    }
}
