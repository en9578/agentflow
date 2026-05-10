package com.agentflow.core.registry;

import com.agentflow.core.ToolDefinition;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryToolRegistry implements ToolRegistry {

    private final ConcurrentHashMap<String, List<ToolDefinition>> agentTools = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ToolDefinition> globalIndex = new ConcurrentHashMap<>();

    @Override
    public void register(String agentName, ToolDefinition tool) {
        agentTools.computeIfAbsent(agentName, k -> Collections.synchronizedList(new ArrayList<>()))
            .add(tool);
        globalIndex.put(tool.getName(), tool);
    }

    @Override
    public void unregister(String agentName, String toolName) {
        List<ToolDefinition> tools = agentTools.get(agentName);
        if (tools != null) {
            tools.removeIf(t -> t.getName().equals(toolName));
        }
        globalIndex.remove(toolName);
    }

    @Override
    public List<ToolDefinition> getTools(String agentName) {
        return List.copyOf(agentTools.getOrDefault(agentName, List.of()));
    }

    @Override
    public Map<String, List<ToolDefinition>> getAllTools() {
        Map<String, List<ToolDefinition>> result = new HashMap<>();
        agentTools.forEach((k, v) -> result.put(k, List.copyOf(v)));
        return result;
    }

    @Override
    public Optional<ToolDefinition> findByName(String toolName) {
        return Optional.ofNullable(globalIndex.get(toolName));
    }

    @Override
    public List<ToolDefinition> search(String keyword) {
        String lower = keyword.toLowerCase();
        return globalIndex.values().stream()
            .filter(t -> t.getName().toLowerCase().contains(lower) ||
                         t.getDescription().toLowerCase().contains(lower))
            .toList();
    }
}
