package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.LayerType;
import de.mhus.nimbus.world.shared.layer.ModelEditService;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.util.HexMathUtil;
import de.mhus.nimbus.world.shared.world.HexMapImageService;
import de.mhus.nimbus.world.shared.world.HexMapImageService.HexMapImage;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.WChunkInfo;
import de.mhus.nimbus.world.shared.world.WChunkService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Draws the map of a hex from its chunks, so it shows everything that was built, no matter with which tool. Secrets are
 * left out: models that are hidden on the map and everything that is not seen from above.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HexMapService {

    private static final String BIOME_COLOR = "p_color";
    private static final int LOADERS = 4;

    private final WWorldService worldService;
    private final HexSettingsService hexService;
    private final WHexGridService hexGridService;
    private final WChunkService chunkService;
    private final WLayerService layerService;
    private final ModelEditService modelService;
    private final HexMapImageService imageService;

    /**
     * What is on a map.
     *
     * @param pathColumns  columns of ground that are drawn as path
     * @param freshWaterColumns columns with water that is not the sea
     */
    public record MapContent(int buildings, int trees, int pathColumns, int freshWaterColumns) {}

    public record GeneratedMap(String hex, int epoch, String path, Instant createdAt, MapContent content) {}

    /**
     * @param createdAt null without a map
     * @param outdated  true if a chunk was written since the map was drawn
     */
    public record MapState(String hex, String path, Instant createdAt, boolean outdated) {}

    /** Draw the map and store it for the players of this epoch and of those that descend from it. */
    public GeneratedMap generate(WorldId worldId, HexVector2 position, int epoch) {
        Instant readAt = Instant.now();
        HexMapPainter painter = createPainter(worldId, position, epoch);
        HexMapImage image = imageService.save(worldId, position, epoch, toPng(painter.paint()), readAt);
        MapContent content = painter.content();
        log.info("Generated map: world={} path={} content={}", worldId, image.path(), content);
        return new GeneratedMap(nameOf(position), epoch, image.path(), image.createdAt(), content);
    }

    /** Draw the map without storing it. */
    public BufferedImage draw(WorldId worldId, HexVector2 position, int epoch) {
        return createPainter(worldId, position, epoch).paint();
    }

    /** States of all hexes of the world, sorted by position. */
    public List<MapState> findStates(WorldId worldId, int epoch) {
        return hexGridService.findByWorldId(worldId.toBaseWorldId().getId(), epoch).stream()
                .map(hex -> hex.getPublicData().getPosition())
                .sorted(Comparator.comparingInt(HexVector2::getR).thenComparingInt(HexVector2::getQ))
                .map(position -> findState(worldId, position, epoch))
                .toList();
    }

    public MapState findState(WorldId worldId, HexVector2 position, int epoch) {
        Optional<HexMapImage> image = imageService.findGenerated(worldId, position, epoch);
        if (image.isEmpty()) {
            return new MapState(nameOf(position), null, null, false);
        }
        Instant createdAt = image.get().createdAt();
        boolean outdated = createdAt == null
                || chunkService
                        .findLastUpdate(worldId, chunkKeysOf(requireWorld(worldId), position), epoch)
                        .filter(createdAt::isBefore)
                        .isPresent();
        return new MapState(nameOf(position), image.get().path(), createdAt, outdated);
    }

    private HexMapPainter createPainter(WorldId worldId, HexVector2 position, int epoch) {
        WWorld world = requireWorld(worldId);
        String baseWorldId = worldId.toBaseWorldId().getId();
        WHexGrid hex = hexService
                .findHex(baseWorldId, position, epoch)
                .orElseThrow(
                        () -> new IllegalArgumentException("Hex " + nameOf(position) + " not found in epoch " + epoch));
        return new HexMapPainter(read(world, worldId, position, epoch), biomeColorOf(hex));
    }

    private HexMapData read(WWorld world, WorldId worldId, HexVector2 position, int epoch) {
        String baseWorldId = worldId.toBaseWorldId().getId();
        int gridSize = world.getPublicData().getHexGridSize();
        int[] center = HexMathUtil.hexToCartesian(position, gridSize);
        Set<String> structureLayers = layerService.findLayersByWorld(baseWorldId).stream()
                .filter(layer -> layer.getLayerType() == LayerType.MODEL)
                .map(WLayer::getName)
                .collect(Collectors.toSet());
        HexMapReader reader = new HexMapReader(
                center[0],
                center[1],
                gridSize,
                (int) world.getPublicData().getStop().getY(),
                structureLayers,
                modelService.findColumnsHiddenOnMap(baseWorldId));
        loadChunks(worldId, chunkKeysOf(world, position), epoch)
                .forEach(chunk -> reader.read(chunk.data(), chunk.info()));
        return reader.finish();
    }

    private record LoadedChunk(ChunkData data, WChunkInfo info) {}

    /** A hex has about 130 chunks and most of the time is spent on loading them, so some are loaded at once. */
    private List<LoadedChunk> loadChunks(WorldId worldId, List<String> chunkKeys, int epoch) {
        try (ExecutorService executor = Executors.newFixedThreadPool(LOADERS)) {
            List<CompletableFuture<Optional<LoadedChunk>>> chunks = chunkKeys.stream()
                    .map(key -> CompletableFuture.supplyAsync(() -> loadChunk(worldId, key, epoch), executor))
                    .toList();
            return chunks.stream()
                    .map(CompletableFuture::join)
                    .flatMap(Optional::stream)
                    .toList();
        }
    }

    private Optional<LoadedChunk> loadChunk(WorldId worldId, String chunkKey, int epoch) {
        return chunkService
                .loadChunkData(worldId, chunkKey, true, epoch)
                .map(data -> new LoadedChunk(
                        data,
                        chunkService.getChunkInfo(worldId, chunkKey, epoch).orElse(null)));
    }

    /** Chunks with at least one column in the hex. */
    private static List<String> chunkKeysOf(WWorld world, HexVector2 position) {
        int gridSize = world.getPublicData().getHexGridSize();
        int chunkSize = world.getPublicData().getChunkSize();
        int[] center = HexMathUtil.hexToCartesian(position, gridSize);
        int halfWidth = HexMathUtil.getGridWidth(gridSize) / 2;
        int halfHeight = gridSize / 2;
        List<String> keys = new ArrayList<>();
        for (int cx = Math.floorDiv(center[0] - halfWidth, chunkSize);
                cx <= Math.floorDiv(center[0] + halfWidth, chunkSize);
                cx++) {
            for (int cz = Math.floorDiv(center[1] - halfHeight, chunkSize);
                    cz <= Math.floorDiv(center[1] + halfHeight, chunkSize);
                    cz++) {
                if (touchesHex(cx, cz, chunkSize, center, gridSize)) {
                    keys.add(cx + ":" + cz);
                }
            }
        }
        return keys;
    }

    private static boolean touchesHex(int cx, int cz, int chunkSize, int[] center, int gridSize) {
        for (int x = cx * chunkSize; x < (cx + 1) * chunkSize; x++) {
            for (int z = cz * chunkSize; z < (cz + 1) * chunkSize; z++) {
                if (HexMathUtil.isPointInHex(x, z, center[0], center[1], gridSize)) {
                    return true;
                }
            }
        }
        return false;
    }

    private WWorld requireWorld(WorldId worldId) {
        WWorld world = worldService
                .getByWorldId(worldId.toBaseWorldId())
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId.getId()));
        if (world.getPublicData().getHexGridSize() <= 0) {
            throw new IllegalArgumentException("World has no hexes: " + worldId.getId());
        }
        return world;
    }

    private static Integer biomeColorOf(WHexGrid hex) {
        String color = hex.getParameters() == null ? null : hex.getParameters().get(BIOME_COLOR);
        if (StringUtils.isBlank(color)) {
            return null;
        }
        try {
            return Color.decode(color).getRGB() & 0xFFFFFF;
        } catch (NumberFormatException e) {
            log.warn("Hex {} has an invalid color: {}", hex.getPosition(), color);
            return null;
        }
    }

    private static byte[] toPng(BufferedImage image) {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", png);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return png.toByteArray();
    }

    private static String nameOf(HexVector2 position) {
        return position.getQ() + ";" + position.getR();
    }
}
