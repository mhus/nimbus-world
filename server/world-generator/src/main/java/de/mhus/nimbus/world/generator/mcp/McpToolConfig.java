package de.mhus.nimbus.world.generator.mcp;

import de.mhus.nimbus.world.generator.mcp.tools.WorkspaceTools;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
@Slf4j
public class McpToolConfig {

    @Bean
    public ToolCallbackProvider mcpToolCallbackProvider(
            List<McpToolBean> tools,
            WorkspaceTools workspaceTools,
            McpWorkspaceService workspaceService,
            ObjectMapper objectMapper) {
        log.info(
                "Registering {} MCP tools: {}",
                tools.size(),
                tools.stream().map(t -> t.getClass().getSimpleName()).toList());
        Stream<ToolCallback> workspaceCallbacks = Arrays.stream(callbacks(workspaceTools));
        Stream<ToolCallback> toolCallbacks = Arrays.stream(callbacks(tools.toArray()))
                .map(callback -> new WorkspaceToolCallback(callback, workspaceService, objectMapper));
        return ToolCallbackProvider.from(
                Stream.concat(workspaceCallbacks, toolCallbacks).toList());
    }

    private static ToolCallback[] callbacks(Object... toolObjects) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(toolObjects)
                .build()
                .getToolCallbacks();
    }
}
