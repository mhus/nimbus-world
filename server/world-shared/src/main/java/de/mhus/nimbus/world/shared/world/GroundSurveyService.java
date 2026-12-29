package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Measures the ground of a world as it is shown in an epoch, to find out where a
 * building can stand.
 */
@Service
@RequiredArgsConstructor
public class GroundSurveyService {

    public static final int MAX_SIZE = 64;
    public static final int MAX_SEARCH_RADIUS = 64;

    private static final int SEARCH_STEP = 4;
    private static final int MAX_ALTERNATIVES = 3;

    private final WChunkService chunkService;
    private final WWorldService worldService;

    /**
     * Ground below an area with its center at x and z.
     *
     * @param ground         most frequent height of the highest ground block, a building
     *                       stands on ground + 1
     * @param waterColumns   columns covered by water or lava
     * @param blockedColumns columns with other blocks above the ground such as trees or buildings
     * @param emptyColumns   columns without any ground
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Spot(
            int x,
            int z,
            Integer ground,
            Integer minGround,
            Integer maxGround,
            int columns,
            int waterColumns,
            int blockedColumns,
            int emptyColumns) {}

    /**
     * @param alternatives best places in the search radius, best first
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Survey(int epoch, Spot spot, List<Spot> alternatives) {}

    public record GroundColumn(int x, int z) {}

    /**
     * @param water true if the ground is covered by water
     */
    public record GroundLevel(int height, boolean water) {}

    private record Column(Integer ground, boolean water, boolean blocked) {}

    private record Area(int x, int z, int sizeX, int sizeZ) {
        int minX() {
            return x - sizeX / 2;
        }

        int minZ() {
            return z - sizeZ / 2;
        }
    }

    /**
     * @param searchRadius look for better places up to this distance, 0 for none
     */
    public Survey survey(WorldId worldId, int epoch, int x, int z, int sizeX, int sizeZ, int searchRadius) {
        requireRange("sizeX", sizeX, 1, MAX_SIZE);
        requireRange("sizeZ", sizeZ, 1, MAX_SIZE);
        requireRange("searchRadius", searchRadius, 0, MAX_SEARCH_RADIUS);
        Terrain terrain = new Terrain(worldId, epoch, requireWorld(worldId));
        Spot spot = terrain.measure(new Area(x, z, sizeX, sizeZ));
        List<Spot> alternatives = new ArrayList<>();
        for (int dx = -searchRadius; dx <= searchRadius; dx += SEARCH_STEP) {
            for (int dz = -searchRadius; dz <= searchRadius; dz += SEARCH_STEP) {
                if (dx * dx + dz * dz <= searchRadius * searchRadius && (dx != 0 || dz != 0)) {
                    alternatives.add(terrain.measure(new Area(x + dx, z + dz, sizeX, sizeZ)));
                }
            }
        }
        List<Spot> best = alternatives.stream()
                .filter(candidate -> candidate.ground() != null)
                .sorted(Comparator.comparingInt(GroundSurveyService::obstacles)
                        .thenComparingInt(candidate -> candidate.maxGround() - candidate.minGround())
                        .thenComparingLong(candidate -> distance(candidate, x, z)))
                .limit(MAX_ALTERNATIVES)
                .toList();
        return new Survey(epoch, spot, best);
    }

    /**
     * Highest ground block of single columns. Columns without ground
     * are missing in the result.
     */
    public Map<GroundColumn, GroundLevel> groundLevels(WorldId worldId, int epoch, Collection<GroundColumn> columns) {
        Terrain terrain = new Terrain(worldId, epoch, requireWorld(worldId));
        Map<GroundColumn, GroundLevel> levels = new HashMap<>();
        for (GroundColumn position : columns) {
            Column column = terrain.column(position.x(), position.z());
            if (column != null && column.ground() != null) {
                levels.put(position, new GroundLevel(column.ground(), column.water()));
            }
        }
        return levels;
    }

    private WWorld requireWorld(WorldId worldId) {
        return worldService
                .getByWorldId(worldId)
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId.getId()));
    }

    private static int obstacles(Spot spot) {
        return spot.waterColumns() + spot.blockedColumns() + spot.emptyColumns();
    }

    private static long distance(Spot spot, int x, int z) {
        long dx = spot.x() - x;
        long dz = spot.z() - z;
        return dx * dx + dz * dz;
    }

    private static void requireRange(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be " + min + " to " + max + ": " + value);
        }
    }

    /** Columns of the chunks visited by one survey. */
    private final class Terrain {

        private final WorldId worldId;
        private final int epoch;
        private final int chunkSize;
        /** Stored as ground level if a column has no ground. */
        private final int noGround;

        private final Map<String, Map<String, Column>> chunks = new HashMap<>();

        Terrain(WorldId worldId, int epoch, WWorld world) {
            this.worldId = worldId;
            this.epoch = epoch;
            this.chunkSize = world.getPublicData().getChunkSize();
            this.noGround = (int) world.getPublicData().getStop().getY();
        }

        Spot measure(Area area) {
            Map<Integer, Integer> heights = new TreeMap<>();
            int water = 0;
            int blocked = 0;
            int empty = 0;
            for (int x = area.minX(); x < area.minX() + area.sizeX(); x++) {
                for (int z = area.minZ(); z < area.minZ() + area.sizeZ(); z++) {
                    Column column = column(x, z);
                    if (column == null || column.ground() == null) {
                        empty++;
                    } else {
                        heights.merge(column.ground(), 1, Integer::sum);
                        water += column.water() ? 1 : 0;
                        blocked += column.blocked() ? 1 : 0;
                    }
                }
            }
            Integer ground = heights.entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey)
                    .orElse(null);
            return new Spot(
                    area.x(),
                    area.z(),
                    ground,
                    heights.keySet().stream().findFirst().orElse(null),
                    heights.keySet().stream().reduce((first, second) -> second).orElse(null),
                    area.sizeX() * area.sizeZ(),
                    water,
                    blocked,
                    empty);
        }

        private Column column(int x, int z) {
            String chunkKey = Math.floorDiv(x, chunkSize) + ":" + Math.floorDiv(z, chunkSize);
            return chunks.computeIfAbsent(chunkKey, this::loadColumns).get(x + "," + z);
        }

        /** Chunks that are not stored are created like for the client, which shows the default terrain. */
        private Map<String, Column> loadColumns(String chunkKey) {
            ChunkData chunk =
                    chunkService.loadChunkData(worldId, chunkKey, true, epoch).orElse(null);
            if (chunk == null || chunk.getHeightData() == null) {
                return Map.of();
            }
            Map<String, Integer> tops = new HashMap<>();
            for (Block block : chunk.getBlocks() == null ? List.<Block>of() : chunk.getBlocks()) {
                if (block.getPosition() != null && !BlockUtil.isAirType(block.getBlockTypeId())) {
                    tops.merge(
                            block.getPosition().getX() + ","
                                    + block.getPosition().getZ(),
                            block.getPosition().getY(),
                            Math::max);
                }
            }
            Map<String, Column> columns = new HashMap<>();
            chunk.getHeightData().forEach((key, height) -> {
                Integer ground = height[0] == noGround ? null : height[0];
                int water = height.length > 1 ? height[1] : -1;
                boolean covered = ground != null && water > ground;
                int free = covered ? water : height[0];
                columns.put(key, new Column(ground, covered, ground != null && tops.getOrDefault(key, free) > free));
            });
            return columns;
        }
    }
}
