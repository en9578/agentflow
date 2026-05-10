package com.agentflow.orchestration;

import com.agentflow.core.Agent;
import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.exception.AgentNotFoundException;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.registry.AgentRegistry;
import com.agentflow.memory.Blackboard;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class OrchestrationContext {

    private final String orchestrationId;
    private final OrchestrationMode mode;
    private final Message initialMessage;
    private final Map<String, Object> parameters;
    private final Blackboard blackboard;
    private final Map<String, AgentContext> agentContexts;
    private final AgentRegistry agentRegistry;
    private volatile boolean cancelled = false;

    public OrchestrationContext(String orchestrationId, OrchestrationMode mode,
                                 Message initialMessage, Map<String, Object> parameters,
                                 Blackboard blackboard, AgentRegistry agentRegistry) {
        this.orchestrationId = orchestrationId;
        this.mode = mode;
        this.initialMessage = initialMessage;
        this.parameters = parameters != null ? new HashMap<>(parameters) : new HashMap<>();
        this.blackboard = blackboard;
        this.agentRegistry = agentRegistry;
        this.agentContexts = new ConcurrentHashMap<>();
    }

    public AgentContext getAgentContext(String agentName) {
        return agentContexts.computeIfAbsent(agentName, name -> {
            Agent agent = agentRegistry.get(name)
                .orElseThrow(() -> new AgentNotFoundException(name));
            return AgentContext.builder()
                .agentId(name)
                .sessionId(this.orchestrationId)
                .orchestrationId(this.orchestrationId)
                .model(agent.getMetadata().model())
                .build();
        });
    }

    public void postToBlackboard(Message msg) {
        if (blackboard != null) blackboard.post(msg);
    }

    public void checkCancelled() {
        if (cancelled) throw new com.agentflow.core.exception.OrchestrationException(
            "Orchestration cancelled: " + orchestrationId);
    }

    public String getOrchestrationId() { return orchestrationId; }
    public OrchestrationMode getMode() { return mode; }
    public Message getInitialMessage() { return initialMessage; }
    public Map<String, Object> getParameters() { return parameters; }
    public Blackboard getBlackboard() { return blackboard; }
    public boolean isCancelled() { return cancelled; }
    public void cancel() { this.cancelled = true; }
}
