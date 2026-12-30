package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.GroundSurface;
import de.mhus.nimbus.world.generator.flat.HexArea;
import de.mhus.nimbus.world.generator.flat.HexSideMask;
import de.mhus.nimbus.world.generator.flat.StepCloser;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Adapts the edges of a hex to the ground of its neighbors, which are not changed. */
@Component
@RequiredArgsConstructor
public class HexEdgeBlendManipulator implements FlatManipulator {

    public static final String NAME = "hex-edge-blend";
    public static final String PARAM_WIDTH = "width";
    public static final String PARAM_RANDOMNESS = "randomness";

    public static final String PARAM_SIDES = "sides";

    static final String SIDES_DESCRIPTION =
            "Only these sides, separated by commas: east, north-east, north-west, west, south-west, south-east."
                    + " The change runs out towards the other sides. Default: all";

    private static final int DEFAULT_WIDTH = 30;
    private static final double DEFAULT_RANDOMNESS = 0.5;

    private final WWorldService worldService;
    private final WLayerService layerService;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Adapt the edges of the hex to the ground of its neighbors in the world, on all sides. The neighbors"
                + " stay as they are. Run it before soften, which would otherwise mix the neighbors into the edge.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(PARAM_WIDTH, "Width of the transition", DEFAULT_WIDTH),
                FlatParameter.of(PARAM_RANDOMNESS, "Irregularity, 0.0 to 1.0", DEFAULT_RANDOMNESS),
                FlatParameter.of(PARAM_SIDES, SIDES_DESCRIPTION));
    }

    @Override
    public boolean isWholeHex() {
        return true;
    }

    @Override
    public void manipulate(WFlat flat, int x, int z, int sizeX, int sizeZ, Map<String, String> parameters) {
        if (flat.getHexGrid() == null) {
            throw new IllegalArgumentException("The flat " + flat.getFlatId() + " is not a hex");
        }
        WWorld world = worldService
                .getByWorldId(flat.getWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + flat.getWorldId()));
        WLayer layer = layerService
                .findByWorldIdAndLayerDataId(flat.getWorldId(), flat.getLayerDataId())
                .orElseThrow(() -> new IllegalArgumentException("The layer of the flat does not exist any more"));
        Set<WHexGrid.EDGE> hexSides = HexArea.parseSides(parameters.get(PARAM_SIDES));
        HexSideMask mask = new HexSideMask(flat, HexArea.of(flat, world), hexSides);
        new StepCloser(flat, new GroundSurface(layerService, world, layer).around(flat, hexSides))
                .close(
                        Math.clamp(CastUtil.toint(parameters.get(PARAM_WIDTH), DEFAULT_WIDTH), 1, 100),
                        Math.clamp(CastUtil.todouble(parameters.get(PARAM_RANDOMNESS), DEFAULT_RANDOMNESS), 0, 1),
                        flat.getFlatId().hashCode());
        mask.apply();
    }
}
