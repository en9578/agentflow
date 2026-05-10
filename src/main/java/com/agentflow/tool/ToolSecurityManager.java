package com.agentflow.tool;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ToolSecurityManager {

    private final ConcurrentHashMap<String, Set<String>> permissions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> deniedTools = new ConcurrentHashMap<>();
    private boolean defaultAllow = true;

    public void checkPermission(String agentId, String toolName) {
        Set<String> allowed = permissions.get(agentId);
        if (allowed != null) {
            if (!allowed.contains(toolName) && !allowed.contains("*")) {
                throw new com.agentflow.core.exception.ToolExecutionException(
                    "Agent '" + agentId + "' does not have permission to use tool: " + toolName);
            }
        }
        Set<String> denied = deniedTools.get(agentId);
        if (denied != null && denied.contains(toolName)) {
            throw new com.agentflow.core.exception.ToolExecutionException(
                "Tool '" + toolName + "' is denied for agent: " + agentId);
        }
        if (!defaultAllow && allowed == null) {
            throw new com.agentflow.core.exception.ToolExecutionException(
                "No permissions configured for agent: " + agentId);
        }
    }

    public void grantPermission(String agentId, String toolName) {
        permissions.computeIfAbsent(agentId, k -> ConcurrentHashMap.newKeySet()).add(toolName);
    }

    public void grantAll(String agentId) {
        permissions.computeIfAbsent(agentId, k -> ConcurrentHashMap.newKeySet()).add("*");
    }

    public void denyTool(String agentId, String toolName) {
        deniedTools.computeIfAbsent(agentId, k -> ConcurrentHashMap.newKeySet()).add(toolName);
    }

    public void revokePermission(String agentId, String toolName) {
        Set<String> allowed = permissions.get(agentId);
        if (allowed != null) allowed.remove(toolName);
    }

    public void setDefaultAllow(boolean allow) { this.defaultAllow = allow; }
}
