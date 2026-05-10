package com.agentflow.core.registry;

import com.agentflow.core.ToolDefinition;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface ToolRegistry {

    void register(String agentName, ToolDefinition tool);

    void unregister(String agentName, String toolName);

    List<ToolDefinition> getTools(String agentName);

    Map<String, List<ToolDefinition>> getAllTools();

    Optional<ToolDefinition> findByName(String toolName);

    List<ToolDefinition> search(String keyword);
}
