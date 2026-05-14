package com.agentflow.orchestration;

import com.agentflow.config.AgentFlowProperties;
import com.agentflow.core.Agent;
import com.agentflow.core.annotation.AgentRole;
import com.agentflow.core.annotation.OrchestrationMode;
import com.agentflow.core.context.AgentContext;
import com.agentflow.core.message.AgentResponse;
import com.agentflow.core.message.Message;
import com.agentflow.core.message.TokenUsage;
import com.agentflow.core.registry.AgentRegistry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class OrchestratorFactory {

    private final AgentRegistry agentRegistry;
    private final int globalCollaborativeMaxRounds;
    private final long globalCollaborativeAgentTimeoutMs;

    public OrchestratorFactory(AgentRegistry agentRegistry, AgentFlowProperties properties) {
        this.agentRegistry = agentRegistry;
        this.globalCollaborativeMaxRounds = properties.getOrchestration().getCollaborativeMaxRounds();
        this.globalCollaborativeAgentTimeoutMs = properties.getOrchestration().getCollaborativeAgentTimeoutMs();
    }

    public Orchestrator create(OrchestrationConfig config) {
        int effectiveMaxRounds = resolveMaxRounds(config);
        long effectiveAgentTimeout = resolveAgentTimeout(config);

        return switch (config.getMode()) {
            case PIPELINE -> new PipelineOrchestrator(
                config.getAgents().stream().map(name -> agentRegistry.get(name)
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(name)))
                    .toList()
            );
            case MAP_REDUCE -> new MapReduceOrchestrator(
                config.getWorkers().stream().map(name -> agentRegistry.get(name)
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(name)))
                    .toList(),
                agentRegistry.get(config.getReducer())
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(config.getReducer()))
            );
            case ROUTER -> new RouterOrchestrator(
                agentRegistry.get(config.getRouter())
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(config.getRouter())),
                config.getRouteTable().entrySet().stream()
                    .collect(java.util.stream.Collectors.toMap(
                        java.util.Map.Entry::getKey,
                        e -> agentRegistry.get(e.getValue())
                            .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(e.getValue()))
                    ))
            );
            case SUPERVISOR -> new SupervisorOrchestrator(
                agentRegistry.get(config.getSupervisor())
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(config.getSupervisor())),
                config.getWorkers().stream().map(name -> agentRegistry.get(name)
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(name)))
                    .toList(),
                config.getMaxIterations()
            );
            case COLLABORATIVE -> new CollaborativeOrchestrator(
                config.getParticipants().stream().map(name -> agentRegistry.get(name)
                    .orElseThrow(() -> new com.agentflow.core.exception.AgentNotFoundException(name)))
                    .toList(),
                effectiveMaxRounds,
                effectiveAgentTimeout
            );
        };
    }

    private int resolveMaxRounds(OrchestrationConfig config) {
        if (config.getMaxRounds() > 0) {
            return Math.max(1, Math.min(config.getMaxRounds(), 10));
        }
        return globalCollaborativeMaxRounds;
    }

    private long resolveAgentTimeout(OrchestrationConfig config) {
        if (config.getAgentTimeoutMs() > 0) {
            return config.getAgentTimeoutMs();
        }
        return globalCollaborativeAgentTimeoutMs;
    }
}
