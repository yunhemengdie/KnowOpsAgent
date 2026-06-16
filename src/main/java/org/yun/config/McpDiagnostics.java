package org.yun.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class McpDiagnostics implements ApplicationRunner {

    private static final Logger logger = LoggerFactory.getLogger(McpDiagnostics.class);

    private final ObjectProvider<ToolCallbackProvider> toolCallbackProvider;
    private final boolean mcpAutoInitialized;

    public McpDiagnostics(
            ObjectProvider<ToolCallbackProvider> toolCallbackProvider,
            @Value("${spring.ai.mcp.client.initialized:true}") boolean mcpAutoInitialized) {
        this.toolCallbackProvider = toolCallbackProvider;
        this.mcpAutoInitialized = mcpAutoInitialized;
    }

    @Override
    public void run(ApplicationArguments args) {
        ToolCallbackProvider provider = toolCallbackProvider.getIfAvailable();
        if (provider == null) {
            logger.warn("MCP ToolCallbackProvider is unavailable. Check spring.ai.mcp.client.* configuration.");
            return;
        }

        if (!mcpAutoInitialized) {
            logger.info("MCP client startup initialization is disabled. Tools will be discovered lazily on first use.");
            return;
        }

        try {
            ToolCallback[] toolCallbacks = provider.getToolCallbacks();
            int toolCount = toolCallbacks == null ? 0 : toolCallbacks.length;
            logger.info("MCP tool callback provider is available. Loaded {} MCP tools.", toolCount);
            if (toolCallbacks != null) {
                for (ToolCallback toolCallback : toolCallbacks) {
                    logger.info("MCP tool: {}", toolCallback.getToolDefinition().name());
                }
            }
        } catch (Exception e) {
            logger.warn("MCP tool discovery failed. The application will continue with local tools only: {}", e.getMessage());
        }
    }
}
