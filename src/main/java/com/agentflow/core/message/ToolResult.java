package com.agentflow.core.message;

public record ToolResult(
    String toolCallId,
    String output,
    boolean success,
    String errorMessage,
    long durationMillis
) {
    public static ToolResult success(String callId, String output, long durationMs) {
        return new ToolResult(callId, output, true, null, durationMs);
    }

    public static ToolResult failure(String callId, String error, long durationMs) {
        return new ToolResult(callId, null, false, error, durationMs);
    }
}
