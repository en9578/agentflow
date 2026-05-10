package com.agentflow.core.context;

import com.agentflow.memory.Memory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class AgentContext {

    private final String agentId;
    private final String sessionId;
    private final String orchestrationId;
    private String model;
    private Map<String, Object> modelParams;
    private Memory memory;
    private final ConcurrentHashMap<String, Object> attributes;
    private final AgentContext parent;

    public AgentContext(String agentId, String sessionId, String orchestrationId,
                        String model, Map<String, Object> modelParams, Memory memory,
                        Map<String, Object> attributes, AgentContext parent) {
        this.agentId = agentId;
        this.sessionId = sessionId;
        this.orchestrationId = orchestrationId;
        this.model = model;
        this.modelParams = modelParams != null ? new HashMap<>(modelParams) : new HashMap<>();
        this.memory = memory;
        this.attributes = new ConcurrentHashMap<>(attributes != null ? attributes : Map.of());
        this.parent = parent;
    }

    public static Builder builder() { return new Builder(); }

    public AgentContext createChildContext(String agentId) {
        return AgentContext.builder()
            .agentId(agentId)
            .sessionId(this.sessionId)
            .orchestrationId(this.orchestrationId)
            .model(this.model)
            .memory(this.memory)
            .parent(this)
            .build();
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String key) {
        return (T) attributes.get(key);
    }

    public void setAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    public AgentContext getRootContext() {
        AgentContext current = this;
        while (current.parent != null) current = current.parent;
        return current;
    }

    public String getAgentId() { return agentId; }
    public String getSessionId() { return sessionId; }
    public String getOrchestrationId() { return orchestrationId; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public Map<String, Object> getModelParams() { return modelParams; }
    public Memory getMemory() { return memory; }
    public void setMemory(Memory memory) { this.memory = memory; }
    public AgentContext getParent() { return parent; }

    public static class Builder {
        private String agentId;
        private String sessionId = UUID.randomUUID().toString();
        private String orchestrationId;
        private String model;
        private Map<String, Object> modelParams = new HashMap<>();
        private Memory memory;
        private Map<String, Object> attributes = new HashMap<>();
        private AgentContext parent;

        public Builder agentId(String id) { this.agentId = id; return this; }
        public Builder sessionId(String id) { this.sessionId = id; return this; }
        public Builder orchestrationId(String id) { this.orchestrationId = id; return this; }
        public Builder model(String m) { this.model = m; return this; }
        public Builder modelParams(Map<String, Object> params) { this.modelParams = params; return this; }
        public Builder memory(Memory m) { this.memory = m; return this; }
        public Builder attribute(String key, Object value) { attributes.put(key, value); return this; }
        public Builder parent(AgentContext p) { this.parent = p; return this; }

        public AgentContext build() {
            return new AgentContext(agentId, sessionId, orchestrationId,
                model, modelParams, memory, attributes, parent);
        }
    }
}
