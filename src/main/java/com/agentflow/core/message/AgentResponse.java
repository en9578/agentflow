package com.agentflow.core.message;

import java.util.*;

public class AgentResponse {

    public enum Status { SUCCESS, ERROR, TIMEOUT, CANCELLED }

    private final Status status;
    private final String content;
    private final boolean isFinal;
    private final List<ToolCall> toolCalls;
    private final Map<String, String> metadata;
    private final TokenUsage tokenUsage;
    private final long durationMillis;

    public AgentResponse(Status status, String content, boolean isFinal,
                         List<ToolCall> toolCalls, Map<String, String> metadata,
                         TokenUsage tokenUsage, long durationMillis) {
        this.status = status;
        this.content = content;
        this.isFinal = isFinal;
        this.toolCalls = toolCalls != null ? List.copyOf(toolCalls) : List.of();
        this.metadata = metadata != null ? Collections.unmodifiableMap(new HashMap<>(metadata)) : Map.of();
        this.tokenUsage = tokenUsage;
        this.durationMillis = durationMillis;
    }

    public static AgentResponse finalAnswer(String content, TokenUsage usage) {
        return new AgentResponse(Status.SUCCESS, content, true,
            List.of(), Map.of(), usage, 0);
    }

    public static AgentResponse answer(String content, TokenUsage usage) {
        return new AgentResponse(Status.SUCCESS, content, false,
            List.of(), Map.of(), usage, 0);
    }

    public static AgentResponse toolCall(List<ToolCall> calls, TokenUsage usage) {
        return new AgentResponse(Status.SUCCESS, null, false,
            calls, Map.of(), usage, 0);
    }

    public static AgentResponse error(String errorMessage) {
        return new AgentResponse(Status.ERROR, errorMessage, true,
            List.of(), Map.of(), null, 0);
    }

    public boolean isCollaborationFinished() {
        return isFinal && content != null
            && content.toUpperCase().contains("[FINAL POSITION]");
    }

    public AgentResponse withMetadata(String key, String value) {
        Map<String, String> newMeta = new HashMap<>(this.metadata);
        newMeta.put(key, value);
        return new AgentResponse(status, content, isFinal, toolCalls,
            Collections.unmodifiableMap(newMeta), tokenUsage, durationMillis);
    }

    public String getMetadata(String key) {
        return metadata.get(key);
    }

    public Status getStatus() { return status; }
    public String getContent() { return content; }
    public boolean isFinal() { return isFinal; }
    public List<ToolCall> getToolCalls() { return toolCalls; }
    public Map<String, String> getMetadataMap() { return metadata; }
    public TokenUsage getTokenUsage() { return tokenUsage; }
    public long getDurationMillis() { return durationMillis; }
}
