package de.mhus.nimbus.world.generator.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.apache.commons.lang3.StringUtils;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fills omitted parameters of a tool from the workspace of the MCP session and
 * publishes them as optional in the input schema. An explicit value always wins.
 */
class WorkspaceToolCallback implements ToolCallback {

    private static final String WORLD_ID = "worldId";
    private static final String LIBRARY = "library";

    /** Parameters that only make sense together with the world of the workspace. */
    private static final Map<String, Function<McpWorkspace, Object>> WORLD_DEFAULTS = Map.of(
            "epoch", McpWorkspace::epoch,
            "layerId", McpWorkspace::layerId,
            "layerName", McpWorkspace::layerName);

    private final ToolCallback delegate;
    private final McpWorkspaceService workspaceService;
    private final ObjectMapper objectMapper;
    private final ToolDefinition definition;
    /** Defaultable parameters of this tool, true if the tool itself requires them. */
    private final Map<String, Boolean> parameters = new LinkedHashMap<>();

    WorkspaceToolCallback(ToolCallback delegate, McpWorkspaceService workspaceService, ObjectMapper objectMapper) {
        this.delegate = delegate;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
        this.definition = relaxDefinition(delegate.getToolDefinition());
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return definition;
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return call(toolInput, null);
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        if (parameters.isEmpty()) {
            return delegate.call(toolInput, toolContext);
        }
        ObjectNode input = StringUtils.isBlank(toolInput)
                ? objectMapper.createObjectNode()
                : (ObjectNode) objectMapper.readTree(toolInput);
        workspaceService.find(toolContext).ifPresent(workspace -> applyDefaults(input, workspace));
        parameters.forEach((name, required) -> {
            if (required && isMissing(input, name)) {
                throw new McpToolException(
                        name + " is missing: pass it or set a default for this session with workspace_set");
            }
        });
        return delegate.call(objectMapper.writeValueAsString(input), toolContext);
    }

    private void applyDefaults(ObjectNode input, McpWorkspace workspace) {
        if (parameters.containsKey(WORLD_ID) && isMissing(input, WORLD_ID)) {
            input.put(WORLD_ID, workspace.worldId());
        }
        if (parameters.containsKey(LIBRARY) && isMissing(input, LIBRARY)) {
            input.put(LIBRARY, workspace.library());
        }
        // A call into another world must not inherit the epoch or layer of this one.
        if (!workspace.worldId().equals(input.path(WORLD_ID).asString(""))) {
            return;
        }
        WORLD_DEFAULTS.forEach((name, value) -> {
            Object defaultValue = value.apply(workspace);
            if (defaultValue != null && parameters.containsKey(name) && isMissing(input, name)) {
                input.set(name, objectMapper.valueToTree(defaultValue));
            }
        });
    }

    private static boolean isMissing(ObjectNode input, String name) {
        JsonNode value = input.get(name);
        return value == null || value.isNull() || value.isString() && StringUtils.isBlank(value.asString());
    }

    private ToolDefinition relaxDefinition(ToolDefinition original) {
        ObjectNode schema = (ObjectNode) objectMapper.readTree(original.inputSchema());
        JsonNode properties = schema.path("properties");
        List<String> required =
                schema.path("required").valueStream().map(JsonNode::asString).toList();
        if (!properties.has(WORLD_ID) && !properties.has(LIBRARY)) {
            return original;
        }
        ArrayNode stillRequired = objectMapper.createArrayNode();
        required.stream().filter(name -> !isDefaultable(name)).forEach(stillRequired::add);
        schema.set("required", stillRequired);

        properties.propertyStream().filter(p -> isDefaultable(p.getKey())).forEach(property -> {
            parameters.put(property.getKey(), required.contains(property.getKey()));
            ObjectNode node = (ObjectNode) property.getValue();
            node.put(
                    "description",
                    StringUtils.appendIfMissing(node.path("description").asString(""), " (default: workspace)"));
        });
        return ToolDefinition.builder()
                .name(original.name())
                .description(original.description())
                .inputSchema(objectMapper.writeValueAsString(schema))
                .build();
    }

    private static boolean isDefaultable(String name) {
        return WORLD_ID.equals(name) || LIBRARY.equals(name) || WORLD_DEFAULTS.containsKey(name);
    }
}
