package de.mhus.nimbus.world.generator.flat.manipulator;

import de.mhus.nimbus.shared.utils.CastUtil;
import de.mhus.nimbus.world.generator.flat.FlatManipulator;
import de.mhus.nimbus.world.generator.flat.FlatParameter;
import de.mhus.nimbus.world.generator.flat.FlatProtectionService;
import de.mhus.nimbus.world.generator.flat.StepCloser;
import de.mhus.nimbus.world.shared.generator.WFlat;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Leads the terrain to paths and buildings that are kept. */
@Component
@RequiredArgsConstructor
public class ProtectBlendManipulator implements FlatManipulator {

    public static final String NAME = "protect-blend";
    public static final String PARAM_WIDTH = "width";

    private static final int DEFAULT_WIDTH = 8;

    private final WWorldService worldService;
    private final FlatProtectionService protectionService;

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "Lead the terrain to the height of the protected paths and buildings, so that they are neither in a"
                + " trench nor on a wall. Always covers the whole hex, after the operations that changed the heights.";
    }

    @Override
    public List<FlatParameter> getParameters() {
        return List.of(FlatParameter.of(PARAM_WIDTH, "Width of the transition, 1 to 50", DEFAULT_WIDTH));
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
        new StepCloser(flat, protectionService.findProtectedGround(flat, world))
                .close(Math.clamp(CastUtil.toint(parameters.get(PARAM_WIDTH), DEFAULT_WIDTH), 1, 50));
    }
}
