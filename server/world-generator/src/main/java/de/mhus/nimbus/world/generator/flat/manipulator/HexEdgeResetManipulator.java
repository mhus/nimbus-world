package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.HexArea;
import de.mhus.nimbus.world.generator.flat.HexEdgeReset;
import de.mhus.nimbus.world.generator.flat.HexSideMask;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Removes walls and trenches along the edges of a hex. */
@Component
@RequiredArgsConstructor
public class HexEdgeResetManipulator implements FlatManipulator {

    public static final String NAME = "hex-edge-reset";
    public static final String PARAM_WIDTH = "width";
    public static final String PARAM_SIDES = "sides";

    private static final int DEFAULT_WIDTH = 12;

    private final WWorldService worldService;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Replace the heights along the edges of the hex by those further inside, to remove a wall or a trench"
                + " there. Follow with hex-edge-blend, since there may be a step to the neighbor then.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(
                FlatParameter.of(PARAM_WIDTH, "Width of the replaced strip, 1 to 60", DEFAULT_WIDTH),
                FlatParameter.of(PARAM_SIDES, HexEdgeBlendManipulator.SIDES_DESCRIPTION));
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
        HexArea hex = HexArea.of(flat, world);
        Set<WHexGrid.EDGE> hexSides = HexArea.parseSides(parameters.get(PARAM_SIDES));
        HexSideMask mask = new HexSideMask(flat, hex, hexSides);
        new HexEdgeReset(flat, hex)
                .reset(Math.clamp(CastUtil.toint(parameters.get(PARAM_WIDTH), DEFAULT_WIDTH), 1, 60), hexSides);
        mask.apply();
    }
}
