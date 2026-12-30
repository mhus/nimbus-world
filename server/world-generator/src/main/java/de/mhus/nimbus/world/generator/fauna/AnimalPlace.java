package de.mhus.nimbus.world.generator.fauna;

import de.mhus.nimbus.world.shared.dto.HeightDataDto;
import de.mhus.nimbus.world.shared.layer.GroundHeights;
import de.mhus.nimbus.world.shared.world.TerrainService;

/** A column where an animal can be. */
record AnimalPlace(int x, int z, HeightDataDto height, FaunaCategory category) {

    static AnimalPlace of(int x, int z, GroundHeights heights, Integer seaLevel) {
        HeightDataDto height = heights.find(x, z);
        return new AnimalPlace(
                x, z, height, FaunaCategory.determine(height.groundLevel(), height.waterLevel(), seaLevel));
    }

    /** Animals that live in the water need enough of it to swim. */
    boolean fits(FaunaAnimalDefinition animal) {
        return animal.fitsCategory(category)
                && (category == FaunaCategory.LAND
                        || height.waterLevel() - height.groundLevel() >= TerrainService.MIN_SWIM_DEPTH);
    }

    /** Height of an animal here, those in the water are at its surface. */
    double heightOf(FaunaAnimalDefinition animal) {
        if (animal.isAerial()) {
            return Math.max(height.groundLevel(), height.waterLevel()) + 1.0 + animal.getHeight();
        }
        return category == FaunaCategory.LAND ? height.groundLevel() + 1.0 : height.waterLevel();
    }
}
