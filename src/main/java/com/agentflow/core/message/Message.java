package com.agentflow.core.message;

import java.time.Instant;
import java.util.*;

public class Message {

    public static final String META_TOOL_CALLS = "__tool_calls__";
    public static final String META_TOOL_CALL_ID = "__tool_call_id__";
    public static final String META_TOOL_NAME = "tool_name";
    public static final String META_REASONING_CONTENT = "__reasoning_content__";

    public enum Role {
        SYSTEM, USER, ASSISTANT, TOOL, SYSTEM_EVENT
    }

    private final String id;
    private final Role role;
    private final String content;
    private final Map<String, Object> metadata;
    private final Instant timestamp;
    private final String parentMessageId;
    private final Integer tokenCount;

    public Message(String id, Role role, String content, Map<String, Object> metadata,
                   Instant timestamp, String parentMessageId, Integer tokenCount) {
        this.id = id;
        this.role = role;
        this.content = content;
        this.metadata = metadata != null ? Collections.unmodifiableMap(new HashMap<>(metadata)) : Map.of();
        this.timestamp = timestamp;
        this.parentMessageId = parentMessageId;
        this.tokenCount = tokenCount;
    }

    public static Message user(String content) {
        return new Message(UUID.randomUUID().toString(), Role.USER, content,
            Map.of(), Instant.now(), null, null);
    }

    public static Message system(String content) {
        return new Message(UUID.randomUUID().toString(), Role.SYSTEM, content,
            Map.of(), Instant.now(), null, null);
    }

    public static Message assistant(String content, String parentId) {
        return new Message(UUID.randomUUID().toString(), Role.ASSISTANT, content,
            Map.of(), Instant.now(), parentId, null);
    }

    public static Message assistantWithToolCalls(String content, List<ToolCall> toolCalls, String parentId) {
        return new Message(UUID.randomUUID().toString(), Role.ASSISTANT, content,
            Map.of(META_TOOL_CALLS, toolCalls != null ? List.copyOf(toolCalls) : List.of()),
            Instant.now(), parentId, null);
    }

    public static Message assistantWithToolCallsAndReasoning(String content, List<ToolCall> toolCalls,
                                                              String reasoningContent, String parentId) {
        Map<String, Object> meta = new HashMap<>();
        meta.put(META_TOOL_CALLS, toolCalls != null ? List.copyOf(toolCalls) : List.of());
        if (reasoningContent != null && !reasoningContent.isEmpty()) {
            meta.put(META_REASONING_CONTENT, reasoningContent);
        }
        return new Message(UUID.randomUUID().toString(), Role.ASSISTANT, content,
            Collections.unmodifiableMap(meta), Instant.now(), parentId, null);
    }

    public static Message toolResult(String toolName, String result, String parentId) {
        return new Message(UUID.randomUUID().toString(), Role.TOOL, result,
            Map.of(META_TOOL_NAME, toolName), Instant.now(), parentId, null);
    }

    public static Message toolResultWithCallId(String toolCallId, String toolName, String result) {
        Map<String, Object> meta = new HashMap<>();
        meta.put(META_TOOL_NAME, toolName);
        meta.put(META_TOOL_CALL_ID, toolCallId);
        return new Message(UUID.randomUUID().toString(), Role.TOOL, result,
            Collections.unmodifiableMap(meta), Instant.now(), null, null);
    }

    @SuppressWarnings("unchecked")
    public List<ToolCall> getToolCalls() {
        Object obj = metadata.get(META_TOOL_CALLS);
        if (obj instanceof List<?> list) {
            return list.stream()
                .filter(ToolCall.class::isInstance)
                .map(ToolCall.class::cast)
                .toList();
        }
        return List.of();
    }

    public String getToolCallId() {
        Object obj = metadata.get(META_TOOL_CALL_ID);
        return obj instanceof String s ? s : null;
    }

    public String getToolName() {
        Object obj = metadata.get(META_TOOL_NAME);
        return obj instanceof String s ? s : null;
    }

    public boolean hasToolCalls() {
        return !getToolCalls().isEmpty();
    }

    public String getReasoningContent() {
        Object obj = metadata.get(META_REASONING_CONTENT);
        return obj instanceof String s ? s : null;
    }

    public boolean hasReasoningContent() {
        return getReasoningContent() != null && !getReasoningContent().isEmpty();
    }

    public Message withMetadata(String key, Object value) {
        Map<String, Object> newMeta = new HashMap<>(this.metadata);
        newMeta.put(key, value);
        return new Message(id, role, content,
            Collections.unmodifiableMap(newMeta), timestamp, parentMessageId, tokenCount);
    }

    public Map<String, Object> toApiFormat() {
        return Map.of("role", role.name().toLowerCase(), "content", content);
    }

    public String getId() { return id; }
    public Role getRole() { return role; }
    public String getContent() { return content; }
    public Map<String, Object> getMetadata() { return metadata; }
    public Instant getTimestamp() { return timestamp; }
    public String getParentMessageId() { return parentMessageId; }
    public Integer getTokenCount() { return tokenCount; }
}
