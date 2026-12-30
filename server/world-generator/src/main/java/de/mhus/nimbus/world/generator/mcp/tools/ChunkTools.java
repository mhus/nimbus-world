package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.ChunkData;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.shared.layer.BlockServerInfoService;
import de.mhus.nimbus.world.shared.layer.WEditCache;
import de.mhus.nimbus.world.shared.layer.WEditCacheService;
import de.mhus.nimbus.world.shared.world.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class ChunkTools implements McpToolBean {

    private final WChunkService chunkService;
    private final WWorldService worldService;
    private final WEditCacheService editCacheService;
    private final BlockServerInfoService serverInfoService;

    @Tool(
            name = "get_chunk_data",
            description =
                    "Get chunk storage data including blocks for a specific chunk position. Use epoch parameter to get the chunk version for a specific epoch (since multiple versions may exist for different epoches).")
    public Map<String, Object> getChunkData(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Chunk X coordinate") int cx,
            @ToolParam(description = "Chunk Z coordinate") int cz,
            @ToolParam(
                            description =
                                    "Optional epoch number. If specified, returns the chunk version that contains this epoch. If not specified, returns the first chunk found.",
                            required = false)
                    Integer epoch) {
        log.debug("MCP: Get chunk data: worldId={}, cx={}, cz={}, epoch={}", worldId, cx, cz, epoch);

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        String chunkKey = cx + ":" + cz;

        Optional<WChunk> chunkOpt;
        if (epoch != null) {
            // Find the chunk version that contains the specified epoch
            chunkOpt = chunkService.findAll(wid, chunkKey).stream()
                    .filter(c -> c.getEpoches() != null && c.getEpoches().contains(epoch))
                    .findFirst();
        } else {
            chunkOpt = chunkService.find(wid, chunkKey);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("chunkKey", chunkKey);
        result.put("cx", cx);
        result.put("cz", cz);

        if (chunkOpt.isEmpty()) {
            result.put("exists", false);
            result.put("message", "No WChunk entity found for this position");
            return result;
        }

        WChunk chunk = chunkOpt.get();
        result.put("exists", true);
        result.put("metadata", toChunkMetadataDto(chunk));

        Optional<ChunkData> chunkDataOpt = loadChunkData(wid, chunkKey, epoch);
        if (chunkDataOpt.isEmpty()) {
            result.put("storageDataLoaded", false);
            result.put("message", "WChunk entity exists but storage data could not be loaded");
            return result;
        }

        ChunkData chunkData = chunkDataOpt.get();
        result.put("storageDataLoaded", true);

        List<Block> blocks = chunkData.getBlocks();
        result.put("blockCount", blocks != null ? blocks.size() : 0);

        if (blocks != null && !blocks.isEmpty()) {
            List<Map<String, Object>> blockDtos =
                    blocks.stream().map(this::toChunkBlockDto).collect(Collectors.toList());
            result.put("blocks", blockDtos);

            Map<String, Long> blockTypeCounts = blocks.stream()
                    .filter(b -> b.getBlockTypeId() != null)
                    .collect(Collectors.groupingBy(Block::getBlockTypeId, Collectors.counting()));
            result.put("blockTypeSummary", blockTypeCounts);
        } else {
            result.put("blocks", List.of());
            result.put("blockTypeSummary", Map.of());
        }

        Map<String, int[]> heightData = chunkData.getHeightData();
        result.put("heightDataEntries", heightData != null ? heightData.size() : 0);

        return result;
    }

    @Tool(
            name = "get_block_at",
            description =
                    "Get the block at an exact world position (x, y, z). Automatically calculates the correct chunk.")
    public Map<String, Object> getBlockAt(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "World X coordinate") int x,
            @ToolParam(description = "World Y coordinate") int y,
            @ToolParam(description = "World Z coordinate") int z,
            @ToolParam(description = "Epoch number, default: first chunk version found", required = false)
                    Integer epoch) {
        log.debug("MCP: Get block at: worldId={}, x={}, y={}, z={}", worldId, x, y, z);

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        WWorld world =
                worldService.getByWorldId(wid).orElseThrow(() -> new McpToolException("World not found: " + worldId));
        int chunkSize = world.getPublicData().getChunkSize();

        int cx = Math.floorDiv(x, chunkSize);
        int cz = Math.floorDiv(z, chunkSize);
        String chunkKey = cx + ":" + cz;

        Map<String, Object> result = new HashMap<>();
        result.put("x", x);
        result.put("y", y);
        result.put("z", z);
        result.put("chunkSize", chunkSize);
        result.put("chunkKey", chunkKey);
        result.put("cx", cx);
        result.put("cz", cz);

        Optional<ChunkData> chunkDataOpt = loadChunkData(wid, chunkKey, epoch);
        if (chunkDataOpt.isEmpty()) {
            result.put("found", false);
            result.put("message", "Chunk " + chunkKey + " not found or has no storage data");
            return result;
        }

        ChunkData chunkData = chunkDataOpt.get();
        List<Block> blocks = chunkData.getBlocks();
        if (blocks == null || blocks.isEmpty()) {
            result.put("found", false);
            result.put("message", "Chunk exists but contains no blocks");
            return result;
        }

        Block match = blocks.stream()
                .filter(b -> b.getPosition() != null
                        && (int) b.getPosition().getX() == x
                        && (int) b.getPosition().getY() == y
                        && (int) b.getPosition().getZ() == z)
                .findFirst()
                .orElse(null);

        if (match != null) {
            result.put("found", true);
            result.put("source", "chunk");
            result.put("block", toChunkBlockDto(match));
        } else {
            result.put("found", false);
            result.put("message", "No block at this position in chunk storage (air or empty)");
            List<Map<String, Object>> nearby = blocks.stream()
                    .filter(b -> b.getPosition() != null
                            && Math.abs((int) b.getPosition().getX() - x) <= 1
                            && Math.abs((int) b.getPosition().getY() - y) <= 1
                            && Math.abs((int) b.getPosition().getZ() - z) <= 1)
                    .map(this::toChunkBlockDto)
                    .collect(Collectors.toList());
            if (!nearby.isEmpty()) {
                result.put("nearbyBlocks", nearby);
            }
        }

        // Check EditCache for uncommitted edits
        List<WEditCache> editCacheEntries = editCacheService.findByWorldIdAndPosition(
                WorldId.worldWithInstance(wid.getId(), "e-" + (epoch == null ? 0 : epoch)), x, y, z);
        if (!editCacheEntries.isEmpty()) {
            List<Map<String, Object>> cacheBlocks = editCacheEntries.stream()
                    .map(entry -> {
                        Map<String, Object> dto = new HashMap<>();
                        dto.put("layerDataId", entry.getLayerDataId());
                        dto.put("modelName", entry.getModelName());
                        dto.put("chunk", entry.getChunk());
                        dto.put("createdAt", entry.getCreatedAt());
                        dto.put("modifiedAt", entry.getModifiedAt());
                        if (entry.getBlock() != null) {
                            if (entry.getBlock().getBlock() != null) {
                                dto.put(
                                        "block",
                                        toChunkBlockDto(entry.getBlock().getBlock()));
                            }
                            if (entry.getBlock().getGroup() != null) {
                                dto.put("group", entry.getBlock().getGroup());
                            }
                            if (entry.getBlock().getMetadata() != null) {
                                dto.put("layerMetadata", entry.getBlock().getMetadata());
                            }
                        }
                        return dto;
                    })
                    .collect(Collectors.toList());
            result.put("editCache", cacheBlocks);
            if (!(boolean) result.get("found")) {
                result.put("found", true);
                result.put("source", "editCache");
            }
        }

        return result;
    }

    @Tool(
            name = "list_server_info_keys",
            description =
                    "List all block coordinate keys that have server info in a chunk, without uncommitted changes. Returns coordinate keys like '-24,70,39'.")
    public Map<String, Object> listServerInfoKeys(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Chunk key (e.g. '-1:1')") String chunkKey) {
        log.debug("MCP: List server info keys: worldId={}, chunkKey={}", worldId, chunkKey);

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        var keys = chunkService.getServerInfoKeys(wid, chunkKey);
        return Map.of("chunkKey", chunkKey, "keys", keys, "count", keys.size());
    }

    @Tool(
            name = "get_server_info",
            description =
                    "Get the server info of a block. It says what the block does when a player uses it, e.g. action=door, value=toggle. Includes uncommitted changes.")
    public BlockServerInfoService.ServerInfoState getServerInfo(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "World X coordinate") int x,
            @ToolParam(description = "World Y coordinate") int y,
            @ToolParam(description = "World Z coordinate") int z,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        return serverInfoService.find(worldId, x, y, z, epoch);
    }

    @Tool(
            name = "set_server_info",
            description =
                    "Draft to replace the server info of a block, e.g. action=door, value=toggle. It is saved with the block in its layer. Players have it after draft_commit with the returned layer. A commit can be undone with ground_undo or model_undo.")
    public BlockServerInfoService.ServerInfoState setServerInfo(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "World X coordinate") int x,
            @ToolParam(description = "World Y coordinate") int y,
            @ToolParam(description = "World Z coordinate") int z,
            @ToolParam(description = "All key-value pairs (e.g. {\"action\": \"door\", \"value\": \"toggle\"})")
                    Map<String, String> serverInfo,
            @ToolParam(
                            description =
                                    "Players can select and use the block, default true. false if it only reacts to a collision",
                            required = false)
                    Boolean interactive,
            @ToolParam(
                            description =
                                    "Title that players see when they look at the block, e.g. on a signpost. Omit it to keep the current one, empty for none",
                            required = false)
                    String title,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        if (serverInfo == null || serverInfo.isEmpty()) {
            throw new McpToolException("serverInfo must not be empty, use remove_server_info");
        }
        return serverInfoService.set(worldId, x, y, z, serverInfo, !Boolean.FALSE.equals(interactive), title, epoch);
    }

    @Tool(
            name = "remove_server_info",
            description =
                    "Draft to remove the server info of a block, it does nothing afterwards. Use draft_commit with the returned layer.")
    public BlockServerInfoService.ServerInfoState removeServerInfo(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "World X coordinate") int x,
            @ToolParam(description = "World Y coordinate") int y,
            @ToolParam(description = "World Z coordinate") int z,
            @ToolParam(description = "Epoch of the draft", required = false) Integer epoch) {
        return serverInfoService.set(worldId, x, y, z, Map.of(), false, null, epoch);
    }

    private Optional<ChunkData> loadChunkData(WorldId worldId, String chunkKey, Integer epoch) {
        return epoch == null
                ? chunkService.loadChunkData(worldId, chunkKey, false)
                : chunkService.loadChunkData(worldId, chunkKey, false, epoch);
    }

    private Map<String, Object> toChunkMetadataDto(WChunk chunk) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", chunk.getId());
        dto.put("worldId", chunk.getWorldId());
        dto.put("chunk", chunk.getChunk());
        dto.put("hex", chunk.getHex());
        dto.put("storageId", chunk.getStorageId());
        dto.put("compressed", chunk.isCompressed());
        dto.put("blockCount", chunk.getBlockCount());
        dto.put("chunkSize", chunk.getChunkSize());
        dto.put("epoches", chunk.getEpoches() != null ? chunk.getEpoches() : List.of());
        dto.put(
                "hasInfoServer",
                chunk.getInfoServer() != null && !chunk.getInfoServer().isEmpty());
        dto.put("createdAt", chunk.getCreatedAt());
        dto.put("updatedAt", chunk.getUpdatedAt());
        return dto;
    }

    private Map<String, Object> toChunkBlockDto(Block block) {
        Map<String, Object> dto = new HashMap<>();
        if (block.getPosition() != null) {
            dto.put("x", (int) block.getPosition().getX());
            dto.put("y", (int) block.getPosition().getY());
            dto.put("z", (int) block.getPosition().getZ());
        }
        dto.put("blockTypeId", block.getBlockTypeId());
        if (block.getFaceVisibility() != null) {
            dto.put("faceVisibility", block.getFaceVisibility());
        }
        if (!BlockUtil.isStatusDefault(block.getStatus())) {
            dto.put("status", block.getStatus());
        }
        if (block.getOffsets() != null) {
            dto.put("offsets", block.getOffsets());
        }
        if (block.getMetadata() != null) {
            dto.put("metadata", block.getMetadata());
        }
        return dto;
    }
}
