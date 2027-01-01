package de.mhus.nimbus.world.generator.mcp.tools;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.utils.LocationService;
import de.mhus.nimbus.world.generator.genesis.GenesisConst;
import de.mhus.nimbus.world.generator.mcp.McpJobExecutor;
import de.mhus.nimbus.world.generator.mcp.McpToolBean;
import de.mhus.nimbus.world.generator.mcp.McpToolException;
import de.mhus.nimbus.world.shared.workflow.WorkflowJobExecutor;
import de.mhus.nimbus.world.shared.world.SplashScreen;
import de.mhus.nimbus.world.shared.world.SplashScreenService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@Slf4j
public class WorldTools implements McpToolBean {

    private final WWorldService worldService;
    private final ObjectMapper objectMapper;
    private final McpJobExecutor jobExecutor;
    private final LocationService locationService;
    private final SplashScreenService splashScreenService;

    @Tool(name = "list_worlds", description = "List all available worlds")
    public Map<String, Object> listWorlds() {
        log.debug("MCP: List worlds");

        List<WWorld> worlds = worldService.findAll();
        List<Map<String, Object>> worldDtos =
                worlds.stream().map(this::toWorldDto).collect(Collectors.toList());

        return Map.of("worlds", worldDtos, "count", worldDtos.size());
    }

    @Tool(
            name = "get_world",
            description = "Get detailed information about a specific world including publicData and settings")
    public Map<String, Object> getWorld(@ToolParam(description = "World ID") String worldId) {
        log.debug("MCP: Get world: worldId={}", worldId);

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        WWorld world =
                worldService.getByWorldId(wid).orElseThrow(() -> new McpToolException("World not found: " + worldId));

        Map<String, Object> result = toWorldDto(world);
        // Add publicData as JSON-safe map
        if (world.getPublicData() != null) {
            result.put("publicData", objectMapper.convertValue(world.getPublicData(), Map.class));
        }
        return result;
    }

    @Tool(
            name = "update_world_settings",
            description =
                    "Update world settings (environmentScripts, worldTime, shadows, etc.). Merges provided fields into existing settings.")
    public Map<String, Object> updateWorldSettings(
            @ToolParam(description = "World ID") String worldId,
            @ToolParam(description = "Settings fields to update as JSON object") Map<String, Object> settings) {
        log.debug("MCP: Update world settings: worldId={}, settings={}", worldId, settings);

        var wid = WorldId.of(worldId).orElseThrow(() -> new McpToolException("Invalid worldId: " + worldId));

        WWorld world =
                worldService.getByWorldId(wid).orElseThrow(() -> new McpToolException("World not found: " + worldId));

        var publicData = world.getPublicData();
        if (publicData == null) {
            throw new McpToolException("World has no publicData: " + worldId);
        }

        // Ensure settings exist
        if (publicData.getSettings() == null) {
            publicData.setSettings(new de.mhus.nimbus.generated.types.WorldInfoSettingsDTO());
        }

        // Merge provided settings into existing settings via ObjectMapper
        var existingSettings = objectMapper.convertValue(publicData.getSettings(), Map.class);
        existingSettings.putAll(settings);
        var updatedSettings =
                objectMapper.convertValue(existingSettings, de.mhus.nimbus.generated.types.WorldInfoSettingsDTO.class);
        publicData.setSettings(updatedSettings);

        worldService.save(world);

        return Map.of(
                "worldId", worldId, "message", "Settings updated successfully", "updatedFields", settings.keySet());
    }

    @Tool(
            name = "splash_screen_set",
            description =
                    "Set the picture players see while a world is loading, with an optional sound. A picture of the current epoch goes before the one of the world. A zone shows its own in all epochs, without one that of its main world. Import the picture before with texture_import, 16:9 fits best.")
    public SplashScreen setSplashScreen(
            @ToolParam(description = "World or zone, e.g. 'ymir:Mist'") String worldId,
            @ToolParam(
                            description =
                                    "Asset path, e.g. 'r:screens/mist.png'. Without it the splash screen is removed",
                            required = false)
                    String image,
            @ToolParam(description = "Asset path of a sound, e.g. 'r:audio/wind.ogg'", required = false) String audio,
            @ToolParam(description = "Only for this epoch, default the whole world. Not for zones", required = false)
                    Integer epoch) {
        var wid = WorldId.of(worldId)
                .filter(id -> !id.isInstance() && !id.isCollection())
                .orElseThrow(() -> new McpToolException("Not a world or zone: " + worldId));
        SplashScreen splashScreen = new SplashScreen(image, audio);
        try {
            splashScreenService.save(wid, epoch, splashScreen);
        } catch (IllegalArgumentException e) {
            throw new McpToolException(e.getMessage(), e);
        }
        return splashScreen;
    }

    @Tool(
            name = "world_generate",
            description =
                    "Start the workflow genesis that creates a new world from a composition: terrain, plants, animals, weather and maps. The composition is JSON as in readme/composer-format.md, no AI is involved. With zone it creates a zone of an existing world instead, e.g. a cave or another dimension: a small world of its own with the instance, epochs, time and quest states of the main world, reached by a block with action=teleport and int_target=<region>:<world>:<zone>. It takes some minutes, see list_worlds and get_job_status. Returns the id of the job.")
    public Map<String, Object> generateWorld(
            @ToolParam(description = "Region of the new world, e.g. 'ymir'") String regionId,
            @ToolParam(
                            description =
                                    "Name of the world, 3 to 20 letters, digits or _. With zone the existing main world")
                    String name,
            @ToolParam(description = "Composition: {name, continents, features}") Map<String, Object> composition,
            @ToolParam(
                            description =
                                    "Name of the zone to create, 3 to 20 letters, digits or _. Without it a new world",
                            required = false)
                    String zone,
            @ToolParam(description = "Display title", required = false) String title,
            @ToolParam(description = "Description", required = false) String description,
            @ToolParam(
                            description =
                                    "NONE (default), PUBLIC, TEAM or PRIVATE. A world with quests or epochs needs instances, a zone has those of the main world",
                            required = false)
                    String instanceType,
            @ToolParam(description = "Rings of ocean around the land, default 1", required = false)
                    Integer oceanBorderRings,
            @ToolParam(description = "The same seed arranges the hexes in the same way", required = false) Long seed) {
        String worldName = StringUtils.isBlank(zone) ? name : name + ":" + zone;
        Map<String, String> parameters = new HashMap<>();
        parameters.put(GenesisConst.WORLD_NAME, name);
        parameters.put(GenesisConst.COMPOSITION, objectMapper.writeValueAsString(composition));
        parameters.put(GenesisConst.ZONE, zone);
        parameters.put(GenesisConst.TITLE, title);
        parameters.put(GenesisConst.DESCRIPTION, description);
        parameters.put(GenesisConst.INSTANCE_TYPE, instanceType);
        parameters.put(GenesisConst.OCEAN_BORDER_RINGS, Objects.toString(oceanBorderRings, null));
        parameters.put(GenesisConst.SEED, Objects.toString(seed, null));
        parameters.values().removeIf(Objects::isNull);
        String jobId = McpJobExecutor.builder()
                .worldId(WorldId.COLLECTION_REGION + ":" + regionId)
                .executor(WorkflowJobExecutor.NAME)
                .type(GenesisConst.WORKFLOW)
                // Other servers do not know the workflow
                .parameter("_location", locationService.getApplicationServiceName())
                .title("Generate world " + worldName)
                .parameters(parameters)
                .build(jobExecutor)
                .executeAsync();
        return Map.of("jobId", jobId, "worldId", regionId + ":" + worldName);
    }

    private Map<String, Object> toWorldDto(WWorld world) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", world.getId());
        dto.put("worldId", world.getWorldId());
        dto.put("regionId", world.getRegionId());
        dto.put("enabled", world.isEnabled());
        if (world.getPublicData() != null) {
            dto.put("name", world.getPublicData().getTitle());
            dto.put("description", world.getPublicData().getDescription());
        }
        dto.put("createdAt", world.getCreatedAt());
        dto.put("updatedAt", world.getUpdatedAt());
        return dto;
    }
}
