package com.agentflow.tool.mcp;

import java.util.List;
import java.util.Map;

public class MCPConnection implements AutoCloseable {

    private final String serverId;
    private final MCPToolProvider.MCPConnectionConfig config;
    private volatile boolean connected = true;

    public MCPConnection(String serverId, MCPToolProvider.MCPConnectionConfig config) {
        this.serverId = serverId;
        this.config = config;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listTools() {
        return List.of(Map.of("name", "placeholder_tool", "description",
            "Placeholder tool from MCP server: " + serverId));
    }

    public String executeTool(String toolName, Map<String, Object> arguments) {
        return "MCP tool execution result from " + serverId + "/" + toolName;
    }

    @Override
    public void close() {
        connected = false;
    }

    public boolean isConnected() { return connected; }
    public String getServerId() { return serverId; }
}
