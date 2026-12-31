package de.mhus.nimbus.world.generator.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.shared.utils.TypeUtil;
import de.mhus.nimbus.world.generator.composer.biome.Biome;
import de.mhus.nimbus.world.generator.composer.biome.BiomeComposer;
import de.mhus.nimbus.world.generator.composer.biome.BiomePlacementResult;
import de.mhus.nimbus.world.generator.composer.build.HexComposition;
import de.mhus.nimbus.world.generator.composer.build.HexCompositionPreparer;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** A composition made by hand: fixed hexes and own parameters. */
class FixedHexesTest {

    @Test
    void placesBiomesExactlyOnTheirHexes() throws Exception {
        BiomePlacementResult result = compose("""
                {"name": "bay", "features": [
                  {"featureType": "plains-biome", "name": "village", "type": "PLAINS", "shape": "CIRCLE",
                   "sizeFrom": 1, "sizeTo": 1},
                  {"featureType": "ocean-biome", "name": "sea", "type": "OCEAN", "hexes": ["1;0", "0;1", "-1;0"]},
                  {"featureType": "plains-biome", "name": "hill", "title": "The hill", "type": "PLAINS", "hexes": ["0;0"]}
                ]}""");

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getComposition()
                        .getFeatureHexGrid(TypeUtil.parseHexCoord("0;0"))
                        .getTitle())
                .isEqualTo("The hill");
        assertThat(result.getPlacedBiomes())
                .filteredOn(placed -> placed.getBiome().getHexes() != null)
                .extracting(placed -> placed.getBiome().getName()
                        + placed.getCoordinates().stream()
                                .map(TypeUtil::toStringHexCoord)
                                .collect(Collectors.toList()))
                .containsExactly("sea[1;0, 0;1, -1;0]", "hill[0;0]");
        assertThat(result.getPlacedBiomes()).hasSize(3);
    }

    @Test
    void reportsHexesThatAreUsedTwice() throws Exception {
        BiomePlacementResult result = compose("""
                {"name": "bay", "features": [
                  {"featureType": "ocean-biome", "name": "sea", "type": "OCEAN", "hexes": ["0;0"]},
                  {"featureType": "plains-biome", "name": "hill", "type": "PLAINS", "hexes": ["0;0"]}
                ]}""");

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorMessage()).contains("hill").contains("used twice");
    }

    @Test
    void ownParametersWinOverTheDefaultsOfTheVariation() throws Exception {
        HexComposition composition = HexComposition.parse("""
                {"name": "bay", "features": [
                  {"featureType": "plains-biome", "name": "hill", "type": "PLAINS", "hexes": ["0;0"],
                   "parameters": {"g_asl": "30", "enableLakes": "false"}}
                ]}""");
        composition.initialize();
        composition.initialize();

        List<Biome> biomes = composition.getBiomes();
        assertThat(biomes.getFirst().getParameters())
                .containsEntry("g_asl", "30")
                .containsEntry("enableLakes", "false")
                .containsEntry("g_offset", "5");
    }

    private BiomePlacementResult compose(String json) throws Exception {
        HexComposition composition = HexComposition.parse(json);
        assertThat(new HexCompositionPreparer().prepare(composition)).isTrue();
        return new BiomeComposer().compose(composition, "test-world", 7L);
    }
}
