package com.agentflow.core.message;

import java.util.Map;
import java.util.UUID;

public record ToolCall(
    String id,
    String functionName,
    Map<String, Object> arguments
) {
    public static ToolCall of(String name, Map<String, Object> args) {
        return new ToolCall(UUID.randomUUID().toString(), name, args);
    }
}
