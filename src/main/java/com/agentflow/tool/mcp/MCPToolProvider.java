package com.agentflow.tool.mcp;

import com.agentflow.core.MethodHandle;
import com.agentflow.core.ToolDefinition;
import com.agentflow.core.annotation.ToolErrorStrategy;
import com.agentflow.core.message.ToolCall;
import com.agentflow.core.message.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class MCPToolProvider {

    private static final Logger log = LoggerFactory.getLogger(MCPToolProvider.class);

    private final Map<String, MCPConnection> connections = new ConcurrentHashMap<>();
    private final Map<String, List<ToolDefinition>> toolCache = new ConcurrentHashMap<>();

    public void connect(String serverId, MCPConnectionConfig config) {
        MCPConnection connection = new MCPConnection(serverId, config);
        connections.put(serverId, connection);
        discoverTools(serverId);
        log.info("Connected to MCP server: {}", serverId);
    }

    public void disconnect(String serverId) {
        MCPConnection connection = connections.remove(serverId);
        if (connection != null) {
            connection.close();
            toolCache.remove(serverId);
        }
    }

    public List<ToolDefinition> getTools(String serverId) {
        return toolCache.getOrDefault(serverId, List.of());
    }

    public List<ToolDefinition> getAllTools() {
        return toolCache.values().stream().flatMap(List::stream).toList();
    }

    public String executeTool(String serverId, String toolName, Map<String, Object> arguments) {
        MCPConnection connection = connections.get(serverId);
        if (connection == null) {
            throw new com.agentflow.core.exception.ToolExecutionException(
                "MCP server not connected: " + serverId);
        }
        return connection.executeTool(toolName, arguments);
    }

    private void discoverTools(String serverId) {
        MCPConnection connection = connections.get(serverId);
        if (connection == null) return;

        List<Map<String, Object>> rawTools = connection.listTools();
        List<ToolDefinition> tools = new ArrayList<>();

        for (Map<String, Object> rawTool : rawTools) {
            String name = (String) rawTool.get("name");
            String description = (String) rawTool.get("description");

            List<com.agentflow.core.ParameterDefinition> params = new ArrayList<>();
            @SuppressWarnings("unchecked")
            Map<String, Object> inputSchema = (Map<String, Object>) rawTool.get("inputSchema");
            if (inputSchema != null) {
                @SuppressWarnings("unchecked")
                Map<String, Object> properties = (Map<String, Object>) inputSchema.get("properties");
                if (properties != null) {
                    for (Map.Entry<String, Object> entry : properties.entrySet()) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> prop = (Map<String, Object>) entry.getValue();
                        params.add(new com.agentflow.core.ParameterDefinition(
                            entry.getKey(),
                            (String) prop.getOrDefault("description", ""),
                            com.agentflow.core.ParameterType.STRING,
                            true, "", new String[0]
                        ));
                    }
                }
            }

            MethodHandle handle = args -> executeTool(serverId, name,
                args != null && args.length > 0 && args[0] instanceof Map ?
                    (Map<String, Object>) args[0] : Map.of());

            tools.add(new ToolDefinition(name, description, params, null, null,
                ToolErrorStrategy.THROW, 30_000, true, true, "mcp:" + serverId, handle));
        }

        toolCache.put(serverId, tools);
    }

    public record MCPConnectionConfig(String transport, String url, Map<String, String> headers) {
        public static MCPConnectionConfig sse(String url) {
            return new MCPConnectionConfig("sse", url, Map.of());
        }
        public static MCPConnectionConfig stdio(String command) {
            return new MCPConnectionConfig("stdio", command, Map.of());
        }
    }
}
