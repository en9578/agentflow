package com.agentflow.model;

import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.message.ToolCall;

import java.util.List;
import java.util.Map;

public class ModelResponse {

    private final String content;
    private final List<ToolCall> toolCalls;
    private final TokenUsage tokenUsage;
    private final String model;
    private final String finishReason;
    private final Map<String, Object> metadata;

    public ModelResponse(String content, List<ToolCall> toolCalls, TokenUsage tokenUsage,
                          String model, String finishReason, Map<String, Object> metadata) {
        this.content = content;
        this.toolCalls = toolCalls != null ? List.copyOf(toolCalls) : List.of();
        this.tokenUsage = tokenUsage;
        this.model = model;
        this.finishReason = finishReason;
        this.metadata = metadata != null ? Map.copyOf(metadata) : Map.of();
    }

    public static ModelResponse text(String content, TokenUsage usage, String model) {
        return new ModelResponse(content, List.of(), usage, model, "stop", Map.of());
    }

    public static ModelResponse toolCalls(List<ToolCall> toolCalls, TokenUsage usage, String model) {
        return new ModelResponse(null, toolCalls, usage, model, "tool_calls", Map.of());
    }

    public String getContent() { return content; }
    public List<ToolCall> getToolCalls() { return toolCalls; }
    public boolean hasToolCalls() { return toolCalls != null && !toolCalls.isEmpty(); }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public String getModel() { return model; }
    public String getFinishReason() { return finishReason; }
    public Map<String, Object> getMetadata() { return metadata; }
}
