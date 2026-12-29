package de.mhus.nimbus.world.generator.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.layer.WLayerService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldCollectionService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class WorkspaceToolCallbackTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private McpWorkspaceService workspaceService;
    private ToolCallback callback;

    static class EchoTool {
        @Tool(name = "echo")
        public String echo(
                @ToolParam(description = "World ID") String worldId,
                @ToolParam(required = false) Integer epoch,
                @ToolParam String layerId,
                @ToolParam String text) {
            return String.join("|", worldId, String.valueOf(epoch), layerId, text);
        }
    }

    static class LibraryTool {
        @Tool(name = "paint")
        public String paint(@ToolParam String library) {
            return library;
        }
    }

    @BeforeEach
    void setUp() {
        WWorldService worldService = mock(WWorldService.class);
        when(worldService.getByWorldId(any(WorldId.class))).thenReturn(Optional.empty());
        when(worldService.getByWorldId(WorldId.of("ymir:Mist").orElseThrow())).thenReturn(Optional.of(new WWorld()));
        when(worldService.getByWorldId(WorldId.of("ymir:hello").orElseThrow())).thenReturn(Optional.of(new WWorld()));
        WLayerService layerService = mock(WLayerService.class);
        WLayer houses = WLayer.builder()
                .id("l1")
                .worldId("ymir:Mist")
                .name("houses")
                .epoches(List.of(2, 3))
                .build();
        when(layerService.findByWorldIdAndName("ymir:Mist", "houses")).thenReturn(Optional.of(houses));
        when(layerService.findById("l1")).thenReturn(Optional.of(houses));
        WWorldCollectionService collectionService = mock(WWorldCollectionService.class);
        when(collectionService.existsByWorldId("@region:ymir")).thenReturn(true);
        when(collectionService.existsByWorldId("@shared:mc")).thenReturn(true);
        workspaceService = new McpWorkspaceService(worldService, collectionService, layerService);
        ToolCallback echo = MethodToolCallbackProvider.builder()
                .toolObjects(new EchoTool())
                .build()
                .getToolCallbacks()[0];
        callback = new WorkspaceToolCallback(echo, workspaceService, objectMapper);
    }

    @Test
    void publishesDefaultableParametersAsOptional() {
        JsonNode schema = objectMapper.readTree(callback.getToolDefinition().inputSchema());

        assertThat(schema.path("required").valueStream().map(JsonNode::asString))
                .containsExactly("text");
        assertThat(schema.at("/properties/worldId/description").asString()).isEqualTo("World ID (default: workspace)");
    }

    @Test
    void fillsOmittedParametersPerSession() {
        workspaceService.select(session("a"), "ymir:Mist", 2, "houses", null);

        assertThat(callback.call("{\"text\":\"t\"}", session("a"))).contains("ymir:Mist|2|l1|t");
        assertThatThrownBy(() -> callback.call("{\"text\":\"t\"}", session("b")))
                .hasMessageContaining("workspace_set");
    }

    @Test
    void explicitValuesWinAndOtherWorldGetsNoLayer() {
        workspaceService.select(session("a"), "ymir:Mist", 2, "houses", null);

        assertThat(callback.call("{\"text\":\"t\",\"epoch\":5}", session("a"))).contains("ymir:Mist|5|l1|t");
        assertThat(callback.call("{\"text\":\"t\",\"worldId\":\"ymir:hello\",\"layerId\":\"x\"}", session("a")))
                .contains("ymir:hello|null|x|t");
        assertThatThrownBy(() -> callback.call("{\"text\":\"t\",\"worldId\":\"ymir:hello\"}", session("a")))
                .hasMessageContaining("layerId is missing");
    }

    @Test
    void selectingWorldResetsOtherDefaults() {
        workspaceService.select(session("a"), "ymir:Mist", 2, "houses", null);

        assertThat(workspaceService.select(session("a"), null, 3, null, null))
                .isEqualTo(new McpWorkspace("ymir:Mist", 3, "l1", "houses", "@region:ymir"));
        assertThat(workspaceService.select(session("a"), "ymir:hello", null, null, null))
                .isEqualTo(new McpWorkspace("ymir:hello", null, null, null, "@region:ymir"));
        assertThatThrownBy(() -> workspaceService.select(session("a"), "ymir:typo", null, null, null))
                .hasMessageContaining("World not found");
        assertThatThrownBy(() -> workspaceService.select(session("a"), null, null, "houses", null))
                .hasMessageContaining("Layer not found");
    }

    @Test
    void refusesALayerOutsideTheEpoch() {
        assertThatThrownBy(() -> workspaceService.select(session("a"), "ymir:Mist", 0, "houses", null))
                .hasMessageContaining("not visible in epoch 0");
        workspaceService.select(session("a"), "ymir:Mist", 2, "houses", null);
        assertThatThrownBy(() -> workspaceService.select(session("a"), null, 0, null, null))
                .hasMessageContaining("not visible in epoch 0");
    }

    @Test
    void usesTheRegionAsLibraryUnlessAnotherOneIsSelected() {
        ToolCallback paint = new WorkspaceToolCallback(
                MethodToolCallbackProvider.builder()
                        .toolObjects(new LibraryTool())
                        .build()
                        .getToolCallbacks()[0],
                workspaceService,
                objectMapper);
        workspaceService.select(session("a"), "ymir:Mist", null, null, null);
        assertThat(paint.call("{}", session("a"))).contains("@region:ymir");

        workspaceService.select(session("a"), null, null, null, "@shared:mc");
        assertThat(paint.call("{}", session("a"))).contains("@shared:mc");
        assertThat(paint.call("{\"library\":\"@shared:n\"}", session("a"))).contains("@shared:n");

        assertThat(workspaceService.requireLibrary("ymir:Mist").getId()).isEqualTo("@region:ymir");
        assertThatThrownBy(() -> workspaceService.requireLibrary("@shared:typo"))
                .hasMessageContaining("not found");
    }

    private static ToolContext session(String id) {
        McpSyncServerExchange exchange = mock(McpSyncServerExchange.class);
        when(exchange.sessionId()).thenReturn(id);
        return new ToolContext(Map.of(McpToolUtils.TOOL_CONTEXT_MCP_EXCHANGE_KEY, exchange));
    }
}
