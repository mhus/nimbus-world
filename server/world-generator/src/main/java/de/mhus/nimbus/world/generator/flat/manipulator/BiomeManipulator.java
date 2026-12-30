package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.generated.types.HexGrid;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.hexgrid.HexGridBuilderService;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Creates the terrain of a biome from parameters, without a hex grid that is configured for it. */
@Component
@RequiredArgsConstructor
public class BiomeManipulator implements FlatManipulator {

    public static final String NAME = "biome";
    public static final String PARAM_TYPE = "type";

    /** Prefix of builder parameters at a hex grid. */
    private static final String BUILDER_PREFIX = "g_";

    private final HexGridManipulator hexGridManipulator;
    private final HexGridBuilderService builderService;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Replace the terrain of the whole hex by a biome. Most parameters are only used by some biomes.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(
                        PARAM_TYPE,
                        "Required: "
                                + String.join(
                                        ", ",
                                        builderService.builderRegistry.keySet().stream()
                                                .sorted()
                                                .toList())),
                FlatParameter.of("asl", "Mean height above the sea, default: that of the biome"),
                FlatParameter.of("offset", "Height of the hills, default: that of the biome"),
                FlatParameter.of(
                        FlatParameter.SEED,
                        "Only island and ocean use it, the others always continue the terrain of the world"),
                FlatParameter.of("mainIslandSize", "island: radius of the main island", 40),
                FlatParameter.of("mainIslandHeight", "island: height above the sea", 2),
                FlatParameter.of("smallIslands", "island: number of small islands", 8),
                FlatParameter.of("smallIslandMinRadius", "island: minimum radius", 8),
                FlatParameter.of("smallIslandMaxRadius", "island: maximum radius", 15),
                FlatParameter.of("scatterDistance", "island: distance of the small islands", 60),
                FlatParameter.of("ridgeWidth", "mountain: width of the ridge"),
                FlatParameter.of("stoneOffset", "Height above the sea from which there is stone"),
                FlatParameter.of("snowOffset", "Height above the sea from which there is snow"),
                FlatParameter.of("enableLakes", "plains: true for lakes in valleys"),
                FlatParameter.of("lakeDepth", "plains: depth of the lakes"),
                FlatParameter.of("swampDepth", "swamp: depth of the water"),
                FlatParameter.of("sandMaterial", "Material id of the flat"),
                FlatParameter.of("desertSandMaterial", "desert: material id of the flat"),
                FlatParameter.of("grassMaterial", "Material id of the flat"),
                FlatParameter.of("dirtMaterial", "Material id of the flat"),
                FlatParameter.of("stoneMaterial", "Material id of the flat"),
                FlatParameter.of("snowMaterial", "Material id of the flat"),
                FlatParameter.of("dirtRatio", "Share of dirt, 0.0 to 1.0"),
                FlatParameter.of("stoneRatio", "desert: share of stone in rocky areas, 0.0 to 1.0"));
    }

    @Override
    public boolean isWholeHex() {
        return true;
    }

    @Override
    public boolean isReplacing() {
        return true;
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        String type = parameters.get(PARAM_TYPE);
        if (type == null || !builderService.builderRegistry.containsKey(type)) {
            throw new IllegalArgumentException(
                    "Unknown biome: " + type + ". Available: " + builderService.builderRegistry.keySet());
        }
        if (flat.getHexGrid() == null) {
            throw new IllegalArgumentException("The flat " + flat.getFlatId() + " is not a hex");
        }
        Map<String, String> builderParameters = new HashMap<>();
        parameters.forEach((name, value) -> builderParameters.put(BUILDER_PREFIX + name, value));
        builderParameters.remove(BUILDER_PREFIX + PARAM_TYPE);
        builderParameters.put(BUILDER_PREFIX + "builder", type);
        hexGridManipulator.build(
                flat,
                WHexGrid.builder()
                        .worldId(flat.getWorldId())
                        .publicData(
                                HexGrid.builder().position(flat.getHexGrid()).build())
                        .parameters(builderParameters)
                        .build(),
                HexGridBuilderService.STEP.GROUND);
    }
}
