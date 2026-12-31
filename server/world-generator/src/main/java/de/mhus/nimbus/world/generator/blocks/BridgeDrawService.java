package de.mhus.nimbus.world.generator.blocks;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.generator.flat.GroundSurface;
import de.mhus.nimbus.world.shared.layer.DraftedTerrain;
import de.mhus.nimbus.world.shared.layer.EditDraftService;
import de.mhus.nimbus.world.shared.layer.GroundEditService;
import de.mhus.nimbus.world.shared.layer.LayerBlock;
import de.mhus.nimbus.world.shared.layer.ModelEditService;
import de.mhus.nimbus.world.shared.layer.ModelEditService.EditResult;
import de.mhus.nimbus.world.shared.layer.WLayer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/** Drafts a bridge between two places as a model. Its deck is a smooth arch, the corners of the blocks follow it. */
@Service
@RequiredArgsConstructor
public class BridgeDrawService {

    private static final int DEFAULT_WIDTH = 3;
    private static final int MAX_WIDTH = 15;
    private static final int DEFAULT_CLEARANCE = 2;
    private static final int MAX_CLEARANCE = 20;
    private static final int DEFAULT_PILLAR_SPACING = 6;
    private static final int MIN_LENGTH = 4;
    private static final int MAX_LENGTH = 200;
    /** Steeper ramps are hard to walk. */
    private static final double MAX_SLOPE = 0.6;

    private static final double THICKNESS = 0.6;
    /** Lowest deck above the ground, a thinner one would flicker. */
    private static final double MIN_LIFT = 0.1;
    /** The full space above the water is only needed in this part around the middle. */
    private static final double MIDDLE = 0.5;

    private static final double STEP = 0.5;
    private static final double MIN_WATER_CLEARANCE = 0.3;
    private static final int CORNERS = 4;
    private static final int[] CORNER_X = {0, 1, 1, 0};
    private static final int[] CORNER_Z = {0, 0, 1, 1};

    private final GroundEditService groundService;
    private final EditDraftService draftService;
    private final ModelEditService modelService;

    /**
     * @param block         of the deck
     * @param railing       null for none
     * @param pillar        null for the block of the deck
     * @param width         to walk on, without the railings
     * @param clearance     space between the water and the deck in the middle
     * @param pillarSpacing 0 for no pillars
     */
    @Builder
    public record BridgeRequest(
            String layer,
            String model,
            int fromX,
            int fromZ,
            int toX,
            int toZ,
            String block,
            String railing,
            String pillar,
            Integer width,
            Integer clearance,
            Integer pillarSpacing,
            Integer epoch,
            boolean preview) {}

    /**
     * @param top          highest point of the deck
     * @param slope        blocks up per block at the ends
     * @param waterColumns columns with water below the bridge
     * @param edit         null for a preview
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BridgeResult(
            boolean preview, double length, double top, double slope, int waterColumns, int blocks, EditResult edit) {}

    public BridgeResult draw(String worldId, BridgeRequest request) {
        if (StringUtils.isAnyBlank(request.block(), request.model())) {
            throw new IllegalArgumentException("block and model are required");
        }
        WLayer ground = groundService.requireGroundLayer(worldId, null, request.epoch());
        DraftedTerrain terrain = draftService.openTerrain(ground, groundService.epochOf(ground, request.epoch()));
        GroundSurface surface = new GroundSurface(terrain.getWorld(), terrain::load, Map.of());
        Arch arch = findArch(request, surface);
        Bridge bridge = build(request, arch, surface);
        EditResult edit = request.preview()
                ? null
                : modelService.editBlocks(
                        worldId, request.layer(), request.model(), true, bridge.blocks(), Set.of(), request.epoch());
        return new BridgeResult(
                request.preview(),
                round(arch.length()),
                round(arch.top()),
                round(arch.slope()),
                bridge.waterColumns(),
                bridge.blocks().size(),
                edit);
    }

    private record Bridge(Map<Vector3Int, LayerBlock> blocks, int waterColumns) {}

    /** Upper side of the deck along the line between the ends. */
    private record Arch(double fromX, double fromZ, double toX, double toZ, double start, double end, double rise) {

        double length() {
            return Math.hypot(toX - fromX, toZ - fromZ);
        }

        /** 0 at the start, 1 at the end. */
        double shareOf(double x, double z) {
            return ((x - fromX) * (toX - fromX) + (z - fromZ) * (toZ - fromZ)) / (length() * length());
        }

        double sideOf(double x, double z) {
            return ((z - fromZ) * (toX - fromX) - (x - fromX) * (toZ - fromZ)) / length();
        }

        double heightAt(double share) {
            double t = Math.clamp(share, 0, 1);
            return start + (end - start) * t + rise * 4 * t * (1 - t);
        }

        double heightAt(double x, double z) {
            return heightAt(shareOf(x, z));
        }

        double slope() {
            return (Math.abs(end - start) + 4 * rise) / length();
        }

        double top() {
            double top = 0;
            for (double share = 0; share <= 1; share += 0.01) {
                top = Math.max(top, heightAt(share));
            }
            return top;
        }
    }

    /** The lowest arch that leaves enough space above the ground and the water. */
    private Arch findArch(BridgeRequest request, GroundSurface surface) {
        double start = requireLand(surface, request.fromX(), request.fromZ());
        double end = requireLand(surface, request.toX(), request.toZ());
        int clearance = range("clearance", request.clearance(), DEFAULT_CLEARANCE, 0, MAX_CLEARANCE);
        double fromX = request.fromX() + 0.5;
        double fromZ = request.fromZ() + 0.5;
        double toX = request.toX() + 0.5;
        double toZ = request.toZ() + 0.5;
        double length = Math.hypot(toX - fromX, toZ - fromZ);
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "A bridge has to be " + MIN_LENGTH + " to " + MAX_LENGTH + " blocks long: " + Math.round(length));
        }
        double rise = 0;
        for (double along = 1; along <= length - 1; along += STEP) {
            double share = along / length;
            int x = (int) Math.floor(fromX + (toX - fromX) * share);
            int z = (int) Math.floor(fromZ + (toZ - fromZ) * share);
            GroundSurface.Footing footing = surface.findFooting(x, z);
            if (footing == null) {
                continue;
            }
            boolean middle = Math.abs(share - 0.5) <= MIDDLE / 2;
            double needed = footing.water()
                    + 1
                    + (footing.isFlooded() ? (middle ? clearance + THICKNESS : MIN_WATER_CLEARANCE + THICKNESS) : 0);
            rise = Math.max(rise, (needed - start - (end - start) * share) / (4 * share * (1 - share)));
        }
        Arch arch = new Arch(fromX, fromZ, toX, toZ, start, end, rise);
        if (arch.slope() > MAX_SLOPE) {
            throw new IllegalArgumentException(
                    "The bridge would be too steep: it has to rise " + round(arch.top() - Math.min(start, end))
                            + " blocks on a length of " + round(length)
                            + ". Move the ends away from the water, to higher ground, or use a lower clearance");
        }
        return arch;
    }

    /** @return upper side of the ground */
    private static double requireLand(GroundSurface surface, int x, int z) {
        GroundSurface.Footing footing = surface.findFooting(x, z);
        if (footing == null || footing.isFlooded()) {
            throw new IllegalArgumentException("Both ends of the bridge have to be on land: " + x + ";" + z
                    + (footing == null ? " has no ground" : " is in the water"));
        }
        return footing.ground() + 1.0;
    }

    private static Bridge build(BridgeRequest request, Arch arch, GroundSurface surface) {
        int width = range("width", request.width(), DEFAULT_WIDTH, 1, MAX_WIDTH);
        int spacing = range("pillarSpacing", request.pillarSpacing(), DEFAULT_PILLAR_SPACING, 0, MAX_LENGTH);
        boolean railed = StringUtils.isNotBlank(request.railing());
        String pillar = StringUtils.defaultIfBlank(request.pillar(), request.block());
        double halfWidth = width / 2.0;
        // Wide enough that the blocks of a railing in any direction touch with their sides
        double railing = (Math.abs(arch.toX() - arch.fromX()) + Math.abs(arch.toZ() - arch.fromZ())) / arch.length();
        double outer = halfWidth + (railed ? railing : 0);
        int pillars = spacing == 0 ? 0 : (int) Math.max(1, Math.round(arch.length() / spacing) - 1);

        Map<Vector3Int, LayerBlock> blocks = new LinkedHashMap<>();
        int waterColumns = 0;
        int reach = (int) Math.ceil(outer) + 1;
        for (int x = Math.min(request.fromX(), request.toX()) - reach;
                x <= Math.max(request.fromX(), request.toX()) + reach;
                x++) {
            for (int z = Math.min(request.fromZ(), request.toZ()) - reach;
                    z <= Math.max(request.fromZ(), request.toZ()) + reach;
                    z++) {
                double share = arch.shareOf(x + 0.5, z + 0.5);
                double side = Math.abs(arch.sideOf(x + 0.5, z + 0.5));
                if (share < 0 || share > 1 || side > outer + 0.01) {
                    continue;
                }
                GroundSurface.Footing footing = surface.findFooting(x, z);
                int ground = footing == null ? 0 : footing.ground();
                double height = arch.heightAt(share);
                if (footing != null && height < ground + 1 - MIN_LIFT) {
                    // The ground beside the line is higher
                    continue;
                }
                waterColumns += footing != null && footing.isFlooded() ? 1 : 0;
                int y = Math.max((int) Math.floor(height), footing == null ? 0 : ground + 1);
                put(blocks, x, y, z, request.block(), deckOffsets(arch, x, y, z));
                if (railed && side > halfWidth + 0.01) {
                    put(blocks, x, y + 1, z, request.railing(), railingOffsets(arch, x, y, z));
                }
                if (footing != null && isPillar(arch, share, side, outer, pillars) && y - ground > 2) {
                    for (int below = ground + 1; below < y; below++) {
                        put(blocks, x, below, z, pillar, null);
                    }
                }
            }
        }
        return new Bridge(blocks, waterColumns);
    }

    /** Pillars stand below both edges, and below the middle of wide bridges. */
    private static boolean isPillar(Arch arch, double share, double side, double outer, int pillars) {
        double position = share * (pillars + 1);
        double distance = Math.abs(position - Math.round(position)) * arch.length() / (pillars + 1);
        return pillars > 0
                && Math.round(position) > 0
                && Math.round(position) <= pillars
                && distance <= 0.5
                && (side > outer - 1 || outer > 3 && side <= 0.5);
    }

    private static float[] deckOffsets(Arch arch, int x, int y, int z) {
        float[] offsets = new float[2 * CORNERS];
        for (int corner = 0; corner < CORNERS; corner++) {
            double top = Math.max(y + MIN_LIFT, arch.heightAt(x + CORNER_X[corner], z + CORNER_Z[corner]));
            // Never above the pillars, they end below this block
            offsets[corner] = (float) Math.min(0, Math.max(-1, top - THICKNESS - y));
            offsets[CORNERS + corner] = (float) (top - y - 1);
        }
        return offsets;
    }

    private static float[] railingOffsets(Arch arch, int x, int y, int z) {
        float[] offsets = new float[2 * CORNERS];
        for (int corner = 0; corner < CORNERS; corner++) {
            double deck = Math.max(y + MIN_LIFT, arch.heightAt(x + CORNER_X[corner], z + CORNER_Z[corner]));
            offsets[corner] = (float) (deck - y - 1);
            offsets[CORNERS + corner] = (float) (deck - y - 1);
        }
        return offsets;
    }

    /** @param heights how far the corners are moved up, first the lower ones, null for a full block */
    private static void put(Map<Vector3Int, LayerBlock> blocks, int x, int y, int z, String type, float[] heights) {
        Vector3Int position = Vector3Int.builder().x(x).y(y).z(z).build();
        Block block = Block.builder().position(position).blockTypeId(type).build();
        if (heights != null) {
            List<Float> offsets = new ArrayList<>();
            for (float height : heights) {
                offsets.add(0f);
                offsets.add(height);
                offsets.add(0f);
            }
            block.setOffsets(offsets);
        }
        blocks.put(position, LayerBlock.builder().block(block).build());
    }

    private static int range(String name, Integer value, int defaultValue, int min, int max) {
        int number = value == null ? defaultValue : value;
        if (number < min || number > max) {
            throw new IllegalArgumentException(name + " must be " + min + " to " + max + ": " + number);
        }
        return number;
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
