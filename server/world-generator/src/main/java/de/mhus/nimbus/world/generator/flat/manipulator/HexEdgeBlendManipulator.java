package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.GroundSurface;
import de.mhus.nimbus.world.generator.flat.hexgrid.BuilderContext;
import de.mhus.nimbus.world.generator.flat.hexgrid.HexGridEdgeBlender;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Adapts the edges of a hex to the ground of its neighbors, which are not changed. */
@Component
@RequiredArgsConstructor
@Slf4j
public class HexEdgeBlendManipulator implements FlatManipulator {

    public static final String NAME = "hex-edge-blend";
    public static final String PARAM_WIDTH = "width";
    public static final String PARAM_RANDOMNESS = "randomness";
    public static final String PARAM_SHAKE = "shake";
    public static final String PARAM_BLUR = "blur";

    private static final int DEFAULT_WIDTH = 30;
    private static final double DEFAULT_RANDOMNESS = 0.5;
    private static final double DEFAULT_SHAKE = 0;
    private static final int DEFAULT_BLUR = 1;

    private final WWorldService worldService;
    private final WLayerService layerService;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Adapt the edges of the hex to the ground of its neighbors in the world, on all sides. The neighbors"
                + " stay as they are. Always covers the whole hex, usually the last operation.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(PARAM_WIDTH, "Width of the transition", DEFAULT_WIDTH),
                FlatParameter.of(PARAM_RANDOMNESS, "Irregularity, 0.0 to 1.0", DEFAULT_RANDOMNESS),
                FlatParameter.of(PARAM_SHAKE, "Share of swapped columns, 0.0 to 1.0", DEFAULT_SHAKE),
                FlatParameter.of(PARAM_BLUR, "Radius for smoothing, 0 to 5", DEFAULT_BLUR));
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
        BuilderContext context =
                BuilderContext.builder().world(world).flat(flat).build();
        var sides = new HexGridEdgeBlender(
                        flat,
                        Math.clamp(CastUtil.toint(parameters.get(PARAM_WIDTH), DEFAULT_WIDTH), 1, 100),
                        context,
                        CastUtil.todouble(parameters.get(PARAM_RANDOMNESS), DEFAULT_RANDOMNESS),
                        CastUtil.todouble(parameters.get(PARAM_SHAKE), DEFAULT_SHAKE),
                        Math.clamp(CastUtil.toint(parameters.get(PARAM_BLUR), DEFAULT_BLUR), 0, 5))
                .blendWithWorld(new GroundSurface(layerService, world, layer));
        log.info("Blended edges: flat={}, sides={}", flat.getFlatId(), sides);
    }
}
