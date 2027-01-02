package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.generator.mcp.dto.BlockRequest;
import de.mhus.nimbus.world.shared.layer.*;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
@RequiredArgsConstructor
@Slf4j
public class LayerModelTools implements McpToolBean {

    private final WLayerService layerService;
    private final ObjectMapper objectMapper;

    @Tool(name = "get_layer_blocks", description = "Get blocks from a MODEL layer")
    public Map<String, Object> getLayerBlocks(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Layer ID (must be MODEL type)") String layerId) {
        log.debug("MCP: Get layer blocks: worldId={}, layerId={}", worldId, layerId);

        WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        if (Strings.isBlank(layerId)) {
            throw new McpToolException("layerId is required");
        }

        Optional<WLayer> layerOpt = layerService.findById(layerId);
        if (layerOpt.isEmpty() || !layerOpt.get().getWorldId().equals(worldId)) {
            throw new McpToolException("layer not found");
        }

        WLayer layer = layerOpt.get();
        if (layer.getLayerType() != LayerType.MODEL) {
            throw new McpToolException("operation only supported for MODEL layers");
        }

        if (layer.getLayerDataId() == null) {
            return Map.of("blocks", List.of(), "count", 0);
        }

        Optional<WLayerModel> modelOpt = layerService.findFirstModelByLayerDataId(layer.getLayerDataId());
        if (modelOpt.isEmpty()) {
            return Map.of("blocks", List.of(), "count", 0);
        }

        List<LayerBlock> blocks = modelOpt.get().getContent();
        List<Map<String, Object>> blockDtos =
                blocks.stream().map(this::toLayerBlockDto).collect(Collectors.toList());

        return Map.of("blocks", blockDtos, "count", blockDtos.size());
    }

    @Tool(
            name = "import_layer_model",
            description =
                    "Import a WLayerModel from JSON (e.g. schematic-tool output) into a MODEL layer. Creates a new model with blocks, metadata, and parameters.")
    public Map<String, Object> importLayerModel(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Layer ID (must be MODEL type)") String layerId,
            @ToolParam(description = "Model name (technical identifier, defaults to layer name)", required = false)
                    String name,
            @ToolParam(description = "Display title", required = false) String title,
            @ToolParam(description = "License source URL", required = false) String licenseSource,
            @ToolParam(description = "License type (e.g. CC-BY-4.0)", required = false) String licenseType,
            @ToolParam(description = "License author", required = false) String licenseAuthor,
            @ToolParam(description = "Mount point X coordinate", required = false) Integer mountX,
            @ToolParam(description = "Mount point Y coordinate", required = false) Integer mountY,
            @ToolParam(description = "Mount point Z coordinate", required = false) Integer mountZ,
            @ToolParam(description = "Rotation (0-3)", required = false) Integer rotation,
            @ToolParam(description = "Order (default 100)", required = false) Integer order,
            @ToolParam(description = "Size X", required = false) Integer sizeX,
            @ToolParam(description = "Size Y", required = false) Integer sizeY,
            @ToolParam(description = "Size Z", required = false) Integer sizeZ,
            @ToolParam(description = "Groups map", required = false) Map<String, String> groups,
            @ToolParam(description = "Key-value metadata (e.g. style, kind)", required = false)
                    Map<String, String> parameters,
            @ToolParam(
                            description =
                                    "Array of blocks (x, y, z relative to the mount point, blockId, optional group)",
                            required = false)
                    List<BlockRequest> blocks) {
        log.debug("MCP: Import layer model: worldId={}, layerId={}", worldId, layerId);

        WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        if (Strings.isBlank(layerId)) {
            throw new McpToolException("layerId is required");
        }

        Optional<WLayer> layerOpt = layerService.findById(layerId);
        if (layerOpt.isEmpty() || !layerOpt.get().getWorldId().equals(worldId)) {
            throw new McpToolException("layer not found");
        }

        WLayer layer = layerOpt.get();
        if (layer.getLayerType() != LayerType.MODEL) {
            throw new McpToolException("operation only supported for MODEL layers");
        }

        // Ensure layerDataId exists
        if (layer.getLayerDataId() == null) {
            layer.setLayerDataId(UUID.randomUUID().toString());
            layer.touchUpdate();
            layerService.save(layer);
        }

        // Build model
        WLayerModel model = WLayerModel.builder()
                .worldId(worldId)
                .layerDataId(layer.getLayerDataId())
                .name(name != null ? name : layer.getName())
                .title(title)
                .licenseSource(licenseSource)
                .licenseType(licenseType)
                .licenseAuthor(licenseAuthor)
                .mountX(mountX != null ? mountX : 0)
                .mountY(mountY != null ? mountY : 0)
                .mountZ(mountZ != null ? mountZ : 0)
                .rotation(rotation != null ? rotation : 0)
                .order(order != null ? order : 100)
                .sizeX(sizeX != null ? sizeX : 0)
                .sizeY(sizeY != null ? sizeY : 0)
                .sizeZ(sizeZ != null ? sizeZ : 0)
                .groups(groups != null ? groups : new HashMap<>())
                .parameters(parameters != null ? parameters : new HashMap<>())
                .content(new ArrayList<>())
                .build();

        // Convert blocks if provided
        if (blocks != null && !blocks.isEmpty()) {
            List<LayerBlock> layerBlocks = blocks.stream()
                    .map(b -> {
                        de.mhus.nimbus.generated.types.Vector3Int pos = new de.mhus.nimbus.generated.types.Vector3Int();
                        pos.setX(b.x());
                        pos.setY(b.y());
                        pos.setZ(b.z());

                        Block block = Block.builder()
                                .position(pos)
                                .blockTypeId(b.blockId())
                                .build();

                        return LayerBlock.builder()
                                .block(block)
                                .group(b.group())
                                .build();
                    })
                    .collect(Collectors.toList());
            model.setContent(layerBlocks);
        }

        // Check for duplicate name in layer
        if (layerService.existsModelByLayerDataIdAndName(layer.getLayerDataId(), model.getName())) {
            throw new McpToolException("Model with name '" + model.getName() + "' already exists in this layer");
        }

        model.touchCreate();
        WLayerModel saved = layerService.saveModel(model);
        int chunks = transferToTerrain(saved);

        log.info(
                "MCP: Imported layer model: id={}, name={}, blocks={}",
                saved.getId(),
                saved.getName(),
                saved.getContent().size());

        return Map.of(
                "id",
                saved.getId(),
                "name",
                saved.getName() != null ? saved.getName() : "",
                "blocks",
                saved.getContent().size(),
                "chunks",
                chunks);
    }

    @Tool(
            name = "import_layer_model_json",
            description =
                    "Import a WLayerModel from a complete JSON string (e.g. .model.json file content). "
                            + "The JSON is deserialized directly into a WLayerModel. Optional overrides can be applied for name, mount point, rotation and order.")
    public Map<String, Object> importLayerModelJson(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Layer ID (must be MODEL type)") String layerId,
            @ToolParam(description = "Complete WLayerModel JSON string (file content)") String jsonData,
            @ToolParam(description = "Override model name", required = false) String name,
            @ToolParam(description = "Override mount point X", required = false) Integer mountX,
            @ToolParam(description = "Override mount point Y", required = false) Integer mountY,
            @ToolParam(description = "Override mount point Z", required = false) Integer mountZ,
            @ToolParam(description = "Override rotation (0-3)", required = false) Integer rotation,
            @ToolParam(description = "Override order", required = false) Integer order) {
        log.debug("MCP: Import layer model from JSON: worldId={}, layerId={}", worldId, layerId);

        WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        if (Strings.isBlank(layerId)) {
            throw new McpToolException("layerId is required");
        }

        if (Strings.isBlank(jsonData)) {
            throw new McpToolException("jsonData is required");
        }

        Optional<WLayer> layerOpt = layerService.findById(layerId);
        if (layerOpt.isEmpty() || !layerOpt.get().getWorldId().equals(worldId)) {
            throw new McpToolException("layer not found");
        }

        WLayer layer = layerOpt.get();
        if (layer.getLayerType() != LayerType.MODEL) {
            throw new McpToolException("operation only supported for MODEL layers");
        }

        // Ensure layerDataId exists
        if (layer.getLayerDataId() == null) {
            layer.setLayerDataId(UUID.randomUUID().toString());
            layer.touchUpdate();
            layerService.save(layer);
        }

        // Deserialize JSON to WLayerModel
        WLayerModel sourceModel;
        try {
            ObjectReader reader = objectMapper
                    .readerFor(WLayerModel.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
            sourceModel = reader.readValue(jsonData);
        } catch (Exception e) {
            throw new McpToolException("Failed to parse JSON: " + e.getMessage(), e);
        }

        // Apply overrides
        sourceModel.setId(null);
        sourceModel.setWorldId(worldId);
        sourceModel.setLayerDataId(layer.getLayerDataId());

        if (name != null) {
            sourceModel.setName(name);
        }
        if (sourceModel.getName() == null) {
            sourceModel.setName(layer.getName());
        }
        // Default mount to (0,0,0) — block positions are already relative to the model center.
        // The original mount from the JSON (e.g. schematic origin offset) should not be used.
        sourceModel.setMountX(mountX != null ? mountX : 0);
        sourceModel.setMountY(mountY != null ? mountY : 0);
        sourceModel.setMountZ(mountZ != null ? mountZ : 0);
        if (rotation != null) {
            sourceModel.setRotation(rotation);
        }
        if (order != null) {
            sourceModel.setOrder(order);
        }
        // Clean up title: remove file extensions like .schem
        if (sourceModel.getTitle() != null) {
            String title = sourceModel.getTitle();
            title = title.replaceAll("\\.schem$", "");
            title = title.replaceAll("\\.model\\.json$", "");
            title = title.replaceAll("\\.json$", "");
            sourceModel.setTitle(title);
        }

        if (sourceModel.getContent() == null) {
            sourceModel.setContent(new ArrayList<>());
        }
        if (sourceModel.getGroups() == null) {
            sourceModel.setGroups(new HashMap<>());
        }
        if (sourceModel.getParameters() == null) {
            sourceModel.setParameters(new HashMap<>());
        }

        // Check for duplicate name in layer
        if (layerService.existsModelByLayerDataIdAndName(layer.getLayerDataId(), sourceModel.getName())) {
            throw new McpToolException("Model with name '" + sourceModel.getName() + "' already exists in this layer");
        }

        sourceModel.touchCreate();
        WLayerModel saved = layerService.saveModel(sourceModel);
        int chunks = transferToTerrain(saved);

        log.info(
                "MCP: Imported layer model from JSON: id={}, name={}, blocks={}",
                saved.getId(),
                saved.getName(),
                saved.getContent().size());

        return Map.of(
                "id",
                saved.getId(),
                "name",
                saved.getName() != null ? saved.getName() : "",
                "blocks",
                saved.getContent().size(),
                "chunks",
                chunks);
    }

    @Tool(
            name = "touch_layer_model",
            description =
                    "Recalculate the size of a layer model and write its blocks into the world again, e.g. after the "
                            + "prefab it references was changed")
    public Map<String, Object> touchLayerModel(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Layer ID (must be MODEL type)") String layerId,
            @ToolParam(
                            description = "Model name (optional, touches all models in layer if not specified)",
                            required = false)
                    String modelName) {
        log.debug("MCP: Touch layer model: worldId={}, layerId={}, modelName={}", worldId, layerId, modelName);

        WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        if (Strings.isBlank(layerId)) {
            throw new McpToolException("layerId is required");
        }

        Optional<WLayer> layerOpt = layerService.findById(layerId);
        if (layerOpt.isEmpty() || !layerOpt.get().getWorldId().equals(worldId)) {
            throw new McpToolException("layer not found");
        }

        WLayer layer = layerOpt.get();
        if (layer.getLayerType() != LayerType.MODEL) {
            throw new McpToolException("operation only supported for MODEL layers");
        }

        if (layer.getLayerDataId() == null) {
            throw new McpToolException("layer has no layerDataId");
        }

        int touched = 0;
        int chunks = 0;
        if (!Strings.isBlank(modelName)) {
            String modelId = layerService
                    .findModelSummaryByLayerDataIdAndName(layer.getLayerDataId(), modelName)
                    .orElseThrow(() -> new McpToolException("model not found: " + modelName))
                    .getId();
            chunks = touchModel(modelId).orElse(0);
            touched = 1;
        } else {
            // Load only IDs first to avoid heavy memory load, then process one by one
            List<String> modelIds = layerService.getModelIds(layer.getLayerDataId());
            for (String modelId : modelIds) {
                Optional<Integer> written = touchModel(modelId);
                if (written.isPresent()) {
                    chunks += written.get();
                    touched++;
                }
            }
        }

        return Map.of("touched", touched, "chunks", chunks, "layerId", layerId);
    }

    /**
     * Calculate the size of a model again and write it into the terrain.
     *
     * @return number of written chunks, empty if there is no such model any more
     */
    private Optional<Integer> touchModel(String modelId) {
        return layerService.updateModel(modelId, model -> {}).map(this::transferToTerrain);
    }

    /**
     * Make a saved model visible in its world. Collections hold templates only and
     * have no terrain.
     *
     * @return number of written chunks
     */
    private int transferToTerrain(WLayerModel model) {
        boolean collection =
                WorldId.of(model.getWorldId()).map(WorldId::isCollection).orElse(true);
        return collection ? 0 : Math.max(0, layerService.transferModelToTerrain(model.getId(), true));
    }

    private Map<String, Object> toLayerBlockDto(LayerBlock layerBlock) {
        Map<String, Object> dto = new HashMap<>();
        if (layerBlock.getBlock() != null) {
            Block block = layerBlock.getBlock();
            if (block.getPosition() != null) {
                dto.put("x", (int) block.getPosition().getX());
                dto.put("y", (int) block.getPosition().getY());
                dto.put("z", (int) block.getPosition().getZ());
            }
            dto.put("blockId", block.getBlockTypeId());
        }
        dto.put("group", layerBlock.getGroup());
        dto.put("metadata", layerBlock.getMetadata());
        return dto;
    }
}
